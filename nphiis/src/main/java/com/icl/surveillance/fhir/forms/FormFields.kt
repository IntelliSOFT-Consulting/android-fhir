package com.icl.surveillance.fhir.forms

/**
 * Single source of truth for the identifiers used when a questionnaire is submitted, extracted
 * into FHIR resources and read back by the case lists.
 *
 * - [CaseTypes] / [CaseSlugs]: the module a record belongs to.
 * - [FhirSystems]: identifier, tag and coding systems written on extracted resources.
 * - [FormFields]: questionnaire linkIds (also the Observation.code of each extracted answer).
 */

/** Module names, as stored in the `currentCase` preference and in Encounter.reasonCode. */
object CaseTypes {
    const val MEASLES = "Measles Case Information"
    const val AFP = "AFP Case Information"
    const val VL = "VL Case Information"
    const val VHF = "VHF Case Information"
    const val MOH_505 = "MOH 505 Reporting Form"
    const val RUMOR = "Social Listening and Rumor Tracking Tool"
    const val MPOX_INFORMATION = "Mpox Information"
    const val MPOX_REGISTER = "Mpox Register"
    const val MPOX_TALLY_SHEET = "Mpox - Tally Sheet"
    const val MPOX_SUPERVISOR_CHECKLIST = "Mpox - Supervisor Checklist"
    const val RCCE_COMMUNITY = "RCCE - Community Questionnaire"
    const val RCCE_COUNTY = "RCCE - County/Subcounty Interface"

    /** Outbreak Response: alert log (Alert Reporting Form). The stored name is unchanged. */
    const val ALERT_LOG = "Alert Rumor Log"

    /** Outbreak Response: Sub-County Daily Enhanced EVD Surveillance Snapshot (aggregate). */
    const val EVD_SNAPSHOT = "EVD Daily Snapshot"

    /** Outbreak Response: Alert Management (FVD Alert Notification Form). The stored name is unchanged. */
    const val FVD_ALERT = "FVD Alert Notification"

    /** EOC: Watch Log Tool, the PHEOC call log (PHEOC-SOP-CALL-001). */
    const val WATCH_LOG = "Watch Log"

    /** ADaM: Mpox case investigation (Data Dictionary Mpox), with contacts' daily follow up. */
    const val MPOX_CASE = "Mpox Case Investigation"

    /** EOC: county Mpox preparedness assessment (Data Dictionary MPox Preparedness Assessment). */
    const val MPOX_PREPAREDNESS = "Mpox Preparedness Assessment"

    /** Outbreak Response: cholera case investigation (Data Dictionary Cholera Outbreak). */
    const val CHOLERA_CASE = "Cholera Case Investigation"

    /** Modules whose submissions create a case (Patient + Encounter) and appear in case lists. */
    val CASE_LISTED = listOf(
        MEASLES, AFP, VL, VHF, MOH_505, MPOX_INFORMATION, RCCE_COMMUNITY, RCCE_COUNTY, ALERT_LOG,
        EVD_SNAPSHOT, FVD_ALERT, WATCH_LOG, MPOX_CASE, MPOX_PREPAREDNESS, CHOLERA_CASE,
    )
}

/**
 * Slug of a module name, e.g. "Social Listening and Rumor Tracking Tool" ->
 * "social-listening-and-rumor-tracking-tool". Used as the Patient case-identifier system.
 */
fun String.toCaseSlug(): String =
    trim()
        .lowercase()
        .replace(NON_SLUG_CHARS, "")
        .replace(WHITESPACE, "-")
        .replace(REPEATED_DASHES, "-")

private val NON_SLUG_CHARS = "[^a-z0-9\\s-]".toRegex()
private val WHITESPACE = "\\s+".toRegex()
private val REPEATED_DASHES = "-+".toRegex()

/** Slugs of [CaseTypes] (`CaseTypes.X.toCaseSlug()`), usable as `when` branch constants. */
object CaseSlugs {
    const val MEASLES = "measles-case-information"
    const val AFP = "afp-case-information"
    const val VL = "vl-case-information"
    const val VHF = "vhf-case-information"
    const val MOH_505 = "moh-505-reporting-form"
    const val RUMOR = "social-listening-and-rumor-tracking-tool"
    const val MPOX_INFORMATION = "mpox-information"
    const val MPOX_REGISTER = "mpox-register"
    const val MPOX_TALLY_SHEET = "mpox-tally-sheet"
    const val MPOX_SUPERVISOR_CHECKLIST = "mpox-supervisor-checklist"
    const val RCCE_COMMUNITY = "rcce-community-questionnaire"
    const val RCCE_COUNTY = "rcce-countysubcounty-interface"
    const val ALERT_LOG = "alert-rumor-log"
    const val EVD_SNAPSHOT = "evd-daily-snapshot"
    const val FVD_ALERT = "fvd-alert-notification"
    const val WATCH_LOG = "watch-log"
    const val MPOX_CASE = "mpox-case-investigation"
    const val MPOX_PREPAREDNESS = "mpox-preparedness-assessment"
    const val CHOLERA_CASE = "cholera-case-investigation"

    /** List-screen key covering both RCCE forms. */
    const val RCCE = "rcce"
    val RCCE_FORMS = listOf(RCCE_COMMUNITY, RCCE_COUNTY)

    /** Modules every user sees in full, whatever their county / sub-county (VHF and VHF Training). */
    private val OPEN_TO_ALL_LOCATIONS = setOf(VHF)

