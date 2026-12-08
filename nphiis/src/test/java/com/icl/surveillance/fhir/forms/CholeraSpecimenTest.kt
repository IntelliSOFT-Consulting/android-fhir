package com.icl.surveillance.fhir.forms

import ca.uhn.fhir.context.FhirContext
import com.icl.surveillance.models.QuestionnaireAnswer
import java.nio.file.Files
import java.nio.file.Path
import org.hl7.fhir.r4.model.DiagnosticReport
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.Questionnaire
import org.hl7.fhir.r4.model.Reference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cholera CIF specimen (a standard Specimen, as for VHF) and its results as reports on it. */
class CholeraSpecimenTest {

    private fun answers(vararg pairs: Pair<String, String>) = pairs.map { (id, value) -> QuestionnaireAnswer(id, "", value) }

    private fun linkIds(name: String): Set<String> {
        val path = listOf(Path.of("nphiis", "src", "main", "assets", name), Path.of("src", "main", "assets", name))
            .first { Files.exists(it) }
        val form = FhirContext.forR4Cached().newJsonParser()
            .parseResource(Questionnaire::class.java, String(Files.readAllBytes(path)))
        val ids = HashSet<String>()
        fun collect(items: List<Questionnaire.QuestionnaireItemComponent>) {
            items.forEach { ids += it.linkId; collect(it.item) }
        }
        collect(form.item)
        return ids
    }

    @Test
    fun specimenQuestionsAreInTheForms() {
        val f = FormFields.CholeraCase
        val cif = linkIds(f.FORM)
        listOf(
            f.SAMPLE_COLLECTED, f.SAMPLE_TYPE, f.SAMPLE_TYPE_OTHER, f.SAMPLE_TYPE_ALT, f.SPECIMEN_ID,
            f.COLLECTION_DATE, f.TRANSPORT_MEDIUM, f.LAB_TESTS, f.LAB_TESTS_OTHER, f.RDT_RESULT,
        ).forEach { assertTrue("$it in the CIF", it in cif) }
        val lab = linkIds(f.LAB_FORM)
        listOf(
            f.CULTURE_RESULT, f.SEROGROUP, f.SEROTYPE, f.PRELIMINARY_RESULT, f.PRELIMINARY_DATE,
            f.PRELIMINARY_NARRATION, f.PRELIMINARY_FACILITY, f.FINAL_RESULT, f.FINAL_DATE,
            f.FINAL_NARRATION, f.FINAL_FACILITY,
        ).forEach { assertTrue("$it in the lab form", it in lab) }
    }

    @Test
    fun noSampleNoSpecimen() {
        assertNull(CholeraCases.sampleFromCaseForm(answers(FormFields.CholeraCase.SAMPLE_COLLECTED to "No")))
        assertNull(CholeraCases.sampleFromCaseForm(emptyList()))
    }

    @Test
    fun sampleFromCaseForm() {
        val f = FormFields.CholeraCase
        val sample = CholeraCases.sampleFromCaseForm(
            answers(
                f.SAMPLE_COLLECTED to "Yes",
                f.SAMPLE_TYPE to "Stool",
                f.SPECIMEN_ID to "GRS-001",
                f.COLLECTION_DATE to "2026-12-05",
                f.TRANSPORT_MEDIUM to "Cary-Blair",
                f.LAB_TESTS to "RDT, Culture, Other (specify)",
                f.LAB_TESTS_OTHER to "Microscopy",
            )
        )!!
        assertEquals("Stool", sample.type)
        assertEquals("2026-12-05", sample.collected)
        assertEquals(f.SAMPLE_TYPE, sample.sourceLinkId)
        assertEquals(
            listOf(
                "${CholeraCases.FORM_SPECIMEN_ID_NOTE} GRS-001",
                "${CholeraCases.TRANSPORT_NOTE} Cary-Blair",
                "${MpoxCases.TESTS_NOTE} RDT, Culture, Microscopy",
            ),
            sample.notes,
        )
        // The same sample through the edit path (VhfSpecimens.syncFromCaseForm).
        assertEquals(listOf(sample), VhfSpecimens.samplesFromForm(f.FORM, answers(
            f.SAMPLE_COLLECTED to "Yes", f.SAMPLE_TYPE to "Stool", f.SPECIMEN_ID to "GRS-001",
            f.COLLECTION_DATE to "2026-12-05", f.TRANSPORT_MEDIUM to "Cary-Blair",
            f.LAB_TESTS to "RDT, Culture, Other (specify)", f.LAB_TESTS_OTHER to "Microscopy",
        )))
    }

