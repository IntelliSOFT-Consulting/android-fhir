package com.icl.surveillance.ui.patients.custom

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.fhir.FhirEngine
import com.google.android.fhir.datacapture.extensions.logicalId
import com.google.android.fhir.search.filter.ReferenceParamFilterCriterion
import com.google.android.fhir.search.filter.TokenParamFilterCriterion
import com.google.android.fhir.search.search
import com.icl.surveillance.R
import com.icl.surveillance.clients.AddClientFragment.Companion.QUESTIONNAIRE_FILE_PATH_KEY
import com.icl.surveillance.databinding.FragmentVlLabBinding
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.FormFields
import com.icl.surveillance.fhir.forms.FormPrefill
import com.icl.surveillance.fhir.forms.MpoxCases
import com.icl.surveillance.fhir.forms.MpoxPreparedness
import com.icl.surveillance.fhir.forms.latestValueOf
import com.icl.surveillance.ui.patients.AddCaseActivity
import com.icl.surveillance.ui.patients.responses.EditChecklistActivity
import com.icl.surveillance.utils.FormatterClass
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hl7.fhir.r4.model.Encounter
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.QuestionnaireResponse
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/** Answers of the record's encounters, read for the Mpox tabs. */
private object MpoxRecord {

    fun pref(context: Context, key: String): String? =
        FormatterClass().getSharedPref(key, context)
            ?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) && it != "N/A" }

    /** The newest answer to each question of [encounterId] (answers removed by an edit left out). */
    suspend fun answers(fhirEngine: FhirEngine, encounterId: String): Map<String, String> =
        answers(fhirEngine, listOf(encounterId))[encounterId].orEmpty()

    /**
     * [answers] of several encounters in one query (e.g. all of a contact's follow-up days),
     * optionally only the questions in [codes]. Keyed by encounter id.
     */
    suspend fun answers(
        fhirEngine: FhirEngine,
        encounterIds: List<String>,
        codes: List<String> = emptyList(),
    ): Map<String, Map<String, String>> {
        if (encounterIds.isEmpty()) return emptyMap()
        return encounterIds.chunked(QUERY_CHUNK).flatMap { chunk ->
            fhirEngine.search<Observation> {
                filter(
                    Observation.ENCOUNTER,
                    *chunk.map<String, ReferenceParamFilterCriterion.() -> Unit> { id -> { value = "Encounter/$id" } }
                        .toTypedArray()
                )
                if (codes.isNotEmpty()) {
                    filter(
                        Observation.CODE,
                        *codes.map<String, TokenParamFilterCriterion.() -> Unit> { code -> { value = of(code) } }
                            .toTypedArray()
                    )
                }
            }.map { it.resource }
        }.groupBy { it.encounter.referenceElement.idPart.orEmpty() }
            .mapValues { (_, observations) ->
                observations.mapNotNull { it.code.codingFirstRep.code }.distinct()
                    .associateWith { code -> observations.latestValueOf(code) }
                    .filterValues { it.isNotBlank() }
            }
    }

    private const val QUERY_CHUNK = 100
    private val questionCache = HashMap<String, LinkedHashMap<String, String>>()

    /** linkId to question text of [form] (display items and groups left out), in form order; read once. */
    fun questions(context: Context, form: String): LinkedHashMap<String, String> =
        synchronized(questionCache) { questionCache.getOrPut(form) { readQuestions(context, form) } }

    private fun readQuestions(context: Context, form: String): LinkedHashMap<String, String> {
        val texts = LinkedHashMap<String, String>()
        fun visit(items: JSONArray?) {
            if (items == null) return
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.optString("type") !in setOf("group", "display")) {
                    texts[item.optString("linkId")] = item.optString("text").trim()
                }
                visit(item.optJSONArray("item"))
            }
        }
        context.assets.open(form).bufferedReader().use { visit(JSONObject(it.readText()).optJSONArray("item")) }
        return texts
    }
}

/**
 * "Follow up" tab of an Mpox case: a contact's daily follow up, one record per day for the 21 days
 * after the date of last contact (Data Dictionary Mpox, daily_follow_up).
 */
class MpoxFollowUpFragment : Fragment() {

    private var _binding: FragmentVlLabBinding? = null
    private val binding get() = _binding!!
    private val fhirEngine by lazy { FhirApplication.fhirEngine(requireContext()) }
    private val expanded = HashSet<String>()

    private data class FollowUp(val encounterId: String, val answers: Map<String, String>) {
        val day: Int? get() = answers[FormFields.MpoxCase.FOLLOW_UP_DAY]?.toIntOrNull()
        val symptomatic: Boolean get() = answers[FormFields.MpoxCase.FOLLOW_UP_SYMPTOMATIC].equals("Yes", ignoreCase = true)
    }