    fun isOpenToAllLocations(slug: String?): Boolean = slug in OPEN_TO_ALL_LOCATIONS
}

/** Systems and codes written on the resources extracted from a submission. */
object FhirSystems {
    /** Identifier holding the creation timestamp ("yyyy-MM-dd HH:mm:ss") on Patient/Encounter. */
    const val SYSTEM_CREATION = "system-creation"
    const val SYSTEM_CREATION_CODE = "system_creation"
    const val SYSTEM_CREATION_DISPLAY = "System Creation"

    /** Second reason code on every case Encounter. */
    const val CASE_INFORMATION = "case-information"

    /** Coding system of MeasureReport populations built from answers. */
    const val QUESTIONNAIRE_ANSWERS = "questionnaire-answers"

    /** Observation code / display of the generated EPID number. */
    const val EPID = "EPID"
    const val EPID_DISPLAY = "EPID No"

    /**
     * VHF contact number assigned by the HIE (server), e.g. "KEN-BUS-BUN-2026-VHF-001-C128":
     * the source case's EPID number plus the contact's sequence. Patient.identifier with this
     * system (type code CONTACT_ID).
     */
    const val CONTACT_ID_SYSTEM = "http://hie.org/identifiers/CONTACT_ID"
    const val CONTACT_ID = "CONTACT_ID"

    /** Alert number assigned by the HIE, e.g. "KEN-GAR-DAC-2026-ALR-001" (an alert has no EPID). */
    const val ALERT_LOG_ID_SYSTEM = "http://hie.org/identifiers/ALERT_LOG_ID"
    const val ALERT_LOG_ID = "ALERT_LOG_ID"

    /** The number shown for a record: its EPID number, else (alerts) the HIE's alert number. */
    fun caseNumberOf(patient: org.hl7.fhir.r4.model.Patient): org.hl7.fhir.r4.model.Identifier? =
        patient.identifier.firstOrNull { it.type.codingFirstRep.code == EPID }
            ?: patient.identifier.firstOrNull { identifier ->
                identifier.system == ALERT_LOG_ID_SYSTEM ||
                    identifier.type?.coding?.any { it.code == ALERT_LOG_ID } == true
            }

    private const val STRUCTURE_DEFINITION_BASE = "http://example.org/fhir/StructureDefinition/"
    const val MANAGING_LOCATION_SUFFIX = "-managingLocation"

    /** Tag system / extension URL linking a resource to its facility, e.g. "patient". */
    fun managingLocation(resource: String) =
        "$STRUCTURE_DEFINITION_BASE$resource$MANAGING_LOCATION_SUFFIX"

    const val SUPERVISOR_CHECKLIST = "supervisor_checklist"
    const val GEO_LOCATION = "geo-location"
    const val GEO_LOCATION_DETAILS = "geo-location-details"
}

/** Questionnaire linkIds, grouped by form section. */
object FormFields {

    /** Main date of a record: onset (case forms), week ending (MOH 505), report date (Mpox). */
    const val EVENT_DATE = "728034137219"

    /**
     * Reporting-site questions. Each exists once per user role, with a role suffix, because the
     * form shows a different group per role (see [variants]).
     */
    object ReportingSite {
        const val GROUP = "151479012557"
        const val COUNTY = "294367770999"
        const val SUB_COUNTY = "819946803642"
        const val WARD = "819943434"
        const val FACILITY = "819946803677"
        const val FACILITY_TYPE = "438862163919"

        const val USER_ROLE = "user_role"
        const val USER_COUNTY = "user_county"
        const val USER_SUB_COUNTY = "user_sub_county"
        const val USER_WARD = "user_ward"
        const val USER_FACILITY = "user_facility"

        const val SUFFIX_SUB_COUNTY = "_sub_county"
        const val SUFFIX_COUNTY = "_county"
        const val SUFFIX_NATIONAL = "_national"

        /** The facility-level question plus its sub-county, county and national variants. */
        fun variants(base: String) = listOf(
            base, base + SUFFIX_SUB_COUNTY, base + SUFFIX_COUNTY, base + SUFFIX_NATIONAL,
        )

        val COUNTY_VARIANTS = variants(COUNTY)
        val SUB_COUNTY_VARIANTS = variants(SUB_COUNTY)
        val WARD_VARIANTS = variants(WARD)
        val FACILITY_VARIANTS = variants(FACILITY)
        val FACILITY_TYPE_VARIANTS = variants(FACILITY_TYPE)
    }

    /** Patient residence questions of the case forms. */
    object Residence {
        const val COUNTY = "a4-county"
        const val SUB_COUNTY = "a3-sub-county"
        const val WARD = "a2-ward"
    }

    /** Patient details shared by Measles, AFP and the Mpox register. */
    object Person {
        const val FIRST_NAME = "873240407472"
        const val MIDDLE_NAME = "246751846436"
        const val SURNAME = "486402457213"
        const val DATE_OF_BIRTH = "257830485990"
        const val SEX = "929966324957"
        const val PHONE = "754217593839"
    }

