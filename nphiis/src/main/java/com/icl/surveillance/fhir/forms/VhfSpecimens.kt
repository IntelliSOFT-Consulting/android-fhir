package com.icl.surveillance.fhir.forms

import com.icl.surveillance.fhir.FhirConformance
import android.content.Context
import com.google.android.fhir.FhirEngine
import com.google.android.fhir.get
import com.google.android.fhir.search.filter.ReferenceParamFilterCriterion
import com.google.android.fhir.search.filter.TokenParamFilterCriterion
import com.google.android.fhir.search.search
import com.icl.surveillance.models.QuestionnaireAnswer
import java.util.Date
import java.util.UUID
import org.hl7.fhir.r4.model.BaseDateTimeType
import org.hl7.fhir.r4.model.BooleanType
import org.hl7.fhir.r4.model.CodeableConcept
import org.hl7.fhir.r4.model.DateTimeType
import org.hl7.fhir.r4.model.DiagnosticReport
import org.hl7.fhir.r4.model.DomainResource
import org.hl7.fhir.r4.model.IdType
import org.hl7.fhir.r4.model.IntegerType
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.Quantity
import org.hl7.fhir.r4.model.Reference
import org.hl7.fhir.r4.model.Resource
import org.hl7.fhir.r4.model.Specimen
import org.hl7.fhir.r4.model.StringType
import org.hl7.fhir.r4.model.Type
import timber.log.Timber

/**
 * VHF laboratory results come only from the case's Specimens (no lab results form).
 *
 * For each Specimen: the DiagnosticReports that reference it (DiagnosticReport.specimen), then
 * each report's result Observations; the result shown is the Observation's value[x] as text.
 * Entered-in-error / cancelled reports and observations are ignored. A specimen is positive or
 * negative only from final (final, amended, corrected, appended) results; preliminary ones are
 * shown but leave it pending. Specimen.status: entered-in-error specimens are left out,
 * unsatisfactory ones are shown as rejected.
 *
 * Case rule: any positive specimen -> Positive ("Confirmed by lab"); every specimen negative ->
 * Negative ("Discarded"); otherwise Pending ("Pending Results").
 */
object VhfSpecimens {

    /** A sample recorded on a case form (VHF Laboratory section, alert log section E, ...). */
    data class CaseFormSample(
        val type: String,
        val collected: String?,
        val sent: String?,
        val notes: List<String>,
        /** The question the specimen type was answered on (the Specimen's app coding). */
        val sourceLinkId: String = FormFields.Vhf.SAMPLE_TYPE,
    )

    /** The samples recorded on [questionnaire]; none for a form that records no specimens. */
    fun samplesFromForm(questionnaire: String, answers: List<QuestionnaireAnswer>): List<CaseFormSample> =
        when (questionnaire) {
            FormFields.Vhf.CASE_FORM -> listOfNotNull(sampleFromCaseForm(answers))
            FormFields.AlertLog.BACKUP_FORM -> listOfNotNull(sampleFromAlertForm(answers))
            FormFields.Measles.CASE_FORM -> samplesFromMeaslesForm(answers)
            FormFields.Afp.CASE_FORM -> samplesFromAfpForm(answers)
            FormFields.MpoxCase.FORM -> listOfNotNull(MpoxCases.sampleFromCaseForm(answers))
            FormFields.CholeraCase.FORM -> listOfNotNull(CholeraCases.sampleFromCaseForm(answers))
            else -> emptyList()
        }

    /** The Measles form's samples: one per specimen type selected, plus the other type if any. */
    fun samplesFromMeaslesForm(answers: List<QuestionnaireAnswer>): List<CaseFormSample> {
        val sent = answers.answerOf(FormFields.Measles.SPECIMEN_SENT_DATE)
        val selected = answers.answerOf(FormFields.Measles.SPECIMEN_TYPES).orEmpty()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .map { type ->
                CaseFormSample(
                    type = type,
                    collected = answers.answerOf(FormFields.Measles.SPECIMEN_DATE),
                    sent = sent,
                    notes = emptyList(),
                    sourceLinkId = FormFields.Measles.SPECIMEN_TYPES,
                )
            }
        val other = answers.answerOf(FormFields.Measles.OTHER_SPECIMEN_TYPE)
            ?.takeIf { answers.answerOf(FormFields.Measles.OTHER_SPECIMEN_COLLECTED).equals("yes", ignoreCase = true) }
            ?.let { type ->
                CaseFormSample(
                    type = type,
                    collected = answers.answerOf(FormFields.Measles.OTHER_SPECIMEN_DATE),
                    sent = sent,
                    notes = emptyList(),
                    sourceLinkId = FormFields.Measles.OTHER_SPECIMEN_TYPE,
                )
            }
        return selected + listOfNotNull(other)
    }

