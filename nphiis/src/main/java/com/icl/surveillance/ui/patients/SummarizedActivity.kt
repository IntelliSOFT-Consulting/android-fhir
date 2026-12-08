package com.icl.surveillance.ui.patients

import android.content.Context
import com.icl.surveillance.utils.SyncMenu
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.fhir.FhirEngine
import com.google.android.fhir.search.search
import com.google.android.material.tabs.TabLayoutMediator
import com.google.gson.Gson
import com.icl.surveillance.R
import com.icl.surveillance.adapters.GroupPagerAdapter
import com.icl.surveillance.cases.GeneralEditorActivity
import com.icl.surveillance.databinding.ActivitySummarizedBinding
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.CaseSlugs
import com.icl.surveillance.fhir.forms.FormFields
import com.icl.surveillance.fhir.forms.toCaseSlug
import com.icl.surveillance.models.ChildItem
import com.icl.surveillance.models.OutputGroup
import com.icl.surveillance.models.OutputItem
import com.icl.surveillance.models.QuestionnaireItem
import com.icl.surveillance.ui.patients.custom.ContactInformationFragment
import com.icl.surveillance.ui.patients.custom.FollowUpFormFragment
import com.icl.surveillance.ui.patients.custom.VhfSurvivorFragment
import com.icl.surveillance.ui.patients.custom.ITDLabFragment
import com.icl.surveillance.ui.patients.custom.LocalLabFragment
import com.icl.surveillance.ui.patients.custom.RegionalLabFragment
import com.icl.surveillance.ui.patients.custom.VlFollowupFragment
import com.icl.surveillance.ui.patients.custom.VlLabFragment
import com.icl.surveillance.ui.patients.custom.VlTreatmentFragment
import com.icl.surveillance.ui.patients.custom.VhfContactsFragment
import com.icl.surveillance.ui.patients.custom.VhfSpecimensFragment
import com.icl.surveillance.ui.patients.custom.VhfDailyFollowUpFragment
import com.icl.surveillance.ui.patients.custom.afp.AFPFollowUpFragment
import com.icl.surveillance.ui.patients.data.LabResultsFragment
import com.icl.surveillance.ui.patients.data.RegionalLabResultsFragment
import com.icl.surveillance.ui.patients.responses.EditChecklistActivity
import com.icl.surveillance.utils.FormatterClass
import com.icl.surveillance.viewmodels.ClientDetailsViewModel
import com.icl.surveillance.viewmodels.factories.PatientDetailsViewModelFactory
import java.time.LocalDate
import java.time.Period
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hl7.fhir.r4.model.QuestionnaireResponse
import timber.log.Timber


class SummarizedActivity : AppCompatActivity() {
    private lateinit var groups: MutableList<OutputGroup>

    /** What the summary observer needs to build the tabs for the record that is open. */
    private data class TabConfig(
        val groups: MutableList<OutputGroup>,
        val currentCase: String?,
        val latestEncounter: String,
        val customFragments: List<Pair<String, Fragment>>,
    )

    private var tabConfig: TabConfig? = null

    /**
     * The patient this screen shows. Read once: "resourceId" is later overwritten with the case's
     * QuestionnaireResponse id (for editing), so it must not be re-read as the patient id.
     */
    private var casePatientId: String? = null

    /** Data and tab titles the pager was last built from; unchanged data keeps the same tabs. */
    private var tabSignature: String? = null

    /** Tab to show first (e.g. Contacts after a new VHF case is saved); used once. */
    private var openTab: String? = null
    private var tabMediator: TabLayoutMediator? = null
    private lateinit var binding: ActivitySummarizedBinding
    private lateinit var fhirEngine: FhirEngine
    private lateinit var patientDetailsViewModel: ClientDetailsViewModel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySummarizedBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        // This screen's record, put back whenever it returns to the front (see onResume).
        recordPrefs = savedInstanceState?.getBundle(STATE_RECORD_PREFS)
            ?.let { bundle -> RECORD_PREFS.associateWith { bundle.getString(it) } }
            ?: RECORD_PREFS.associateWith { FormatterClass().getSharedPref(it, this) }
        val patientId = recordPrefs["resourceId"]
            ?: FormatterClass().getSharedPref("resourceId", this@SummarizedActivity)
        casePatientId = patientId
        if (savedInstanceState == null) openTab = intent.getStringExtra(EXTRA_OPEN_TAB)
        val currentCase = FormatterClass().getSharedPref("currentCase", this@SummarizedActivity)


