package com.icl.surveillance.fhir.forms

import ca.uhn.fhir.context.FhirContext
import com.icl.surveillance.models.QuestionnaireAnswer
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.hl7.fhir.r4.hapi.ctx.HapiWorkerContext
import org.hl7.fhir.r4.model.Base
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.DateType
import org.hl7.fhir.r4.model.Expression
import org.hl7.fhir.r4.model.Patient
import org.hl7.fhir.r4.model.Questionnaire
import org.hl7.fhir.r4.model.QuestionnaireResponse
import org.hl7.fhir.r4.model.Type
import org.hl7.fhir.r4.model.ValueSet
import org.hl7.fhir.r4.utils.FHIRPathEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Cholera case investigation (Outbreak Response Module). */
class CholeraFormTest {

    private fun file(vararg parts: String): Path =
        listOf(Path.of("nphiis", *parts), Path.of(parts.first(), *parts.drop(1).toTypedArray()))
            .first { Files.exists(it) }

    private val fhirContext = FhirContext.forR4Cached()

    private fun load(name: String): Questionnaire =
        fhirContext.newJsonParser().parseResource(
            Questionnaire::class.java,
            String(Files.readAllBytes(file("src", "main", "assets", name))),
        )

    /** The case investigation form (CIF). */
    private val form: Questionnaire by lazy { load(FormFields.CholeraCase.FORM) }
    private val labForm: Questionnaire by lazy { load(FormFields.CholeraCase.LAB_FORM) }
    private val outcomeForm: Questionnaire by lazy { load(FormFields.CholeraCase.OUTCOME_FORM) }
    private val forms by lazy { listOf(form, labForm, outcomeForm) }

    /** Data dictionary rows: Form Name and Field Name of each, in order. */
    private val dictionary: List<Pair<String, String>> by lazy {
        val lines = Files.readAllLines(file("docs", "data-dictionaries", "Data_Dictionary_Cholera_Outbreak.csv"))
        lines.drop(1).filter { it.isNotBlank() }.map { line ->
            val cells = csvCells(line)
            cells[1] to cells[3]
        }
    }

