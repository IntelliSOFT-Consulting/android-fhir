package com.icl.surveillance.fhir.forms

import ca.uhn.fhir.context.FhirContext
import org.hl7.fhir.r4.model.DiagnosticReport
import org.hl7.fhir.r4.model.Observation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lab reports a screen save builds must be accepted by the server and by the local index.
 *
 * The server renders each DiagnosticReport's narrative with HAPI's template, which for R4 reads
 * `interpretation.coding[0].display` on the interpretation list whenever an interpretation has a
 * coded display but no text, and so rejects the whole upload with HTTP 500 (HAPI-2223). Every
 * interpretation must therefore carry a text. An empty dateTime (a DateTimeType with no value)
 * crashes the local index on save, so none may be emitted.
 */
class CholeraLabReportsUploadSafetyTest {

    private val f = FormFields.CholeraCase
    private val parser = FhirContext.forR4Cached().newJsonParser()

    /** Answer combinations a user can save on the CIF and lab results screens. */
    private val scenarios: List<Pair<Map<String, String>, Map<String, String>>> = run {
        val rdts = listOf(null, "Positive O1", "Positive O139", "Positive O1 & O139", "Negative", "Invalid")
        val cultures = listOf(null, "Pending", "V. cholerae isolated", "Not isolated", "Contaminated")
        val results = listOf(null, "Positive", "Negative", "Pending", "Inconclusive")
        val dates = listOf(null, "", "  ", "2026-12-04", "not a date")
        buildList {
            rdts.forEach { rdt ->
                cultures.forEach { culture ->
                    results.forEach { result ->
                        dates.forEach { date ->
                            val cif = listOfNotNull(rdt?.let { f.RDT_RESULT to it }).toMap()
                            val lab = listOfNotNull(
                                culture?.let { f.CULTURE_RESULT to it },
                                culture?.let { f.SEROGROUP to "O1" },
                                culture?.let { f.SEROTYPE to "Inaba" },
                                result?.let { f.PRELIMINARY_RESULT to it },
                                result?.let { f.FINAL_RESULT to it },
                                date?.let { f.PRELIMINARY_DATE to it },
                                date?.let { f.FINAL_DATE to it },
                            ).toMap()
                            add(cif to lab)
                        }
                    }
                }
            }
        }
    }

    private fun built(): List<Pair<DiagnosticReport, Observation>> = scenarios.flatMap { (cif, lab) ->
        CholeraLabReports.plan(cif::get, lab::get).values.filterNotNull().map { planned ->
            CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        }
    }

    @Test
    fun everyResultInterpretationHasCodeAndText() {
        val pairs = built()
        assertTrue("scenarios should produce reports", pairs.size > 100)
        pairs.forEach { (report, result) ->
            val label = "${report.code.text}: ${result.valueStringType.value}"
            assertFalse("$label has no interpretation", result.interpretation.isEmpty())
            result.interpretation.forEach { concept ->
                assertTrue("$label interpretation has no text", concept.hasText() && concept.text.isNotBlank())
                val coding = concept.codingFirstRep
                assertTrue("$label interpretation has no code", coding.hasCode())
                assertTrue("$label interpretation has no display", coding.hasDisplay())
            }
            // The report points at the result it was built with.
            assertEquals("Observation/${result.id}", report.resultFirstRep.reference)
        }
    }

    @Test
    fun noEmptyDates() {
        built().forEach { (report, result) ->
            listOf(report, result).forEach { resource ->
                val json = parser.encodeResourceToString(resource)
                // Round trip: what is stored and uploaded is what was built.
                val back = parser.parseResource(json)
                assertEquals(json, parser.encodeResourceToString(back))
                assertFalse("empty date in $json", json.contains("\"effectiveDateTime\":\"\""))
            }
            if (report.hasEffective()) assertNotNull(report.effectiveDateTimeType.value)
            if (result.hasEffective()) assertNotNull(result.effectiveDateTimeType.value)
            assertNotNull(report.issued)
            assertNotNull(result.issued)
        }
    }

    @Test
    fun badOrBlankDateIsLeftOut() {
        listOf("", "  ", "not a date").forEach { date ->
            val plan = CholeraLabReports.plan({ null }, mapOf(f.FINAL_RESULT to "Positive", f.FINAL_DATE to date)::get)
            val (report, result) = CholeraLabReports.build(plan[CholeraLabReports.Kind.FINAL]!!, "p1", "enc1", "spec1")
            assertFalse("'$date' on report", report.hasEffective())
            assertFalse("'$date' on result", result.hasEffective())
        }
    }

    @Test
    fun comparingAnEditLeavesTheResourcesUntouched() {
        // Editing a saved lab form compares the rebuilt pair with the stored one; the comparison
        // must not add empty elements (a HAPI getter such as getEffectiveDateTimeType() does).
        val planned = CholeraLabReports.Planned(CholeraLabReports.Kind.RDT, "Positive O1", isFinal = false)
        val (oldReport, oldResult) = CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        val (newReport, newResult) = CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        val before = listOf(oldReport, oldResult, newReport, newResult).map { parser.encodeResourceToString(it) }
        assertTrue(CholeraLabReports.sameContent(oldReport, oldResult, newReport, newResult))
        val after = listOf(oldReport, oldResult, newReport, newResult).map { parser.encodeResourceToString(it) }
        assertEquals(before, after)
        listOf(oldReport, newReport).forEach { assertFalse(it.hasEffective()) }
        listOf(oldResult, newResult).forEach { assertFalse(it.hasEffective()) }
    }

    @Test
    fun aResultStoredWithoutTextIsRebuilt() {
        // Results saved before this fix had a coded interpretation and no text. Saving the form
        // again must see them as changed, so the fixed version replaces them and uploads.
        val planned = CholeraLabReports.Planned(
            CholeraLabReports.Kind.CULTURE, "V. cholerae isolated", isFinal = true,
            interpretation = VhfSpecimens.Result.POSITIVE,
        )
        val (oldReport, oldResult) = CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        oldResult.interpretation.forEach { it.text = null }
        val (newReport, newResult) = CholeraLabReports.build(planned, "p1", "enc1", "spec1")
        assertFalse(CholeraLabReports.sameContent(oldReport, oldResult, newReport, newResult))
    }
}