    /** The AFP form's samples: a stool specimen for each collection date answered. */
    fun samplesFromAfpForm(answers: List<QuestionnaireAnswer>): List<CaseFormSample> =
        listOf(FormFields.Afp.STOOL_SPECIMEN_DATE, FormFields.Afp.SECOND_STOOL_SPECIMEN_DATE)
            .mapNotNull { linkId ->
                answers.answerOf(linkId)?.let { date ->
                    CaseFormSample(
                        type = "Stool",
                        collected = date,
                        sent = answers.answerOf(FormFields.Afp.STOOL_SPECIMEN_SENT_DATE),
                        notes = emptyList(),
                        sourceLinkId = linkId,
                    )
                }
            }

    /** The alert log's specimen (section E), or null when "Was a sample collected?" is not Yes. */
    fun sampleFromAlertForm(answers: List<QuestionnaireAnswer>): CaseFormSample? {
        if (!answers.answerOf(FormFields.AlertLog.SAMPLE_COLLECTED).equals("yes", ignoreCase = true)) return null
        val answeredType = answers.answerOf(FormFields.AlertLog.SPECIMEN_TYPE)
        val type = when {
            answeredType == null -> "Unspecified"
            answeredType.startsWith("Other", ignoreCase = true) ->
                answers.answerOf(FormFields.AlertLog.SPECIMEN_TYPE_OTHER) ?: answeredType
            else -> answeredType
        }
        return CaseFormSample(
            type = type,
            collected = answers.answerOf(FormFields.AlertLog.SPECIMEN_DATE),
            sent = null,
            notes = emptyList(),
            sourceLinkId = FormFields.AlertLog.SPECIMEN_TYPE,
        )
    }

    /** The case form's sample, or null when "Samples collected" is not Yes. */
    fun sampleFromCaseForm(answers: List<QuestionnaireAnswer>): CaseFormSample? {
        if (!answers.answerOf(FormFields.Vhf.SAMPLES_COLLECTED).equals("yes", ignoreCase = true)) return null
        val answeredType = answers.answerOf(FormFields.Vhf.SAMPLE_TYPE)
        val type = when {
            answeredType == null -> "Unspecified"
            answeredType.startsWith("Other", ignoreCase = true) ->
                answers.answerOf(FormFields.Vhf.SAMPLE_TYPE_OTHER) ?: answeredType
            else -> answeredType
        }
        val transport = answers.answerOf(FormFields.Vhf.SAMPLE_TRANSPORT)?.let { mode ->
            when {
                mode.startsWith("Other", ignoreCase = true) ->
                    answers.answerOf(FormFields.Vhf.SAMPLE_TRANSPORT_OTHER) ?: mode
                mode.equals("Road", ignoreCase = true) ->
                    answers.answerOf(FormFields.Vhf.SAMPLE_TRANSPORT_ROAD)?.let { "Road ($it)" } ?: mode
                else -> mode
            }
        }
        return CaseFormSample(
            type = type,
            collected = answers.answerOf(FormFields.Vhf.COLLECTION_DATE),
            sent = answers.answerOf(FormFields.Vhf.SENT_DATE),
            notes = listOfNotNull(
                answers.answerOf(FormFields.Vhf.SAMPLE_TISSUE_TYPE)
                    ?.takeIf { type == "Tissue" }?.let { "$TISSUE_NOTE $it" },
                transport?.let { "$TRANSPORT_NOTE $it" },
            ),
        )
    }