    /** Cells of a CSV line ("quoted, cells" and "" escapes). */
    private fun csvCells(line: String): List<String> {
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { cells += cell.toString(); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        cells += cell.toString()
        return cells
    }

    private fun items(list: List<Questionnaire.QuestionnaireItemComponent>): List<Questionnaire.QuestionnaireItemComponent> =
        list.flatMap { listOf(it) + items(it.item) }

    private val all by lazy { items(form.item) }

    private fun item(linkId: String) = all.single { it.linkId == linkId }

    private fun optionsOf(question: Questionnaire.QuestionnaireItemComponent, form: Questionnaire = this.form): List<Coding> =
        if (question.hasAnswerValueSet()) {
            form.contained.filterIsInstance<ValueSet>()
                .single { it.idElement.idPart.removePrefix("#") == question.answerValueSet.removePrefix("#") }
                .expansion.contains.map { Coding(it.system, it.code, it.display) }
        } else question.answerOption.map { it.valueCoding }

    @Test
    fun `CIF has one page per dictionary section, in dictionary order, then specimen collection`() {
        assertEquals("Cholera Case Investigation Form", form.title)
        val sections = dictionary.map { it.first }.distinct()
        assertEquals(14, sections.size)
        // Laboratory results are filled later (lab form): the CIF ends with specimen collection.
        val cifSections = sections.filter { it != "laboratory_information_cholera" && it != "laboratory" } + "laboratory"
        assertEquals(cifSections, form.item.map { it.codeFirstRep.code })
        // The first page is the reporting-site group every case form starts with.
        assertEquals(FormFields.ReportingSite.GROUP, form.item.first().linkId)
        assertEquals(cifSections.drop(1), form.item.drop(1).map { it.linkId })
    }

    @Test
    fun `lab results and outcome are separate forms filled later`() {
        assertEquals("Cholera Lab Information", labForm.title)
        assertEquals("Cholera Case Outcome", outcomeForm.title)
        val labIds = items(labForm.item).map { it.linkId }.toSet()
        val outcomeIds = items(outcomeForm.item).map { it.linkId }.toSet()
        FormFields.CholeraCase.LAB_CODES.forEach { assertTrue("lab form: $it", it in labIds) }
        FormFields.CholeraCase.LAB_REQUIRED.forEach { id -> assertTrue(id, items(labForm.item).single { it.linkId == id }.required) }
        FormFields.CholeraCase.OUTCOME_REQUIRED.forEach { id -> assertTrue(id, items(outcomeForm.item).single { it.linkId == id }.required) }
        // Each question is in one form only.
        val cifIds = all.map { it.linkId }.toSet()
        (labIds + outcomeIds).filter { it !in setOf("laboratory", "laboratory_information_cholera", "clinical_care_cholera") }
            .forEach { assertFalse("$it is also in the CIF", it in cifIds) }
        assertTrue(labIds.intersect(outcomeIds).isEmpty())
        // Specimen collection stays in the CIF.
        listOf(FormFields.CholeraCase.SAMPLE_COLLECTED, "specimen_id", "date_of_collection", "cholera_rdt_result")
            .forEach { assertTrue(it, it in cifIds) }
    }

    @Test
    fun `every dictionary field is asked once, under its Field Name`() {
        assertEquals(158, dictionary.size)
        val everyItem = forms.flatMap { items(it.item) }
        val codes = everyItem.filter { it.type != Questionnaire.QuestionnaireItemType.GROUP }
            .flatMap { q -> q.code.map { it.code } }.toSet()
        val linkIds = everyItem.map { it.linkId }.toSet()
        // Location questions shared with every case form keep the app's linkIds.
        val sharedLocations = setOf("reporting_county", "reporting_subcounty", "county", "subcounty", "ward")
        dictionary.forEach { (_, field) ->
            assertTrue("missing $field", field in codes)
            if (field !in sharedLocations) assertTrue("linkId $field", field in linkIds)
        }
        forms.forEach { f -> items(f.item).map { it.linkId }.let { assertEquals(it.size, it.toSet().size) } }
    }

    @Test
    fun `form has the linkIds the app uses, and they are required`() {
        val ids = all.map { it.linkId }.toSet()
        (FormFields.CholeraCase.LIST_CODES + FormFields.CholeraCase.REQUIRED + listOf(
            FormFields.ReportingSite.GROUP, FormFields.ReportingSite.USER_ROLE,
            *FormFields.ReportingSite.COUNTY_VARIANTS.toTypedArray(),
            *FormFields.ReportingSite.SUB_COUNTY_VARIANTS.toTypedArray(),
            FormFields.Residence.COUNTY, FormFields.Residence.SUB_COUNTY, FormFields.Residence.WARD,
            FormFields.CholeraCase.DATE_OF_BIRTH, FormFields.CholeraCase.NATIONAL_ID,
            FormFields.CholeraCase.ONSET_EPI_WEEK, FormFields.CholeraCase.HOUSEHOLD_CONTACT,
        )).forEach { assertTrue("missing $it", it in ids) }
        FormFields.CholeraCase.REQUIRED.forEach { assertTrue("$it is required", item(it).required) }
    }

    @Test
    fun `field types follow the dictionary`() {
        assertEquals(Questionnaire.QuestionnaireItemType.DATE, item("date_of_onset").type)
        assertEquals(Questionnaire.QuestionnaireItemType.TIME, item("time_of_onset").type)
        assertEquals(Questionnaire.QuestionnaireItemType.DISPLAY, item("title_residence").type)
        assertEquals(Questionnaire.QuestionnaireItemType.DECIMAL, item("iv_fluid_volume_litres").type)
        assertEquals(Questionnaire.QuestionnaireItemType.INTEGER, item("number_of_stools_24h").type)
        assertTrue(item("water_source").repeats)
        assertTrue(item("laboratory_tests").repeats)
        assertEquals(Questionnaire.QuestionnaireItemType.TEXT, items(labForm.item).single { it.linkId == "cholera_ast_results" }.type)
        assertTrue(item("principal_field").extension.any { it.url.endsWith("questionnaire-hidden") })
        // EPID and case number are the generated EPID number: not typed in.
        listOf("EPID", "case_number").forEach { linkId ->
            assertTrue(linkId, item(linkId).extension.any { it.url.endsWith("questionnaire-hidden") })
            assertFalse(linkId, item(linkId).required)
        }
        // One entry per household contact.
        val contacts = item(FormFields.CholeraCase.HOUSEHOLD_CONTACT)
        assertTrue(contacts.repeats)
        assertEquals(Questionnaire.QuestionnaireItemType.GROUP, contacts.type)
        assertEquals(9, contacts.item.size)
        // Disease is fixed to Cholera.
        val disease = item(FormFields.CholeraCase.DISEASE)
        assertTrue(disease.readOnly)
        assertEquals(listOf("Cholera"), disease.answerOption.filter { it.initialSelected }.map { it.valueCoding.display })
    }

    @Test
    fun `type of case is Suspected, Confirmed or Epidemiologically linked`() {
        assertEquals(
            listOf(
                FormFields.CholeraCase.CASE_TYPE_SUSPECTED, FormFields.CholeraCase.CASE_TYPE_CONFIRMED,
                FormFields.CholeraCase.CASE_TYPE_EPI_LINKED,
            ),
            item(FormFields.CholeraCase.CASE_TYPE).answerOption.map { it.valueCoding.display },
        )
    }

    @Test
    fun `conditions name an answer of an earlier question in the same form`() {
        forms.forEach { f ->
            val questions = items(f.item)
            questions.forEachIndexed { index, question ->
                if (question.type == Questionnaire.QuestionnaireItemType.CHOICE) {
                    assertTrue(question.linkId, optionsOf(question, f).isNotEmpty())
                }
                question.enableWhen.filter { it.question != FormFields.ReportingSite.USER_ROLE }.forEach { condition ->
                    val earlier = questions.take(index).single { it.linkId == condition.question }
                    if (condition.hasAnswerCoding()) {
                        assertTrue(question.linkId, optionsOf(earlier, f).any { it.equalsDeep(condition.answerCoding) })
                    }
                }
                if (question.enableWhen.size > 1) assertTrue(question.linkId, question.hasEnableBehavior())
            }
        }
        // Follow-up questions only show for the answer they follow.
        assertEquals("iv_fluids_given", item("iv_fluid_type").enableWhenFirstRep.question)
        assertEquals("Yes", item("iv_fluid_type").enableWhenFirstRep.answerCoding.display)
        assertEquals("location_of_investigation", item("location_of_investigation_other").enableWhenFirstRep.question)
        assertEquals("occupation", item("occupation_other").enableWhenFirstRep.question)
    }

    // ------------------------------------------------------------- calculations (FHIRPath)

    private val fhirPath by lazy {
        FHIRPathEngine(HapiWorkerContext(fhirContext, fhirContext.validationSupport)).apply {
            hostServices = HostServices
        }
    }

    private fun calculated(linkId: String): String =
        (item(linkId).getExtensionByUrl(CALCULATED).value as Expression).expression

    /** A response shaped like the SDK's: each answer nested under its groups, as in the form. */
    private fun response(vararg answers: Pair<String, Type>) = QuestionnaireResponse().apply {
        answers.forEach { (linkId, value) ->
            var items = item
            pathTo(linkId, form.item)!!.dropLast(1).forEach { group ->
                items = (items.firstOrNull { it.linkId == group } ?: QuestionnaireResponse.QuestionnaireResponseItemComponent()
                    .setLinkId(group).also(items::add)).item
            }
            items.add(QuestionnaireResponse.QuestionnaireResponseItemComponent().setLinkId(linkId).apply { addAnswer().value = value })
        }
    }

    private fun pathTo(linkId: String, items: List<Questionnaire.QuestionnaireItemComponent>): List<String>? =
        items.firstNotNullOfOrNull { q ->
            if (q.linkId == linkId) listOf(linkId) else pathTo(linkId, q.item)?.let { listOf(q.linkId) + it }
        }

    /** Evaluates [linkId]'s calculation as the SDK does: its item variables first, then the expression. */
    private fun evaluate(linkId: String, response: QuestionnaireResponse): List<Base> {
        val context = mutableMapOf<String, Base?>("qItem" to item(linkId))
        item(linkId).getExtensionsByUrl(VARIABLE).forEach {
            val variable = it.value as Expression
            context[variable.name] =
                fhirPath.evaluate(context, response, response, response, variable.expression).singleOrNull()
        }
        return fhirPath.evaluate(context, response, response, response, calculated(linkId))
    }

    @Test
    fun `calculations look each answer up once, so typing stays responsive`() {
        // The SDK recalculates every calculated item on every answer: searching the whole response
        // inside the calculation (dozens of times for the epi week) made the form freeze (ANR).
        val calculatedItems = forms.flatMap { items(it.item) }
            .filter { it.hasExtension(CALCULATED) }
        assertTrue(calculatedItems.isNotEmpty())
        calculatedItems.forEach { item ->
            val expression = (item.getExtensionByUrl(CALCULATED).value as Expression).expression
            assertFalse("${item.linkId} searches the response", expression.contains("descendants()"))
            item.getExtensionsByUrl(VARIABLE).forEach {
                val lookup = (it.value as Expression).expression
                assertFalse("${item.linkId}: ${(it.value as Expression).name} searches the response", lookup.contains("descendants()"))
            }
        }
    }

    @Test
    fun `onset epi week is the WHO epidemiological week of the date of onset`() {
        assertEquals(1, CholeraCases.epiWeek(LocalDate.of(2026, 1, 4)))
        assertEquals(53, CholeraCases.epiWeek(LocalDate.of(2026, 1, 3)))
        assertEquals(49, CholeraCases.epiWeek(LocalDate.of(2026, 12, 7)))
        val dates = (2015..2035).flatMap { year ->
            (0L..12L).map { LocalDate.of(year, 1, 1).plusDays(it) } +
                (0L..9L).map { LocalDate.of(year, 12, 22).plusDays(it) } +
                listOf(LocalDate.of(year, 3, 1), LocalDate.of(year, 6, 15), LocalDate.of(year, 2, 28))
        }
        dates.forEach { date ->
            val result = evaluate(FormFields.CholeraCase.ONSET_EPI_WEEK, response(FormFields.CholeraCase.ONSET_DATE to DateType(date.toString())))
            assertEquals(date.toString(), CholeraCases.epiWeek(date).toString(), result.single().primitiveValue())
        }
        assertTrue(evaluate(FormFields.CholeraCase.ONSET_EPI_WEEK, response()).isEmpty())
    }

    @Test
    fun `treatment plan comes from the level of hydration`() {
        listOf("No dehydration" to "Plan A", "Some dehydration" to "Plan B", "Severe dehydration" to "Plan C").forEach { (level, plan) ->
            val hydration = item(FormFields.CholeraCase.LEVEL_OF_HYDRATION).answerOption
                .single { it.valueCoding.display == level }.valueCoding
            val result = evaluate(FormFields.CholeraCase.TREATMENT_PLAN, response(FormFields.CholeraCase.LEVEL_OF_HYDRATION to hydration))
            assertEquals(level, plan, (result.single() as Coding).display)
            assertEquals(plan, CholeraCases.treatmentPlan(level))
        }
        assertTrue(evaluate(FormFields.CholeraCase.TREATMENT_PLAN, response()).isEmpty())
    }

    @Test
    fun `date of birth is picked when known, else the age is estimated`() {
        val known = item(FormFields.CholeraCase.DOB_KNOWN)
        assertEquals(listOf("Known", "Unknown"), known.answerOption.map { it.valueCoding.display })
        assertTrue(known.required)
        fun shownWhen(linkId: String) = item(linkId).enableWhen.single().let {
            assertEquals(FormFields.CholeraCase.DOB_KNOWN, it.question)
            it.answerCoding.display
        }
        assertEquals("Known", shownWhen(FormFields.CholeraCase.DATE_OF_BIRTH))
        assertEquals("Known", shownWhen("age_days"))
        assertEquals("Unknown", shownWhen(FormFields.CholeraCase.AGE_YEARS))
        assertEquals("Unknown", shownWhen("age_months"))
        assertEquals(Questionnaire.QuestionnaireItemType.INTEGER, item(FormFields.CholeraCase.AGE_YEARS).type)
        assertTrue(item(FormFields.CholeraCase.AGE_YEARS).required)
        assertTrue(item(FormFields.CholeraCase.DATE_OF_BIRTH).required)

        val dob = LocalDate.now().minusYears(30).minusMonths(4).minusDays(3)
        val answers = response(FormFields.CholeraCase.DATE_OF_BIRTH to DateType(dob.toString()))
        assertEquals(
            java.time.temporal.ChronoUnit.DAYS.between(dob, LocalDate.now()).toString(),
            evaluate("age_days", answers).single().primitiveValue(),
        )
        // The record's title uses the age from the date of birth, else the estimated age.
        val named = response(
            FormFields.CholeraCase.FAMILY_NAME to org.hl7.fhir.r4.model.StringType("Otieno"),
            FormFields.CholeraCase.GIVEN_NAMES to org.hl7.fhir.r4.model.StringType("Jane"),
            FormFields.CholeraCase.SEX to Coding(null, "female", "Female"),
            FormFields.CholeraCase.DATE_OF_BIRTH to DateType(dob.toString()),
            FormFields.CholeraCase.CASE_TYPE to Coding(null, "suspected", "Suspected"),
        )
        assertEquals("Otieno, Jane (Female, 30) - Suspected", evaluate("principal_field", named).single().primitiveValue())
        val estimated = response(
            FormFields.CholeraCase.FAMILY_NAME to org.hl7.fhir.r4.model.StringType("Otieno"),
            FormFields.CholeraCase.AGE_YEARS to org.hl7.fhir.r4.model.IntegerType(45),
        )
        assertTrue(evaluate("principal_field", estimated).single().primitiveValue().contains(", 45)"))
    }

    /** A calculated answer must be of its question's type, or the form crashes when it is shown. */
    @Test
    fun `calculated answers match their question types`() {
        val dob = LocalDate.now().minusYears(2)
        val hydration = item(FormFields.CholeraCase.LEVEL_OF_HYDRATION).answerOption.first().valueCoding
        val answers = response(
            FormFields.CholeraCase.DATE_OF_BIRTH to DateType(dob.toString()),
            FormFields.CholeraCase.ONSET_DATE to DateType(LocalDate.now().toString()),
            FormFields.CholeraCase.LEVEL_OF_HYDRATION to hydration,
            FormFields.CholeraCase.FAMILY_NAME to org.hl7.fhir.r4.model.StringType("Otieno"),
        )
        val calculated = all.filter { it.hasExtension(CALCULATED) }
        assertEquals(setOf("principal_field", "age_days", "onset_epi_week", "treatment_plan"), calculated.map { it.linkId }.toSet())
        calculated.forEach { question ->
            val value = evaluate(question.linkId, answers).single()
            val expected = when (question.type) {
                Questionnaire.QuestionnaireItemType.STRING -> org.hl7.fhir.r4.model.StringType::class
                Questionnaire.QuestionnaireItemType.INTEGER -> org.hl7.fhir.r4.model.IntegerType::class
                Questionnaire.QuestionnaireItemType.CHOICE -> Coding::class
                else -> error("${question.linkId}: ${question.type}")
            }
            assertTrue("${question.linkId}: ${value::class.simpleName}", expected.isInstance(value))
        }
    }

    // ------------------------------------------------------------- app rules

    @Test
    fun `a case is saved under its family and given names`() {
        val patient = Patient()
        CholeraCases.applyPatient(
            patient,
            listOf(
                QuestionnaireAnswer(FormFields.CholeraCase.FAMILY_NAME, "", "Otieno"),
                QuestionnaireAnswer(FormFields.CholeraCase.GIVEN_NAMES, "", "Jane Akinyi"),
                QuestionnaireAnswer(FormFields.CholeraCase.SEX, "", "Female"),
            ),
        )
        assertEquals("Otieno", patient.nameFirstRep.family)
        assertEquals("Jane Akinyi", patient.nameFirstRep.givenAsSingleString)
        assertEquals(org.hl7.fhir.r4.model.Enumerations.AdministrativeGender.FEMALE, patient.gender)
    }

    @Test
    fun `list shows the latest lab result and the classification`() {
        assertEquals("Pending", CholeraCases.labResult(null, "", null))
        assertEquals("Positive O1", CholeraCases.labResult("Pending", null, "Positive O1"))
        assertEquals("Negative", CholeraCases.labResult("Negative", "Positive", "Positive O1"))
        assertEquals("Suspected", CholeraCases.classification(null, "Suspected"))
        assertEquals("Confirmed", CholeraCases.classification("Confirmed", "Suspected"))
        assertFalse(CholeraCases.classification(null, null).isBlank())
    }

    @Test
    fun `case slug matches the case type, and the case is listed`() {
        assertEquals(CaseSlugs.CHOLERA_CASE, CaseTypes.CHOLERA_CASE.toCaseSlug())
        assertTrue(CaseTypes.CHOLERA_CASE in CaseTypes.CASE_LISTED)
    }

    private object HostServices : FHIRPathEngine.IEvaluationContext {
        override fun resolveConstant(appContext: Any?, name: String?, beforeContext: Boolean): List<Base> =
            ((appContext as? Map<*, *>)?.get(name) as? Base)?.let(::listOf) ?: emptyList()

        override fun resolveConstantType(appContext: Any?, name: String?) = throw UnsupportedOperationException()
        override fun log(argument: String?, focus: MutableList<Base>?) = false
        override fun resolveFunction(functionName: String?) = null
        override fun checkFunction(
            appContext: Any?,
            functionName: String?,
            parameters: MutableList<org.hl7.fhir.r4.model.TypeDetails>?,
        ) = throw UnsupportedOperationException()

        override fun executeFunction(
            appContext: Any?,
            focus: MutableList<Base>?,
            functionName: String?,
            parameters: MutableList<MutableList<Base>>?,
        ) = throw UnsupportedOperationException()

        override fun resolveReference(appContext: Any?, url: String?, refContext: Base?) = throw UnsupportedOperationException()
        override fun conformsToProfile(appContext: Any?, item: Base?, url: String?) = throw UnsupportedOperationException()
        override fun resolveValueSet(appContext: Any?, url: String?) = throw UnsupportedOperationException()
    }

    private companion object {
        const val CALCULATED = "http://hl7.org/fhir/uv/sdc/StructureDefinition/sdc-questionnaire-calculatedExpression"
        const val VARIABLE = "http://hl7.org/fhir/StructureDefinition/variable"
    }
}