    object Measles {
        const val CASE_FORM = "add-case.json"
        const val EPID_NUMBER = "992818778559"
        const val CASE_OR_LINE_LIST = "865158268604"
        const val PARENT_NAME = "parent"
        const val PARENT_RESIDENCE = "242811643559"
        const val PARENT_NEIGHBOURHOOD = "946232932304"
        const val PARENT_STREET = "424111786438"
        const val PARENT_TOWN = "110761799063"
        const val PARENT_SUB_COUNTY = "885995384353"
        const val PARENT_COUNTY = "301322368614"
        const val MR_VACCINE_LAST_30_DAYS = "308128177300"

        /** Parent address lines, in the order they are written. */
        val PARENT_ADDRESS_LINES = listOf(
            PARENT_RESIDENCE, PARENT_NEIGHBOURHOOD, PARENT_STREET,
            PARENT_TOWN, PARENT_SUB_COUNTY, PARENT_COUNTY,
        )

        /** Multi-answer: Blood, Urine, Respiratory Sample; one collection date for them all. */
        const val SPECIMEN_TYPES = "412689284625"
        const val SPECIMEN_DATE = "8962468583341"
        const val SPECIMEN_SENT_DATE = "718251724172"
        const val OTHER_SPECIMEN_COLLECTED = "258912872921"
        const val OTHER_SPECIMEN_TYPE = "340507649387"
        const val OTHER_SPECIMEN_DATE = "699353598445"
    }

    object MeaslesLab {
        const val IGM_RESULT = "measles-igm"
        const val FINAL_CLASSIFICATION = "final-classification"
    }

    object Afp {
        const val CASE_FORM = "afp-case.json"
        const val GUARDIAN_NAME = "856448027666"
        const val GUARDIAN_PHONE = "576318206363"
        const val STOOL_SPECIMEN_DATE = "737703942433"
        const val SECOND_STOOL_SPECIMEN_DATE = "711388438654"
        const val STOOL_SPECIMEN_SENT_DATE = "808177332790"
    }

    object Vl {
        const val FIRST_NAME = "817903655885"
        const val MIDDLE_NAME = "164840483828"
        const val SURNAME = "606848143908"
        const val SEX = "543806612685"
        const val PHONE = "760016167907"
        const val CONTACT_NAME = "657999955440"
        const val CONTACT_PHONE = "354738003178"
    }

    object VlLab {
        const val RAPID_TEST_RESULT = "286501145394"
        const val DAT_RESULT = "839711142610"
        const val ASPIRATE_RESULT = "108406555539"
        const val MICROSCOPY_RESULT = "320819009291"
        const val FINAL_DIAGNOSIS = "655245793432"
        const val FINAL_DIAGNOSIS_OTHER = "843481153132"

        val TEST_RESULTS = listOf(RAPID_TEST_RESULT, DAT_RESULT, ASPIRATE_RESULT, MICROSCOPY_RESULT)
    }

    /** Viral Hemorrhagic Fever case investigation (vhf-case.json). Name, sex, date of birth,
     *  residence and onset reuse [Person], [Residence] and [EVENT_DATE]. */
    object Vhf {
        /** The VHF case investigation form; contacts are registered with the same form. */
        const val CASE_FORM = "vhf-case.json"

        /**
         * Contact registration (MoH EVD Contact Listing Form): reporting site, source case EPID
         * and the contact's listing details. Its questions are the case form's (same linkIds,
         * groups and order, plus the contact-only ones), so a contact's record also opens in
         * the case form when it is converted to a case.
         */
        const val CONTACT_FORM = "vhf-contact.json"
        const val CONTACT_FORM_TITLE = "Edit VHF Contact"
        const val CONTACT_CATEGORY = "vhf-contact-category"
        const val HEAD_OF_HOUSEHOLD = "vhf-head-of-household"
        const val CONTACT_HCW = "vhf-contact-hcw"
        const val CONTACT_HCW_FACILITY = "vhf-contact-hcw-facility"

        /** The VHF case form or the contact form (both register a VHF record). */
        fun isRegistrationForm(file: String?): Boolean = file == CASE_FORM || file == CONTACT_FORM

        // ---- Contact follow-up. A contact is a VHF record whose "Type of case" is Contact; it is
        // followed for 21 days from the date of contact (day 0), per the CIF / data dictionary.
        const val CASE_TYPE_CONTACT = "Contact"
        const val CASE_TYPE_CONFIRMED = "Confirmed"
        const val FOLLOW_UP_WINDOW_DAYS = 21

