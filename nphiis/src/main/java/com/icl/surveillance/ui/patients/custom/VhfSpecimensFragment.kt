package com.icl.surveillance.ui.patients.custom

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.icl.surveillance.R
import com.icl.surveillance.databinding.FragmentVlLabBinding
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.FormFields
import com.icl.surveillance.fhir.forms.VhfSpecimens
import com.icl.surveillance.utils.FormatterClass
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Laboratory" tab of a VHF case: the specimens collected for the case, each with its own
 * result (from the Specimen, see [VhfSpecimens]), and the case's final classification derived
 * from them. There is no lab results form.
 *
 * Also the "Specimens" tab of Measles and AFP cases, without the classification: theirs comes
 * from their lab results forms.
 */
class VhfSpecimensFragment : Fragment() {

    private var _binding: FragmentVlLabBinding? = null
    private val binding get() = _binding!!
    private val fhirEngine by lazy { FhirApplication.fhirEngine(requireContext()) }
    /** e.g. "15 Oct 2026". */
    private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    private val showClassification get() = arguments?.getBoolean(ARG_SHOW_CLASSIFICATION, true) ?: true

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVlLabBinding.inflate(inflater, container, false)
        binding.fab.visibility = View.GONE
        binding.getStartedButton.visibility = View.GONE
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
        val formatter = FormatterClass()
        val patientId = formatter.getSharedPref("patientIdParent", requireContext())
            ?: formatter.getSharedPref("patientId", requireContext())
            ?: return
        val encounterId = formatter.getSharedPref("encounterId", requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { VhfSpecimens.forCase(fhirEngine, patientId, encounterId) }
            }
            if (_binding == null) return@launch
            loaded.onSuccess { render(it) }.onFailure {
                timber.log.Timber.tag("SPECIMEN").e(it, "Could not load specimens for Patient/%s", patientId)
                binding.lnParent.removeAllViews()
                binding.tvEmptyMessage.text = "Unable to load specimens. Please try again."
                binding.lnEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun render(rows: List<VhfSpecimens.Row>) {
        binding.lnEmpty.visibility = View.GONE
        val parent = binding.lnParent
        parent.removeAllViews()

        val summary = VhfSpecimens.summarize(rows)
        if (summary == null) {
            parent.addView(
                VhfCards.action(
                    parent, CardTone.NEUTRAL, R.drawable.ic_vhf_info,
                    "No specimens recorded",
                    "Specimens recorded on the form appear here with their results.",
                )
            )
            return
        }

        parent.addView(
            VhfCards.stats(
                parent,
                listOf(
                    Triple("Positive", rows.count { it.result == VhfSpecimens.Result.POSITIVE }.toString(), CardTone.ALERT),
                    Triple("Negative", rows.count { it.result == VhfSpecimens.Result.NEGATIVE }.toString(), CardTone.SUCCESS),
                    Triple(
                        "Pending",
                        rows.count { it.result == VhfSpecimens.Result.PENDING || it.result == VhfSpecimens.Result.REJECTED }.toString(),
                        CardTone.INFO,
                    ),
                )
            )
        )

        if (showClassification) addClassification(parent, rows, summary)

        parent.addView(VhfCards.sectionHeader(parent, "Specimens (${rows.size})"))
        rows.forEach { row -> parent.addView(specimenCard(parent, row)) }
    }

    private fun addClassification(parent: ViewGroup, rows: List<VhfSpecimens.Row>, summary: VhfSpecimens.Summary) {
        val (tone, icon, message) = when (summary.result) {
            VhfSpecimens.Result.POSITIVE -> Triple(
                CardTone.ALERT, R.drawable.ic_vhf_warning,
                "At least one specimen tested positive."
            )
            VhfSpecimens.Result.NEGATIVE -> Triple(
                CardTone.SUCCESS, R.drawable.ic_vhf_check_circle,
                if (rows.size == 1) "The specimen tested negative." else "All ${rows.size} specimens tested negative."
            )
            else -> if (summary.labResults == VhfSpecimens.Result.REJECTED.label) Triple(
                CardTone.WARNING, R.drawable.ic_vhf_info,
                "The lab rejected the specimen" + (if (rows.size == 1) "" else "s") +
                    ". See the reason in the specimen's notes."
            ) else Triple(
                CardTone.INFO, R.drawable.ic_vhf_info,
                "Waiting for results on ${rows.count { it.result != VhfSpecimens.Result.NEGATIVE }} of ${rows.size} specimens."
            )
        }
        parent.addView(
            VhfCards.action(
                parent, tone, icon,
                "${FormFields.Vhf.FINAL_CLASSIFICATION_LABEL}: ${summary.classification}",
                message,
            )
        )
    }

    private fun specimenCard(parent: ViewGroup, row: VhfSpecimens.Row): View {
        val rowTone = when (row.result) {
            VhfSpecimens.Result.POSITIVE -> CardTone.ALERT
            VhfSpecimens.Result.NEGATIVE -> CardTone.SUCCESS
            VhfSpecimens.Result.REJECTED -> CardTone.WARNING
            VhfSpecimens.Result.PENDING -> CardTone.INFO
        }
        val rejected = row.result == VhfSpecimens.Result.REJECTED
        // Notes are "Label: value"; the facility's own specimen ID belongs with the details.
        val notes = row.notes.map { note ->
            val label = note.substringBefore(':', "").trim()
            val value = note.substringAfter(':', note).trim()
            (NOTE_LABELS[label] ?: label) to value
        }
        val (idNotes, otherNotes) = notes.partition { it.first == FACILITY_ID_LABEL }
        val details = buildList {
            addAll(idNotes)
            row.collected?.let { add("Collected" to dateFormat.format(it)) }
            row.sent?.let { add("Sent to lab" to dateFormat.format(it)) }
            row.resultDate?.takeIf { !rejected }?.let { add("Last result" to dateFormat.format(it)) }
        }
        // Final results first, then the newest.
        val results = row.tests
            .sortedWith(compareByDescending<VhfSpecimens.TestResult> { it.isFinal }.thenByDescending { it.date?.time ?: 0L })
            .map { test ->
                VhfCards.SpecimenResult(
                    name = test.name,
                    value = test.value,
                    stage = if (test.isFinal) "Final" else "Preliminary",
                    isFinal = test.isFinal,
                    date = test.date?.let { dateFormat.format(it) },
                    tone = when (test.interpretation) {
                        VhfSpecimens.Result.POSITIVE -> CardTone.ALERT
                        VhfSpecimens.Result.NEGATIVE -> CardTone.SUCCESS
                        else -> CardTone.NEUTRAL
                    },
                )
            }
        return VhfCards.specimen(
            parent,
            type = row.type,
            specimenId = row.specimenId,
            status = row.statusLabel,
            tone = rowTone,
            details = details,
            results = results,
            noResults = "Awaiting results from the laboratory",
            notes = otherNotes.map { (label, value) -> label.ifBlank { "Note" } to value },
            rejection = if (rejected) row.rejectionReasons.joinToString("; ").ifEmpty { "reason not recorded" } else null,
        )
    }

    companion object {
        private const val ARG_SHOW_CLASSIFICATION = "showClassification"
        private const val FACILITY_ID_LABEL = "Facility specimen ID"

        /** Labels of the notes the app writes, as shown on the card. */
        private val NOTE_LABELS = mapOf(
            "Specimen ID on the form" to FACILITY_ID_LABEL,
            "Tests requested" to "Tests requested",
            "Transport medium" to "Transport medium",
            "Transport" to "Transport",
            "Tissue type" to "Tissue type",
        )

        /** @param showClassification show the case classification derived from the specimens. */
        fun newInstance(showClassification: Boolean) = VhfSpecimensFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_SHOW_CLASSIFICATION, showClassification) }
        }
    }
}