    /**
     * After a case form is edited, for each sample now on it:
     *  - a specimen of that type was already recorded for the case -> it is updated (dates,
     *    transport...), keeping its specimen ID;
     *  - no specimen of that type yet (none at all, or the type was changed, e.g. Urine -> Blood)
     *    -> a new Specimen is added. Earlier specimens stay: each has its own lab result.
     * Nothing is removed when samples are changed to No. [template] supplies facility tags.
     * Applies to every form in [samplesFromForm].
     */
    suspend fun syncFromCaseForm(
        context: Context,
        fhirEngine: FhirEngine,
        patientId: String,
        caseEncounterId: String?,
        answers: List<QuestionnaireAnswer>,
        template: DomainResource?,
        questionnaire: String = FormFields.Vhf.CASE_FORM,
    ) {
        val samples = samplesFromForm(questionnaire, answers)
        Timber.tag("SPECIMEN").d("Edit of Patient/%s: case-form samples = %s", patientId, samples)
        if (samples.isEmpty()) return
        val caseSpecimens = fhirEngine.search<Specimen> {
            filter(Specimen.SUBJECT, { value = "Patient/$patientId" })
        }.map { it.resource }
            .filter { it.status != Specimen.SpecimenStatus.ENTEREDINERROR }
            .filter { belongsTo(it, caseEncounterId) }
        samples.forEach { sample ->
            syncSample(context, fhirEngine, patientId, caseEncounterId, sample, caseSpecimens, template)
        }
    }

    private suspend fun syncSample(
        context: Context,
        fhirEngine: FhirEngine,
        patientId: String,
        caseEncounterId: String?,
        sample: CaseFormSample,
        caseSpecimens: List<Specimen>,
        template: DomainResource?,
    ) {
        val subject = Reference("Patient/$patientId")
        val encounter = caseEncounterId?.let { Reference("Encounter/$it") }
        val built = StandardSpecimen.build(
            sourceLinkId = sample.sourceLinkId,
            specimenType = sample.type,
            collected = sample.collected,
            subjectRef = subject,
            encounterRef = encounter,
            notes = sample.notes,
            sent = sample.sent,
        )
        // The specimen of this sample type recorded from the case form, if any.
        val existing = caseSpecimens.firstOrNull { specimen ->
            specimen.type.coding.any {
                it.system == StandardSpecimen.APP_SYSTEM && it.code == sample.sourceLinkId
            } && specimen.type.text.orEmpty().trim().equals(sample.type.trim(), ignoreCase = true)
        }
        Timber.tag("SPECIMEN").d(
            "Case specimens: %s; %s -> %s",
            caseSpecimens.map { it.type.text }, sample.type,
            if (existing == null) "add new" else "update ${existing.idElement.idPart}",
        )

        if (existing == null) {
            built.id = UUID.randomUUID().toString()
            SpecimenId.ensure(built, context)
            template?.let { from ->
                built.meta.tag = from.meta.tag.mapTo(ArrayList()) { it.copy() }
                from.extension
                    .filter { it.url != StandardSpecimen.ENCOUNTER_EXTENSION }
                    .forEach { built.addExtension(it.copy()) }
            }
            fhirEngine.create(FhirConformance.ensureRequired(built))
            Timber.tag("SPECIMEN").d("Created %s specimen %s (ID %s) on edit", sample.type, built.id, SpecimenId.of(built))
            return
        }

        val updated = existing.copy().apply {
            type = built.type
            collection = built.collection
            // The form's notes are replaced; the lab's (e.g. why it rejected the specimen) stay.
            note = built.note + existing.note.filter { n -> n.text?.let { !isAppNote(it) } == true }
            extension.removeAll { it.url == StandardSpecimen.SENT_EXTENSION }
            built.getExtensionByUrl(StandardSpecimen.SENT_EXTENSION)?.let { addExtension(it.copy()) }
        }
        SpecimenId.ensure(updated, context)
        if (!updated.equalsDeep(existing)) {
            LocalWins.save(fhirEngine, updated)
            Timber.tag("SPECIMEN").d("Updated specimen %s on edit", updated.idElement.idPart)
        }
    }