        /** Daily follow-up (dictionary contact_follow_up, repeatable: one record per day 0-21). */
        const val CONTACT_FOLLOW_UP_FORM = "vhf-contact-follow-up.json"
        const val CONTACT_FOLLOW_UP_TITLE = "VHF Contact Follow Up"
        const val FOLLOW_UP_DAY = "vhf-follow-up-day"
        const val FOLLOW_UP_DATE = "vhf-follow-up-date"
        const val FOLLOW_UP_SYMPTOMATIC = "vhf-follow-up-symptomatic"
        /** Shown when symptomatic: the case form's symptom list (and its "specify" questions). */
        const val FOLLOW_UP_SYMPTOMS = "vhf-follow-up-symptoms"
        const val FOLLOW_UP_BLEEDING_SITE = "vhf-follow-up-bleeding-site"
        const val FOLLOW_UP_SYMPTOMS_OTHER = "vhf-follow-up-symptoms-other"
        /** Morning and evening temperatures (°C), optional; the single field came first. */
        const val FOLLOW_UP_TEMPERATURE_AM = "vhf-follow-up-temperature-am"
        const val FOLLOW_UP_TEMPERATURE_PM = "vhf-follow-up-temperature-pm"
        const val FOLLOW_UP_TEMPERATURE = "vhf-follow-up-temperature"
        /** Paper follow-up form: the contact's status that day (Alive / Died) and date of death. */
        const val FOLLOW_UP_CONTACT_STATUS = "vhf-follow-up-contact-status"
        const val FOLLOW_UP_DEATH_DATE = "vhf-follow-up-death-date"
        /** Asked when the day is marked X (fever and/or bleeding). */
        const val FOLLOW_UP_REFERRED = "vhf-follow-up-referred"
        const val FOLLOW_UP_REFERRAL_FACILITY = "vhf-follow-up-referral-facility"
        /** Paper form header: the volunteer / CHP and where the follow up was done. */
        const val FOLLOW_UP_TRACER_NAME = "vhf-follow-up-tracer-name"
        const val FOLLOW_UP_TRACER_PHONE = "vhf-follow-up-tracer-phone"
        const val FOLLOW_UP_TRACER_EMAIL = "vhf-follow-up-tracer-email"
        const val FOLLOW_UP_VILLAGE = "vhf-follow-up-village"
        const val FOLLOW_UP_WARD = "vhf-follow-up-ward"
        const val FOLLOW_UP_SUB_COUNTY = "vhf-follow-up-sub-county"
        const val FOLLOW_UP_COUNTY = "vhf-follow-up-county"
        /** Where the follow up was done, picked from the location lists (county > sub county > ward).
         *  The text versions above are kept hidden for follow ups saved before. */
        const val FOLLOW_UP_COUNTY_LOCATION = "vhf-follow-up-county-location"
        const val FOLLOW_UP_SUB_COUNTY_LOCATION = "vhf-follow-up-sub-county-location"
        const val FOLLOW_UP_WARD_LOCATION = "vhf-follow-up-ward-location"
        /** Paper form: a temperature at or above this (°C) is fever, so the day is marked X. */
        const val FEVER_THRESHOLD_C = 38.0
        const val STATUS_DIED_CODE = "died"

        /** Case-form clinical questions filled from the follow up when a contact is converted. */
        const val SYMPTOMS = "vhf-symptoms"
        const val BLEEDING_SITE = "vhf-bleeding-site"
        const val SYMPTOMS_OTHER = "vhf-symptoms-other"
        const val ONSET_DATE = "728034137219"

        /** Contact monitoring status and sign-off (dictionary contact_monitoring + official). */
        const val CONTACT_MONITORING_FORM = "vhf-contact-monitoring.json"
        const val CONTACT_MONITORING_TITLE = "VHF Contact Monitoring"
        const val MONITORING_STATUS = "vhf-monitoring-status"
        const val MISSED_FOLLOW_UP_DAYS = "vhf-missed-follow-up-days"
        const val STATUS_UNDER_FOLLOW_UP = "Under follow up"
        const val STATUS_COMPLETED = "Completed follow up (released)"
        const val STATUS_COMPLETED_CODE = "completed"
        const val STATUS_BECAME_CASE = "Became a suspected case"

        /** Derived on the case summary (not a question): the record has daily follow ups. */
        const val HAS_FOLLOW_UPS = "vhf-derived-has-follow-ups"
        const val STATUS_BECAME_CASE_CODE = "became-case"
        const val FINAL_OUTCOME_DATE = "vhf-final-outcome-date"
        /** Contact monitoring "Official" section: who checked the record, and when. */
        const val CHECKED_BY_NAME = "vhf-checked-by-name"
        const val CHECKED_BY_EMAIL = "vhf-checked-by-email"
        const val DATE_CHECKED = "vhf-date-checked"
        const val CASE_TYPE_SUSPECTED_CODE = "suspected"
        /** Case form: date of investigation (contact form: date of listing). */
        const val INVESTIGATION_DATE = "vhf-investigation-date"

        /** Case-form fields used to register a contact from its source case. */
        const val EXPOSURE_TYPE = "vhf-exposure-type"
        const val EXPOSURE_HUMAN_CONTACT = "human"
        const val CONTACT_DATE = "vhf-contact-date"
        const val DISEASE_OTHER = "vhf-disease-other"

        const val DISEASE = "vhf-disease"
        const val CASE_TYPE = "vhf-case-type"
        /** Identification number (any type); its type is ID_TYPE (18+) or ID_TYPE_MINOR. */
        const val NATIONAL_ID = "vhf-national-id"
        const val ID_TYPE = "vhf-id-type"
        const val ID_TYPE_MINOR = "vhf-id-type-minor"
        const val ID_TYPE_NATIONAL_ID_CODE = "national-id"

        /** A contact's source case, by EPID number (see VhfSourceCases). */
        const val SOURCE_CASE_EPID = "vhf-source-case-epid"

        const val PHONE = "vhf-phone"
        const val VILLAGE = "vhf-village"
        const val NEXT_OF_KIN = "vhf-next-of-kin"
        const val NEXT_OF_KIN_PHONE = "vhf-next-of-kin-phone"
        const val OUTCOME = "vhf-outcome"
        const val OUTCOME_DEAD_CODE = "dead"
        const val DEATH_DATE = "vhf-death-date"
        const val DEATH_PLACE = "vhf-death-place"
        const val DEATH_PLACE_OTHER = "vhf-death-place-other"
        const val CASE_STATUS = "vhf-case-status"
        const val DISCHARGE_DATE = "vhf-discharge-date"

