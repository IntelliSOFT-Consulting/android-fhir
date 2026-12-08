package com.icl.surveillance.fhir.forms

import ca.uhn.fhir.context.FhirContext
import com.icl.surveillance.models.QuestionnaireAnswer
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.hl7.fhir.r4.model.Questionnaire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Watch Log Tool (EOC module), PHEOC-SOP-CALL-001. */
class WatchLogFormTest {

    private val form: Questionnaire by lazy {
        val json = listOf(
            Path.of("nphiis", "src", "main", "assets", FormFields.WatchLog.FORM),
            Path.of("src", "main", "assets", FormFields.WatchLog.FORM),
        ).first { Files.exists(it) }.let { String(Files.readAllBytes(it)) }
        FhirContext.forR4Cached().newJsonParser().parseResource(Questionnaire::class.java, json)
    }

    private fun items(list: List<Questionnaire.QuestionnaireItemComponent>): List<Questionnaire.QuestionnaireItemComponent> =
        list.flatMap { listOf(it) + items(it.item) }

    private fun item(linkId: String) = items(form.item).single { it.linkId == linkId }

    private fun displays(linkId: String) = item(linkId).answerOption.map { it.valueCoding.display }

    @Test
    fun `sections run A to G and every linkId is used once`() {
        assertEquals(('A'..'G').map { it.toString() }, form.item.map { it.text.substringBefore(".") })
        val ids = items(form.item).map { it.linkId }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `form has the linkIds the app uses`() {
        val ids = items(form.item).map { it.linkId }.toSet()
        (FormFields.WatchLog.LIST_CODES + listOf(
            FormFields.Residence.COUNTY, FormFields.Residence.SUB_COUNTY,
            FormFields.WatchLog.TIME, FormFields.WatchLog.OFFICER, FormFields.WatchLog.CALLER_NAME_STATUS,
            FormFields.WatchLog.CALLER_NAME, FormFields.WatchLog.PHONE, FormFields.WatchLog.ACTION_TAKEN,
            FormFields.WatchLog.ESCALATED_AT, FormFields.WatchLog.FOLLOW_UP_OWNER, FormFields.WatchLog.FOLLOW_UP,
        )).forEach { assertTrue("missing $it", it in ids) }
    }

    @Test
    fun `conditions name an answer of an earlier question`() {
        val all = items(form.item)
        all.forEachIndexed { index, item ->
            item.enableWhen.forEach { condition ->
                val question = all.take(index).single { it.linkId == condition.question }
                assertTrue(item.linkId, question.answerOption.any { it.valueCoding.equalsDeep(condition.answerCoding) })
            }
        }
    }

    @Test
    fun `dropdowns hold the SOP values`() {
        assertEquals(8, displays(FormFields.WatchLog.STATUS).size)
        assertTrue("Closed - Not PHEOC Mandate" in displays(FormFields.WatchLog.STATUS))
        assertTrue(displays(FormFields.WatchLog.CALL_TYPE).containsAll(listOf("Emergency", "Inquiry", "Feedback", "Referral")))
        assertEquals(listOf("High", "Medium", "Low"), displays(FormFields.WatchLog.PRIORITY))
    }

    @Test
    fun `mandatory caller fields can be recorded as declined, never left blank`() {
        assertTrue(item(FormFields.WatchLog.CALLER_NAME_STATUS).required)
        assertTrue("Declined" in displays(FormFields.WatchLog.CALLER_NAME_STATUS))
        assertTrue(item(FormFields.WatchLog.CALLER_NAME).required)
        assertTrue(item(FormFields.WatchLog.SERIAL).readOnly)
    }

    @Test
    fun `open calls need a follow-up owner and time`() {
        listOf(FormFields.WatchLog.FOLLOW_UP_OWNER, FormFields.WatchLog.FOLLOW_UP).forEach { id ->
            val shownFor = item(id).enableWhen.map { it.answerCoding.display }
            assertTrue(id, item(id).required)
            assertEquals(displays(FormFields.WatchLog.STATUS).filter { it.startsWith("Open") }, shownFor)
        }
    }

    @Test
    fun `a page that would be empty is skipped as a whole`() {
        // Triage only for non-signals (a signal is always High); location not for a flash or wrong number.
        assertEquals(listOf("No"), item("wl-triage").enableWhen.map { it.answerCoding.display })
        assertEquals(2, item("wl-location").enableWhen.size)
        form.item.forEach { page ->
            // Every page has a question that shows whenever the page does.
            assertTrue(page.linkId, page.item.any { it.type != Questionnaire.QuestionnaireItemType.DISPLAY && !it.hasEnableWhen() })
        }
    }

    @Test
    fun `serials are numbered per device and day`() {
        val serial = WatchLogs.serial(LocalDate.of(2026, 11, 30), "a1b2", 7)
        assertEquals("PHEOC-20261130-A1B2-0007", serial)
        assertEquals(7, WatchLogs.numberOf(serial))
        assertNull(WatchLogs.numberOf("KEN-NRB-WLG-1"))
    }

    @Test
    fun `a signal is always high priority`() {
        assertEquals("High", WatchLogs.priorityOf("Yes", null))
        assertEquals("High", WatchLogs.priorityOf("Unsure", "Low"))
        assertEquals("Low", WatchLogs.priorityOf("No", "Low"))
        assertFalse(WatchLogs.isSignal("No"))
    }

    @Test
    fun `a record is named after the caller, else declined or unknown`() {
        val caller = WatchLogs.nameOf(listOf(QuestionnaireAnswer(FormFields.WatchLog.CALLER_NAME, "", "Jane Akinyi")))
        assertEquals("Akinyi", caller.family)
        assertEquals("Jane", caller.givenAsSingleString)
        val declined = WatchLogs.nameOf(listOf(QuestionnaireAnswer(FormFields.WatchLog.CALLER_NAME_STATUS, "", "Declined")))
        assertEquals("Declined Caller", "${declined.givenAsSingleString} ${declined.family}")
        assertEquals("Unknown Caller", WatchLogs.nameOf(emptyList()).let { "${it.givenAsSingleString} ${it.family}" })
    }

    @Test
    fun `case slug matches the case type`() {
        assertEquals(CaseSlugs.WATCH_LOG, CaseTypes.WATCH_LOG.toCaseSlug())
    }
}