    /** How specimens saved before the sent date had its own extension recorded it. */
    private const val LEGACY_SENT_NOTE = "Sent to the laboratory:"
    private const val TISSUE_NOTE = "Tissue type:"
    private const val TRANSPORT_NOTE = "Transport:"

    /** Notes the app writes from the form; any other note was added by the lab. */
    private fun isAppNote(text: String) =
        listOf(
            LEGACY_SENT_NOTE, TISSUE_NOTE, TRANSPORT_NOTE, MpoxCases.TESTS_NOTE,
            CholeraCases.TRANSPORT_NOTE, CholeraCases.FORM_SPECIMEN_ID_NOTE,
        ).any { text.startsWith(it) }

    enum class Result(val label: String) {
        POSITIVE("Positive"),
        NEGATIVE("Negative"),
        PENDING("Pending"),
        REJECTED("Rejected"),
    }

    /** One test result: an Observation in a DiagnosticReport for the specimen. */
    data class TestResult(
        val name: String,
        /** Observation.value[x] as text. */
        val value: String,
        /** What [value] means, when it reads as positive or negative. */
        val interpretation: Result?,
        val isFinal: Boolean,
        val date: Date?,
    )

    data class Row(
        val logicalId: String,
        val type: String,
        val specimenId: String?,
        val collected: Date?,
        val sent: Date?,
        val resultDate: Date?,
        val notes: List<String>,
        /** The lab's notes on a rejected specimen (its reasons for rejecting it), else empty. */
        val rejectionReasons: List<String>,
        val tests: List<TestResult>,
        val result: Result,
        /** Positive/negative from preliminary results only, while [result] is pending. */
        val preliminary: Result?,
        val lastUpdated: Date?,
    ) {
        val statusLabel: String
            get() = if (result == Result.PENDING && preliminary != null) "Preliminary: ${preliminary.label}"
            else result.label
    }

    data class Summary(
        val result: Result,
        /** Text for the case list "Lab results" column. */
        val labResults: String,
        /** Final classification (same labels as [FormFields.Vhf.finalClassification]). */
        val classification: String,
    )

    /** The specimens collected for a case (Specimen.subject = the patient, linked to the case). */
    suspend fun forCase(fhirEngine: FhirEngine, patientId: String, caseEncounterId: String?): List<Row> {
        val all = fhirEngine.search<Specimen> {
            filter(Specimen.SUBJECT, { value = "Patient/$patientId" })
        }.map { it.resource }
        val forCase = all
            .filter { it.status != Specimen.SpecimenStatus.ENTEREDINERROR }
            .filter { belongsTo(it, caseEncounterId) }
        Timber.tag("SPECIMEN").d(
            "Patient/%s case %s: %d specimens, %d for this case %s",
            patientId, caseEncounterId, all.size, forCase.size,
            all.map { s -> "${s.idElement.idPart}->${(s.getExtensionByUrl(StandardSpecimen.ENCOUNTER_EXTENSION)?.value as? Reference)?.reference}" },
        )
        return forCase.map { toRow(fhirEngine, it) }
            .sortedWith(compareByDescending<Row> { it.collected?.time ?: 0L }.thenBy { it.type })
    }

    /** Case lab result and classification from its specimens; null when none were collected. */
    fun summarize(rows: List<Row>): Summary? {
        if (rows.isEmpty()) return null
        val result = when {
            rows.any { it.result == Result.POSITIVE } -> Result.POSITIVE
            rows.all { it.result == Result.NEGATIVE } -> Result.NEGATIVE
            else -> Result.PENDING
        }
        val labResults = when {
            result != Result.PENDING -> result.label
            // Rejected specimens leave the case pending (classification "Pending Results"), but
            // the lab result says why nothing came back.
            rows.filter { it.result != Result.NEGATIVE }.all { it.result == Result.REJECTED } ->
                Result.REJECTED.label
            rows.any { it.preliminary == Result.POSITIVE } -> "Preliminary: Positive"
            rows.all { it.result == Result.NEGATIVE || it.preliminary == Result.NEGATIVE } -> "Preliminary: Negative"
            else -> result.label
        }
        return Summary(
            result = result,
            labResults = labResults,
            classification = FormFields.Vhf.finalClassification(result.label),
        )
    }