        /** Case outcome (alive / dead, status of case), recorded without editing the case form. */
        const val CASE_OUTCOME_FORM = "vhf-case-outcome.json"
        const val CASE_OUTCOME_TITLE = "VHF Case Outcome"
        const val SAMPLES_COLLECTED = "vhf-samples-collected"
        const val SAMPLE_TYPE = "vhf-sample-type"
        const val SAMPLE_TYPE_OTHER = "vhf-sample-type-other"
        const val SAMPLE_TISSUE_TYPE = "vhf-sample-tissue-type"
        const val SAMPLE_TRANSPORT = "vhf-sample-transport"
        const val SAMPLE_TRANSPORT_OTHER = "vhf-sample-transport-other"
        const val SAMPLE_TRANSPORT_ROAD = "vhf-sample-transport-road"
        const val COLLECTION_DATE = "vhf-collection-date"
        const val SENT_DATE = "vhf-sent-date"

        /**
         * Screened people (points of entry, community screening): a Patient + its screening
         * QuestionnaireResponse, marked with this identifier system until a case investigation is
         * done. On investigation the identifier is renamed to [SCREENING_NUMBER_SYSTEM].
         */
        const val SCREENED_SYSTEM = "vhf-screened"
        val SCREENED_SYSTEMS = setOf(SCREENED_SYSTEM, "screened")
        const val SCREENING_NUMBER_SYSTEM = "vhf-screening-number"

        /** Label shown for the derived classification on the lab tab. */
        const val FINAL_CLASSIFICATION_LABEL = "Final Classification"

        /**
         * Final classification, derived from the case's lab result (see VhfSpecimens: positive if
         * any specimen is positive, negative only when all are), with the same status labels as
         * the other modules.
         */
        fun finalClassification(finalResult: String?): String =
            when (finalResult?.trim()?.lowercase()) {
                "positive" -> "Confirmed by lab"
                "negative" -> "Discarded"
                else -> "Pending Results"
            }
    }

    /**
     * Ebola Post-Exposure & Survivor Monitoring Module (NPHI EPESM form): a contact's release on
     * day 22, and a confirmed survivor's discharge assessment, follow-up visits, semen / breast
     * milk testing, relapse testing and clearance. Each is a child record of the VHF case.
     */
    object Epesm {
        /** Part 1: asymptomatic close contact, on day 22. */
        const val CONTACT_RELEASE_FORM = "vhf-epesm-contact-release.json"
        const val CONTACT_RELEASE_TITLE = "VHF Contact Release"
        const val MONITORING_COMPLETED = "epesm-monitoring-completed"
        const val TEMPERATURE_GAP = "epesm-temperature-gap"
        const val SYMPTOM_FREE = "epesm-symptom-free"
        const val RELEASE_TYPE = "epesm-release-type"

        /** Part 2A: discharge assessment, at discharge from isolation. */
        const val DISCHARGE_FORM = "vhf-epesm-discharge.json"
        const val DISCHARGE_TITLE = "VHF Survivor Discharge Assessment"
        const val MEETS_DISCHARGE_CRITERIA = "epesm-meets-discharge-criteria"

        /** Part 3: post-discharge follow up (one record per visit). */
        const val FOLLOW_UP_FORM = "vhf-epesm-follow-up.json"
        const val FOLLOW_UP_TITLE = "VHF Survivor Follow Up"
        const val FOLLOW_UP_DATE = "epesm-follow-up-date"
        const val SYMPTOMS_RETURNED = "epesm-symptoms-returned"
        /** Follow-up visits start on this day after discharge and run for [FOLLOW_UP_DAYS] days. */
        const val FOLLOW_UP_START_DAY = 22
        const val FOLLOW_UP_DAYS = 14

        /** Part 4: semen / breast milk testing (one record per sample). */
        const val PERSISTENCE_FORM = "vhf-epesm-persistence.json"
        const val PERSISTENCE_TITLE = "VHF Viral Persistence Test"
        const val SAMPLE_TYPE = "epesm-sample-type"
        const val SAMPLE_SEMEN_CODE = "semen"
        const val SAMPLE_BREAST_MILK_CODE = "breast-milk"
        const val SEMEN_DATE = "epesm-semen-date"
        const val SEMEN_RESULT = "epesm-semen-result"
        const val SEMEN_NEGATIVE_COUNT = "epesm-semen-negative-count"
        const val SEMEN_CLEARANCE_DATE = "epesm-semen-clearance-date"
        const val BREAST_MILK_DATE = "epesm-breast-milk-date"
        const val BREAST_MILK_RESULT = "epesm-breast-milk-result"
        /** Consecutive negative results that clear semen or breast milk. */
        const val NEGATIVES_TO_CLEAR = 2

        /** Part 5: relapse / recurrence testing, as soon as symptoms recur. */
        const val RELAPSE_FORM = "vhf-epesm-relapse.json"
        const val RELAPSE_TITLE = "VHF Survivor Relapse"
        const val RELAPSE_SUSPECTED = "epesm-relapse-suspected"
        const val RELAPSE_PCR_RESULT = "epesm-relapse-pcr-result"
        const val RELAPSE_ACTION = "epesm-relapse-action"

