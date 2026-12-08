package com.icl.surveillance.fhir.forms

import com.google.android.fhir.FhirEngine
import com.google.android.fhir.get
import com.google.android.fhir.search.search
import com.icl.surveillance.fhir.FhirConformance
import com.icl.surveillance.models.QuestionnaireAnswer
import java.util.Date
import java.util.UUID
import org.hl7.fhir.r4.model.CodeableConcept
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.DateTimeType
import org.hl7.fhir.r4.model.DiagnosticReport
import org.hl7.fhir.r4.model.Encounter
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.Reference
import org.hl7.fhir.r4.model.Specimen
import org.hl7.fhir.r4.model.StringType
import timber.log.Timber

/**
 * A cholera case's results, linked to its Specimen the way VHF results are: each result is a
 * DiagnosticReport on the specimen (DiagnosticReport.specimen) with one result Observation, so the
 * Specimens tab and the specimen's own status read them as for VHF (see [VhfSpecimens]).
 *
 * One report of each kind per case, rebuilt from the answers whenever they are saved or edited:
 *  - RDT (CIF, Specimen Collection page): preliminary;
 *  - culture, with serogroup / serotype (lab form): final once isolated / not isolated;
 *  - preliminary result (lab form): preliminary;
 *  - final result (lab form): final; none while Pending.
 * The lab answers are those of the case's latest lab results record, as the case list reads them.
 * A report whose answer is gone is marked entered-in-error. The reports go on the case's latest
 * cholera specimen; without one (no sample collected) nothing is linked.
 */
object CholeraLabReports {

    /** Coding system of the reports' and results' codes. */
    const val SYSTEM = "cholera-lab-result"

    enum class Kind(val code: String, val title: String) {
        RDT("rdt", "Cholera RDT"),
        CULTURE("culture", "Cholera culture"),
        PRELIMINARY("preliminary", "Preliminary laboratory result"),
        FINAL("final", "Final laboratory result"),
    }

    /** One result to record. */
    data class Planned(
        val kind: Kind,
        val value: String,
        val isFinal: Boolean,
        /** Result date answer ("yyyy-MM-dd"), if any. */
        val date: String? = null,
        val conclusion: String? = null,
        /** Laboratory facility, as typed. */
        val performer: String? = null,
        /** Set when the value text does not read as positive / negative by itself (culture). */
        val interpretation: VhfSpecimens.Result? = null,
    )

    /**
     * The results the answers give, by kind; null for a kind with no result (to be withdrawn).
     * [cif] and [lab] look up an answer by linkId.
     */
    fun plan(cif: (String) -> String?, lab: (String) -> String?): Map<Kind, Planned?> {
        fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
        val f = FormFields.CholeraCase

        val rdt = cif(f.RDT_RESULT).clean()?.let { Planned(Kind.RDT, it, isFinal = false) }

        val culture = lab(f.CULTURE_RESULT).clean()
            ?.takeUnless { it.equals("Pending", ignoreCase = true) }
            ?.let { result ->
                val isolated = result.contains("isolated", ignoreCase = true) &&
                    !result.startsWith("Not", ignoreCase = true)
                val notIsolated = result.startsWith("Not isolated", ignoreCase = true)
                val typing = listOfNotNull(lab(f.SEROGROUP).clean(), lab(f.SEROTYPE).clean())
                Planned(
                    Kind.CULTURE,
                    value = if (isolated && typing.isNotEmpty()) "$result (${typing.joinToString(", ")})" else result,
                    isFinal = isolated || notIsolated,
                    interpretation = when {
                        isolated -> VhfSpecimens.Result.POSITIVE
                        notIsolated -> VhfSpecimens.Result.NEGATIVE
                        else -> null
                    },
                )
            }

        val preliminary = lab(f.PRELIMINARY_RESULT).clean()?.let {
            Planned(
                Kind.PRELIMINARY, it, isFinal = false,
                date = lab(f.PRELIMINARY_DATE).clean(),
                conclusion = lab(f.PRELIMINARY_NARRATION).clean(),
                performer = lab(f.PRELIMINARY_FACILITY).clean(),
            )
        }

        val final = lab(f.FINAL_RESULT).clean()
            ?.takeUnless { it.equals("Pending", ignoreCase = true) }
            ?.let {
                Planned(
                    Kind.FINAL, it, isFinal = true,
                    date = lab(f.FINAL_DATE).clean(),
                    conclusion = lab(f.FINAL_NARRATION).clean(),
                    performer = lab(f.FINAL_FACILITY).clean(),
                )
            }

        return mapOf(Kind.RDT to rdt, Kind.CULTURE to culture, Kind.PRELIMINARY to preliminary, Kind.FINAL to final)
    }