    suspend fun summaryForCase(fhirEngine: FhirEngine, patientId: String, caseEncounterId: String?): Summary? =
        summarize(forCase(fhirEngine, patientId, caseEncounterId))

    /**
     * Patients with at least one specimen with a final positive result. Reports and results are
     * loaded for all specimens at once (a few queries) instead of several queries per specimen.
     */
    suspend fun patientsWithPositiveSpecimen(fhirEngine: FhirEngine): Set<String> {
        val specimens = fhirEngine.search<Specimen> {}
            .map { it.resource }
            .filter { it.status != Specimen.SpecimenStatus.ENTEREDINERROR }
        return rowsFor(fhirEngine, specimens)
            .filter { (_, row) -> row.result == Result.POSITIVE }
            .mapNotNull { (specimen, _) -> specimen.subject.reference?.let { IdType(it).idPart } }
            .filter { it.isNotBlank() }
            .toSet()
    }

    /** Specimen result from its test results (see the class comment). */
    fun resultOf(specimen: Specimen, tests: List<TestResult>): Result {
        if (specimen.status == Specimen.SpecimenStatus.UNSATISFACTORY) return Result.REJECTED
        return combine(tests.filter { it.isFinal }) ?: Result.PENDING
    }

    /** Any positive -> positive; all negative -> negative; null when nothing decides it. */
    private fun combine(tests: List<TestResult>): Result? = when {
        tests.any { it.interpretation == Result.POSITIVE } -> Result.POSITIVE
        tests.isNotEmpty() && tests.all { it.interpretation == Result.NEGATIVE } -> Result.NEGATIVE
        else -> null
    }

    /** Reads a result text as positive / negative; null when it is neither (e.g. a number). */
    fun interpret(text: String?): Result? {
        val value = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val negative = listOf("not detected", "undetected", "negative", "non-reactive", "nonreactive", "non reactive")
        val positive = listOf("positive", "detected", "reactive")
        return when {
            negative.any { value.contains(it) } || value in setOf("neg", "nd", "260415000") -> Result.NEGATIVE
            positive.any { value.contains(it) } || value in setOf("pos", "det", "260373001", "10828004") -> Result.POSITIVE
            else -> null
        }
    }

    /** Observation.value[x] as display text. */
    fun valueText(value: Type?): String? = when (value) {
        null -> null
        is CodeableConcept -> value.text ?: value.coding.firstNotNullOfOrNull { it.display ?: it.code }
        is Quantity -> listOfNotNull(value.value?.stripTrailingZeros()?.toPlainString(), value.unit ?: value.code)
            .joinToString(" ")
        is StringType -> value.value
        is BooleanType -> if (value.booleanValue()) "Yes" else "No"
        is IntegerType -> value.value?.toString()
        is BaseDateTimeType -> value.valueAsString
        else -> value.primitiveValue()
    }?.trim()?.takeIf { it.isNotEmpty() }

    private suspend fun testsFor(fhirEngine: FhirEngine, specimenId: String): List<TestResult> {
        if (specimenId.isBlank()) return emptyList()
        val reports = fhirEngine.search<DiagnosticReport> {
            filter(DiagnosticReport.SPECIMEN, { value = "Specimen/$specimenId" })
        }.map { it.resource }
        val observations = reports.flatMap { it.result }
            .mapNotNull { ref -> ref.reference?.let { IdType(it).idPart } }
            .distinct()
            .mapNotNull { id -> runCatching { fhirEngine.get<Observation>(id) }.getOrNull() }
            .associateBy { it.idElement.idPart }
        return testsFrom(reports, observations)
    }

