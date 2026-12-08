package com.icl.surveillance.viewmodels

import com.icl.surveillance.fhir.FhirConformance
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import ca.uhn.fhir.context.FhirContext
import ca.uhn.fhir.context.FhirVersionEnum
import com.google.android.fhir.FhirEngine
import com.google.android.fhir.get
import com.google.android.fhir.search.search
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.CaseResponse
import com.icl.surveillance.fhir.forms.ContactGroups
import com.icl.surveillance.fhir.forms.FormPrefill
import com.icl.surveillance.fhir.forms.LocalWins
import com.icl.surveillance.fhir.forms.VhfCaseOutcome
import com.icl.surveillance.fhir.forms.VhfSourceCases
import com.icl.surveillance.fhir.forms.VhfSpecimens
import com.icl.surveillance.ui.patients.custom.VhfContactActions.PREF_CONVERT_TO_SUSPECTED
import com.icl.surveillance.fhir.forms.FormFields
import com.icl.surveillance.fhir.forms.PatientMapper
import com.icl.surveillance.fhir.forms.answerOf
import com.icl.surveillance.models.QuestionnaireAnswer
import com.icl.surveillance.utils.FormatterClass
import com.icl.surveillance.utils.QuestionnaireHelper
import com.icl.surveillance.utils.readFileFromAssets
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hl7.fhir.r4.model.BooleanType
import org.hl7.fhir.r4.model.Coding
import org.hl7.fhir.r4.model.DateTimeType
import org.hl7.fhir.r4.model.DateType
import org.hl7.fhir.r4.model.DecimalType
import org.hl7.fhir.r4.model.HumanName
import org.hl7.fhir.r4.model.IntegerType
import org.hl7.fhir.r4.model.Observation
import org.hl7.fhir.r4.model.Patient
import org.hl7.fhir.r4.model.Questionnaire
import org.hl7.fhir.r4.model.QuestionnaireResponse
import org.hl7.fhir.r4.model.Reference
import org.hl7.fhir.r4.model.ResourceType
import org.hl7.fhir.r4.model.StringType
import org.json.JSONObject
import timber.log.Timber