    /** "Positive O1" / "Positive" read as positive, "Negative" as negative; anything else is unknown. */
    private fun interpretationOf(value: String): VhfSpecimens.Result? = when {
        value.trim().startsWith("positive", ignoreCase = true) -> VhfSpecimens.Result.POSITIVE
        value.trim().startsWith("negative", ignoreCase = true) -> VhfSpecimens.Result.NEGATIVE
        else -> null
    }

    /** Same id for the same case and kind, so each save replaces the report instead of adding one. */
    fun reportId(caseEncounterId: String, kind: Kind): String =
        UUID.nameUUIDFromBytes("cholera-lab/$caseEncounterId/${kind.code}/report".toByteArray()).toString()

    fun resultId(caseEncounterId: String, kind: Kind): String =
        UUID.nameUUIDFromBytes("cholera-lab/$caseEncounterId/${kind.code}/result".toByteArray()).toString()

    /** The report and its result Observation for [planned], on [specimenId]. */
    fun build(
        planned: Planned,
        patientId: String,
        caseEncounterId: String,
        specimenId: String,
        issued: Date = Date(),
    ): Pair<DiagnosticReport, Observation> {
        val code = CodeableConcept().setText(planned.kind.title)
            .addCoding(Coding(SYSTEM, planned.kind.code, planned.kind.title))
        val effective = planned.date?.let { runCatching { DateTimeType(it) }.getOrNull() }?.takeIf { it.value != null }
        val specimen = Reference("Specimen/$specimenId")
        val result = Observation().apply {
            id = resultId(caseEncounterId, planned.kind)
            status = if (planned.isFinal) Observation.ObservationStatus.FINAL else Observation.ObservationStatus.PRELIMINARY
            this.code = code.copy()
            subject = Reference("Patient/$patientId")
            this.specimen = specimen.copy()
            value = StringType(planned.value)
            this.issued = issued
            effective?.let { setEffective(it.copy()) }
            // Always give the interpretation a text: for a coded interpretation with no text, the
            // server's DiagnosticReport narrative template reads interpretation.coding[0].display on
            // the R4 list and fails the whole upload with HTTP 500 (HAPI-2223).
            val (v3, display) = when (planned.interpretation ?: interpretationOf(planned.value)) {
                VhfSpecimens.Result.POSITIVE -> "POS" to "Positive"
                VhfSpecimens.Result.NEGATIVE -> "NEG" to "Negative"
                else -> "IND" to "Indeterminate"
            }
            addInterpretation(
                CodeableConcept().setText(display).addCoding(
                    Coding("http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", v3, display)
                )
            )
        }
        val report = DiagnosticReport().apply {
            id = reportId(caseEncounterId, planned.kind)
            status = if (planned.isFinal) DiagnosticReport.DiagnosticReportStatus.FINAL
                else DiagnosticReport.DiagnosticReportStatus.PRELIMINARY
            this.code = code.copy()
            subject = Reference("Patient/$patientId")
            encounter = Reference("Encounter/$caseEncounterId")
            addSpecimen(specimen.copy())
            addResult(Reference("Observation/${result.id}"))
            this.issued = issued
            effective?.let { setEffective(it.copy()) }
            planned.conclusion?.let { conclusion = it }
            planned.performer?.let { addPerformer(Reference().setDisplay(it)) }
        }
        return report to result
    }

    /**
     * Rebuilds the case's result reports. [cifAnswers] / [labAnswers] are the answers just saved;
     * when left out they are read from the case record and its latest lab results record.
     */
    suspend fun sync(
        fhirEngine: FhirEngine,
        patientId: String,
        caseEncounterId: String,
        cifAnswers: List<QuestionnaireAnswer>? = null,
        labAnswers: List<QuestionnaireAnswer>? = null,
    ) {
        val specimen = latestSpecimen(fhirEngine, patientId, caseEncounterId)
        if (specimen == null) {
            Timber.tag("SPECIMEN").d("Cholera case %s has no specimen: results not linked", caseEncounterId)
            return
        }
        val cif = lookup(cifAnswers) ?: storedAnswers(fhirEngine, caseEncounterId)
        val lab = lookup(labAnswers) ?: latestLabRecord(fhirEngine, caseEncounterId)
            ?.let { storedAnswers(fhirEngine, it) }
            ?: { _: String -> null }
        val specimenId = specimen.idElement.idPart
        plan(cif, lab).forEach { (kind, planned) ->
            val existing = runCatching { fhirEngine.get<DiagnosticReport>(reportId(caseEncounterId, kind)) }.getOrNull()
            if (planned == null) {
                if (existing != null && existing.status != DiagnosticReport.DiagnosticReportStatus.ENTEREDINERROR) {
                    withdraw(fhirEngine, existing, caseEncounterId, kind)
                }
                return@forEach
            }
            val existingResult = existing?.let {
                runCatching { fhirEngine.get<Observation>(resultId(caseEncounterId, kind)) }.getOrNull()
            }
            val (report, result) = build(planned, patientId, caseEncounterId, specimenId, existing?.issued ?: Date())
            listOf(report, result).forEach { it.meta.tag = specimen.meta.tag.mapTo(ArrayList()) { tag -> tag.copy() } }
            if (existing == null || existingResult == null) {
                if (existing == null) {
                    fhirEngine.create(FhirConformance.ensureRequired(result), FhirConformance.ensureRequired(report))
                } else {
                    fhirEngine.create(FhirConformance.ensureRequired(result))
                    LocalWins.save(fhirEngine, report)
                }
                Timber.tag("SPECIMEN").d("Cholera %s result '%s' linked to Specimen/%s", kind.code, planned.value, specimenId)
            } else if (!sameContent(existing, existingResult, report, result)) {
                report.issued = Date()
                result.issued = report.issued
                LocalWins.save(fhirEngine, result)
                LocalWins.save(fhirEngine, report)
                Timber.tag("SPECIMEN").d("Cholera %s result updated to '%s' on Specimen/%s", kind.code, planned.value, specimenId)
            }
        }
    }