    private data class State(val caseType: String, val contactDate: LocalDate?, val followUps: List<FollowUp>)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVlLabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun load() {
        val context = requireContext()
        val patientId = MpoxRecord.pref(context, "patientIdParent") ?: MpoxRecord.pref(context, "patientId")
        val encounterId = MpoxRecord.pref(context, "encounterId")
        if (patientId == null || encounterId == null) {
            showMessage("Unable to load the follow up. Please reopen the record.")
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val state = withContext(Dispatchers.IO) {
                runCatching { read(patientId, encounterId) }
                    .onFailure { Timber.e(it, "Mpox follow up failed to load") }
                    .getOrNull()
            }
            if (_binding == null) return@launch
            if (state == null) showMessage("Unable to load the follow up. Please reopen the record.") else render(state)
        }
    }

    private suspend fun read(patientId: String, encounterId: String): State {
        // Only the two case answers this tab needs, not the whole case form.
        val case = MpoxRecord.answers(
            fhirEngine, listOf(encounterId), listOf(FormFields.MpoxCase.CASE_TYPE, FormFields.MpoxCase.CONTACT_DATE),
        )[encounterId].orEmpty()
        val followUpIds = fhirEngine.search<Encounter> {
            filter(Encounter.SUBJECT, { value = "Patient/$patientId" })
            filter(Encounter.PART_OF, { value = "Encounter/$encounterId" })
        }.map { it.resource }
            .filter { enc -> enc.reasonCode.any { reason -> reason.coding.any { it.code == FormFields.MpoxCase.FOLLOW_UP_TITLE } } }
            .map { it.logicalId }
        // Every day's answers in one query.
        val answersByDay = MpoxRecord.answers(fhirEngine, followUpIds)
        val followUps = followUpIds.map { id -> FollowUp(id, answersByDay[id].orEmpty()) }
            .sortedWith(compareBy<FollowUp> { it.day ?: Int.MAX_VALUE }.thenBy { it.answers[FormFields.MpoxCase.FOLLOW_UP_DATE] })
        val contactDate = case[FormFields.MpoxCase.CONTACT_DATE]?.take(10)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return State(case[FormFields.MpoxCase.CASE_TYPE].orEmpty(), contactDate, followUps)
    }

    private fun showMessage(message: String) {
        binding.fab.visibility = View.GONE
        binding.getStartedButton.visibility = View.GONE
        binding.lnParent.removeAllViews()
        binding.tvEmptyMessage.text = message
        binding.lnEmpty.visibility = View.VISIBLE
    }

    private fun render(state: State) {
        val isContact = MpoxCases.isContact(state.caseType)
        if (!isContact && state.followUps.isEmpty()) {
            showMessage(
                "Daily follow up is recorded for contacts. This record's type of case is " +
                    "${state.caseType.ifBlank { "not set" }}."
            )
            return
        }
        binding.lnEmpty.visibility = View.GONE
        binding.fab.visibility = View.GONE
        val parent = binding.lnParent
        parent.removeAllViews()

        val window = FormFields.MpoxCase.FOLLOW_UP_WINDOW_DAYS
        val today = LocalDate.now()
        val dayToday = state.contactDate?.let { ChronoUnit.DAYS.between(it, today).toInt() }
        val recordedDays = state.followUps.mapNotNull { it.day }.toSet()
        val headline = when {
            !isContact -> "No longer a contact (${state.caseType})"
            dayToday == null -> "Date of contact not recorded"
            dayToday > window -> "Follow up period ended (day $window)"
            else -> "Day $dayToday of $window"
        }
        val message = buildString {
            append("${recordedDays.count { it in 0..window }} of ${window + 1} days recorded")
            state.contactDate?.let { append(" · from ${it} to ${it.plusDays(window.toLong())}") }
        }
        parent.addView(VhfCards.action(parent, CardTone.INFO, R.drawable.ic_vhf_info, headline, message))

        state.followUps.firstOrNull { it.symptomatic }?.let { visit ->
            parent.addView(
                VhfCards.action(
                    parent, CardTone.ALERT, R.drawable.ic_vhf_warning,
                    "Symptomatic on day ${visit.day ?: "?"}",
                    "Refer the contact for assessment and sampling, and update the record's Type of case.",
                )
            )
        }

        val canRecord = isContact && (dayToday == null || dayToday <= window)
        parent.addView(
            VhfCards.sectionHeader(
                parent, "Daily follow up",
                actionText = if (canRecord) "Record follow up" else null,
                actionIcon = R.drawable.ic_vhf_edit_calendar,
                onAction = if (canRecord) ({ record(nextDay(dayToday, recordedDays)) }) else null,
            )
        )
        if (state.followUps.isEmpty()) {
            parent.addView(SummaryRows.note(requireContext(), "No follow up recorded yet."))
            return
        }
        val questions = MpoxRecord.questions(requireContext(), FormFields.MpoxCase.FOLLOW_UP_FORM)
        state.followUps.forEach { visit ->
            val fields = questions.mapNotNull { (linkId, text) -> visit.answers[linkId]?.let { text to it } }
            val date = visit.answers[FormFields.MpoxCase.FOLLOW_UP_DATE]?.take(10).orEmpty()
            parent.addView(
                VhfCards.record(
                    parent,
                    title = "Day ${visit.day ?: "?"}",
                    subtitle = listOf(date, if (visit.symptomatic) "Symptomatic" else "No symptoms")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    fields = fields,
                    expanded = visit.encounterId in expanded,
                    onToggle = { open -> if (open) expanded += visit.encounterId else expanded -= visit.encounterId },
                    tone = if (visit.symptomatic) CardTone.ALERT else CardTone.NEUTRAL,
                    onEdit = { edit(visit.encounterId) },
                )
            )
        }
    }