class EditSupervisorChecklistViewModel(
    application: Application,
    private val questionnaireId: String,
    private val questionnaire: String
) :
    AndroidViewModel(application) {
    private val fhirEngine: FhirEngine by lazy {
        FhirApplication.fhirEngine(application.applicationContext)
    }
    private val formatter = FormatterClass()
    private val backgroundProcessingScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineName("BackgroundProcessing")
    )
    val liveEditData = liveData { emit(prepareEditRecord()) }

    /** The response being edited ("resourceId" may still hold the patient id; see [resolveResponse]). */
    private var responseId: String = questionnaireId

    private suspend fun prepareEditRecord(): Pair<String, String> {
        val questionnaireResponse = resolveResponse()

        // Read the original Questionnaire from assets
        val questionnaireJson =
            getApplication<Application>()
                .readFileFromAssets(questionnaire)
                .trimIndent()

        // Parse the Questionnaire
        val parser = FhirContext.forCached(FhirVersionEnum.R4).newJsonParser()
        val questionnaire =
            parser.parseResource(Questionnaire::class.java, questionnaireJson) as Questionnaire

        // "Convert to case": the contact's record opens with Type of case = Suspected.
        val app = getApplication<Application>()
        if (formatter.getSharedPref(PREF_CONVERT_TO_SUSPECTED, app) == "true") {
            formatter.deleteSharedPref(PREF_CONVERT_TO_SUSPECTED, app)
            if (this.questionnaire == FormFields.Vhf.CASE_FORM) {
                FormPrefill.applyTo(
                    questionnaire, questionnaireResponse,
                    mapOf(
                        FormFields.Vhf.CASE_TYPE to FormFields.Vhf.CASE_TYPE_SUSPECTED_CODE,
                        // The case investigation starts now (the contact form held the listing date).
                        FormFields.Vhf.INVESTIGATION_DATE to java.time.LocalDate.now().toString(),
                    ),
                    overwrite = true,
                )
                // Clinical information starts with what the follow up recorded (empty answers only).
                runCatching { symptomsFromFollowUp(questionnaire, questionnaireResponse) }
                    .onSuccess { FormPrefill.applyTo(questionnaire, questionnaireResponse, it) }
                    .onFailure { Timber.w(it, "Could not carry the follow-up symptoms over") }
            }
        }

        // VHF records saved before the identification type existed: their number was a national ID.
        if (this.questionnaire == FormFields.Vhf.CASE_FORM) {
            val answered = { linkId: String ->
                questionnaireResponse.item.flatMap { listOf(it) + it.item }
                    .any { it.linkId == linkId && it.hasAnswer() }
            }
            if (answered(FormFields.Vhf.NATIONAL_ID) && !answered(FormFields.Vhf.ID_TYPE) &&
                !answered(FormFields.Vhf.ID_TYPE_MINOR)
            ) {
                FormPrefill.applyTo(
                    questionnaire, questionnaireResponse,
                    mapOf(FormFields.Vhf.ID_TYPE to FormFields.Vhf.ID_TYPE_NATIONAL_ID_CODE),
                )
            }
        }

        // Questions changed from a date to a date and time keep their saved date.
        // Alert log reorganised as the Alert Reporting Form: answers saved before sit in other
        // groups; put them where the form now has them (else the form refuses the record).
        if (this.questionnaire == FormFields.AlertLog.BACKUP_FORM) {
            regroupToForm(questionnaire, questionnaireResponse)
        }
        // VHF: the source case is picked from a list; a typed EPID number saved before stays linked.
        val savedSourceEpids = if (FormFields.Vhf.isRegistrationForm(this.questionnaire)) {
            VhfSourceCases.toChoiceAnswers(questionnaireResponse)
        } else {
            emptyList()
        }
        FormPrefill.upgradeDateAnswers(questionnaire, questionnaireResponse)
        // Questions changed from typed text to a list (e.g. travel origin country).
        FormPrefill.upgradeTextToChoiceAnswers(questionnaire, questionnaireResponse)
        // Saved answers the form would refuse (crash on) are fitted to it first.
        runCatching {
            com.icl.surveillance.fhir.forms.FormResponseFit.fit(questionnaire, questionnaireResponse, "Edit ${this.questionnaire}")
        }.onFailure { Timber.tag(com.icl.surveillance.fhir.forms.FormResponseFit.TAG).e(it, "Could not check the saved answers") }

        // Convert the existing QuestionnaireResponse to JSON string
        val questionnaireResponseJson = parser.encodeResourceToString(questionnaireResponse)

        // VHF: offer the cases on this device as choices for "Contact Link to Case".
        if (FormFields.Vhf.isRegistrationForm(this.questionnaire)) {
            val patientId = questionnaireResponse.subject?.referenceElement?.idPart
            val training = runCatching { com.icl.surveillance.fhir.forms.VhfTraining.isTraining(fhirEngine.get<Patient>(patientId!!)) }.getOrNull()
            val options = runCatching { VhfSourceCases.options(fhirEngine, excludePatientId = patientId, training = training) }
                .getOrDefault(emptyList())
            return VhfSourceCases.withOptions(questionnaireJson, options, keep = savedSourceEpids) to questionnaireResponseJson
        }


        return questionnaireJson to questionnaireResponseJson
    }


    /**
     * Symptoms of the contact's first symptomatic follow up, as case-form answers: the symptoms,
     * bleeding site / other symptoms, and the follow-up date as the onset dates.
     */
    private suspend fun symptomsFromFollowUp(
        questionnaire: Questionnaire,
        response: QuestionnaireResponse,
    ): Map<String, String> {
        val patientId = response.subject?.referenceElement?.idPart ?: return emptyMap()
        val encounterId = response.encounter?.referenceElement?.idPart
            ?: formatter.getSharedPref("encounterId", getApplication())
            ?: return emptyMap()
        val visit = com.icl.surveillance.fhir.forms.VhfContactTracker
            .load(fhirEngine, patientId, encounterId)?.firstSymptomaticVisit ?: return emptyMap()
        val symptomQuestion = findQuestion(questionnaire.item, FormFields.Vhf.SYMPTOMS) ?: return emptyMap()
        val ticked = visit.symptoms.split(",").map { it.trim() }.filter { it.isNotEmpty() } +
            // A temperature of 38 °C or more at the follow up is fever, even if not ticked.
            listOfNotNull("fever".takeIf {
                visit.temperatures.any { t -> t >= FormFields.Vhf.FEVER_THRESHOLD_C }
            })
        val codes = ticked.filterNot { it.equals("None", ignoreCase = true) }.mapNotNull { shown ->
            symptomQuestion.answerOption.firstOrNull { option ->
                option.hasValueCoding() &&
                    (option.valueCoding.display.equals(shown, ignoreCase = true) ||
                        option.valueCoding.code.equals(shown, ignoreCase = true))
            }?.valueCoding?.code
        }
        val onset = visit.date?.toString()
        return buildMap {
            if (codes.isNotEmpty()) put(FormFields.Vhf.SYMPTOMS, FormPrefill.multi(codes.distinct()))
            visit.bleedingSite.takeIf { it.isNotBlank() }?.let { put(FormFields.Vhf.BLEEDING_SITE, it) }
            visit.otherSymptoms.takeIf { it.isNotBlank() }?.let { put(FormFields.Vhf.SYMPTOMS_OTHER, it) }
            if (onset != null && codes.isNotEmpty()) {
                put(FormFields.Vhf.ONSET_DATE, onset)
                codes.distinct().forEach { code -> put("vhf-onset-$code", onset) }
            }
        }
    }

    private fun findQuestion(
        items: List<Questionnaire.QuestionnaireItemComponent>,
        linkId: String,
    ): Questionnaire.QuestionnaireItemComponent? {
        for (item in items) {
            if (item.linkId == linkId) return item
            findQuestion(item.item, linkId)?.let { return it }
        }
        return null
    }

    /**
     * The response to edit: "resourceId" normally holds the case's QuestionnaireResponse id, but
     * when the screen is opened before the summary has looked it up it still holds the patient id;
     * then the patient's case response is used. A blank response is returned if neither exists.
     */
    private suspend fun resolveResponse(): QuestionnaireResponse {
        runCatching { fhirEngine.get<QuestionnaireResponse>(questionnaireId) }.getOrNull()
            ?.let { return it }
        val encounterId = formatter.getSharedPref("encounterId", getApplication())
        val caseResponse = CaseResponse.find(fhirEngine, questionnaireId, encounterId)
        if (caseResponse != null) {
            responseId = caseResponse.idElement.idPart
            return caseResponse
        }
        Timber.w("No QuestionnaireResponse found for %s", questionnaireId)
        return QuestionnaireResponse()
    }

    val isResourcesSaved = MutableLiveData<Boolean>()

    /**
     * Saves the edited response over the original, keeping the original's links (patient,
     * encounter, facility tags, author), then refreshes the case extracted from it.
     */
    fun updatePatient(
        context: Context,
        questionnaireResponse: QuestionnaireResponse,
        questionnaire: String?,
        questionnaireResponseString: String
    ) {
        viewModelScope.launch {
            val saved = saveEdit(questionnaireResponse, questionnaire, questionnaireResponseString)
            isResourcesSaved.value = saved != null
            if (saved != null && saved.isCaseForm && questionnaire != null) {
                startBackgroundProcessing(
                    saved.original, questionnaireResponse, saved.responseString, questionnaire,
                    answersDone = saved.answersDone,
                )
            }
        }
    }

    /**
     * As [updatePatient], but returns once everything is saved, the background steps (patient,
     * source case link, specimen, outcome copy) included. For the VHF workflow simulator.
     */
    suspend fun updatePatientAndWait(
        questionnaireResponse: QuestionnaireResponse,
        questionnaire: String,
        questionnaireResponseString: String,
    ): Boolean {
        val saved = saveEdit(questionnaireResponse, questionnaire, questionnaireResponseString) ?: return false
        if (saved.isCaseForm) {
            processEdit(saved.original, questionnaireResponse, saved.responseString, questionnaire, saved.answersDone)
        }
        return true
    }

    private class SavedEdit(
        val original: QuestionnaireResponse,
        val responseString: String,
        val isCaseForm: Boolean,
        val answersDone: Boolean,
    )

    /** Saves the edited response and, for VHF registration forms, its answers; null if not found. */
    private suspend fun saveEdit(
        questionnaireResponse: QuestionnaireResponse,
        questionnaire: String?,
        questionnaireResponseString: String,
    ): SavedEdit? {
            val original = runCatching { fhirEngine.get<QuestionnaireResponse>(responseId) }.getOrNull()
            if (original == null) {
                // Nothing to update (the record could not be found); never create a stray response.
                return null
            }
            questionnaireResponse.id = responseId
            keepRecordLinks(from = original, to = questionnaireResponse)
            // Location answers are named by the Location picked (not a copied-in display).
            val renamed = runCatching {
                com.icl.surveillance.fhir.forms.LocationDisplays.fix(fhirEngine, questionnaireResponse)
            }.getOrDefault(0)
            val responseString = if (renamed > 0) {
                FhirContext.forCached(FhirVersionEnum.R4).newJsonParser().encodeResourceToString(questionnaireResponse)
            } else questionnaireResponseString
            // VHF: the form it is now saved with (e.g. a contact converted in the case form).
            com.icl.surveillance.fhir.forms.VhfForms.stamp(questionnaireResponse, questionnaire)
            // Full replacement, not a PATCH: a JSON diff of an edited response (pages shown or
            // hidden, items reordered) can name paths the server copy lacks -> HTTP 400 HAPI-1272.
            LocalWins.save(fhirEngine, questionnaireResponse)

            // Case forms (response linked to a patient): update the patient and stored answers.
            val isCaseForm = original.subject?.referenceElement?.resourceType == "Patient"
            // VHF: the stored answers decide the lists and the summary tabs (e.g. a contact just
            // converted to a suspected case), so they are updated before the screen closes.
            val answersFirst = isCaseForm && FormFields.Vhf.isRegistrationForm(questionnaire)
            if (answersFirst) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val patientId = original.subject.referenceElement.idPart ?: return@runCatching
                        updateAnswerObservations(
                            original, patientId,
                            extractStructuredAnswers(questionnaireResponse, responseString),
                            questionnaire!!,
                        )
                        // Converted contact: its follow up as a contact ends today.
                        if (caseTypeOf(original).equals(FormFields.Vhf.CASE_TYPE_CONTACT, ignoreCase = true) &&
                            !caseTypeOf(questionnaireResponse).equals(FormFields.Vhf.CASE_TYPE_CONTACT, ignoreCase = true)
                        ) {
                            com.icl.surveillance.fhir.forms.ContactGroups.closeMember(
                                fhirEngine, patientId, java.time.LocalDate.now()
                            )
                        }
                    }.onFailure { Timber.e(it, "Failed to update the answers after editing %s", questionnaire) }
                }
            }
            return SavedEdit(original, responseString, isCaseForm, answersFirst)
    }

    /** The questionnaire screen returns a bare response: carry over what links it to the case. */
    private fun keepRecordLinks(from: QuestionnaireResponse, to: QuestionnaireResponse) {
        to.subject = from.subject
        to.encounter = from.encounter
        to.author = from.author
        if (from.hasAuthored()) to.authored = from.authored
        if (from.hasQuestionnaire()) to.questionnaire = from.questionnaire
        if (!to.hasIdentifier() && from.hasIdentifier()) to.identifier = from.identifier
        to.status = from.status
        to.meta.tag = from.meta.tag.mapTo(ArrayList()) { it.copy() }
        to.extension = from.extension.mapTo(ArrayList()) { it.copy() }
    }

    private fun generateUuid(): String {
        return UUID.randomUUID().toString()
    }

    private fun startBackgroundProcessing(
        original: QuestionnaireResponse,
        edited: QuestionnaireResponse,
        editedJson: String,
        questionnaire: String,
        answersDone: Boolean = false,
    ) {
        backgroundProcessingScope.launch { processEdit(original, edited, editedJson, questionnaire, answersDone) }
    }

    private suspend fun processEdit(
        original: QuestionnaireResponse,
        edited: QuestionnaireResponse,
        editedJson: String,
        questionnaire: String,
        answersDone: Boolean,
    ) {
            val patientId = original.subject.referenceElement.idPart ?: return
            val answers = extractStructuredAnswers(edited, editedJson)
            // The answers shown on the case summary come first; each step runs on its own so a
            // failure in one (e.g. the patient's name) cannot leave the summary out of date.
            if (!answersDone) {
                runCatching { updateAnswerObservations(original, patientId, answers, questionnaire) }
                    .onFailure { Timber.e(it, "Failed to update the answers after editing %s", questionnaire) }
            }
            runCatching { updatePatientDetails(patientId, answers, questionnaire) }
                .onFailure { Timber.e(it, "Failed to update the patient after editing %s", questionnaire) }
            if (FormFields.Vhf.isRegistrationForm(questionnaire)) {
                runCatching { linkVhfSourceCase(patientId, answers) }
                    .onFailure { Timber.e(it, "Failed to link the source case after editing") }
            }
            if (questionnaire == FormFields.Vhf.CASE_OUTCOME_FORM) {
                // An edited outcome record: copy it onto its case (the Encounter it is partOf).
                runCatching {
                    val recordId = original.encounter?.referenceElement?.idPart ?: return@runCatching
                    val caseEncounterId = fhirEngine.get<org.hl7.fhir.r4.model.Encounter>(recordId)
                        .partOf?.referenceElement?.idPart ?: return@runCatching
                    VhfCaseOutcome.applyToCase(
                        fhirEngine,
                        getApplication<Application>().readFileFromAssets(FormFields.Vhf.CASE_FORM),
                        patientId, caseEncounterId, edited, answers,
                    )
                }.onFailure { Timber.e(it, "Failed to copy the edited outcome onto the case") }
            }
            if (questionnaire in SPECIMEN_FORMS) {
                // The form's specimen section: create (or update) its Specimens.
                runCatching {
                    val encounterId = original.encounter?.referenceElement?.idPart
                    val template = encounterId?.let { id ->
                        fhirEngine.search<Observation> {
                            filter(Observation.ENCOUNTER, { value = "Encounter/$id" })
                        }.firstOrNull()?.resource
                    }
                    VhfSpecimens.syncFromCaseForm(
                        getApplication<Application>(), fhirEngine, patientId, encounterId, answers, template,
                        questionnaire,
                    )
                }.onFailure { Timber.e(it, "Failed to update the specimen after editing") }
            }
            if (questionnaire == FormFields.CholeraCase.FORM || questionnaire == FormFields.CholeraCase.LAB_FORM) {
                // Cholera: the RDT and lab results as reports on the case's specimen (as for VHF).
                runCatching {
                    val recordId = original.encounter?.referenceElement?.idPart ?: return@runCatching
                    val caseEncounterId = if (questionnaire == FormFields.CholeraCase.FORM) recordId
                        else fhirEngine.get<org.hl7.fhir.r4.model.Encounter>(recordId)
                            .partOf?.referenceElement?.idPart ?: return@runCatching
                    com.icl.surveillance.fhir.forms.CholeraLabReports.sync(fhirEngine, patientId, caseEncounterId)
                }.onFailure { Timber.e(it, "Failed to update the cholera lab reports after editing") }
            }
    }

    /**
     * Rebuilds [response]'s items in [questionnaire]'s group structure, each answer moved to
     * where its question now is (by linkId). Answers to questions no longer in the form are kept
     * out of the edit (their saved observations stay).
     */
    private fun regroupToForm(questionnaire: Questionnaire, response: QuestionnaireResponse) {
        val answers = HashMap<String, QuestionnaireResponse.QuestionnaireResponseItemComponent>()
        fun collect(items: List<QuestionnaireResponse.QuestionnaireResponseItemComponent>) {
            items.forEach { item ->
                if (item.hasAnswer()) answers.putIfAbsent(item.linkId, item)
                collect(item.item)
                item.answer.forEach { collect(it.item) }
            }
        }
        collect(response.item)
        fun build(items: List<Questionnaire.QuestionnaireItemComponent>):
            List<QuestionnaireResponse.QuestionnaireResponseItemComponent> =
            items.mapNotNull { q ->
                if (q.type == Questionnaire.QuestionnaireItemType.GROUP) {
                    val children = build(q.item)
                    if (children.isEmpty()) null
                    else QuestionnaireResponse.QuestionnaireResponseItemComponent().setLinkId(q.linkId)
                        .setText(q.text).also { it.item = children.toMutableList() }
                } else {
                    answers[q.linkId]?.let { saved ->
                        QuestionnaireResponse.QuestionnaireResponseItemComponent().setLinkId(q.linkId)
                            .setText(q.text).also { item ->
                                item.answer = saved.answer.map { a ->
                                    QuestionnaireResponse.QuestionnaireResponseItemAnswerComponent().setValue(a.value)
                                }.toMutableList()
                            }
                    }
                }
            }
        response.item = build(questionnaire.item).toMutableList()
    }

    /** "Type of case" code saved in [response] (e.g. "contact"), or empty. */
    private fun caseTypeOf(response: QuestionnaireResponse): String {
        fun find(items: List<QuestionnaireResponse.QuestionnaireResponseItemComponent>): String? =
            items.firstNotNullOfOrNull { item ->
                if (item.linkId == FormFields.Vhf.CASE_TYPE) {
                    (item.answerFirstRep.value as? org.hl7.fhir.r4.model.Coding)?.code
                } else find(item.item) ?: item.answer.firstNotNullOfOrNull { find(it.item) }
            }
        return find(response.item).orEmpty()
    }

    /** A VHF contact named its source case by EPID number: add it to that case's contact Group. */
    private suspend fun linkVhfSourceCase(patientId: String, answers: List<QuestionnaireAnswer>) {
        val epid = VhfSourceCases.epidFrom(answers.answerOf(FormFields.Vhf.SOURCE_CASE_EPID)) ?: return
        val source = VhfSourceCases.findByEpid(fhirEngine, epid) ?: return
        val sourceId = source.idElement.idPart
        if (sourceId == patientId) return
        ContactGroups.addMember(
            fhirEngine, sourceId, patientId,
            com.icl.surveillance.fhir.forms.VhfContactTracker.parseDate(answers.answerOf(FormFields.Vhf.CONTACT_DATE)),
        )
        // Re-exposure: the latest case wins; the contact's follow up under earlier cases ends.
        ContactGroups.closeMember(fhirEngine, patientId, java.time.LocalDate.now(), keepSourceId = sourceId)
    }

    /** Name / sex / date of birth, using each form's own questions and name order. */
    private suspend fun updatePatientDetails(
        patientId: String,
        answers: List<QuestionnaireAnswer>,
        questionnaire: String,
    ) {
        if (questionnaire == FormFields.AlertLog.FORM) {
            // An alert names no patient: its record is named after the facility / community.
            val place = answers.answerOf(FormFields.AlertLog.FACILITY) ?: return
            val patient = fhirEngine.get<Patient>(patientId)
            patient.name = mutableListOf(HumanName().setFamily(FormFields.AlertLog.NO_PATIENT_NAME).addGiven(place))
            LocalWins.update(fhirEngine, patient)
            return
        }
        if (questionnaire == FormFields.WatchLog.FORM) {
            val patient = fhirEngine.get<Patient>(patientId)
            patient.name = mutableListOf(com.icl.surveillance.fhir.forms.WatchLogs.nameOf(answers))
            LocalWins.update(fhirEngine, patient)
            return
        }
        if (questionnaire == FormFields.FvdAlert.FORM) {
            val patient = fhirEngine.get<Patient>(patientId)
            patient.name = mutableListOf(com.icl.surveillance.fhir.forms.FvdAlerts.nameOf(answers))
            PatientMapper.applySex(patient, answers.answerOf(FormFields.Person.SEX))
            LocalWins.update(fhirEngine, patient)
            return
        }
        if (questionnaire == FormFields.CholeraCase.FORM) {
            val patient = fhirEngine.get<Patient>(patientId)
            com.icl.surveillance.fhir.forms.CholeraCases.applyPatient(patient, answers)
            LocalWins.update(fhirEngine, patient)
            return
        }
        val fields = PATIENT_FIELDS[questionnaire] ?: return
        val patient = fhirEngine.get<Patient>(patientId)
        val first = answers.answerOf(fields.firstName)
        val middle = fields.middleName?.let { answers.answerOf(it) }
        val surname = answers.answerOf(fields.surname)
        if (first != null || surname != null) {
            patient.name = mutableListOf(HumanName())
            PatientMapper.applyName(patient, first, middle, surname, fields.nameOrder)
        }
        PatientMapper.applySex(patient, answers.answerOf(fields.sex))
        PatientMapper.applyBirthDate(patient, answers.answerOf(FormFields.Person.DATE_OF_BIRTH))
        LocalWins.update(fhirEngine, patient)
    }

    /**
     * Brings the case's answer Observations in line with the edited response: changed answers
     * are updated, new answers created (with the case's encounter and facility tags) and answers
     * to questions that are now empty or hidden are deleted.
     */
    private suspend fun updateAnswerObservations(
        original: QuestionnaireResponse,
        patientId: String,
        answers: List<QuestionnaireAnswer>,
        questionnaire: String,
    ) {
        val encounterId = original.encounter?.referenceElement?.idPart
        val existing = fhirEngine.search<Observation> {
            if (encounterId != null) {
                filter(Observation.ENCOUNTER, { value = "Encounter/$encounterId" })
            } else {
                filter(Observation.SUBJECT, { value = "Patient/$patientId" })
            }
        }.map { it.resource }
        val answerByCode = answers.associateBy { it.linkId }
        val questionIds = questionLinkIds(questionnaire)
        val links = existing.filter { it.code.codingFirstRep.code == FormFields.Vhf.SOURCE_CASE_EPID }
        saveSourceCaseLink(links, answerByCode[FormFields.Vhf.SOURCE_CASE_EPID], patientId, encounterId)

        (existing - links.toSet()).forEach { observation ->
            val code = observation.code.codingFirstRep.code ?: return@forEach
            val answer = answerByCode[code]
            when {
                answer != null && (observation.value?.primitiveValue() != answer.answer ||
                    observation.status == Observation.ObservationStatus.ENTEREDINERROR) -> {
                    observation.value = StringType(answer.answer)
                    observation.code.text = answer.answer
                    observation.status = Observation.ObservationStatus.FINAL
                    LocalWins.save(fhirEngine, observation)
                }

                // Only answers of this form are removed (never EPID or follow-up form data). A
                // removed answer is marked entered-in-error rather than deleted: a delete is
                // version-checked on upload and fails once the server holds a newer version.
                answer == null && encounterId != null && code in questionIds &&
                    code !in CONTACT_LISTING_CODES &&
                    observation.status != Observation.ObservationStatus.ENTEREDINERROR -> {
                    observation.status = Observation.ObservationStatus.ENTEREDINERROR
                    observation.value = null
                    observation.code.text = null
                    LocalWins.save(fhirEngine, observation)
                }
            }
        }

        val existingCodes = existing.mapNotNull { it.code.codingFirstRep.code }.toSet()
        val template = existing.firstOrNull()
        answers.filter { it.linkId !in existingCodes }.forEach { answer ->
            val observation = QuestionnaireHelper().codingQuestionnaire(
                code = answer.linkId,
                display = answer.text,
                text = answer.answer
            )
            observation.id = generateUuid()
            observation.subject = Reference("Patient/$patientId")
            encounterId?.let { observation.encounter = Reference("Encounter/$it") }
            observation.issued = Date()
            template?.let { copyFrom ->
                observation.meta.tag = copyFrom.meta.tag.mapTo(ArrayList()) { it.copy() }
                observation.extension = copyFrom.extension.mapTo(ArrayList()) { it.copy() }
                observation.performer = copyFrom.performer.mapTo(ArrayList()) { it.copy() }
            }
            fhirEngine.create(FhirConformance.ensureRequired(observation))
        }
    }

    /**
     * "Contact Link to Case": the latest link Observation is the contact's source case, and the
     * HIE resolves it (adding focus: Encounter/<case>). A different case (re-exposure) is a new
     * link Observation; earlier ones are kept unchanged, so their focus never names the wrong
     * case. A first link (none in [links]) is created with the other new answers.
     */
    private suspend fun saveSourceCaseLink(
        links: List<Observation>,
        answer: QuestionnaireAnswer?,
        patientId: String,
        encounterId: String?,
    ) {
        val latest = links.maxByOrNull { maxOf(it.issued?.time ?: 0L, it.meta.lastUpdated?.time ?: 0L) } ?: return
        val epid = VhfSourceCases.epidFrom(answer?.answer) ?: return
        val latestEpid = VhfSourceCases.epidFrom(latest.value?.primitiveValue())
        when {
            latest.status == Observation.ObservationStatus.ENTEREDINERROR || latestEpid == null -> {
                latest.value = StringType(answer!!.answer)
                latest.code.text = answer.answer
                latest.status = Observation.ObservationStatus.FINAL
                latest.focus = mutableListOf() // the HIE resolves the case again
                latest.issued = Date()
                LocalWins.save(fhirEngine, latest)
            }

            !latestEpid.equals(epid, ignoreCase = true) -> {
                val link = QuestionnaireHelper().codingQuestionnaire(
                    code = FormFields.Vhf.SOURCE_CASE_EPID,
                    display = answer!!.text,
                    text = answer.answer,
                )
                link.id = generateUuid()
                link.subject = Reference("Patient/$patientId")
                encounterId?.let { link.encounter = Reference("Encounter/$it") }
                link.issued = Date()
                link.meta.tag = latest.meta.tag.mapTo(ArrayList()) { it.copy() }
                link.extension = latest.extension.mapTo(ArrayList()) { it.copy() }
                link.performer = latest.performer.mapTo(ArrayList()) { it.copy() }
                fhirEngine.create(FhirConformance.ensureRequired(link))
                Timber.tag(ContactGroups.TAG).d("Contact %s re-linked: %s -> %s", patientId, latestEpid, epid)
            }
        }
    }

    private fun questionLinkIds(questionnaireFile: String): Set<String> {
        val json = getApplication<Application>().readFileFromAssets(questionnaireFile)
        val parsed = FhirContext.forCached(FhirVersionEnum.R4).newJsonParser()
            .parseResource(Questionnaire::class.java, json)
        val ids = HashSet<String>()
        fun collect(items: List<Questionnaire.QuestionnaireItemComponent>) {
            items.forEach { ids.add(it.linkId); collect(it.item) }
        }
        collect(parsed.item)
        return ids
    }

    /** Patient questions per form (forms without a patient name are not listed). */
    private data class PatientFields(
        val firstName: String,
        val middleName: String?,
        val surname: String,
        val sex: String,
        val nameOrder: PatientMapper.NameOrder,
    )

    private companion object {
        /** Case forms that record specimens (see [VhfSpecimens.samplesFromForm]). */
        val SPECIMEN_FORMS = setOf(
            FormFields.Vhf.CASE_FORM,
            FormFields.AlertLog.BACKUP_FORM,
            FormFields.Measles.CASE_FORM,
            FormFields.Afp.CASE_FORM,
            FormFields.MpoxCase.FORM,
            FormFields.CholeraCase.FORM,
        )

        /**
         * Contact-listing answers (source case, type of contact, head of household, health
         * worker) are hidden by the case form once a contact becomes a case. They stay on the
         * record instead of being removed, so the contact history is kept.
         */
        val CONTACT_LISTING_CODES = setOf(
            FormFields.Vhf.SOURCE_CASE_EPID,
            FormFields.Vhf.CONTACT_CATEGORY,
            FormFields.Vhf.HEAD_OF_HOUSEHOLD,
            FormFields.Vhf.CONTACT_HCW,
            FormFields.Vhf.CONTACT_HCW_FACILITY,
        )

        private val PERSON = PatientFields(
            FormFields.Person.FIRST_NAME, FormFields.Person.MIDDLE_NAME, FormFields.Person.SURNAME,
            FormFields.Person.SEX, PatientMapper.NameOrder.SURNAME_AS_FAMILY,
        )

        val PATIENT_FIELDS = mapOf(
            "add-case.json" to PERSON,
            "mpox-register.json" to PERSON,
            "vhf-case.json" to PERSON.copy(middleName = null),
            "vhf-contact.json" to PERSON.copy(middleName = null),
            FormFields.MpoxCase.FORM to PERSON.copy(middleName = null),
            FormFields.AlertLog.BACKUP_FORM to PERSON.copy(middleName = null),
            "afp-case.json" to PERSON.copy(nameOrder = PatientMapper.NameOrder.FIRST_AS_FAMILY),
            "vl-case.json" to PatientFields(
                FormFields.Vl.FIRST_NAME, FormFields.Vl.MIDDLE_NAME, FormFields.Vl.SURNAME,
                FormFields.Vl.SEX, PatientMapper.NameOrder.FIRST_AS_FAMILY,
            ),
        )
    }

    fun extractStructuredAnswersOnlyFromItems(json: JSONObject): List<QuestionnaireAnswer> {
        return formatter.extractStructuredAnswersOnlyFromItems(json)
    }

    private fun extractStructuredAnswers(
        questionnaireResponse: QuestionnaireResponse?,
        questionnaireResponseString: String
    ): List<QuestionnaireAnswer> {
        if (questionnaireResponse != null) {
            val fromModel = extractStructuredAnswersFromItems(questionnaireResponse.item)
            if (fromModel.isNotEmpty()) {
                return fromModel
            }
        }

        if (questionnaireResponseString.isBlank()) {
            return emptyList()
        }

        return try {
            formatter.extractStructuredAnswersOnlyFromItems(JSONObject(questionnaireResponseString))
        } catch (e: Exception) {
            Timber.e(e)
            emptyList()
        }
    }

    private fun extractStructuredAnswersFromItems(
        items: List<QuestionnaireResponse.QuestionnaireResponseItemComponent>
    ): List<QuestionnaireAnswer> {
        val results = mutableListOf<QuestionnaireAnswer>()

        fun processItem(item: QuestionnaireResponse.QuestionnaireResponseItemComponent) {
            val linkId = item.linkId ?: ""
            val text = item.text ?: ""

            if (item.answer.isNotEmpty()) {
                val values = item.answer.mapNotNull { extractAnswerValue(it) }
                if (values.isNotEmpty()) {
                    results.add(QuestionnaireAnswer(linkId, text, values.joinToString(", ")))
                }
            }

            if (item.item.isNotEmpty()) {
                item.item.forEach { child -> processItem(child) }
            }
        }

        items.forEach { processItem(it) }
        return results
    }

    private fun extractAnswerValue(
        answer: QuestionnaireResponse.QuestionnaireResponseItemAnswerComponent
    ): String? {
        val value = answer.value ?: return null
        return when (value) {
            is StringType -> value.value
            is IntegerType -> value.value?.toString()
            is DateType -> value.valueAsString
            is DateTimeType -> value.valueAsString
            is org.hl7.fhir.r4.model.TimeType -> value.value?.take(5)
            is BooleanType -> value.booleanValue()?.toString()
            is DecimalType -> value.value?.toString()
            is Coding -> value.display ?: value.code
            is Reference -> value.display ?: value.reference
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

}