        /** Clearance: ends survivor monitoring. */
        const val CLEARANCE_FORM = "vhf-epesm-clearance.json"
        const val CLEARANCE_TITLE = "VHF Survivor Clearance"
        const val CLEARANCE_DATE = "epesm-clearance-date"
        const val CLEARED_BY_NAME = "epesm-cleared-by-name"
        const val CLEARED_DATE = "epesm-cleared-date"

        /** Form file -> record title, for every EPESM form. */
        val TITLES = mapOf(
            CONTACT_RELEASE_FORM to CONTACT_RELEASE_TITLE,
            DISCHARGE_FORM to DISCHARGE_TITLE,
            FOLLOW_UP_FORM to FOLLOW_UP_TITLE,
            PERSISTENCE_FORM to PERSISTENCE_TITLE,
            RELAPSE_FORM to RELAPSE_TITLE,
            CLEARANCE_FORM to CLEARANCE_TITLE,
        )
    }

    /**
     * Mpox case investigation (mpox-case.json), from the Mpox data dictionary. Name, sex, date of
     * birth, residence and onset reuse [Person], [Residence] and [EVENT_DATE].
     */
    object MpoxCase {
        const val FORM = "mpox-case.json"
        const val TITLE = "Edit Mpox Case"
        const val INVESTIGATION_DATE = "mpox-investigation-date"
        const val CASE_TYPE = "mpox-case-type"
        const val CASE_TYPE_CONTACT = "Contact"
        const val NATIONAL_ID = "mpox-national-id"
        const val PHONE = "mpox-phone"
        const val NEXT_OF_KIN = "mpox-next-of-kin"
        const val NEXT_OF_KIN_PHONE = "mpox-next-of-kin-phone"
        const val CONTACT_DATE = "mpox-contact-date"
        const val OUTCOME = "mpox-outcome"

        /**
         * Laboratory (specimen collection), as for VHF: saving the form creates a Specimen; its
         * results come from the laboratory as reports on it (see VhfSpecimens), not from a form.
         */
        const val SAMPLE_COLLECTED = "mpox-sample-collected"
        const val SAMPLE_TYPE = "mpox-sample-type"
        const val SAMPLE_TYPE_OTHER = "mpox-sample-type-other"
        const val COLLECTION_DATE = "mpox-collection-date"
        const val SENT_DATE = "mpox-sent-date"
        const val LAB_TESTS = "mpox-lab-tests"
        const val LAB_TESTS_OTHER = "mpox-lab-tests-other"

        /** A contact's daily follow up: one child record per day (days 0 to 21). */
        const val FOLLOW_UP_FORM = "mpox-contact-follow-up.json"
        const val FOLLOW_UP_TITLE = "Mpox Contact Follow Up"
        const val FOLLOW_UP_DAY = "mpox-follow-up-day"
        const val FOLLOW_UP_DATE = "mpox-follow-up-date"
        const val FOLLOW_UP_SYMPTOMATIC = "mpox-follow-up-symptomatic"
        const val FOLLOW_UP_WINDOW_DAYS = 21

        /** The answers the case list row shows (lab result and classification come from the specimens). */
        val LIST_CODES = listOf(CASE_TYPE)
    }

    /**
     * Cholera case investigation, from the Cholera Outbreak data dictionary, split as for the
     * other ORM diseases: the case investigation form (CIF, cholera-case.json) filled when the case
     * is registered, and laboratory results and case outcome forms filled later, each saved as a
     * child record of the case (Laboratory and Outcome tabs of the case summary).
     *
     * In all three forms
     * each question's linkId is the dictionary's Field Name, and its Questionnaire item code
     * carries the Field Name too. The reporting site and the residence county / sub-county / ward
     * are the app's location questions ([ReportingSite], [Residence]) so the case is filed and
     * filtered like every other case.
     */
    object CholeraCase {
        const val FORM = "cholera-case.json"
        const val TITLE = "Edit Cholera Case"

        /** Laboratory results: culture, serotyping, AST, preliminary and final results, classification. */
        const val LAB_FORM = "cholera-lab-results.json"
        const val LAB_TITLE = "Cholera Lab Information"

        /** Case outcome: alive / dead, status of case, dates of death and discharge. */
        const val OUTCOME_FORM = "cholera-case-outcome.json"
        const val OUTCOME_TITLE = "Cholera Case Outcome"

        const val DISEASE = "disease"
        const val OUTBREAK_EVENT = "outbreak_event_id"
        const val INVESTIGATION_DATE = "date_of_investigation"
        const val INVESTIGATION_LOCATION = "location_of_investigation"
        const val CASE_TYPE = "type_of_case"
        const val CASE_TYPE_SUSPECTED = "Suspected"
        const val CASE_TYPE_CONFIRMED = "Confirmed"
        const val CASE_TYPE_EPI_LINKED = "Epidemiologically linked"

        // Demographics.
        const val FAMILY_NAME = "family"
        const val GIVEN_NAMES = "given"
        const val NATIONAL_ID = "national_id"
        const val SEX = "sex"
        /** Not in the dictionary: Known shows the date of birth, Unknown the estimated age. */
        const val DOB_KNOWN = "date_of_birth_known"
        const val DATE_OF_BIRTH = "date_of_birth"
        const val AGE_YEARS = "age_years"
        const val PHONE = "phone_number"
        const val GUARDIAN_NAME = "name_of_guardian"
        const val GUARDIAN_PHONE = "guardian_phone_number"