    @Test
    fun otherAndSecondSampleTypeQuestions() {
        val f = FormFields.CholeraCase
        assertEquals(
            "Vomitus",
            CholeraCases.sampleFromCaseForm(
                answers(f.SAMPLE_COLLECTED to "Yes", f.SAMPLE_TYPE to "Other (specify)", f.SAMPLE_TYPE_OTHER to "Vomitus")
            )!!.type,
        )
        assertEquals(
            "Rectal swab",
            CholeraCases.sampleFromCaseForm(answers(f.SAMPLE_COLLECTED to "Yes", f.SAMPLE_TYPE_ALT to "Rectal swab"))!!.type,
        )
        val built = StandardSpecimen.build(f.SAMPLE_TYPE, "Stool", "2026-12-05", Reference("Patient/p"), Reference("Encounter/e"))
        assertEquals("STL", built.type.coding.first { it.system == StandardSpecimen.V2_0487 }.code)
    }

    @Test
    fun planFromAnswers() {
        val f = FormFields.CholeraCase
        val cif = mapOf(f.RDT_RESULT to "Positive O1")
        val lab = mapOf(
            f.CULTURE_RESULT to "V. cholerae isolated", f.SEROGROUP to "O1", f.SEROTYPE to "Ogawa",
            f.PRELIMINARY_RESULT to "Positive", f.FINAL_RESULT to "Pending",
        )
        val plan = CholeraLabReports.plan(cif::get, lab::get)
        assertEquals(false, plan[CholeraLabReports.Kind.RDT]!!.isFinal)
        val culture = plan[CholeraLabReports.Kind.CULTURE]!!
        assertEquals("V. cholerae isolated (O1, Ogawa)", culture.value)
        assertTrue(culture.isFinal)
        assertEquals(VhfSpecimens.Result.POSITIVE, culture.interpretation)
        assertEquals(false, plan[CholeraLabReports.Kind.PRELIMINARY]!!.isFinal)
        assertNull("Pending final result: no report", plan[CholeraLabReports.Kind.FINAL])

        val notIsolated = CholeraLabReports.plan({ null }, mapOf(f.CULTURE_RESULT to "Not isolated")::get)
        assertEquals(VhfSpecimens.Result.NEGATIVE, notIsolated[CholeraLabReports.Kind.CULTURE]!!.interpretation)
        assertNull(notIsolated[CholeraLabReports.Kind.RDT])
        // The RDT and results read as positive / negative by the VHF rules.
        assertEquals(VhfSpecimens.Result.POSITIVE, VhfSpecimens.interpret("Positive O1 & O139"))
        assertEquals(VhfSpecimens.Result.NEGATIVE, VhfSpecimens.interpret("Negative"))
    }

    @Test
    fun reportIsOnTheSpecimen() {
        val planned = CholeraLabReports.Planned(
            CholeraLabReports.Kind.FINAL, "Positive", isFinal = true,
            date = "2026-12-06", conclusion = "Confirmed", performer = "Garissa County Lab",
        )
        val (report, result) = CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        assertEquals(DiagnosticReport.DiagnosticReportStatus.FINAL, report.status)
        assertEquals("Specimen/spec1", report.specimenFirstRep.reference)
        assertEquals("Observation/${result.id}", report.resultFirstRep.reference)
        assertEquals("Encounter/enc1", report.encounter.reference)
        assertEquals("Garissa County Lab", report.performerFirstRep.display)
        assertEquals(Observation.ObservationStatus.FINAL, result.status)
        assertEquals("Specimen/spec1", result.specimen.reference)
        assertEquals("Positive", VhfSpecimens.valueText(result.value))
        // One report per case and kind: saving again replaces it.
        assertEquals(report.id, CholeraLabReports.reportId("enc1", CholeraLabReports.Kind.FINAL))
        assertNotEquals(report.id, CholeraLabReports.reportId("enc2", CholeraLabReports.Kind.FINAL))
        assertNotEquals(report.id, CholeraLabReports.reportId("enc1", CholeraLabReports.Kind.PRELIMINARY))

        val (_, culture) = CholeraLabReports.build(
            CholeraLabReports.Planned(
                CholeraLabReports.Kind.CULTURE, "V. cholerae isolated", isFinal = true,
                interpretation = VhfSpecimens.Result.POSITIVE,
            ),
            "p1", "enc1", "spec1",
        )
        assertEquals("POS", culture.interpretationFirstRep.codingFirstRep.code)
    }
}
