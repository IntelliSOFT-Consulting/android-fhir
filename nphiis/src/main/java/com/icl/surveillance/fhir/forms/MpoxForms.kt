package com.icl.surveillance.fhir.forms

import com.icl.surveillance.models.QuestionnaireAnswer
import kotlin.math.roundToInt

/** Mpox case investigation rules (mpox-case.json). */
object MpoxCases {

    /** Note on the Specimen listing the tests the form requested. */
    const val TESTS_NOTE = "Tests requested:"

    /**
     * The case form's sample, or null when "Were samples collected" is not Yes. Saved as a
     * standard Specimen like a VHF case's (see VhfSpecimens.samplesFromForm).
     */
    fun sampleFromCaseForm(answers: List<QuestionnaireAnswer>): VhfSpecimens.CaseFormSample? {
        if (!answers.answerOf(FormFields.MpoxCase.SAMPLE_COLLECTED).equals("yes", ignoreCase = true)) return null
        val answeredType = answers.answerOf(FormFields.MpoxCase.SAMPLE_TYPE)
        val type = when {
            answeredType == null -> "Unspecified"
            answeredType.startsWith("Other", ignoreCase = true) ->
                answers.answerOf(FormFields.MpoxCase.SAMPLE_TYPE_OTHER) ?: answeredType
            else -> answeredType
        }
        val tests = answers.answerOf(FormFields.MpoxCase.LAB_TESTS).orEmpty()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .map { test ->
                if (test.startsWith("Other", ignoreCase = true)) {
                    answers.answerOf(FormFields.MpoxCase.LAB_TESTS_OTHER) ?: test
                } else test
            }
        return VhfSpecimens.CaseFormSample(
            type = type,
            collected = answers.answerOf(FormFields.MpoxCase.COLLECTION_DATE),
            sent = answers.answerOf(FormFields.MpoxCase.SENT_DATE),
            notes = listOfNotNull(tests.takeIf { it.isNotEmpty() }?.let { "$TESTS_NOTE ${it.joinToString(", ")}" }),
            sourceLinkId = FormFields.MpoxCase.SAMPLE_TYPE,
        )
    }

    /** Final classification column of a case: from its specimens' results, else not yet known. */
    fun classification(fromSpecimens: String?, caseType: String?): String =
        fromSpecimens?.takeIf { it.isNotBlank() }
            ?: if (isContact(caseType)) "Contact" else "Pending Results"

    fun isContact(caseType: String?): Boolean =
        caseType?.trim().equals(FormFields.MpoxCase.CASE_TYPE_CONTACT, ignoreCase = true)
}

/**
 * Readiness score of a county's MPox preparedness assessment: each answered Yes / Partially / No
 * question scores 1, 0.5 or 0, and the score is the share of the points possible, overall and by
 * section. Questions not answered (or not shown) are left out.
 */
object MpoxPreparedness {

    /** Scored questions (mpox-preparedness.json), by section. */
    val SECTIONS: Map<String, List<String>> = linkedMapOf(
        "Laboratory" to ids("mpp-lab", 1..8),
        "IPC" to ids("mpp-ipc", 1..4),
        "Case Management" to ids("mpp-cm", 1..10),
        "Surveillance" to ids("mpp-surv", (1..11) - 10),
        "Case Definitions" to ids("mpp-cdef", listOf(1, 3, 5)),
        "Reporting Tools" to ids("mpp-tools", 1..5),
        "Coordination" to ids("mpp-coord", 1..10),
        "RCCE" to ids("mpp-rcce", 1..6),
        "Operations" to ids("mpp-ops", 1..7),
        "Point of Entry" to ids("mpp-poe", 1..7),
        "Vaccination" to ids("mpp-vacc", 1..2),
    )

    val SCORED_CODES: List<String> = SECTIONS.values.flatten()

    /** The answers the assessment list row reads. */
    val LIST_CODES: List<String> =
        listOf(FormFields.MpoxPreparedness.DATE, FormFields.MpoxPreparedness.CONFIRMED_CASE) + SCORED_CODES

    private fun ids(prefix: String, numbers: Iterable<Int>) = numbers.map { "$prefix-$it" }

    private fun points(answer: String?): Double? = when (answer?.trim()?.lowercase()) {
        "yes" -> 1.0
        "partially" -> 0.5
        "no" -> 0.0
        else -> null
    }

    /** Percentage (0-100) of [codes] answered in [answers] (linkId to answer); null when none is answered. */
    fun score(answers: Map<String, String>, codes: List<String> = SCORED_CODES): Int? {
        val scored = codes.mapNotNull { points(answers[it]) }
        if (scored.isEmpty()) return null
        return (scored.sum() * 100 / scored.size).roundToInt()
    }

    /** Score of each section with at least one answer, in form order. */
    fun sectionScores(answers: Map<String, String>): Map<String, Int> =
        SECTIONS.mapNotNull { (section, codes) -> score(answers, codes)?.let { section to it } }.toMap()

    /** "Readiness 72%", or "Not scored" when no question is answered. */
    fun label(answers: Map<String, String>): String =
        score(answers)?.let { "Readiness $it%" } ?: "Not scored"
}
