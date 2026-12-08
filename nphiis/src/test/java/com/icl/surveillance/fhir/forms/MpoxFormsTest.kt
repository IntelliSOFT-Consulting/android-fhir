package com.icl.surveillance.fhir.forms

import ca.uhn.fhir.context.FhirContext
import java.nio.file.Files
import java.nio.file.Path
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.Questionnaire
import org.hl7.fhir.r4.model.ValueSet
import com.google.gson.JsonParser
import com.icl.surveillance.models.QuestionnaireAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Mpox case investigation, contact follow-up and preparedness assessment forms. */
class MpoxFormsTest {

    private fun file(vararg parts: String): Path =
        listOf(Path.of("nphiis", "src", *parts), Path.of("src", *parts)).first { Files.exists(it) }

    private fun form(name: String): Questionnaire =
        FhirContext.forR4Cached().newJsonParser()
            .parseResource(Questionnaire::class.java, String(Files.readAllBytes(file("main", "assets", name))))

    private val case by lazy { form(FormFields.MpoxCase.FORM) }
    private val followUp by lazy { form(FormFields.MpoxCase.FOLLOW_UP_FORM) }
    private val preparedness by lazy { form(FormFields.MpoxPreparedness.FORM) }

    private fun items(list: List<Questionnaire.QuestionnaireItemComponent>): List<Questionnaire.QuestionnaireItemComponent> =
        list.flatMap { listOf(it) + items(it.item) }

    /** A question's answers: its answerOption, or its contained ValueSet's expansion (e.g. countries). */
    private fun optionsOf(form: Questionnaire, question: Questionnaire.QuestionnaireItemComponent): List<Coding> =
        if (question.hasAnswerValueSet()) {
            val valueSet = form.contained.filterIsInstance<ValueSet>()
                .single { it.idElement.idPart.removePrefix("#") == question.answerValueSet.removePrefix("#") }
            valueSet.expansion.contains.map { Coding(it.system, it.code, it.display) }
        } else question.answerOption.map { it.valueCoding }

    private fun assertConditionsNameEarlierAnswers(form: Questionnaire) {
        val all = items(form.item)
        assertEquals(all.size, all.map { it.linkId }.toSet().size)
        all.forEachIndexed { index, item ->
            if (item.type == Questionnaire.QuestionnaireItemType.CHOICE) assertTrue(item.linkId, optionsOf(form, item).isNotEmpty())
            item.enableWhen.filter { it.question != FormFields.ReportingSite.USER_ROLE }.forEach { condition ->
                val question = all.take(index).single { it.linkId == condition.question }
                assertTrue(item.linkId, optionsOf(form, question).any { it.equalsDeep(condition.answerCoding) })
            }
            if (item.enableWhen.size > 1) assertTrue(item.linkId, item.hasEnableBehavior())
        }
    }

    @Test
    fun `case form conditions name an answer of an earlier question`() {
        assertConditionsNameEarlierAnswers(case)
        assertConditionsNameEarlierAnswers(followUp)
        assertConditionsNameEarlierAnswers(preparedness)
    }

    @Test
    fun `case form has the linkIds the app uses`() {
        val ids = items(case.item).map { it.linkId }.toSet()
        (FormFields.MpoxCase.LIST_CODES + listOf(
            FormFields.ReportingSite.GROUP, FormFields.ReportingSite.USER_ROLE,
            *FormFields.ReportingSite.COUNTY_VARIANTS.toTypedArray(), *FormFields.ReportingSite.SUB_COUNTY_VARIANTS.toTypedArray(),
            FormFields.Person.FIRST_NAME, FormFields.Person.SURNAME, FormFields.Person.SEX, FormFields.Person.DATE_OF_BIRTH,
            FormFields.Residence.COUNTY, FormFields.Residence.SUB_COUNTY, FormFields.EVENT_DATE,
            FormFields.MpoxCase.INVESTIGATION_DATE, FormFields.MpoxCase.NATIONAL_ID, FormFields.MpoxCase.PHONE,
            FormFields.MpoxCase.NEXT_OF_KIN, FormFields.MpoxCase.NEXT_OF_KIN_PHONE, FormFields.MpoxCase.CONTACT_DATE,
            FormFields.MpoxCase.SAMPLE_COLLECTED, FormFields.MpoxCase.SAMPLE_TYPE, FormFields.MpoxCase.SAMPLE_TYPE_OTHER,
            FormFields.MpoxCase.COLLECTION_DATE, FormFields.MpoxCase.SENT_DATE, FormFields.MpoxCase.LAB_TESTS,
            FormFields.MpoxCase.LAB_TESTS_OTHER, FormFields.MpoxCase.OUTCOME,
        )).forEach { assertTrue("missing $it", it in ids) }
        val followUpIds = items(followUp.item).map { it.linkId }.toSet()
        listOf(FormFields.MpoxCase.FOLLOW_UP_DAY, FormFields.MpoxCase.FOLLOW_UP_DATE, FormFields.MpoxCase.FOLLOW_UP_SYMPTOMATIC)
            .forEach { assertTrue("missing $it", it in followUpIds) }
        val contact = items(case.item).single { it.linkId == FormFields.MpoxCase.CASE_TYPE }
        assertTrue(contact.answerOption.any { it.valueCoding.display == FormFields.MpoxCase.CASE_TYPE_CONTACT })
    }

