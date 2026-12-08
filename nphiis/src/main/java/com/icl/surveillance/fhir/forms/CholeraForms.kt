package com.icl.surveillance.fhir.forms

import com.icl.surveillance.models.QuestionnaireAnswer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.hl7.fhir.r4.model.Patient

/** Cholera case investigation rules (cholera-case.json). */
object CholeraCases {

    /** The case's person: name (family / given names), sex, date of birth, phone, ID and guardian. */
    fun applyPatient(patient: Patient, answers: List<QuestionnaireAnswer>) {
        val family = answers.answerOf(FormFields.CholeraCase.FAMILY_NAME)
        val given = answers.answerOf(FormFields.CholeraCase.GIVEN_NAMES)
        if (family != null || given != null) {
            patient.name = mutableListOf()
            PatientMapper.applyName(
                patient,
                first = given,
                middle = null,
                surname = family,
                order = PatientMapper.NameOrder.SURNAME_AS_FAMILY,
            )
        }
        PatientMapper.applySex(patient, answers.answerOf(FormFields.CholeraCase.SEX))
        PatientMapper.applyBirthDate(patient, answers.answerOf(FormFields.CholeraCase.DATE_OF_BIRTH))
    }

    /** Phone, national ID and guardian, added when the case is first saved. */
    fun applyContacts(patient: Patient, answers: List<QuestionnaireAnswer>) {
        answers.answerOf(FormFields.CholeraCase.PHONE)?.let { patient.addTelecom(PatientMapper.mobile(it)) }
        answers.answerOf(FormFields.CholeraCase.NATIONAL_ID)?.let { idNumber ->
            patient.addIdentifier().apply {
                system = "national-id"
                value = idNumber
            }
        }
        PatientMapper.applyContact(
            patient,
            fullName = answers.answerOf(FormFields.CholeraCase.GUARDIAN_NAME),
            phone = answers.answerOf(FormFields.CholeraCase.GUARDIAN_PHONE),
        )
    }

    /** Specimen notes the app writes from the CIF (the lab's own notes are kept on edit). */
    const val TRANSPORT_NOTE = "Transport medium:"
    const val FORM_SPECIMEN_ID_NOTE = "Specimen ID on the form:"

    /**
     * The CIF's sample (Specimen Collection page), or null when "Were samples collected" is not
     * Yes. Saved as a standard Specimen like a VHF case's (see VhfSpecimens.samplesFromForm): its
     * own specimen ID is issued as for VHF; the ID typed on the form, the transport medium and the
     * tests requested are kept as notes.
     */
    fun sampleFromCaseForm(answers: List<QuestionnaireAnswer>): VhfSpecimens.CaseFormSample? {
        if (!answers.answerOf(FormFields.CholeraCase.SAMPLE_COLLECTED).equals("yes", ignoreCase = true)) return null
        val answeredType = answers.answerOf(FormFields.CholeraCase.SAMPLE_TYPE, FormFields.CholeraCase.SAMPLE_TYPE_ALT)
        val type = when {
            answeredType == null -> "Unspecified"
            answeredType.startsWith("Other", ignoreCase = true) ->
                answers.answerOf(FormFields.CholeraCase.SAMPLE_TYPE_OTHER) ?: answeredType
            else -> answeredType
        }
        val tests = answers.answerOf(FormFields.CholeraCase.LAB_TESTS).orEmpty()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .map { test ->
                if (test.startsWith("Other", ignoreCase = true)) {
                    answers.answerOf(FormFields.CholeraCase.LAB_TESTS_OTHER) ?: test
                } else test
            }
        val transport = answers.answerOf(FormFields.CholeraCase.TRANSPORT_MEDIUM)
            ?.takeUnless { it.equals("None", ignoreCase = true) }
        return VhfSpecimens.CaseFormSample(
            type = type,
            collected = answers.answerOf(FormFields.CholeraCase.COLLECTION_DATE),
            sent = null,
            notes = listOfNotNull(
                answers.answerOf(FormFields.CholeraCase.SPECIMEN_ID)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { "$FORM_SPECIMEN_ID_NOTE $it" },
                transport?.let { "$TRANSPORT_NOTE $it" },
                tests.takeIf { it.isNotEmpty() }?.let { "${MpoxCases.TESTS_NOTE} ${it.joinToString(", ")}" },
            ),
            sourceLinkId = FormFields.CholeraCase.SAMPLE_TYPE,
        )
    }

    /**
     * Lab column of the case list: the final result, else the preliminary result, else the RDT
     * result; "Pending" while none is in.
     */
    fun labResult(finalResult: String?, preliminaryResult: String?, rdtResult: String?): String =
        listOf(finalResult, preliminaryResult, rdtResult)
            .firstOrNull { !it.isNullOrBlank() && !it.equals("Pending", ignoreCase = true) }
            ?.trim()
            ?: "Pending"

    /**
     * Final classification column: the laboratory section's final classification once given, else
     * the type of case (Suspected / Confirmed / Epidemiologically linked).
     */
    fun classification(finalClassification: String?, caseType: String?): String =
        finalClassification?.takeIf { it.isNotBlank() }?.trim()
            ?: caseType?.takeIf { it.isNotBlank() }?.trim()
            ?: "Pending Results"

    /** Treatment plan for a level of hydration (WHO): severe C, some B, none A. */
    fun treatmentPlan(levelOfHydration: String?): String? =
        when (levelOfHydration?.trim()?.lowercase()) {
            "severe dehydration" -> "Plan C"
            "some dehydration" -> "Plan B"
            "no dehydration" -> "Plan A"
            else -> null
        }

    /**
     * Epidemiological week (WHO / MMWR) of [date]: weeks run Sunday to Saturday and week 1 is the
     * first week with at least four days in the year. The form calculates the same in FHIRPath
     * (onset_epi_week).
     */
    fun epiWeek(date: LocalDate): Int {
        fun weekOneStart(year: Int): LocalDate {
            val jan4 = LocalDate.of(year, 1, 4)
            return jan4.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        }
        var start = weekOneStart(date.year)
        if (date.isBefore(start)) start = weekOneStart(date.year - 1)
        val nextStart = weekOneStart(date.year + 1)
        if (!date.isBefore(nextStart)) start = nextStart
        return (ChronoUnit.DAYS.between(start, date) / 7).toInt() + 1
    }
}