        // Clinical information and care.
        const val LEVEL_OF_HYDRATION = "level_of_hydration"
        const val ONSET_DATE = "date_of_onset"
        const val ONSET_EPI_WEEK = "onset_epi_week"
        const val TREATMENT_PLAN = "treatment_plan"
        const val IV_FLUIDS_GIVEN = "iv_fluids_given"
        const val IV_FLUID_TYPE = "iv_fluid_type"
        const val OUTCOME = "outcome_of_case"

        /** Repeating group: one entry per household contact. */
        const val HOUSEHOLD_CONTACT = "household_contact"

        // Laboratory.
        const val RDT_RESULT = "cholera_rdt_result"
        const val CULTURE_RESULT = "cholera_culture_result"
        const val SAMPLE_COLLECTED = "sample_collected"

        // Specimen collection (CIF): saved as a standard Specimen, as for VHF cases (see CholeraCases).
        /** "Type of sample", with Other (specify); [SAMPLE_TYPE_ALT] is the dictionary's second type question. */
        const val SAMPLE_TYPE = "type_of_sample"
        const val SAMPLE_TYPE_OTHER = "type_of_sample_other"
        const val SAMPLE_TYPE_ALT = "cholera_sample_type"
        const val SPECIMEN_ID = "specimen_id"
        const val COLLECTION_DATE = "date_of_collection"
        const val TRANSPORT_MEDIUM = "cholera_transport_medium"
        const val LAB_TESTS = "laboratory_tests"
        const val LAB_TESTS_OTHER = "laboratory_tests_other"

        // Lab results form: saved also as DiagnosticReports on the case's specimen (see CholeraLabReports).
        const val SEROGROUP = "cholera_serogroup"
        const val SEROTYPE = "cholera_serotype"
        const val PRELIMINARY_RESULT = "preliminary_laboratory_result"
        const val PRELIMINARY_DATE = "date_of_preliminary_result"
        const val PRELIMINARY_NARRATION = "preliminary_laboratory_result_narration"
        const val PRELIMINARY_FACILITY = "preliminary_laboratory_facility"
        const val FINAL_RESULT = "final_laboratory_result"
        const val FINAL_DATE = "date_of_final_laboratory_result"
        const val FINAL_NARRATION = "final_laboratory_result_narration"
        const val FINAL_FACILITY = "final_laboratory_facility"
        const val FINAL_CLASSIFICATION = "final_classification"

        /** The CIF answers the case list row shows (lab results come from the lab form). */
        val LIST_CODES = listOf(CASE_TYPE, INVESTIGATION_DATE, ONSET_DATE, RDT_RESULT)

        /** CIF questions (required in the data dictionary and read by the app). */
        val REQUIRED = listOf(
            DISEASE, OUTBREAK_EVENT, INVESTIGATION_DATE, INVESTIGATION_LOCATION, CASE_TYPE,
            FAMILY_NAME, GIVEN_NAMES, SEX, AGE_YEARS, PHONE, GUARDIAN_NAME, GUARDIAN_PHONE,
            LEVEL_OF_HYDRATION, ONSET_DATE, TREATMENT_PLAN, SAMPLE_COLLECTED,
        )

        /** Lab form questions read by the app (the final classification is required). */
        val LAB_CODES = listOf(CULTURE_RESULT, PRELIMINARY_RESULT, FINAL_RESULT, FINAL_CLASSIFICATION)
        val LAB_REQUIRED = listOf(FINAL_CLASSIFICATION)

        /** Outcome form questions (the outcome is required). */
        val OUTCOME_REQUIRED = listOf(OUTCOME)
    }

    /**
     * MPox preparedness assessment (mpox-preparedness.json): one county's readiness, from the MPox
     * Preparedness Assessment data dictionary. The questions have short linkIds; each keeps its
     * dictionary field name as its Questionnaire item code (see MpoxPreparedness for the score).
     */
    object MpoxPreparedness {
        const val FORM = "mpox-preparedness.json"
        const val TITLE = "Edit Preparedness Assessment"
        const val DATE = "mpp-date"
        const val CONFIRMED_CASE = "mpp-confirmed-case"
        const val SURVEILLANCE_REPORTING_RATE = "mpp-surv-10"
    }

    object MpoxRegister {
        const val VACCINATION_CENTER = "vaccination_center"
        const val COUNTRY_OF_ORIGIN = "country_of_origin"
    }

    object MpoxTallySheet {
        const val TEAM_NUMBER = "team_no"
        const val SUPERVISOR_NAME = "supervisor_name"
        const val CAMPAIGN_DAY = "campaign_day"
    }

    object Rcce {
        const val OCCUPATION = "occupation"
        const val OCCUPATION_OTHER = "occupation_other"
        const val AGE = "age"
        const val VILLAGE = "village"
    }

    object Rumor {
        const val VILLAGE = "871818396498"
        const val REPORTING_CADRE = "683805917262"
        const val REPORTING_CADRE_OTHER = "223529605110"
        const val AGENCY = "683805917111"
        const val AGENCY_OTHER = "22311605110"

        /** Answers shown on (and searched in) the rumor list. */
        val LIST_FIELDS = listOf(VILLAGE, REPORTING_CADRE, REPORTING_CADRE_OTHER, AGENCY, AGENCY_OTHER) +
                ReportingSite.COUNTY_VARIANTS + ReportingSite.SUB_COUNTY_VARIANTS
    }