    private suspend fun withdraw(fhirEngine: FhirEngine, report: DiagnosticReport, caseEncounterId: String, kind: Kind) {
        report.status = DiagnosticReport.DiagnosticReportStatus.ENTEREDINERROR
        LocalWins.save(fhirEngine, report)
        runCatching { fhirEngine.get<Observation>(resultId(caseEncounterId, kind)) }.getOrNull()?.let { result ->
            result.status = Observation.ObservationStatus.ENTEREDINERROR
            LocalWins.save(fhirEngine, result)
        }
        Timber.tag("SPECIMEN").d("Cholera %s result withdrawn", kind.code)
    }

    /** True when the rebuilt pair says the same as the stored one. Reads only: never adds empty elements. */
    internal fun sameContent(
        oldReport: DiagnosticReport, oldResult: Observation,
        newReport: DiagnosticReport, newResult: Observation,
    ): Boolean {
        fun DiagnosticReport.key() = listOf(
            status, specimen.map { it.reference }, conclusion, performer.map { it.display },
            // Check first: the getter auto-creates an empty effective, which the local index can't store.
            effective?.takeIf { hasEffectiveDateTimeType() }?.let { (it as DateTimeType).valueAsString },
        )
        fun Observation.key() = listOf(
            status, specimen?.reference, VhfSpecimens.valueText(value),
            interpretation.flatMap { it.coding }.map { it.code }, interpretation.map { it.text },
            // Check first: the getter auto-creates an empty effective, which the local index can't store.
            effective?.takeIf { hasEffectiveDateTimeType() }?.let { (it as DateTimeType).valueAsString },
        )
        return oldReport.key() == newReport.key() && oldResult.key() == newResult.key()
    }

    private fun lookup(answers: List<QuestionnaireAnswer>?): ((String) -> String?)? =
        answers?.let { list -> { linkId: String -> list.answerOf(linkId) } }

    private suspend fun storedAnswers(fhirEngine: FhirEngine, encounterId: String): (String) -> String? {
        val observations = fhirEngine.search<Observation> {
            filter(Observation.ENCOUNTER, { value = "Encounter/$encounterId" })
        }.map { it.resource }
        return { linkId -> observations.latestValueOf(linkId).takeIf { it.isNotBlank() } }
    }

    /** The case's latest lab results record (a child Encounter titled with the lab form's title). */
    private suspend fun latestLabRecord(fhirEngine: FhirEngine, caseEncounterId: String): String? =
        fhirEngine.search<Encounter> {
            filter(Encounter.PART_OF, { value = "Encounter/$caseEncounterId" })
        }.map { it.resource }
            .filter { it.reasonCodeFirstRep.codingFirstRep.code == FormFields.CholeraCase.LAB_TITLE }
            .maxByOrNull { encounter ->
                encounter.identifier.firstOrNull { it.system == FhirSystems.SYSTEM_CREATION }?.value.orEmpty()
            }
            ?.idElement?.idPart

    /** The case's latest specimen recorded from the CIF (Specimen Collection page). */
    private suspend fun latestSpecimen(fhirEngine: FhirEngine, patientId: String, caseEncounterId: String): Specimen? =
        fhirEngine.search<Specimen> {
            filter(Specimen.SUBJECT, { value = "Patient/$patientId" })
        }.map { it.resource }
            .filter { it.status != Specimen.SpecimenStatus.ENTEREDINERROR }
            .filter { VhfSpecimens.belongsTo(it, caseEncounterId) }
            .filter { specimen ->
                specimen.type.coding.any {
                    it.system == StandardSpecimen.APP_SYSTEM && it.code == FormFields.CholeraCase.SAMPLE_TYPE
                }
            }
            .maxWithOrNull(
                compareBy<Specimen> { it.collection.takeIf { c -> c.hasCollectedDateTimeType() }?.collectedDateTimeType?.value?.time ?: 0L }
                    .thenBy { it.meta.lastUpdated?.time ?: 0L }
            )
}