    /** Test results of a specimen from its reports and their result Observations (by id). */
    private fun testsFrom(reports: List<DiagnosticReport>, observations: Map<String, Observation>): List<TestResult> =
        reports
            .filter {
                it.status != DiagnosticReport.DiagnosticReportStatus.ENTEREDINERROR &&
                    it.status != DiagnosticReport.DiagnosticReportStatus.CANCELLED
            }
            .flatMap { report ->
                val reportFinal = report.status in FINAL_REPORT
                val reportDate = report.issued ?: report.takeIf { it.hasEffectiveDateTimeType() }?.effectiveDateTimeType?.value
                report.result.mapNotNull { ref ->
                    val id = ref.reference?.let { IdType(it).idPart } ?: return@mapNotNull null
                    val observation = observations[id] ?: return@mapNotNull null
                    if (observation.status == Observation.ObservationStatus.ENTEREDINERROR ||
                        observation.status == Observation.ObservationStatus.CANCELLED
                    ) return@mapNotNull null
                    val value = valueText(observation.value) ?: return@mapNotNull null
                    TestResult(
                        name = observation.code.text
                            ?: observation.code.coding.firstNotNullOfOrNull { it.display ?: it.code }
                            ?: report.code.text
                            ?: "Result",
                        value = value,
                        interpretation = interpret(value) ?: interpretationOf(observation),
                        isFinal = reportFinal && observation.status in FINAL_OBSERVATION,
                        date = observation.issued
                            ?: observation.takeIf { it.hasEffectiveDateTimeType() }?.effectiveDateTimeType?.value
                            ?: reportDate,
                    )
                }
            }

    /**
     * Specimens of many patients loaded at once for the case list: three queries per
     * [BATCH_CHUNK] patients (specimens, their reports, the reports' results) instead of
     * several per case.
     */
    class Batch internal constructor(private val byPatient: Map<String, List<Pair<Specimen, Row>>>) {
        /** As [summaryForCase], from the loaded specimens. */
        fun summaryForCase(patientId: String, caseEncounterId: String?): Summary? =
            VhfSpecimens.summarize(
                byPatient[patientId].orEmpty()
                    .filter { (specimen, _) ->
                        specimen.status != Specimen.SpecimenStatus.ENTEREDINERROR &&
                            VhfSpecimens.belongsTo(specimen, caseEncounterId)
                    }
                    .map { it.second }
            )
    }

    suspend fun loadBatch(fhirEngine: FhirEngine, patientIds: Collection<String>): Batch {
        val specimens = patientIds.distinct().chunked(BATCH_CHUNK).flatMap { chunk ->
            fhirEngine.search<Specimen> {
                filter(Specimen.SUBJECT, *references(chunk.map { "Patient/$it" }))
            }.map { it.resource }
        }
        if (specimens.isEmpty()) return Batch(emptyMap())
        val byPatient = rowsFor(fhirEngine, specimens).mapNotNull { pair ->
            val patientId = pair.first.subject.reference?.let { IdType(it).idPart } ?: return@mapNotNull null
            patientId to pair
        }.groupBy({ it.first }, { it.second })
        return Batch(byPatient)
    }

    /** Rows of [specimens] with their reports and results loaded in a few queries. */
    private suspend fun rowsFor(fhirEngine: FhirEngine, specimens: List<Specimen>): List<Pair<Specimen, Row>> {
        if (specimens.isEmpty()) return emptyList()
        val reports = specimens.map { "Specimen/${it.idElement.idPart}" }.chunked(BATCH_CHUNK).flatMap { chunk ->
            fhirEngine.search<DiagnosticReport> {
                filter(DiagnosticReport.SPECIMEN, *references(chunk))
            }.map { it.resource }
        }.distinctBy { it.idElement.idPart }
        val reportsBySpecimen = HashMap<String, MutableList<DiagnosticReport>>()
        reports.forEach { report ->
            report.specimen.mapNotNull { ref -> ref.reference?.let { IdType(it).idPart } }.distinct()
                .forEach { id -> reportsBySpecimen.getOrPut(id) { ArrayList() } += report }
        }

        val resultIds = reports.flatMap { it.result }
            .mapNotNull { ref -> ref.reference?.let { IdType(it).idPart } }
            .distinct()
        val observations = resultIds.chunked(BATCH_CHUNK).flatMap { chunk ->
            fhirEngine.search<Observation> {
                filter(Resource.RES_ID, *chunk.map<String, TokenParamFilterCriterion.() -> Unit> { id ->
                    { value = of(id) }
                }.toTypedArray())
            }.map { it.resource }
        }.associateBy { it.idElement.idPart }

        return specimens.map { specimen ->
            val tests = testsFrom(reportsBySpecimen[specimen.idElement.idPart].orEmpty(), observations)
            specimen to rowOf(specimen, tests)
        }
    }