    /** Opens a saved day for correction: its own response, saved in place (EditChecklistActivity). */
    private fun edit(followUpEncounterId: String) {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val responseId = withContext(Dispatchers.IO) {
                runCatching {
                    fhirEngine.search<QuestionnaireResponse> {
                        filter(QuestionnaireResponse.ENCOUNTER, { value = "Encounter/$followUpEncounterId" })
                    }.firstOrNull()?.resource?.idElement?.idPart
                }.getOrNull()
            }
            if (!isAdded) return@launch
            if (responseId.isNullOrBlank()) {
                Toast.makeText(context, "This follow up cannot be edited (its form was not found).", Toast.LENGTH_SHORT).show()
                return@launch
            }
            FormatterClass().saveSharedPref("resourceId", responseId, context)
            FormatterClass().saveSharedPref("questionnaire", FormFields.MpoxCase.FOLLOW_UP_FORM, context)
            startActivity(Intent(context, EditChecklistActivity::class.java))
        }
    }

    /** Today's day when it is not recorded yet, else the first day after the last recorded one. */
    private fun nextDay(dayToday: Int?, recorded: Set<Int>): Int {
        val window = FormFields.MpoxCase.FOLLOW_UP_WINDOW_DAYS
        if (dayToday != null && dayToday in 0..window && dayToday !in recorded) return dayToday
        return ((recorded.maxOrNull() ?: 0) + 1).coerceAtMost(window)
    }

    private fun record(day: Int) {
        val context = requireContext()
        val form = FormFields.MpoxCase.FOLLOW_UP_FORM
        val values = buildMap {
            put(FormFields.MpoxCase.FOLLOW_UP_DAY, day.toString())
            put(FormFields.MpoxCase.FOLLOW_UP_DATE, LocalDate.now().toString())
            MpoxRecord.pref(context, "email")?.let { put("mpox-follow-up-tracer-email", it) }
        }
        FormPrefill.stage(context, form, values)
        FormatterClass().saveSharedPref("questionnaire", form, context)
        FormatterClass().saveSharedPref("title", FormFields.MpoxCase.FOLLOW_UP_TITLE, context)
        startActivity(Intent(context, AddCaseActivity::class.java).putExtra(QUESTIONNAIRE_FILE_PATH_KEY, form))
    }
}

/** "Readiness" tab of an Mpox preparedness assessment: the overall and section scores. */
class MpoxReadinessFragment : Fragment() {

    private var _binding: FragmentVlLabBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVlLabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        val context = requireContext()
        val encounterId = MpoxRecord.pref(context, "encounterId") ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val answers = withContext(Dispatchers.IO) {
                runCatching { MpoxRecord.answers(FhirApplication.fhirEngine(context), encounterId) }
                    .onFailure { Timber.e(it, "Mpox preparedness failed to load") }
                    .getOrDefault(emptyMap())
            }
            if (_binding != null) render(answers)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun render(answers: Map<String, String>) {
        binding.fab.visibility = View.GONE
        binding.getStartedButton.visibility = View.GONE
        val overall = MpoxPreparedness.score(answers)
        if (overall == null) {
            binding.tvEmptyMessage.text = "No preparedness questions answered yet."
            binding.lnEmpty.visibility = View.VISIBLE
            return
        }
        binding.lnEmpty.visibility = View.GONE
        val parent = binding.lnParent
        parent.removeAllViews()
        val tone = when {
            overall >= 80 -> CardTone.SUCCESS
            overall >= 50 -> CardTone.WARNING
            else -> CardTone.ALERT
        }
        parent.addView(
            VhfCards.action(
                parent, tone, R.drawable.ic_vhf_info, "Readiness $overall%",
                "Yes scores 1, Partially 0.5 and No 0; questions not answered are left out.",
            )
        )
        parent.addView(VhfCards.sectionHeader(parent, "By section"))
        MpoxPreparedness.sectionScores(answers).forEach { (section, score) ->
            parent.addView(SummaryRows.field(requireContext(), section, "$score%"))
        }
    }
}
