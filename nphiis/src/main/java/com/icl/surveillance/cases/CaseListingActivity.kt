package com.icl.surveillance.cases

import android.content.Intent
import com.icl.surveillance.utils.SyncMenu
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.fhir.FhirEngine
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.icl.surveillance.R
import com.icl.surveillance.adapters.CaseListDataAdapter
import com.icl.surveillance.clients.AddClientFragment.Companion.QUESTIONNAIRE_FILE_PATH_KEY
import com.icl.surveillance.clients.AddParentCaseActivity
import com.icl.surveillance.clients.ClientLookupActivity
import com.icl.surveillance.clients.UnfinishedDraftPrompt
import com.icl.surveillance.adapters.MpoxPatientAdapter
import com.icl.surveillance.adapters.PatientItemRecyclerViewAdapter
import com.icl.surveillance.adapters.PatientItemRecyclerViewAdapterRumor
import com.icl.surveillance.adapters.SocialFormItemRecyclerViewAdapter
import com.icl.surveillance.databinding.ActivityCaseListingBinding
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.CaseSlugs
import com.icl.surveillance.fhir.forms.CaseTypes
import com.icl.surveillance.fhir.forms.VhfListMode
import com.icl.surveillance.fhir.forms.VhfTraining
import com.icl.surveillance.fhir.forms.toCaseSlug
import com.icl.surveillance.models.LocationLevel
import com.icl.surveillance.models.UserRole
import com.icl.surveillance.ui.patients.FullCaseDetailsActivity
import com.icl.surveillance.ui.patients.PatientListViewModel
import com.icl.surveillance.ui.patients.SummarizedActivity
import com.icl.surveillance.ui.patients.responses.ResponseQuestionnaireActivity
import com.icl.surveillance.utils.FormatterClass
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber

class CaseListingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCaseListingBinding
    private lateinit var fhirEngine: FhirEngine
    private lateinit var patientListViewModel: PatientListViewModel
    private var roleScopedCases: List<PatientListViewModel.PatientItem> = emptyList()
    private val selectedCounties = mutableSetOf<String>()
    private val selectedSubCounties = mutableSetOf<String>()
    private var currentRole: UserRole? = null
    private var currentSlug: String? = null
    private var searchQuery: String = ""

    /** Rumor list state: the full loaded list and the adapter showing the filtered view. */
    private var allRumorCases: List<PatientListViewModel.RumorItem> = emptyList()
    private var activeRumorAdapter: PatientItemRecyclerViewAdapterRumor? = null
    private var searchListenerAttached = false
    private var activeCaseAdapter: CaseListDataAdapter? = null
    private var activeMpoxAdapter: MpoxPatientAdapter? = null
    private var showLocationFilterMenu: Boolean = false
    private var mpoxPatientsCollectorJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityCaseListingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        val titleName = FormatterClass().getSharedPref("listingTitle", this)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowTitleEnabled(false)
        val resolvedTitle =
            titleName?.trim().takeUnless { it.isNullOrBlank() }
                ?: getString(R.string.title_dashboard)
        binding.toolbarTitle.text = resolvedTitle


        fhirEngine = FhirApplication.fhirEngine(this)
        patientListViewModel =
            ViewModelProvider(
                this,
                PatientListViewModel.PatientListViewModelFactory(
                    this.application, fhirEngine
                ),
            ).get(PatientListViewModel::class.java)
        setupSearchListener()
        loadData()
    }

    fun loadData() {

        val units = FormatterClass().getFacilityIdsForWard(this@CaseListingActivity, "units")
        val titleName = FormatterClass().getSharedPref("listingTitle", this)
        val currentCase = FormatterClass().getSharedPref("currentCase", this)
        val recyclerView: RecyclerView = binding.patientListContainer.patientList
        val adapter = PatientItemRecyclerViewAdapter(this::onPatientItemClicked, "$titleName", this)
            .followTop(recyclerView)
        val socialAdapter = SocialFormItemRecyclerViewAdapter(this::onPatientItemClicked)
            .followTop(recyclerView)
        val adapterRumor = PatientItemRecyclerViewAdapterRumor(this::onRumorItemClicked)
            .followTop(recyclerView)

        val formatter = FormatterClass()
        val storedRole = formatter.getSharedPref("practitionerRole", this)
        val storedCounty = formatter.getSharedPref("countyName", this)
        val storedSubCounty = formatter.getSharedPref("subCountyName", this)
        val userRole = UserRole.fromAny(storedRole ?: "")
        currentRole = userRole
        searchQuery = binding.tvEpidNo.text?.toString().orEmpty()

        if (currentCase != null) {
            val slug = currentCase.toCaseSlug()
            currentSlug = slug
            when (slug) {
                 CaseSlugs.RUMOR -> {
                    mpoxPatientsCollectorJob?.cancel()
                    activeMpoxAdapter = null
                    activeRumorAdapter = adapterRumor
                    showLocationFilterMenu = false
                    invalidateOptionsMenu()
                    activeCaseAdapter = null
                    patientListViewModel.liveRumorCases.removeObservers(this)
                    patientListViewModel.handleCurrentRumorCaseListing(slug, units, userRole)
                    recyclerView.adapter = adapterRumor
                    patientListViewModel.liveRumorCases.observe(this) {
                        binding.patientListContainer.pbProgress.visibility = View.GONE
                        allRumorCases = it
                        applyRumorFilter()
                    }
                }

                CaseSlugs.MPOX_REGISTER -> {
                    showLocationFilterMenu = canShowLocationFilters(userRole, slug)
                    if (!showLocationFilterMenu) {
                        selectedCounties.clear()
                        selectedSubCounties.clear()
                    }
                    invalidateOptionsMenu()
                    activeCaseAdapter = null
                    activeRumorAdapter = null
                    mpoxPatientsCollectorJob?.cancel()
                    val adapterRegister = MpoxPatientAdapter(
                        mutableListOf(),
                        this::onPatientItemClicked,
                        "$titleName",
                        this@CaseListingActivity
                    )
                    activeMpoxAdapter = adapterRegister
                    recyclerView.adapter = adapterRegister
                    recyclerView.layoutManager = LinearLayoutManager(this@CaseListingActivity)
                    patientListViewModel.loadMpoxPatientList(slug, units, userRole)


                    mpoxPatientsCollectorJob = lifecycleScope.launch {
                        patientListViewModel.patients.collect { newList ->
                            roleScopedCases =
                                applyRoleScope(newList, slug, userRole, storedCounty, storedSubCounty)
                            pruneSelectedFilters()
                            applyCaseFilters()
                            binding.patientListContainer.pbProgress.visibility = View.GONE
                        }
                    }

                    recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                            super.onScrolled(rv, dx, dy)
                            val layoutManager = rv.layoutManager as LinearLayoutManager
                            val visibleItemCount = layoutManager.childCount
                            val totalItemCount = layoutManager.itemCount
                            val firstVisibleItem = layoutManager.findFirstVisibleItemPosition()

                            if (visibleItemCount + firstVisibleItem >= totalItemCount - 5) {
                                patientListViewModel.loadMpoxPatientList(slug, units, userRole)
                            }
                        }
                    })
                }

                CaseSlugs.RCCE -> {
                    mpoxPatientsCollectorJob?.cancel()
                    activeMpoxAdapter = null
                    activeCaseAdapter = socialAdapter
                    activeRumorAdapter = null
                    showLocationFilterMenu = canShowLocationFilters(userRole, slug)
                    if (!showLocationFilterMenu) {
                        selectedCounties.clear()
                        selectedSubCounties.clear()
                    }
                    invalidateOptionsMenu()
                    patientListViewModel.liveSearchedCases.removeObservers(this)
                    patientListViewModel.handleCurrentCaseListing(slug, units, userRole)
                    recyclerView.adapter = socialAdapter
                    patientListViewModel.liveSearchedCases.observe(this) { cases ->
                        roleScopedCases =
                            applyRoleScope(cases, slug, userRole, storedCounty, storedSubCounty)
                        pruneSelectedFilters()
                        applyCaseFilters()
                        binding.patientListContainer.pbProgress.visibility = View.GONE
                    }
                }

                else -> {
                    mpoxPatientsCollectorJob?.cancel()
                    activeMpoxAdapter = null
                    activeCaseAdapter = adapter
                    activeRumorAdapter = null
                    showLocationFilterMenu = canShowLocationFilters(userRole, slug)
                    if (!showLocationFilterMenu) {
                        selectedCounties.clear()
                        selectedSubCounties.clear()
                    }
                    invalidateOptionsMenu()
                    patientListViewModel.liveSearchedCases.removeObservers(this)
                    patientListViewModel.handleCurrentCaseListing(slug, units, userRole)
                    recyclerView.adapter = adapter
                    patientListViewModel.liveSearchedCases.observe(this) { cases ->
                        roleScopedCases =
                            applyRoleScope(cases, slug, userRole, storedCounty, storedSubCounty)
                        pruneSelectedFilters()
                        applyCaseFilters()
                        binding.patientListContainer.pbProgress.visibility = View.GONE
                    }
                }
            }
        } else {
            mpoxPatientsCollectorJob?.cancel()
            activeMpoxAdapter = null
            activeRumorAdapter = null
            showLocationFilterMenu = false
            invalidateOptionsMenu()
        }
    }

    private fun setupSearchListener() {
        if (searchListenerAttached) return
        binding.tvEpidNo.addTextChangedListener { text ->
            searchQuery = text?.toString().orEmpty()
            applyCaseFilters()
        }
        searchListenerAttached = true
    }

    private fun canShowLocationFilters(role: UserRole?, slug: String? = null): Boolean {
        // Everyone sees every VHF record, so everyone may narrow the list by location.
        return CaseSlugs.isOpenToAllLocations(slug) || role?.isNational == true || role?.isCounty == true
    }

    private fun normalizeLocationValue(value: String): String {
        return value.trim().lowercase(Locale.getDefault())
    }

    private fun hasSelection(value: String, selected: Set<String>): Boolean {
        if (selected.isEmpty()) return false
        val normalizedValue = normalizeLocationValue(value)
        return selected.any { normalizeLocationValue(it) == normalizedValue }
    }

    private fun getAvailableCounties(): List<String> {
        return roleScopedCases
            .map { it.county.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { normalizeLocationValue(it) }
            .sortedBy { normalizeLocationValue(it) }
    }

    private fun getAvailableSubCounties(): List<String> {
        val sourceCases = if (
            currentRole?.isNational == true &&
            selectedCounties.isNotEmpty()
        ) {
            roleScopedCases.filter { hasSelection(it.county, selectedCounties) }
        } else {
            roleScopedCases
        }

        return sourceCases
            .map { it.subCounty.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { normalizeLocationValue(it) }
            .sortedBy { normalizeLocationValue(it) }
    }

    private fun pruneSelectedFilters() {
        val countyOptions = getAvailableCounties()
        val countyKeys = countyOptions.map { normalizeLocationValue(it) }.toSet()
        selectedCounties.removeIf { normalizeLocationValue(it) !in countyKeys }

        val subCountyOptions = getAvailableSubCounties()
        val subCountyKeys = subCountyOptions.map { normalizeLocationValue(it) }.toSet()
        selectedSubCounties.removeIf { normalizeLocationValue(it) !in subCountyKeys }

        invalidateOptionsMenu()
    }

    private fun showCountyFilterDialog() {
        val options = getAvailableCounties()
        if (options.isEmpty()) {
            Toast.makeText(this, R.string.no_filter_options_available, Toast.LENGTH_SHORT).show()
            return
        }

        val workingSelection = selectedCounties.toMutableSet()
        val checkedItems = options.map { hasSelection(it, workingSelection) }.toBooleanArray()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_county)
            .setMultiChoiceItems(options.toTypedArray(), checkedItems) { _, which, isChecked ->
                val value = options[which]
                if (isChecked) {
                    workingSelection.add(value)
                } else {
                    workingSelection.removeIf {
                        normalizeLocationValue(it) == normalizeLocationValue(value)
                    }
                }
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                selectedCounties.clear()
                pruneSelectedFilters()
                applyCaseFilters()
            }
            .setPositiveButton(R.string.apply) { _, _ ->
                selectedCounties.clear()
                selectedCounties.addAll(workingSelection)
                pruneSelectedFilters()
                applyCaseFilters()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        styleDialogActionButtons(dialog)
    }

    private fun showSubCountyFilterDialog() {
        val options = getAvailableSubCounties()
        if (options.isEmpty()) {
            Toast.makeText(this, R.string.no_filter_options_available, Toast.LENGTH_SHORT).show()
            return
        }

        val workingSelection = selectedSubCounties.toMutableSet()
        val checkedItems = options.map { hasSelection(it, workingSelection) }.toBooleanArray()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_sub_county)
            .setMultiChoiceItems(options.toTypedArray(), checkedItems) { _, which, isChecked ->
                val value = options[which]
                if (isChecked) {
                    workingSelection.add(value)
                } else {
                    workingSelection.removeIf {
                        normalizeLocationValue(it) == normalizeLocationValue(value)
                    }
                }
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                selectedSubCounties.clear()
                applyCaseFilters()
                invalidateOptionsMenu()
            }
            .setPositiveButton(R.string.apply) { _, _ ->
                selectedSubCounties.clear()
                selectedSubCounties.addAll(workingSelection)
                applyCaseFilters()
                invalidateOptionsMenu()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        styleDialogActionButtons(dialog)
    }

    private fun styleDialogActionButtons(dialog: AlertDialog) {
        val actionColor = MaterialColors.getColor(
            this,
            androidx.appcompat.R.attr.colorPrimary,
            ContextCompat.getColor(this, R.color.blue)
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(actionColor)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(actionColor)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(actionColor)
    }

    private fun resetLocationFilters() {
        selectedCounties.clear()
        selectedSubCounties.clear()
        applyCaseFilters()
        invalidateOptionsMenu()
    }

    private fun applyRoleScope(
        cases: List<PatientListViewModel.PatientItem>,
        slug: String?,
        userRole: UserRole?,
        storedCounty: String?,
        storedSubCounty: String?
    ): List<PatientListViewModel.PatientItem> {
        if (CaseSlugs.isOpenToAllLocations(slug)) return cases
        // Ward/facility roles are already limited by the "units" (facility) filter upstream
        return when (userRole?.scope) {
            LocationLevel.COUNTY -> {
                if (storedCounty.isNullOrBlank()) {
                    cases
                } else {
                    cases.filter { it.county.contains(storedCounty, ignoreCase = true) }
                }
            }

            LocationLevel.SUB_COUNTY -> {
                if (storedSubCounty.isNullOrBlank()) {
                    cases
                } else {
                    cases.filter { it.subCounty.contains(storedSubCounty, ignoreCase = true) }
                }
            }

            else -> cases
        }
    }

    /** Filters the loaded rumor reports by the search box (all text shown on the card). */
    private fun applyRumorFilter() {
        val adapter = activeRumorAdapter ?: return
        val query = searchQuery.trim()
        val filtered = if (query.isEmpty()) {
            allRumorCases
        } else {
            allRumorCases.filter { item ->
                listOf(
                    item.mohName, item.directorate, item.village, item.county,
                    item.subCounty, item.lastUpdated, item.encounterId
                ).any { it.contains(query, ignoreCase = true) }
            }
        }
        adapter.submitList(filtered)
        binding.count.visibility = View.VISIBLE
        binding.count.text = if (query.isEmpty()) {
            "Showing ${filtered.size} Results"
        } else {
            "Showing ${filtered.size} of ${allRumorCases.size} Results"
        }
        showEmptyState(filtered.isEmpty())
    }

    /**
     * The empty list explained: nothing matches the search or the county / sub-county filters
     * (with a hint to change them), or there are no records yet.
     */
    private fun showEmptyState(empty: Boolean) {
        val container = binding.patientListContainer
        container.emptyStateLayout.visibility = if (empty) View.VISIBLE else View.GONE
        if (!empty) return
        val query = searchQuery.trim()
        val filtered = selectedCounties.isNotEmpty() || selectedSubCounties.isNotEmpty()
        val noResults = query.isNotEmpty() || filtered
        container.emptyStateIcon.setImageResource(
            if (noResults) R.drawable.ic_empty_no_results else R.drawable.ic_empty_no_records
        )
        container.caseCount.text = getString(
            if (noResults) R.string.empty_no_results_title else R.string.empty_no_records_title
        )
        container.emptyStateMessage.text = when {
            query.isNotEmpty() -> getString(R.string.empty_no_results_search, query)
            filtered -> getString(R.string.empty_no_results_filters)
            else -> getString(R.string.empty_no_records_message)
        }
    }

    private fun applyCaseFilters() {
        if (activeRumorAdapter != null) {
            applyRumorFilter()
            return
        }
        val adapter = activeCaseAdapter
        val mpoxAdapter = activeMpoxAdapter
        if (adapter == null && mpoxAdapter == null) return

        var filtered = roleScopedCases
        // VHF: Suspected Cases and Contacts are separate lists (VhfListMode).
        val vhfMode = vhfListMode()
        if (vhfMode != VhfListMode.NONE) {
            filtered = filtered.filter { VhfListMode.matches(vhfMode, it.caseType, it.contactId, it.labResults) }
        }
        if (currentRole?.isNational == true && selectedCounties.isNotEmpty()) {
            filtered = filtered.filter { hasSelection(it.county, selectedCounties) }
        }
        if (
            (currentRole?.isNational == true || currentRole?.isCounty == true)
            && selectedSubCounties.isNotEmpty()
        ) {
            filtered = filtered.filter { hasSelection(it.subCounty, selectedSubCounties) }
        }
        if (searchQuery.isNotBlank()) {
            filtered = filtered.filter {
                matchesSearchQuery(it, searchQuery)
            }
        }

        adapter?.setData(filtered)
        mpoxAdapter?.setData(filtered)
        binding.count.visibility = View.VISIBLE
        binding.count.text = "Showing ${filtered.size} Results"
        showEmptyState(filtered.isEmpty())
        invalidateOptionsMenu()
    }

    private fun matchesSearchQuery(
        item: PatientListViewModel.PatientItem,
        query: String
    ): Boolean {
        val currentCaseSlug =
            FormatterClass().getSharedPref("currentCase", this)?.toCaseSlug()

        val candidates = when (currentCaseSlug) {
            CaseSlugs.RCCE -> listOf(
                item.name,
                item.county,
                item.subCounty,
                item.ward,
                item.reportingSite,
                item.facilityType,
                item.village,
                item.occupation,
                item.gender,
                item.respondentAge,
                item.caseOnsetDate
            )

            else -> listOf(item.epid, item.name, item.contactId)
        }

        return candidates.any { it.contains(query, ignoreCase = true) }
    }

    /**
     * The list fills in batch by batch and the newest record is sorted first, so a record saved
     * just now usually arrives at position 0 after rows are already shown. RecyclerView keeps the
     * row that was on top in view, leaving the new one just above the screen; while the list is
     * at the top, scroll to it instead.
     */
    private fun <A : RecyclerView.Adapter<*>> A.followTop(recyclerView: RecyclerView): A = apply {
        registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            // Called before the new layout, so this is still the old scroll position.
            private fun atTop() = !recyclerView.canScrollVertically(-1)

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                if (positionStart == 0 && atTop()) recyclerView.scrollToPosition(0)
            }

            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) {
                if (toPosition == 0 && atTop()) recyclerView.scrollToPosition(0)
            }
        })
    }

    override fun onResume() {
        super.onResume()
        try {
            loadData()
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    override fun onDestroy() {
        mpoxPatientsCollectorJob?.cancel()
        super.onDestroy()
    }

    private fun onRumorItemClicked(patientItem: PatientListViewModel.RumorItem) {
        val currentCase = FormatterClass().getSharedPref("currentCase", this)
        FormatterClass().saveSharedPref("resourceId", patientItem.resourceId, this)
        FormatterClass().saveSharedPref("encounterId", patientItem.encounterId, this)
        FormatterClass().deleteSharedPref("isCase", this)
        if (currentCase != null) {
            val slug = currentCase.toCaseSlug()

            FormatterClass().saveSharedPref("latestEncounter", slug, this)
            when (slug) {
                CaseSlugs.RUMOR,
                CaseSlugs.VL,
                CaseSlugs.VHF,
                CaseSlugs.MOH_505,
                CaseSlugs.AFP -> {
                    startActivity(Intent(this@CaseListingActivity, SummarizedActivity::class.java))
                }

                else -> {
                    startActivity(
                        Intent(
                            this@CaseListingActivity,
                            FullCaseDetailsActivity::class.java
                        )
                    )
                }
            }
        } else {
            Toast.makeText(this, "Please try again later ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun onPatientItemClicked(patientItem: PatientListViewModel.PatientItem) {
        val currentCase = FormatterClass().getSharedPref("currentCase", this)
        FormatterClass().saveSharedPref("patientId", patientItem.resourceId, this)
        FormatterClass().saveSharedPref("resourceId", patientItem.resourceId, this)
        FormatterClass().saveSharedPref("encounterId", patientItem.encounterId, this)
        FormatterClass().saveSharedPref(
            "encounterQuestionnaire",
            patientItem.encounterQuestionnaire,
            this
        )
        FormatterClass().deleteSharedPref("isCase", this)
        FormatterClass().deleteSharedPref("isVaccinated", this)

        FormatterClass().saveSharedPref("patientIdParent", patientItem.resourceId, this)

         if (currentCase != null) {
            val slug = currentCase.toCaseSlug()

            FormatterClass().saveSharedPref("latestEncounter", slug, this)
            val activityIntent = Intent(this@CaseListingActivity, SummarizedActivity::class.java)
            val activityIntent2 =
                Intent(this@CaseListingActivity, ResponseQuestionnaireActivity::class.java)
            when (slug) {

                CaseSlugs.MPOX_SUPERVISOR_CHECKLIST -> {

                    startActivity(activityIntent2)

                }

                CaseSlugs.RUMOR,
                CaseSlugs.VL, CaseSlugs.VHF, CaseSlugs.MPOX_TALLY_SHEET,
                CaseSlugs.AFP, CaseSlugs.ALERT_LOG, CaseSlugs.EVD_SNAPSHOT, CaseSlugs.FVD_ALERT, CaseSlugs.WATCH_LOG,
                CaseSlugs.MPOX_CASE, CaseSlugs.MPOX_PREPAREDNESS, CaseSlugs.CHOLERA_CASE,
                CaseSlugs.RCCE -> {
                    startActivity(activityIntent)
                }

                else -> {
                    FormatterClass().apply {
                        saveSharedPref("isCase", patientItem.caseList, this@CaseListingActivity)
                        saveSharedPref(
                            "isVaccinated",
                            patientItem.vaccinated,
                            this@CaseListingActivity
                        )
                    }
                    startActivity(activityIntent)
                }
            }

        } else {
            Toast.makeText(this, "Please try again later ", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_case_filters, menu)
        menuInflater.inflate(R.menu.menu_sync, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu?): Boolean {
        val canUseLocationFilters = showLocationFilterMenu && canShowLocationFilters(currentRole, currentSlug)
        val openToAll = CaseSlugs.isOpenToAllLocations(currentSlug)
        val filterItem = menu?.findItem(R.id.action_filter)
        filterItem?.isVisible = canUseLocationFilters
        filterItem?.subMenu?.findItem(R.id.action_filter_county)?.isVisible =
            openToAll || currentRole?.isNational == true
        filterItem?.subMenu?.findItem(R.id.action_filter_sub_county)?.isVisible =
            openToAll || currentRole?.isNational == true || currentRole?.isCounty == true
        filterItem?.subMenu?.findItem(R.id.action_reset_location_filters)?.isVisible =
            selectedCounties.isNotEmpty() || selectedSubCounties.isNotEmpty()
        menu?.findItem(R.id.action_add_vhf_case)?.isVisible = isVhfSuspectedList()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (SyncMenu.onItemSelected(this, item)) return true
        return when (item.itemId) {
            R.id.action_filter_county -> {
                showCountyFilterDialog()
                true
            }

            R.id.action_filter_sub_county -> {
                showSubCountyFilterDialog()
                true
            }

            R.id.action_reset_location_filters -> {
                resetLocationFilters()
                true
            }

            R.id.action_add_vhf_case -> {
                openNewVhfCase()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }


    /** The VHF list mode (cases / contacts) when this is a live VHF list, else NONE. */
    private fun vhfListMode(): String =
        if (FormatterClass().getSharedPref("currentCase", this) == CaseTypes.VHF && !VhfTraining.isOn(this))
            VhfListMode.get(this)
        else VhfListMode.NONE

    /** The live (non-training) VHF Suspected Cases list. */
    private fun isVhfSuspectedList(): Boolean = vhfListMode() == VhfListMode.CASES

    /**
     * Hidden way to add a VHF suspected case (the option is off the VHF menu until confirmed).
     * Same flow as the menu option: offer an unfinished draft, else look the client up first.
     * The list reloads in onResume when the user comes back.
     */
    private fun openNewVhfCase() {
        val formatter = FormatterClass()
        VhfTraining.setOn(this, false)
        formatter.saveSharedPref("currentCase", CaseTypes.VHF, this)
        formatter.saveSharedPref("AddParentTitle", getString(R.string.vhf_form), this)
        formatter.saveSharedPref("questionnaire", VHF_QUESTIONNAIRE, this)
        val title = " " + (formatter.getSharedPref("grandTitle", this) ?: "VHF")
        UnfinishedDraftPrompt.offer(
            this, VHF_QUESTIONNAIRE,
            onContinue = {
                startActivity(
                    Intent(this, AddParentCaseActivity::class.java)
                        .putExtra("AddParentTitle", title)
                        .putExtra(QUESTIONNAIRE_FILE_PATH_KEY, VHF_QUESTIONNAIRE)
                        .putExtra(AddParentCaseActivity.EXTRA_RESUME_DRAFT, true)
                )
            },
            onStartNew = {
                startActivity(
                    Intent(this, ClientLookupActivity::class.java)
                        .putExtra("AddParentTitle", title)
                        .putExtra(QUESTIONNAIRE_FILE_PATH_KEY, VHF_QUESTIONNAIRE)
                        .putExtra(AddParentCaseActivity.EXTRA_START_NEW, true)
                )
            },
        )
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private companion object {
        const val VHF_QUESTIONNAIRE = "vhf-case.json"
    }
}