    /**
     * Alert triage (alert-rumor-log.json): the Public Health Alert Intake and Triage Form
     * (Annex 1, 23 Nov 2026). The file and the stored case type keep their earlier "rumor"
     * names so saved alerts still open.
     */
    object AlertLog {
        const val FORM = "alert-rumor-log.json"

        /** The Alert Log form used before: alerts saved with it are still viewed and edited in it. */
        const val BACKUP_FORM = "alert-rumor-log-backup.json"
        const val TITLE = "Alert Triage"

        /** Sections and answers only the triage form has. */
        const val TRIAGE_SECTION = "alert-info"
        const val RISK_LEVEL = "alert-risk-level"
        val RISK_LEVELS = setOf("Low", "Moderate", "High", "Critical")

        /** Family name of the record of an alert that names no patient. */
        const val NO_PATIENT_NAME = "Alert"

        const val DATE = "alert-date"
        const val SOURCE_TYPE = "alert-source-type"
        const val FACILITY = "alert-facility"
        const val REPORTER_NAME = "alert-reporter-name"
        const val REPORTER_MOBILE = "alert-reporter-mobile"
        const val IDENTIFIER = "alert-identifier"
        const val MOBILE = "alert-mobile"
        const val HOME_COUNTRY = "alert-home-country"
        const val AGE = "492731638700"
        const val VILLAGE = "alert-village"
        const val VITAL_STATUS = "alert-vital-status"
        const val VITAL_STATUS_DECEASED = "deceased"
        const val ONSET_DATE = "alert-onset-date"
        const val MEETS_CASE_DEFINITION = "alert-meets-case-definition"
        const val SPECIMEN_DATE = "alert-specimen-date"
        const val SAMPLE_COLLECTED = "alert-sample-collected"
        const val SPECIMEN_TYPE = "alert-specimen-type"
        const val SPECIMEN_TYPE_OTHER = "alert-specimen-type-other"
        const val DESCRIPTION = "alert-description"

        /** Earlier versions (alert / rumour log, 719 call-centre log): shown for alerts saved then. */
        const val SUSPECTED = "alert-suspected"
        const val SUSPECTED_OTHER = "alert-suspected-other"
        const val CLASSIFICATION = "alert-classification"
    }

    /** FVD Alert Notification Form (fvd-alert-notification.json, version 1): Alert Management in the Outbreak Response Module. */
    object FvdAlert {
        const val FORM = "fvd-alert-notification.json"
        const val NOTIFICATION_DATE = "fvd-notification-date"
        const val RECEIVED_BY = "fvd-received-by"
        const val VILLAGE = "fvd-village"
        const val FACILITY = "fvd-facility"
        const val NATURE = "fvd-alert-nature"
        const val CASE_NAME = "fvd-case-name"
        const val CONCLUSION = "fvd-conclusion"
        const val OFFICER_NAME = "fvd-officer-name"
        const val OFFICER_DATE = "fvd-officer-date"

        /** The answers the alert list row shows. */
        val LIST_CODES = listOf(NOTIFICATION_DATE, NATURE, CONCLUSION)
    }

    /** Watch Log Tool (eoc-watch-log.json, version 1): one PHEOC call, PHEOC-SOP-CALL-001. */
    object WatchLog {
        const val FORM = "eoc-watch-log.json"
        const val SERIAL = "wl-serial"
        const val DATE = "wl-date"
        const val TIME = "wl-time"
        const val OFFICER = "wl-officer"
        const val CALL_TYPE = "wl-call-type"
        const val SIGNAL = "wl-signal"
        const val CALLER_NAME_STATUS = "wl-caller-name-status"
        const val CALLER_NAME = "wl-caller-name"
        const val PHONE = "wl-phone"
        const val PRIORITY = "wl-priority"
        const val ACTION_TAKEN = "wl-action-taken"
        const val ESCALATED_AT = "wl-escalated-at"
        const val STATUS = "wl-status"
        const val FOLLOW_UP_OWNER = "wl-follow-up-owner"
        const val FOLLOW_UP = "wl-follow-up"

        /** The answers the list row shows. */
        val LIST_CODES = listOf(SERIAL, DATE, CALL_TYPE, SIGNAL, PRIORITY, STATUS)
    }

    /** EVD daily snapshot (evd-daily-snapshot.json): one sub-county's counts for the last 24 hours. */
    object EvdSnapshot {
        const val FORM = "evd-daily-snapshot.json"
        const val REPORTING_DATE = "evd-snap-reporting-date"
        const val FOCAL_PERSON = "evd-snap-focal-person"
        const val PHONE = "evd-snap-phone"
        const val EMAIL = "evd-snap-email"
        const val ALERTS = "evd-snap-alerts"
        const val SUSPECTED = "evd-snap-suspected"
        const val LAB_POSITIVE = "evd-snap-lab-positive"
        const val CONTACTS_DUE = "evd-snap-contacts-due"
        const val CONTACTS_FOLLOWED = "evd-snap-contacts-followed"

        /** The answers the snapshot list row shows. */
        val LIST_CODES = listOf(REPORTING_DATE, ALERTS, SUSPECTED, LAB_POSITIVE, CONTACTS_DUE, CONTACTS_FOLLOWED)
    }

    object Geo {
        const val LATITUDE = "latitude"
        const val LONGITUDE = "longitude"
    }
}