    private fun references(values: List<String>) =
        values.map<String, ReferenceParamFilterCriterion.() -> Unit> { ref -> { value = ref } }
            .toTypedArray()

    private const val BATCH_CHUNK = 100

    /** Observation.interpretation (HL7 v3 ObservationInterpretation: POS/DET, NEG/ND). */
    private fun interpretationOf(observation: Observation): Result? =
        observation.interpretation.flatMap { it.coding }.firstNotNullOfOrNull { coding ->
            when (coding.code?.uppercase()) {
                "POS", "DET" -> Result.POSITIVE
                "NEG", "ND" -> Result.NEGATIVE
                else -> null
            }
        }

    private val FINAL_REPORT = setOf(
        DiagnosticReport.DiagnosticReportStatus.FINAL,
        DiagnosticReport.DiagnosticReportStatus.AMENDED,
        DiagnosticReport.DiagnosticReportStatus.CORRECTED,
        DiagnosticReport.DiagnosticReportStatus.APPENDED,
    )

    private val FINAL_OBSERVATION = setOf(
        Observation.ObservationStatus.FINAL,
        Observation.ObservationStatus.AMENDED,
        Observation.ObservationStatus.CORRECTED,
    )

    /** Specimens saved with the case Encounter belong to that case; older ones without it, too. */
    internal fun belongsTo(specimen: Specimen, caseEncounterId: String?): Boolean {
        if (caseEncounterId.isNullOrBlank()) return true
        val encounter = specimen.getExtensionByUrl(StandardSpecimen.ENCOUNTER_EXTENSION)?.value
            as? Reference ?: return true
        val reference = encounter.reference ?: return true
        return IdType(reference).idPart == caseEncounterId
    }

    private fun dateOf(value: Type?): Date? = when (value) {
        is BaseDateTimeType -> value.value
        is StringType -> value.value?.let { runCatching { DateTimeType(it).value }.getOrNull() }
        else -> null
    }

    private suspend fun toRow(fhirEngine: FhirEngine, specimen: Specimen): Row =
        rowOf(specimen, testsFor(fhirEngine, specimen.idElement.idPart.orEmpty()))

    private fun rowOf(specimen: Specimen, tests: List<TestResult>): Row {
        val logicalId = specimen.idElement.idPart.orEmpty()
        val result = resultOf(specimen, tests)
        val decided = tests.filter { it.isFinal }.takeIf { result != Result.PENDING && it.isNotEmpty() } ?: tests
        val notes = specimen.note.mapNotNull { note ->
            note.text?.takeIf { it.isNotBlank() && !it.startsWith(LEGACY_SENT_NOTE) }
        }
        return Row(
            logicalId = logicalId,
            type = specimen.type.text
                ?: specimen.type.coding.firstNotNullOfOrNull { it.display }
                ?: "Specimen",
            specimenId = SpecimenId.of(specimen),
            collected = specimen.collection.takeIf { it.hasCollectedDateTimeType() }
                ?.collectedDateTimeType?.value,
            sent = dateOf(specimen.getExtensionByUrl(StandardSpecimen.SENT_EXTENSION)?.value)
                ?: specimen.note.firstNotNullOfOrNull { note ->
                    note.text?.takeIf { it.startsWith(LEGACY_SENT_NOTE) }
                        ?.removePrefix(LEGACY_SENT_NOTE)?.trim()
                        ?.let { runCatching { DateTimeType(it).value }.getOrNull() }
                },
            resultDate = decided.mapNotNull { it.date }.maxOrNull(),
            notes = notes.filter { result != Result.REJECTED || isAppNote(it) },
            rejectionReasons = notes.filter { result == Result.REJECTED && !isAppNote(it) },
            tests = tests,
            result = result,
            preliminary = if (result == Result.PENDING) combine(tests.filter { !it.isFinal }) else null,
            lastUpdated = specimen.meta.lastUpdated,
        )
    }
}