    @Test
    fun `the case form sample becomes a specimen, as for VHF cases`() {
        fun answer(linkId: String, value: String) = QuestionnaireAnswer(linkId, "", value)
        val answers = listOf(
            answer(FormFields.MpoxCase.SAMPLE_COLLECTED, "Yes"),
            answer(FormFields.MpoxCase.SAMPLE_TYPE, "Other (specify)"),
            answer(FormFields.MpoxCase.SAMPLE_TYPE_OTHER, "Vesicle fluid"),
            answer(FormFields.MpoxCase.COLLECTION_DATE, "2026-12-01"),
            answer(FormFields.MpoxCase.SENT_DATE, "2026-12-02"),
            answer(FormFields.MpoxCase.LAB_TESTS, "Mpox-specific PCR, Other (specify)"),
            answer(FormFields.MpoxCase.LAB_TESTS_OTHER, "Culture"),
        )
        val sample = VhfSpecimens.samplesFromForm(FormFields.MpoxCase.FORM, answers).single()
        assertEquals("Vesicle fluid", sample.type)
        assertEquals("2026-12-01", sample.collected)
        assertEquals("2026-12-02", sample.sent)
        assertEquals(FormFields.MpoxCase.SAMPLE_TYPE, sample.sourceLinkId)
        assertEquals(listOf("${MpoxCases.TESTS_NOTE} Mpox-specific PCR, Culture"), sample.notes)

        val none = listOf(answer(FormFields.MpoxCase.SAMPLE_COLLECTED, "No"))
        assertTrue(VhfSpecimens.samplesFromForm(FormFields.MpoxCase.FORM, none).isEmpty())
    }

    @Test
    fun `the classification column falls back when no specimen has a result`() {
        assertEquals("Confirmed by lab", MpoxCases.classification("Confirmed by lab", "Suspected"))
        assertEquals("Pending Results", MpoxCases.classification(null, "Suspected"))
        assertEquals("Contact", MpoxCases.classification(null, "Contact"))
    }

    @Test
    fun `every preparedness dictionary field is in the form with its field name`() {
        val dictionary = JsonParser.parseString(
            String(Files.readAllBytes(file("test", "resources", "mpox", "preparedness-dictionary.json")))
        ).asJsonObject.getAsJsonArray("fields").map { it.asJsonObject }
        val byId = items(preparedness.item).associateBy { it.linkId }
        assertEquals(85, dictionary.size)
        dictionary.forEach { field ->
            val fieldName = field.get("fieldName").asString
            val item = requireNotNull(byId[field.get("linkId").asString]) { "missing $fieldName" }
            assertEquals(fieldName, item.codeFirstRep.code)
        }
        // Sections in dictionary order, after the assessment header.
        assertEquals(
            listOf("MPox Preparedness Assessment") + MpoxPreparedness.SECTIONS.keys,
            preparedness.item.map { it.text },
        )
    }

    @Test
    fun `scored questions are Yes, Partially or No in the right section`() {
        val pages = preparedness.item.associateBy { it.text }
        MpoxPreparedness.SECTIONS.forEach { (section, codes) ->
            val choices = items(pages.getValue(section).item).filter { it.type == Questionnaire.QuestionnaireItemType.CHOICE }
            assertEquals(section, choices.map { it.linkId }, codes)
            choices.forEach { item ->
                assertEquals(listOf("Yes", "Partially", "No"), item.answerOption.map { it.valueCoding.display })
            }
        }
    }

    @Test
    fun `readiness score counts answered questions only`() {
        assertNull(MpoxPreparedness.score(emptyMap()))
        val answers = mapOf("mpp-lab-1" to "Yes", "mpp-lab-2" to "Partially", "mpp-lab-3" to "No", "mpp-ipc-1" to "Yes")
        assertEquals(63, MpoxPreparedness.score(answers)) // 2.5 of 4
        assertEquals(mapOf("Laboratory" to 50, "IPC" to 100), MpoxPreparedness.sectionScores(answers))
        assertEquals("Readiness 63%", MpoxPreparedness.label(answers))
    }

    @Test
    fun `the four country questions share one contained country list`() {
        val countryQuestions = items(case.item).filter { it.hasAnswerValueSet() }
        assertEquals(4, countryQuestions.size)
        assertTrue(countryQuestions.all { it.answerValueSet == "#countries" && it.answerOption.isEmpty() })
        assertTrue(optionsOf(case, countryQuestions.first()).any { it.display == "Kenya" })
    }

    @Test
    fun `case slugs match the case types`() {
        assertEquals(CaseSlugs.MPOX_CASE, CaseTypes.MPOX_CASE.toCaseSlug())
        assertEquals(CaseSlugs.MPOX_PREPAREDNESS, CaseTypes.MPOX_PREPAREDNESS.toCaseSlug())
    }
}