        val slug = currentCase?.toCaseSlug()
        fhirEngine = FhirApplication.fhirEngine(this@SummarizedActivity)
        patientDetailsViewModel =
            ViewModelProvider(
                this,
                PatientDetailsViewModelFactory(
                    this@SummarizedActivity.application, fhirEngine, "$patientId"
                ),
            ).get(ClientDetailsViewModel::class.java)

        // One observer for the life of the screen (data is loaded in onResume).
        patientDetailsViewModel.liveSummaryData.observe(this) { data ->
            tabConfig?.let { showSummary(it, data) }
        }
    }

    /** The prefs that identify this screen's record, as they were when it opened. */
    private var recordPrefs: Map<String, String?> = emptyMap()

    private fun restoreRecordPrefs() {
        val formatter = FormatterClass()
        recordPrefs.forEach { (key, value) ->
            if (value == null) formatter.deleteSharedPref(key, this)
            else formatter.saveSharedPref(key, value, this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(
            STATE_RECORD_PREFS,
            Bundle().apply { recordPrefs.forEach { (key, value) -> putString(key, value) } }
        )
    }

    override fun onResume() {
        super.onResume()
        // Another case summary opened on top (e.g. a contact) changes the shared "current
        // record" prefs that the tabs and forms read; restore this screen's own record.
        restoreRecordPrefs()
        try {
            loadData()
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    fun loadData() {
        val patientId = casePatientId
        val currentCase = FormatterClass().getSharedPref("currentCase", this)
        val latestEncounter = FormatterClass().getSharedPref("latestEncounter", this)
        val isCase = FormatterClass().getSharedPref("isCase", this)

        if (latestEncounter != null) {
            checkIfResourceHasQuestionnaireResponse(this, patientId)
            lifecycleScope.launch {
                val parsedGroups = withContext(Dispatchers.IO) {
                    parseFromAssets(this@SummarizedActivity, latestEncounter, recordFormFor(patientId))
                }.toMutableList()
                configureTabs(parsedGroups, currentCase, latestEncounter, isCase)
            }
        } else {
            Toast.makeText(this, "Please try again later!!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun configureTabs(
        parsedGroups: MutableList<OutputGroup>,
        currentCase: String?,
        latestEncounter: String,
        isCase: String?
    ) {
        var summaryKey: String? = null
        if (currentCase != null) {
            val slug = currentCase.toCaseSlug()
            val key = when (slug) {
                CaseSlugs.RCCE -> {
                    val encounterQuestionnaire = FormatterClass().getSharedPref(
                        "encounterQuestionnaire",
                        this@SummarizedActivity
                    )
                    "$encounterQuestionnaire"
                }

                CaseSlugs.MPOX_INFORMATION -> CaseSlugs.MPOX_TALLY_SHEET

                else -> slug
            }
            summaryKey = key
        }

        var customFragments = when (latestEncounter) {
            CaseSlugs.MEASLES -> {
                listOf(
                    "Specimens" to VhfSpecimensFragment.newInstance(showClassification = false),
                    "Laboratory Information" to LabResultsFragment(),
                )

            }

            CaseSlugs.AFP -> {
                listOf(
                    "Specimens" to VhfSpecimensFragment.newInstance(showClassification = false),
                    "Stool Specimen Results" to LocalLabFragment(),
//                    "ITD Lab Results" to ITDLabFragment(),
//                    "Final Laboratory Results" to RegionalLabFragment(),
                    "60 Day Follow Up" to AFPFollowUpFragment(),
                    "Contact Information" to ContactInformationFragment()
                )
            }

            // Chosen once the record's answers load: contacts and cases get different tabs.
            CaseSlugs.VHF -> emptyList()

            // The alert's specimens and their results, as for VHF cases.
            CaseSlugs.ALERT_LOG -> listOf("Laboratory" to VhfSpecimensFragment())

            // As for VHF: the specimens collected and the laboratory's results on them, with the
            // final classification derived from them; and a contact's daily follow up (days 0-21).
            CaseSlugs.MPOX_CASE -> listOf(
                "Laboratory" to VhfSpecimensFragment(),
                "Follow up" to com.icl.surveillance.ui.patients.custom.MpoxFollowUpFragment(),
            )

            // Laboratory results and the case outcome are filled later, each a child record of the
            // case; both can be updated (e.g. preliminary then final results).
            // The specimen collected (tracked on its own, as for VHF, with the RDT and the lab
            // form's results as reports on it); then the lab results and outcome records.
            CaseSlugs.CHOLERA_CASE -> listOf(
                "Specimens" to VhfSpecimensFragment.newInstance(showClassification = false),
                "Laboratory" to FollowUpFormFragment.newInstance(
                    FormFields.CholeraCase.LAB_TITLE,
                    FormFields.CholeraCase.LAB_FORM,
                    allowUpdates = true,
                ),
                "Outcome" to FollowUpFormFragment.newInstance(
                    FormFields.CholeraCase.OUTCOME_TITLE,
                    FormFields.CholeraCase.OUTCOME_FORM,
                    allowUpdates = true,
                    emptyMessage = "No outcome recorded yet",
                ),
            )

            // The county's readiness score, overall and by section.
            CaseSlugs.MPOX_PREPAREDNESS -> listOf(
                "Readiness" to com.icl.surveillance.ui.patients.custom.MpoxReadinessFragment()
            )

            CaseSlugs.VL -> {
                listOf(
                    "Laboratory Examination" to VlLabFragment(),
                    "Treatment/Hospitalization" to VlTreatmentFragment(),
                    "Six months followup examinations" to VlFollowupFragment()
                )
            }

            else -> emptyList()
        }

        if (isCase != null) {
            if (isCase != "Case") {
                val itemToRemove = parsedGroups.find { it.linkId == "271053545237" }
                if (itemToRemove != null) {
                    parsedGroups.remove(itemToRemove)
                    customFragments = emptyList()

                }
            }
        }
        tabConfig = TabConfig(parsedGroups, currentCase, latestEncounter, customFragments)
        summaryKey?.let { patientDetailsViewModel.getPatientInfoSummaryData(it) }
    }

    /**
     * Fills the summary from the record's data. The pager is rebuilt only when the data or the
     * tabs changed: rebuilding recreates every tab (each then reloads) and resets the selection,
     * so on a plain return to this screen the tabs stay and refresh themselves.
     */
    private fun showSummary(config: TabConfig, data: PatientListViewModel.CaseDetailSummaryData) {
        val currentCase = config.currentCase
        val latestEncounter = config.latestEncounter
        updateSummaryHeader(currentCase, latestEncounter, data)
        config.groups.forEach { group ->
            // For each item inside the group
            group.items.forEach { outputItem ->
                // Try to find a matching observation
                val matchingObservation = data.observations.find { obs ->
                    obs.code == outputItem.linkId
                }
                when (outputItem.linkId) {
                    "992818778559" -> { // Retrieve EPID No.
                        outputItem.value = data.epidNo
                    }

                    "920645761660" -> { // Calculate Days since onset
                        outputItem.value = calculateDaysSinceOnset(data.observations)
                    }

                    "calculated_age" -> { // Calculate Days since onset
                        outputItem.value = calculatePatientAge(data.observations)
                    }

                    "age-at-onset" -> {  // Calculate Age at Onset
                        outputItem.value = calculateAgeAtOnset(data.observations)
                    }

                    else ->
                        if (matchingObservation != null) {
                            outputItem.value = matchingObservation.value
                        }
                }
            }
        }
        val tabs = if (latestEncounter == CaseSlugs.VHF) vhfTabs(data.observations) else config.customFragments

        val signature = buildString {
            append(latestEncounter)
            config.groups.forEach { group ->
                append('|').append(group.linkId)
                group.items.forEach { append(';').append(it.linkId).append('=').append(it.value) }
            }
            tabs.forEach { append('#').append(it.first) }
        }
        val viewPager = binding.viewPager
        if (signature == tabSignature && viewPager.adapter != null) return

        val selectedTitle = (viewPager.adapter as? GroupPagerAdapter)?.getTabTitle(viewPager.currentItem)
        groups = visibleGroups(config.groups, latestEncounter, data.observations).toMutableList()
        // One tab per form section, then the workflow tabs. A new generation per rebuild so the
        // pager never shows a tab built from older data.
        val adapter = GroupPagerAdapter(this, groups, tabs, generation = signature.hashCode().toLong())
        viewPager.adapter = adapter
        tabMediator?.detach()
        tabMediator = TabLayoutMediator(binding.tabLayout, viewPager) { tab, position ->
            tab.text = adapter.getTabTitle(position)
        }.also { it.attach() }
        tabSignature = signature

        // Keep the tab the user was on (e.g. Contacts after registering a contact), or open the
        // requested one the first time.
        (selectedTitle ?: openTab.also { openTab = null })?.let { title ->
            (0 until adapter.itemCount).firstOrNull { adapter.getTabTitle(it) == title }
                ?.let { viewPager.setCurrentItem(it, false) }
        }
    }

    /**
     * The form sections shown as tabs. A VHF contact skips Clinical Information and Clinical Care
     * & Treatment (they are filled in when the contact becomes a case), so those tabs are left out.
     */
    private fun visibleGroups(
        all: List<OutputGroup>,
        latestEncounter: String,
        observations: List<PatientListViewModel.ObservationItem>,
    ): List<OutputGroup> {
        // Mpox: a contact has no clinical or care information.
        if (latestEncounter == CaseSlugs.MPOX_CASE) {
            val mpoxCaseType = observations.find { it.code == FormFields.MpoxCase.CASE_TYPE }?.value
            return if (com.icl.surveillance.fhir.forms.MpoxCases.isContact(mpoxCaseType)) {
                all.filterNot { it.linkId in MPOX_CONTACT_SKIPPED_SECTIONS }
            } else all
        }
        if (latestEncounter != CaseSlugs.VHF) return all
        val caseType = observations.find { it.code == FormFields.Vhf.CASE_TYPE }?.value.orEmpty()
        if (!caseType.equals(FormFields.Vhf.CASE_TYPE_CONTACT, ignoreCase = true)) return all
        return all.filterNot { it.linkId in CONTACT_SKIPPED_SECTIONS }
    }

    /**
     * VHF tabs by Type of case: a contact is followed up daily for 21 days and has a monitoring
     * status; any other VHF record lists the contacts registered against it.
     */
    private fun vhfTabs(
        observations: List<PatientListViewModel.ObservationItem>
    ): List<Pair<String, Fragment>> {
        // Lab results come from the case's specimens (no lab results form).
        val lab = "Laboratory" to VhfSpecimensFragment()
        // A case's outcome (alive / dead, status of case), recorded without editing the case form.
        val outcome = "Outcome" to FollowUpFormFragment.newInstance(
            FormFields.Vhf.CASE_OUTCOME_TITLE,
            FormFields.Vhf.CASE_OUTCOME_FORM,
            allowUpdates = true,
            emptyMessage = "No outcome recorded yet"
        )
        val caseType = observations.find { it.code == FormFields.Vhf.CASE_TYPE }?.value.orEmpty()
        // Ebola Post-Exposure & Survivor Monitoring: a contact's day-22 release, a confirmed
        // case's survivor follow up.
        val died = observations.find { it.code == FormFields.Vhf.OUTCOME }?.value
            .equals(FormFields.Vhf.OUTCOME_DEAD_CODE, ignoreCase = true)
        val survivor = if (caseType.equals(FormFields.Vhf.CASE_TYPE_CONFIRMED, ignoreCase = true)) {
            VhfSurvivorFragment.SURVIVOR_TAB to VhfSurvivorFragment.newInstance(contact = false, died = died)
        } else null
        return if (caseType.equals(FormFields.Vhf.CASE_TYPE_CONTACT, ignoreCase = true)) {
            listOf(
                "Follow up" to VhfDailyFollowUpFragment(),
                "Monitoring" to FollowUpFormFragment.newInstance(
                    FormFields.Vhf.CONTACT_MONITORING_TITLE,
                    FormFields.Vhf.CONTACT_MONITORING_FORM,
                    allowUpdates = true,
                    emptyMessage = "No monitoring status recorded yet"
                ),
                // Shown from registration; the release is due from day 22.
                VhfSurvivorFragment.CONTACT_TAB to VhfSurvivorFragment.newInstance(contact = true),
                // No Laboratory tab: contacts give no sample (it returns once converted to a case).
            )
        } else if (observations.any { it.code == FormFields.Vhf.HAS_FOLLOW_UPS }) {
            // A contact converted to a case keeps its follow-up history (read-only).
            listOf(
                lab,
                "Contacts" to VhfContactsFragment(),
                "Follow up" to VhfDailyFollowUpFragment(),
                "Monitoring" to FollowUpFormFragment.newInstance(
                    FormFields.Vhf.CONTACT_MONITORING_TITLE,
                    FormFields.Vhf.CONTACT_MONITORING_FORM,
                    allowUpdates = true,
                    emptyMessage = "No monitoring status recorded"
                ),
                outcome,
            ) + listOfNotNull(survivor)
        } else {
            listOf(lab, "Contacts" to VhfContactsFragment(), outcome) + listOfNotNull(survivor)
        }
    }

    private fun updateSummaryHeader(
        currentCase: String?,
        latestEncounter: String?,
        data: PatientListViewModel.CaseDetailSummaryData
    ) {
        val name = data.name.trim()
        binding.summaryTitle.text = if (name.isNotBlank()) name else "Summary"

        val caseLabel = formatCaseTitle(currentCase ?: latestEncounter)
        binding.summarySubtitle.text = if (caseLabel.isNotBlank()) {
            "Case: $caseLabel"
        } else {
            "Case summary"
        }

        // A daily snapshot is a report, not a case; the HIE assigns its EPID number on sync.
        if (latestEncounter == CaseSlugs.EVD_SNAPSHOT) {
            binding.summarySubtitle.text = "Sub-County Daily Enhanced EVD Surveillance Snapshot"
            binding.summaryChip.text =
                data.epidNo.trim().takeIf { it.isNotBlank() }?.let { "EPID: $it" } ?: "EPID: Pending sync"
            return
        }

        if (latestEncounter == CaseSlugs.ALERT_LOG) {
            binding.summarySubtitle.text = FormFields.AlertLog.TITLE
        }

        val epid = data.epidNo.trim()
        // An alert is not a case: its number is the Alert No.
        val numberLabel = when (latestEncounter) {
            CaseSlugs.ALERT_LOG, CaseSlugs.FVD_ALERT -> "Alert No"
            CaseSlugs.WATCH_LOG -> "Call No"
            CaseSlugs.MPOX_PREPAREDNESS -> "Assessment No"
            else -> "EPID"
        }
        binding.summaryChip.text = when {
            // The device holds only the prefix (e.g. "KEN-GAR-DAA-2026-CHL-"); the server adds
            // the case number when the record syncs.
            numberLabel == "EPID" && epid.endsWith("-") -> "EPID: Pending sync"
            epid.isNotBlank() -> "$numberLabel: $epid"
            // An assessment has no number: it is known by its county and date of entry.
            latestEncounter == CaseSlugs.MPOX_PREPAREDNESS ->
                data.observations.find { it.code == FormFields.MpoxPreparedness.DATE }?.value
                    ?.takeIf { it.isNotBlank() }?.let { "Date of entry: ${it.take(10)}" } ?: "Assessment"
            else -> "Auto-generated"
        }
    }

    private fun formatCaseTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .trim()
            .replace("-", " ")
            .replace("_", " ")
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.lowercase(Locale.getDefault()).replaceFirstChar { it.titlecase(Locale.getDefault()) }
            }
    }

    private fun checkIfResourceHasQuestionnaireResponse(
        context: Context,
        patientId: String?
    ) {
        if (patientId != null) {
            lifecycleScope.launch {
                val caseEncounterId = FormatterClass().getSharedPref("encounterId", context)
                val logicalId = patientDetailsViewModel
                    .checkIfResourceHasQuestionnaireResponse(patientId, caseEncounterId)

                if (logicalId.isNotEmpty()) {
                    // create the option menu:
                    FormatterClass().saveSharedPref("patientId", patientId, context)
                    FormatterClass().saveSharedPref("resourceId", logicalId, context)
                    patientDetailsViewModel.hasQuestionnaireResponse = true

                    invalidateOptionsMenu()
                    supportActionBar?.setDisplayHomeAsUpEnabled(true)
                    supportActionBar?.setDisplayShowHomeEnabled(true)

                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_edit, menu)
        menuInflater.inflate(R.menu.menu_sync, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val hasResponse = patientDetailsViewModel.hasQuestionnaireResponse // set this as a flag
        menu.findItem(R.id.action_edit)?.isVisible = hasResponse
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (SyncMenu.onItemSelected(this, item)) return true
        return when (item.itemId) {
            R.id.action_delete -> {
//                SweetAlertDialog(this, SweetAlertDialog.WARNING_TYPE)
//                    .setTitleText("Are you sure?")
//                    .setContentText("You Won't be able to recover this record!")
//                    .setConfirmText("Yes,delete it!")
//                    .setConfirmClickListener { sDialog ->
//                        val patientId =
//                            FormatterClass().getSharedPref("patientId", this@SummarizedActivity)
//                        if (patientId != null) {
//                            lifecycleScope.launch {
//                            }
//                        }
//                        Toast.makeText(this, "Resource Deleted!!", Toast.LENGTH_SHORT).show()
//                        sDialog.dismissWithAnimation()
//                    }
//                    .show()
                return true
            }

            R.id.action_edit -> {

                val currentCase =
                    FormatterClass().getSharedPref("currentCase", this@SummarizedActivity)
                if (currentCase != null) {
                    val slug = currentCase.toCaseSlug()

                    when (slug) {
                        CaseSlugs.MOH_505 -> {
                            lifecycleScope.launch {
                                val patientId =
                                    FormatterClass().getSharedPref(
                                        "patientIdParent",
                                        this@SummarizedActivity
                                    )
                                if (patientId != null) {
                                    val res = fhirEngine.search<QuestionnaireResponse> {
                                        filter(
                                            QuestionnaireResponse.SUBJECT,
                                            { value = "Patient/$patientId" })
                                    }.take(5)
                                    if (res.isNotEmpty()) {
                                        val response = res.first().resource
                                        FormatterClass().saveSharedPref(
                                            "questionnaire",
                                            "moh505.json", this@SummarizedActivity
                                        )
                                        startActivity(
                                            Intent(
                                                this@SummarizedActivity,
                                                GeneralEditorActivity::class.java
                                            ).apply {

                                            }
                                        )

                                    }
                                } else {
                                    Toast.makeText(
                                        this@SummarizedActivity,
                                        "Patient Id not found",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }

                        }

                        CaseSlugs.MPOX_TALLY_SHEET -> {
                            FormatterClass().saveSharedPref(
                                "questionnaire",
                                "mpox-tally-sheet.json",
                                this@SummarizedActivity
                            )
                            Toast.makeText(
                                this@SummarizedActivity,
                                "Coming soon",
                                Toast.LENGTH_SHORT
                            ).show()
                        }

                        // VHF: a contact registered with the contact form is edited in that form.
                        CaseSlugs.VHF -> com.icl.surveillance.ui.patients.custom.VhfContactActions
                            .editRecord(this@SummarizedActivity)

                        // An alert is edited in the form it was saved with.
                        CaseSlugs.ALERT_LOG -> lifecycleScope.launch {
                            val form = withContext(Dispatchers.IO) { recordFormFor(casePatientId) }
                                ?: FormFields.AlertLog.FORM
                            FormatterClass().saveSharedPref("questionnaire", form, this@SummarizedActivity)
                            startActivity(
                                Intent(this@SummarizedActivity, EditChecklistActivity::class.java)
                            )
                        }

                        else -> {
                            // Every questionnaire-based module edits its saved response in place.
                            val questionnaireFile = questionnaireFileFor(slug)
                            if (questionnaireFile.isEmpty()) {
                                Toast.makeText(
                                    this@SummarizedActivity,
                                    "Editing is not available for this record",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                FormatterClass().saveSharedPref(
                                    "questionnaire",
                                    questionnaireFile,
                                    this@SummarizedActivity
                                )
                                startActivity(
                                    Intent(this@SummarizedActivity, EditChecklistActivity::class.java)
                                )
                            }
                        }
                    }

                }
                return true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }


    fun calculatePatientAge(observations: List<PatientListViewModel.ObservationItem>): String {
        var age = "0"
        val formatter = DateTimeFormatter.ISO_DATE // assumes date format is "yyyy-MM-dd"

        val dob = observations.find { obs ->
            obs.code == "257830485990"
        }?.value
        val created = observations.find { obs ->
            obs.code == "257830485990"
        }?.created

        if (dob == null || created == null) age = "0"
        try {
            val dobDate = LocalDate.parse(dob, formatter)
            // Parse the created date using a formatter
            val createdFormatter = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss zzz yyyy")
            val createdDate = ZonedDateTime.parse(created, createdFormatter).toLocalDate()

            val period = Period.between(dobDate, createdDate)

            age = "${period.years} years, ${period.months} months, ${period.days} days"
        } catch (e: Exception) {
            age = "0"
        }
        return age
    }

    fun calculateDaysSinceOnset(observations: List<PatientListViewModel.ObservationItem>): String {
        var age = "0"
        val date = observations.find { obs ->
            obs.code == "728034137219"
        }?.value
        val created = observations.find { obs ->
            obs.code == "728034137219"
        }?.created
        if (date == null || created == null) age = "0"
        try {

            // Parse the onset date (simple ISO format)
            val onsetDate = LocalDate.parse(date)
            // Parse the created date using a formatter
            val createdFormatter = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss zzz yyyy")
            val createdDate = ZonedDateTime.parse(created, createdFormatter).toLocalDate()

            // Calculate the days between
            val daysBetween = ChronoUnit.DAYS.between(onsetDate, createdDate)

            age = "$daysBetween"
        } catch (e: Exception) {
            age = "0"
        }

        return age
    }

    fun calculateAgeAtOnset(observations: List<PatientListViewModel.ObservationItem>): String {
        var age = "0"
        val formatter = DateTimeFormatter.ISO_DATE // assumes date format is "yyyy-MM-dd"

        val dob = observations.find { obs ->
            obs.code == "257830485990"
        }?.value
        val onset = observations.find { obs ->
            obs.code == "728034137219"
        }?.value

        if (dob == null || onset == null) age = "0"
        try {
            val dobDate = LocalDate.parse(dob, formatter)
            val onsetDate = LocalDate.parse(onset, formatter)

            val period = Period.between(dobDate, onsetDate)

            age = "${period.years} years, ${period.months} months, ${period.days} days"
        } catch (e: Exception) {
            age = "0"
        }
        return age
    }

    /** Questionnaire asset of a module (case-list slug); empty when the module has none. */
    private fun questionnaireFileFor(slug: String): String {
        return when (slug) {
            CaseSlugs.MEASLES -> "add-case.json"
            CaseSlugs.AFP -> "afp-case.json"
            CaseSlugs.VL -> "vl-case.json"
            CaseSlugs.VHF -> "vhf-case.json"
            CaseSlugs.ALERT_LOG -> FormFields.AlertLog.FORM
            CaseSlugs.FVD_ALERT -> FormFields.FvdAlert.FORM
            CaseSlugs.WATCH_LOG -> FormFields.WatchLog.FORM
            CaseSlugs.MPOX_CASE -> FormFields.MpoxCase.FORM
            CaseSlugs.CHOLERA_CASE -> FormFields.CholeraCase.FORM
            CaseSlugs.MPOX_PREPAREDNESS -> FormFields.MpoxPreparedness.FORM
            CaseSlugs.EVD_SNAPSHOT -> FormFields.EvdSnapshot.FORM
            CaseSlugs.MOH_505 -> "moh505.json"
            CaseSlugs.MPOX_INFORMATION -> "mpox-tally-sheet.json"
            CaseSlugs.MPOX_TALLY_SHEET -> "mpox-tally-sheet.json"
            CaseSlugs.RUMOR -> "rumor-tracking-case.json"
            CaseSlugs.MPOX_REGISTER -> "mpox-register.json"
            CaseSlugs.RCCE -> {

                val encounterQuestionnaire = FormatterClass().getSharedPref(
                    "encounterQuestionnaire",
                    this@SummarizedActivity
                )
                Timber.d("This is the latest encounter $encounterQuestionnaire")
                when (encounterQuestionnaire) {
                    CaseSlugs.RCCE_COMMUNITY -> "social-community.json"
                    CaseSlugs.RCCE_COUNTY -> "social-county.json"
                    else -> ""

                }
            }

            else -> ""
        }
    }

    /**
     * VHF and alerts: the form the record was made with. An alert saved with the earlier Alert
     * Log is shown with that form's sections. A VHF contact registered with the contact form is
     * shown with that form's sections and questions, not the case form's. Null for other modules.
     */
    private suspend fun recordFormFor(patientId: String?): String? {
        val slug = FormatterClass().getSharedPref("latestEncounter", this)
        if (slug != CaseSlugs.VHF && slug != CaseSlugs.ALERT_LOG) return null
        if (patientId.isNullOrBlank()) return null
        val encounterId = FormatterClass().getSharedPref("encounterId", this)
        return runCatching {
            val response = com.icl.surveillance.fhir.forms.CaseResponse.find(fhirEngine, patientId, encounterId)
            if (slug == CaseSlugs.ALERT_LOG) com.icl.surveillance.fhir.forms.AlertForms.formFor(response)
            else com.icl.surveillance.fhir.forms.VhfForms.formFor(response)
        }.getOrNull()
    }

    fun parseFromAssets(
        context: Context,
        latestEncounter: String,
        formOverride: String? = null,
    ): List<OutputGroup> {
        var outputGroups: List<OutputGroup> = emptyList()

        val assets = formOverride ?: questionnaireFileFor(latestEncounter)
        try {
            if (assets.isNotEmpty()) {
                val jsonContent = context.assets.open(assets)
                    .bufferedReader()
                    .use { it.readText() }

                val gson = Gson()
                val questionnaire = gson.fromJson(jsonContent, QuestionnaireItem::class.java)

                outputGroups = questionnaire.item.map { group ->
                    OutputGroup(
                        linkId = group.linkId,
                        text = group.text,
                        type = group.type,
                        items = group.item?.flatMap { flattenItems(it) } ?: emptyList()
                    )
                }
            }
        } catch (e: Exception) {
            Timber.e(e)
            Timber.tag("TAG").e("File Error ${e.message}")
        }
        return outputGroups

    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }


    fun flattenItems(
        item: ChildItem,
        parentConditions: Map<String, Pair<String, Boolean>> = emptyMap()
    ): List<OutputItem> {
        val currentConditions =
            mutableMapOf<String, Pair<String, Boolean>>().apply { putAll(parentConditions) }

        var enable = true
        var parentLink: String? = null
        var parentResponse: String? = null
        var enableOperator: String? = null
        item.enableWhen?.firstOrNull()?.let { condition ->
            parentLink = condition.question
            enableOperator = condition.operator
            val expectedAnswer = when {
                condition.answerCoding != null -> condition.answerCoding.display
                    ?: condition.answerCoding.code

                condition.answerString != null -> condition.answerString
                condition.answerBoolean != null -> condition.answerBoolean.toString()
                condition.answerDate != null -> condition.answerDate
                condition.answerInteger != null -> condition.answerInteger.toString()
                else -> null
            }
            parentResponse = expectedAnswer
            enable = false // assume not enabled unless condition is met at runtime
        }

        val children = item.item?.flatMap {
            flattenItems(it, currentConditions)
        } ?: emptyList()

        return if (item.type != "display") {

            val current = OutputItem(
                linkId = item.linkId,
                text = item.text,
                type = item.type,
                enable = enable,
                parentLink = parentLink,
                parentResponse = parentResponse,
                parentOperator = enableOperator,
                choices = if (item.repeats == true) item.answerOption.orEmpty().mapNotNull { it.label } else emptyList(),
            )

            listOf(current) + children

        } else {
            children
        }
    }


    companion object {
        /** Title of the tab to open first, e.g. "Contacts". */
        const val EXTRA_OPEN_TAB = "openTab"

        /** True to start registering a contact of this VHF case as soon as its Contacts tab loads. */
        const val EXTRA_REGISTER_CONTACT = "registerContact"

        private const val STATE_RECORD_PREFS = "summaryRecordPrefs"

        /** Shared prefs that say which record is open; read by the tabs and the forms they open. */
        private val RECORD_PREFS = listOf(
            "patientId", "resourceId", "patientIdParent", "encounterId", "currentCase",
            "latestEncounter", "isCase", "encounterQuestionnaire",
        )
    }
}

/** VHF case-form pages a contact skips (enableWhen Type of case != Contact). */
private val CONTACT_SKIPPED_SECTIONS = setOf("vhf-clinical", "vhf-care", "vhf-laboratory")

/** Mpox case form sections a contact skips (the form hides them for Type of case = Contact). */
private val MPOX_CONTACT_SKIPPED_SECTIONS = setOf("mpox-clinical", "mpox-care")
