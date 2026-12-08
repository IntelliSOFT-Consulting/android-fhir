"""Generates nphiis/src/main/assets/cholera-case.json from the cholera data dictionary.

Usage: python3 -I nphiis/docs/data-dictionaries/generate_cholera_case.py nphiis

Answer options are in OPTIONS; conditions in ENABLE_WHEN. Re-run after changing them.
"""
import copy
import re
import csv
import json
import sys
from pathlib import Path

ROOT = Path(sys.argv[1])
ASSETS = ROOT / "src/main/assets"
CSV = ROOT / "docs/data-dictionaries/Data_Dictionary_Cholera_Outbreak.csv"

DICT_SYSTEM = "http://nphiis.health.go.ke/fhir/CodeSystem/cholera-outbreak-dictionary"
ITEM_CONTROL = "http://hl7.org/fhir/StructureDefinition/questionnaire-itemControl"
ORIENTATION = "http://hl7.org/fhir/StructureDefinition/questionnaire-choiceOrientation"
HIDDEN = "http://hl7.org/fhir/StructureDefinition/questionnaire-hidden"
CALC = "http://hl7.org/fhir/uv/sdc/StructureDefinition/sdc-questionnaire-calculatedExpression"
CONSTRAINT = "http://hl7.org/fhir/StructureDefinition/questionnaire-constraint"
VALIDATION_TEXT = "http://ehelse.no/fhir/StructureDefinition/validationtext"
ENTRY_FORMAT = "http://hl7.org/fhir/StructureDefinition/entryFormat"
MIN_VALUE = "http://hl7.org/fhir/StructureDefinition/minValue"
MAX_VALUE = "http://hl7.org/fhir/StructureDefinition/maxValue"
REGEX = "http://hl7.org/fhir/StructureDefinition/regex"

rows = list(csv.DictReader(open(CSV, encoding="utf-8")))
assert len(rows) == 158, len(rows)
row_by_name = {r["Field Name"]: r for r in rows}

mpox = json.load(open(ASSETS / "mpox-case.json", encoding="utf-8"))
mpox_idx = {}


def index(items):
    for i in items:
        mpox_idx[i["linkId"]] = i
        index(i.get("item", []))


index(mpox["item"])


# ---------------------------------------------------------------- helpers
def slug(text):
    out = "".join(c.lower() if c.isalnum() else "-" for c in text)
    while "--" in out:
        out = out.replace("--", "-")
    return out.strip("-")


def coding(display, code=None):
    return {"code": code or slug(display), "display": display}


def options(*displays):
    return [{"valueCoding": coding(d)} for d in displays]


def control(code, display):
    return {"url": ITEM_CONTROL, "valueCodeableConcept": {"coding": [
        {"system": "http://hl7.org/fhir/questionnaire-item-control", "code": code, "display": display}]}}


RADIO = control("radio-button", "Radio Button")
DROP_DOWN = control("drop-down", "Drop down")
CHECK_BOX = control("check-box", "Check-box")
HORIZONTAL = {"url": ORIENTATION, "valueCode": "horizontal"}
PAGE = control("page", "Page")


def answer(link_id):
    return f"%resource.descendants().where(linkId='{link_id}').answer.value"


def eq(question, display, code=None):
    return {"question": question, "operator": "=", "answerCoding": coding(display, code)}


YES = ("Yes",)
YES_NO = ("Yes", "No")
YES_NO_UNKNOWN = ("Yes", "No", "Unknown")

PAST_DATE = [
    {"url": VALIDATION_TEXT, "valueString": "Cannot be a date in the future"},
    {"url": ENTRY_FORMAT, "valueString": "yyyy-mm-dd"},
    {"url": MAX_VALUE, "valueDate": {"extension": [{
        "url": "http://hl7.org/fhir/StructureDefinition/cqf-calculatedValue",
        "valueExpression": {"language": "text/fhirpath", "expression": "today()"}}]}},
]


def constraint(key, human, expression, location):
    return {"url": CONSTRAINT, "extension": [
        {"url": "key", "valueId": key},
        {"url": "requirements", "valueString": human},
        {"url": "severity", "valueCode": "error"},
        {"url": "expression", "valueString": expression},
        {"url": "human", "valueString": human},
        {"url": "location", "valueString": location},
    ]}


def not_before(link_id, other, human):
    return constraint(f"{link_id}-not-before-{other}", human,
                      f"{answer(other)}.empty() or %context.answer.value >= {answer(other)}", other)


def not_after(link_id, other, human):
    return constraint(f"{link_id}-not-after-{other}", human,
                      f"{answer(other)}.empty() or %context.answer.value <= {answer(other)}", other)


PHONE = [
    control("phone-number", "Phone Number"),
    {"url": VALIDATION_TEXT, "valueString":
        "Enter a valid phone number, 10 to 13 characters: 07xxxxxxxx, or with the country code, e.g. +254 or +256"},
    {"url": REGEX, "valueString": "^(0\\d{9}|\\+[1-9]\\d{8,11}|[1-9]\\d{9,11})$"},
    {"url": ENTRY_FORMAT, "valueString": "e.g., +254700000000"},
]


VARIABLE = "http://hl7.org/fhir/StructureDefinition/variable"

# Answers the calculations read, each looked up once per calculation (an item variable) instead of
# searching the whole response every time it is used: the SDK recalculates on every answer, so
# repeated searches made typing slow (ANRs).
CALC_VARIABLES = {
    "onset": "date_of_onset", "dob": "date_of_birth", "hydration": "level_of_hydration",
    "family": "family", "given": "given", "sex": "sex", "ageYears": "age_years", "caseType": "type_of_case",
}


def variables_for(expression):
    """Item variable extensions for the CALC_VARIABLES [expression] uses."""
    return [{"url": VARIABLE, "valueExpression": {
        "name": name, "language": "text/fhirpath", "expression": f"{answer(link_id)}.first()"}}
        for name, link_id in CALC_VARIABLES.items() if re.search(f"%{name}\\b", expression)]


def calc(expression):
    return {"url": CALC, "valueExpression": {"language": "text/fhirpath", "expression": expression}}


# ---------------------------------------------------------- FHIRPath maths
def date_parts(s):
    """Year, month, day (integers) of a yyyy-mm-dd string expression."""
    return (f"{s}.substring(0, 4).toInteger()", f"{s}.substring(5, 2).toInteger()",
            f"{s}.substring(8, 2).toInteger()")


CUMULATIVE_DAYS = "'000031059090120151181212243273304334'"


def day_number(s):
    """Days since a fixed epoch of a yyyy-mm-dd string (proleptic Gregorian)."""
    y, m, d = date_parts(s)
    y2 = f"iif({m} <= 2, {y} - 1, {y})"
    return (f"(365 * {y} + {y2} div 4 - {y2} div 100 + {y2} div 400 + "
            f"{CUMULATIVE_DAYS}.substring(({m} - 1) * 3, 3).toInteger() + {d})")


ONSET = "%onset.toString()"
DOB = "%dob.toString()"
TODAY = "today().toString()"


def jan1_weekday(year):
    """Day of the week of 1 January (0 = Sunday)."""
    p = f"({year} - 1)"
    return f"((1 + 5 * ({p} mod 4) + 4 * ({p} mod 100) + 6 * ({p} mod 400)) mod 7)"


def week1_start(year):
    """Day of the year the first epi week starts (may be <= 0): the Sunday on or before 1
    January when 1 January is Sunday to Wednesday, else the Sunday after."""
    j = jan1_weekday(year)
    return f"iif({j} <= 3, 1 - {j}, 8 - {j})"


def is_leap(year):
    return f"(({year} mod 4 = 0 and {year} mod 100 != 0) or {year} mod 400 = 0)"


def weeks_in_year(year):
    """53 when 1 January is a Wednesday, or a Tuesday in a leap year; else 52."""
    j = jan1_weekday(year)
    return f"iif({j} = 3 or ({j} = 2 and {is_leap(year)}), 53, 52)"


def epi_week_expression():
    """WHO / MMWR epidemiological week of the date of onset: weeks run Sunday to Saturday and
    week 1 is the first week with at least four days in the year."""
    y, m, d = date_parts(ONSET)
    doy = (f"({CUMULATIVE_DAYS}.substring(({m} - 1) * 3, 3).toInteger() + {d} + "
           f"iif({m} > 2 and {is_leap(y)}, 1, 0))")
    raw = f"(({doy} - {week1_start(y)} + 7) div 7)"
    previous = f"({y} - 1)"
    return (f"iif(%onset.empty(), {{}}, "
            f"iif({raw} = 0, {weeks_in_year(previous)}, "
            f"iif({raw} > {weeks_in_year(y)}, 1, {raw})))")


def age_years_expression():
    by, bm, bd = date_parts(DOB)
    ty, tm, td = date_parts(TODAY)
    return (f"iif(%dob.empty(), {{}}, "
            f"{ty} - {by} - iif({tm} * 100 + {td} < {bm} * 100 + {bd}, 1, 0))")


def age_months_expression():
    by, bm, bd = date_parts(DOB)
    ty, tm, td = date_parts(TODAY)
    return (f"iif(%dob.empty(), {{}}, "
            f"((({ty} - {by}) * 12 + {tm} - {bm} - iif({td} < {bd}, 1, 0)) mod 12))")


def age_days_expression():
    return f"iif(%dob.empty(), {{}}, {day_number(TODAY)} - {day_number(DOB)})"


def treatment_plan_expression():
    hydration = "%hydration.code"
    plan = lambda code: f"%qItem.answerOption.value.where(code = '{code}')"
    return (f"iif({hydration} = 'severe-dehydration', {plan('plan-c')}, "
            f"iif({hydration} = 'some-dehydration', {plan('plan-b')}, "
            f"iif({hydration} = 'no-dehydration', {plan('plan-a')}, {{}})))")


def principal_expression():
    age = f"iif(%ageYears.exists(), %ageYears, {age_years_expression()}).toString()"
    return (f"%family & ', ' & %given & ' (' & %sex.display & ', ' & "
            f"{age} & ') - ' & %caseType.display")


AGE_FIELDS = ("age_years", "age_months", "age_days")

# Not in the dictionary: as in the other case forms, the date of birth is picked when known, else
# the age is estimated (years, months).
DOB_KNOWN = "date_of_birth_known"


def dob_known_item():
    return {
        "linkId": DOB_KNOWN,
        "text": "Date of birth known or unknown",
        "type": "choice",
        "required": True,
        "extension": [RADIO, HORIZONTAL],
        "answerOption": options("Known", "Unknown"),
    }


# --------------------------------------------------------- answer options
LOCATION_OF_INVESTIGATION = [o["valueCoding"]["display"] for o in mpox_idx["mpox-investigation-location"]["answerOption"]]
MARITAL = [o["valueCoding"]["display"] for o in mpox_idx["mpox-marital-status"]["answerOption"]]
OCCUPATION = [o["valueCoding"]["display"] for o in mpox_idx["mpox-occupation"]["answerOption"]]
EDUCATION = [o["valueCoding"]["display"] for o in mpox_idx["mpox-education"]["answerOption"]]
RESPONDENT = [o["valueCoding"]["display"] for o in mpox_idx["mpox-respondent"]["answerOption"]]
RELATIONSHIP = [o["valueCoding"]["display"] for o in mpox_idx["mpox-respondent-relationship"]["answerOption"]]
CARE_TYPE = [o["valueCoding"]["display"] for o in mpox_idx["mpox-care-type"]["answerOption"]]
CASE_STATUS = [o["valueCoding"]["display"] for o in mpox_idx["mpox-case-status"]["answerOption"]]
DEATH_PLACE = [o["valueCoding"]["display"] for o in mpox_idx["mpox-death-place"]["answerOption"]]

# Cholera-specific lists: from the dictionary's descriptions and logic where it gives them;
# the rest are proposals awaiting confirmation.
OPTIONS = {
    "location_of_investigation": LOCATION_OF_INVESTIGATION,
    "type_of_case": ["Suspected", "Confirmed", "Epidemiologically linked"],
    "sex": ["Male", "Female"],
    "pregnant": list(YES_NO_UNKNOWN),
    "marital_status": MARITAL,
    "occupation": OCCUPATION,
    "level_of_education": EDUCATION,
    "insurance_cover": list(YES_NO),
    "type_of_residence": ["Rural", "Urban", "Other"],
    "head_of_household": list(YES_NO),
    "respondent": RESPONDENT,
    "respondent_relationship": RELATIONSHIP,
    "level_of_hydration": ["No dehydration", "Some dehydration", "Severe dehydration"],
    "stool_appearance": ["Rice-water", "Watery", "Bloody", "Formed"],
    "type_of_care": CARE_TYPE,
    "place_of_management": ["CTC", "CTU", "ORP", "General ward", "Home"],
    "referred_from_another_facility": list(YES_NO),
    "treatment_plan": ["Plan A", "Plan B", "Plan C"],
    "ors_given": list(YES_NO),
    "iv_fluids_given": list(YES_NO),
    "iv_fluid_type": ["Ringer's Lactate", "Normal Saline", "Other"],
    "taken_antibiotics": list(YES_NO_UNKNOWN),
    "outcome_of_case": ["Alive", "Dead"],
    "place_of_death": DEATH_PLACE,
    "status_of_case": CASE_STATUS,
    "vaccinated": list(YES_NO_UNKNOWN),
    "water_source": ["Piped water", "Borehole", "Protected well", "Unprotected well", "River or stream",
                     "Lake or dam", "Water vendor or kiosk", "Rainwater", "Other (specify)"],
    "other_water_source": list(YES_NO_UNKNOWN),
    "other_water_source_treated": list(YES_NO_UNKNOWN),
    "other_water_source_treatment_method": ["Boiling", "Chlorination", "Filtration", "Solar disinfection",
                                            "Other (specify)"],
    "external_food_consumed": list(YES_NO_UNKNOWN),
    "food_consumed": ["Street food", "Restaurant food", "Raw or undercooked seafood", "Cold cooked food",
                      "Fruit or vegetables", "Food at a funeral or gathering", "Other"],
    "methods_of_waste_disposal": ["Flush toilet", "Pit latrine", "Open defecation", "Bucket", "Other (specify)"],
    "waste_disposal_shared": list(YES_NO),
    "handwashing_moments": ["After using the toilet", "Before eating", "Before preparing food",
                            "After cleaning a child", "Before feeding a child", "After caring for a sick person",
                            "Other (specify)"],
    "handwashing_with_soap": list(YES_NO),
    "contact_with_a_suspected_or_confirmed_case": list(YES_NO_UNKNOWN),
    "type_of_contact": ["Household member", "Caregiver", "Shared meal", "Funeral attendance",
                        "Health care worker", "Other"],
    "travelled_outside_residence": list(YES_NO_UNKNOWN),
    "attended_social_gathering": list(YES_NO_UNKNOWN),
    "type_of_social_event": ["Wedding", "Funeral", "Party", "Religious gathering", "Market", "Other (specify)"],
    "attended_funeral": list(YES_NO_UNKNOWN),
    "contact_relationship": RELATIONSHIP,
    "contact_symptomatic": list(YES_NO),
    "contact_chemoprophylaxis_given": list(YES_NO),
    "contact_ocv_given": list(YES_NO),
    "cholera_sample_type": ["Stool", "Rectal swab"],
    "cholera_transport_medium": ["Cary-Blair", "Alkaline peptone water", "None", "Other"],
    "cholera_rdt_done": list(YES_NO),
    "cholera_rdt_result": ["Positive O1", "Positive O139", "Positive O1 & O139", "Negative", "Invalid"],
    "cholera_culture_result": ["V. cholerae isolated", "Not isolated", "Contaminated", "Pending"],
    "cholera_serogroup": ["O1", "O139", "Non-O1/non-O139"],
    "cholera_serotype": ["Ogawa", "Inaba", "Hikojima"],
    "cholera_ast_done": list(YES_NO),
    "sample_collected": list(YES_NO_UNKNOWN),
    "type_of_sample": ["Stool", "Rectal swab", "Other (specify)"],
    "laboratory_tests": ["RDT", "Culture", "PCR", "AST", "Other (specify)"],
    "preliminary_tests_done": list(YES_NO),
    "preliminary_laboratory_result": ["Positive", "Negative", "Indeterminate"],
    "final_laboratory_result": ["Positive", "Negative", "Indeterminate", "Pending"],
    "final_classification": ["Suspected", "Confirmed", "Epidemiologically linked", "Discarded"],
}

for _row in rows:
    if _row["Field Name"].startswith("symptom_"):
        OPTIONS[_row["Field Name"]] = list(YES_NO_UNKNOWN)

# Choice questions answered from the contained country list.
COUNTRY_QUESTIONS = {"country_of_nationality", "country", "destination_country"}

# --------------------------------------------------------- conditions
FINAL_ANSWERED = [eq("final_laboratory_result", d) for d in ("Positive", "Negative", "Indeterminate")]
ENABLE_WHEN = {
    "location_of_investigation_other": [eq("location_of_investigation", "Other (specify)")],
    "pregnant": [eq("sex", "Female")],
    "occupation_other": [eq("occupation", "Other (specify)")],
    "date_of_birth": [eq(DOB_KNOWN, "Known")],
    "age_years": [eq(DOB_KNOWN, "Unknown")],
    "age_months": [eq(DOB_KNOWN, "Unknown")],
    "age_days": [eq(DOB_KNOWN, "Known")],
    "name_of_head_of_household": [eq("head_of_household", "No")],
    "respondent_family_name": [{"question": "respondent", "operator": "!=", "answerCoding": coding("Patient")}],
    "respondent_given_name": [{"question": "respondent", "operator": "!=", "answerCoding": coding("Patient")}],
    "respondent_address": [{"question": "respondent", "operator": "!=", "answerCoding": coding("Patient")}],
    "respondent_phone_number": [{"question": "respondent", "operator": "!=", "answerCoding": coding("Patient")}],
    "respondent_relationship": [{"question": "respondent", "operator": "!=", "answerCoding": coding("Patient")}],
    "stool_appearance": [eq("symptom_diarrhoea", "Yes")],
    "number_of_stools_24h": [eq("symptom_diarrhoea", "Yes")],
    "health_facility_name": [eq("type_of_care", "Inpatient"), eq("type_of_care", "Outpatient")],
    "date_of_admission": [eq("type_of_care", "Inpatient")],
    "inpatient_number": [eq("type_of_care", "Inpatient")],
    "outpatient_number": [eq("type_of_care", "Outpatient")],
    "name_of_referring_facility": [eq("referred_from_another_facility", "Yes")],
    "iv_fluid_type": [eq("iv_fluids_given", "Yes")],
    "iv_fluid_volume_litres": [eq("iv_fluids_given", "Yes")],
    "name_of_the_antibiotic": [eq("taken_antibiotics", "Yes")],
    "date_of_death": [eq("outcome_of_case", "Dead")],
    "place_of_death": [eq("outcome_of_case", "Dead")],
    "status_of_case": [eq("outcome_of_case", "Alive")],
    "date_of_discharge": [eq("status_of_case", "Discharged")],
    "number_of_doses": [eq("vaccinated", "Yes")],
    "date_of_last_vaccination": [eq("vaccinated", "Yes")],
    "water_sources_other": [eq("water_source", "Other (specify)", "other-specify")],
    "other_water_source_treated": [eq("other_water_source", "Yes")],
    "other_water_source_treatment_method": [eq("other_water_source_treated", "Yes")],
    "other_water_source_treatment_method_other": [
        eq("other_water_source_treatment_method", "Other (specify)", "other-specify")],
    "food_consumed": [eq("external_food_consumed", "Yes")],
    "name_of_vendor_or_place": [eq("external_food_consumed", "Yes")],
    "method_of_waste_disposal_other": [eq("methods_of_waste_disposal", "Other (specify)", "other-specify")],
    "handwashing_moments_other": [eq("handwashing_moments", "Other (specify)", "other-specify")],
    "type_of_contact": [eq("contact_with_a_suspected_or_confirmed_case", "Yes")],
    "place_of_interaction": [eq("contact_with_a_suspected_or_confirmed_case", "Yes")],
    "destination_country": [eq("travelled_outside_residence", "Yes")],
    "destination_county": [{"question": "destination_country", "operator": "=",
                            "answerCoding": {"system": "urn:iso:std:iso:3166", "code": "KE", "display": "Kenya"}}],
    "destination_subcounty": [{"question": "destination_country", "operator": "=",
                               "answerCoding": {"system": "urn:iso:std:iso:3166", "code": "KE", "display": "Kenya"}}],
    "travel_destination_city": [eq("travelled_outside_residence", "Yes")],
    "date_of_arrival": [eq("travelled_outside_residence", "Yes")],
    "date_of_departure": [eq("travelled_outside_residence", "Yes")],
    "type_of_social_event": [eq("attended_social_gathering", "Yes")],
    "type_of_social_event_other": [eq("type_of_social_event", "Other (specify)", "other-specify")],
    "location_of_event": [eq("attended_social_gathering", "Yes")],
    "date_of_event": [eq("attended_social_gathering", "Yes")],
    "description_of_social_event": [eq("attended_social_gathering", "Yes")],
    "cholera_rdt_result": [eq("cholera_rdt_done", "Yes")],
    "cholera_serogroup": [eq("cholera_culture_result", "V. cholerae isolated")],
    "cholera_serotype": [eq("cholera_serogroup", "O1")],
    "cholera_ast_results": [eq("cholera_ast_done", "Yes")],
    "type_of_sample": [eq("sample_collected", "Yes")],
    "type_of_sample_other": [eq("type_of_sample", "Other (specify)", "other-specify")],
    "specimen_id": [eq("sample_collected", "Yes")],
    "date_of_collection": [eq("sample_collected", "Yes")],
    "laboratory_tests": [eq("sample_collected", "Yes")],
    "laboratory_tests_other": [eq("laboratory_tests", "Other (specify)", "other-specify")],
    "preliminary_result": [eq("sample_collected", "Yes")],
    "preliminary_tests_done": [eq("sample_collected", "Yes")],
    "date_of_preliminary_result": [eq("preliminary_tests_done", "Yes")],
    "preliminary_laboratory_result": [eq("preliminary_tests_done", "Yes")],
    "preliminary_laboratory_result_narration": [eq("preliminary_tests_done", "Yes")],
    "preliminary_laboratory_facility": [eq("preliminary_tests_done", "Yes")],
    "final_result": [eq("sample_collected", "Yes")],
    "final_laboratory_result": [eq("sample_collected", "Yes")],
    "date_of_final_laboratory_result": FINAL_ANSWERED,
    "final_laboratory_result_narration": FINAL_ANSWERED,
    "final_laboratory_facility": FINAL_ANSWERED,
}

# Dates: other dates they may not come before / after.
NOT_BEFORE = {
    "date_first_seen": ("date_of_onset", "Date first seen cannot be before the date of onset"),
    "date_of_admission": ("date_of_onset", "Date of admission cannot be before the date of onset"),
    "date_of_death": ("date_of_onset", "Date of death cannot be before the date of onset"),
    "date_of_discharge": ("date_of_admission", "Date of discharge cannot be before the date of admission"),
    "date_of_departure": ("date_of_arrival", "Date of departure cannot be before the date of arrival"),
    "date_of_collection": ("date_of_onset", "Date of collection cannot be before the date of onset"),
    "date_of_final_laboratory_result": ("date_of_collection",
                                        "Date of final result cannot be before the date of collection"),
    "date_of_preliminary_result": ("date_of_collection",
                                   "Date of preliminary result cannot be before the date of collection"),
}
NOT_AFTER = {
    "date_of_onset": ("date_of_investigation", "Date of onset cannot be after the date of investigation"),
}
# Dates that may be in the future (none of the dictionary's): every other date is up to today.
FUTURE_OK = set()

INTEGER_LIMITS = {
    "age_years": (0, 150), "age_months": (0, 11), "age_days": (0, None),
    "number_of_stools_24h": (0, None), "number_of_doses": (0, 2), "contact_age_years": (0, 120),
}
DECIMAL_FIELDS = {"iv_fluid_volume_litres"}
DROP_DOWN_FIELDS = {"location_of_investigation", "marital_status", "occupation", "level_of_education",
                    "type_of_residence", "respondent_relationship", "level_of_hydration", "stool_appearance",
                    "place_of_management", "iv_fluid_type", "status_of_case", "other_water_source_treatment_method",
                    "type_of_contact", "type_of_social_event", "contact_relationship", "cholera_sample_type",
                    "cholera_transport_medium", "cholera_rdt_result", "cholera_culture_result",
                    "cholera_serogroup", "cholera_serotype", "type_of_sample"}

ENTRY_FORMATS = {
    "EPID": "e.g. KEN-NAI-ROY-001",
    "national_id": "National ID, alien ID or manifest number (refugees only)",
    "date_of_birth": "yyyy-mm-dd",
    "age_months": "0 to 11, if known",
    "age_years": "Estimated age in years (99 if it cannot be estimated)",
    "landmark": "e.g. School, Mosque, Church, Hill, River, Stage, Chief's Camp",
    "phone_number": "+2547000000000 if unavailable",
    "symptoms_specified": "Separate with commas if multiple",
    "water_sources_other": "Separate with commas if multiple",
    "method_of_waste_disposal_other": "Separate with commas if multiple",
    "handwashing_moments_other": "Separate with commas if multiple",
}


# ------------------------------------------------------------- build items
def dictionary_code(row):
    return [{"system": DICT_SYSTEM, "code": row["Field Name"], "display": row["Form Name"]}]


def text_of(row):
    return row["Field Label"].strip()


def make_item(row):
    name, ftype = row["Field Name"], row["Field Type"]
    item = {"linkId": name, "code": dictionary_code(row), "text": text_of(row)}
    ext = []
    required = row["Field Validator"].strip() == "required" or name == "date_of_birth"

    if ftype == "title":
        item["type"] = "display"
        required = False
    elif ftype == "hidden":
        item["type"] = "string"
        ext.append({"url": HIDDEN, "valueBoolean": True})
        if name == "principal_field":
            ext += [calc(principal_expression())] + variables_for(principal_expression())
    elif ftype == "large_string":
        item["type"] = "text"
    elif ftype == "phone":
        item["type"] = "string"
        ext += copy.deepcopy(PHONE)
    elif ftype in ("string", "Ident") and name not in AGE_FIELDS:
        item["type"] = "string"
    elif ftype == "number" or name in AGE_FIELDS:
        if name in DECIMAL_FIELDS:
            item["type"] = "decimal"
            ext.append({"url": MIN_VALUE, "valueDecimal": 0})
        else:
            item["type"] = "integer"
            low, high = INTEGER_LIMITS.get(name, (0, None))
            ext.append({"url": MIN_VALUE, "valueInteger": low})
            if high is not None:
                ext.append({"url": MAX_VALUE, "valueInteger": high})
    elif ftype == "date":
        item["type"] = "date"
        if name not in FUTURE_OK:
            ext += copy.deepcopy(PAST_DATE)
    elif ftype in ("radio_group", "single_select", "multiple_select"):
        item["type"] = "choice"
        if name in COUNTRY_QUESTIONS:
            ext.append(DROP_DOWN)
            item["answerValueSet"] = "#countries"
        elif name == "disease":
            ext.append(RADIO)
            item["answerOption"] = [{"valueCoding": coding("Cholera"), "initialSelected": True}]
            item["readOnly"] = True
        elif name == "outbreak_event_id":
            # No outbreak (public health event) records to pick from yet: the outbreak's name or ID.
            item["type"] = "string"
            ext.append({"url": ENTRY_FORMAT, "valueString": "Outbreak name or ID"})
        else:
            if ftype == "multiple_select":
                ext.append(CHECK_BOX)
                item["repeats"] = True
            elif name in DROP_DOWN_FIELDS:
                ext.append(DROP_DOWN)
            else:
                ext.append(RADIO)
                if len(OPTIONS[name]) <= 3:
                    ext.append(HORIZONTAL)
            item["answerOption"] = options(*OPTIONS[name])
    else:
        raise ValueError(f"{name}: field type {ftype}")

    # Calculations (editable: the SDK keeps an answer the user changed).
    if name == "age_days":
        # Shown with a known date of birth; the age in years / months is estimated otherwise.
        ext += [calc(age_days_expression())] + variables_for(age_days_expression())
        item["readOnly"] = True
        required = False
    elif name == "age_months":
        required = False  # as in the other case forms: years are enough for an estimate
    elif name == "treatment_plan":
        ext += [calc(treatment_plan_expression())] + variables_for(treatment_plan_expression())
    elif name == "onset_epi_week":
        item["type"] = "integer"
        item["readOnly"] = True
        ext += [calc(epi_week_expression())] + variables_for(epi_week_expression())

    # Validation logic.
    if name == "date_of_birth":
        ext.append(constraint("date_of_birth-age", "Date of birth must be less than 150 years ago",
                              "%context.answer.value > today() - 150 'years'", "date_of_birth"))
    if name in NOT_BEFORE:
        other, human = NOT_BEFORE[name]
        ext.append(not_before(name, other, human))
    if name in NOT_AFTER:
        other, human = NOT_AFTER[name]
        ext.append(not_after(name, other, human))
    if name == "time_of_onset":
        item["type"] = "time"  # a time picker
    if name in ("EPID", "case_number"):
        # The EPID number is generated when the case is saved (and kept by the HIE); the case
        # number is that EPID number, so neither is typed in.
        ext.append({"url": HIDDEN, "valueBoolean": True})
    if name in ENTRY_FORMATS and not any(e["url"] == ENTRY_FORMAT for e in ext):
        ext.append({"url": ENTRY_FORMAT, "valueString": ENTRY_FORMATS[name]})

    if ext:
        item["extension"] = ext
    if required and item["type"] != "display":
        item["required"] = True
    if name in ENABLE_WHEN:
        item["enableWhen"] = copy.deepcopy(ENABLE_WHEN[name])
        if len(item["enableWhen"]) > 1:
            item["enableBehavior"] = "any"
    return item


def location_item(mpox_link_id, row, link_id=None, country_question="country", county_variable=None):
    """A residence / destination location question, as in the Mpox form (Location lists)."""
    item = copy.deepcopy(mpox_idx[mpox_link_id])
    if link_id:
        item["linkId"] = link_id
    item["code"] = dictionary_code(row)
    item["text"] = text_of(row)
    item["required"] = row["Field Validator"].strip() == "required"
    for e in item.get("enableWhen", []):
        e["question"] = country_question
    if county_variable:
        for e in item["extension"]:
            if e["url"].endswith("answerExpression"):
                e["valueExpression"]["expression"] = f"Location?partof={{{{%{county_variable}}}}}&_sort=name"
    return item


SECTION_TITLES = {}
for r in rows:
    SECTION_TITLES.setdefault(r["Form Name"], r["Form Label"])

# Residence and reporting site reuse the app's location questions (see FormFields).
LOCATION_REUSE = {
    "county": lambda r: location_item("a4-county", r),
    "subcounty": lambda r: location_item("a3-sub-county", r),
    "ward": lambda r: location_item("a2-ward", r),
    "destination_county": lambda r: location_item(
        "a4-county", r, link_id="destination_county", country_question="destination_country"),
    "destination_subcounty": lambda r: location_item(
        "a3-sub-county", r, link_id="destination_subcounty", country_question="destination_country",
        county_variable="destinationCountyName"),
}


def reporting_site(row_county, row_sub_county):
    """The Mpox form's reporting site (one section per user role), with the dictionary's codes."""
    group = mpox_idx["151479012557"]
    site = copy.deepcopy(group["item"][:10])
    assert [i["linkId"] for i in site][-4:] == ["facility_level", "sub_county_level", "county_level",
                                                 "national_level"], [i["linkId"] for i in site]
    for level in site[-4:]:
        for q in level["item"]:
            if q["linkId"].startswith("294367770999"):
                q["code"] = dictionary_code(row_county)
            if q["linkId"].startswith("819946803642"):
                q["code"] = dictionary_code(row_sub_county)
    return site


sections = []
order = []
for r in rows:
    if r["Form Name"] not in order:
        order.append(r["Form Name"])

for form_name in order:
    section_rows = [r for r in rows if r["Form Name"] == form_name]
    first = form_name == "case_investigation_cholera"
    group = {
        # The first page is the reporting-site group every case form starts with.
        "linkId": "151479012557" if first else form_name,
        "code": [{"system": DICT_SYSTEM, "code": form_name, "display": SECTION_TITLES[form_name]}],
        "text": "Case Investigation" if first else SECTION_TITLES[form_name],
        "type": "group",
        "extension": [copy.deepcopy(PAGE)],
        "item": [],
    }
    items = group["item"]
    if first:
        items += reporting_site(row_by_name["reporting_county"], row_by_name["reporting_subcounty"])
    for r in section_rows:
        name = r["Field Name"]
        if name in ("reporting_county", "reporting_subcounty"):
            continue  # in the reporting site above
        if name in LOCATION_REUSE:
            items.append(LOCATION_REUSE[name](r))
        else:
            if name == "date_of_birth":
                items.append(dob_known_item())
            items.append(make_item(r))
    if form_name == "household_contacts_cholera":
        # A page holding the repeating group: one entry per household contact (none to start).
        contact = {
            "linkId": "household_contact",
            "code": [{"system": DICT_SYSTEM, "code": form_name, "display": SECTION_TITLES[form_name]}],
            "text": "Household contact",
            "type": "group",
            "repeats": True,
            "item": items[:],
        }
        group["item"] = [contact]
    sections.append(group)

# ------------------------------------------------------------ split into forms
# As for the other ORM diseases: the case investigation form (CIF) is filled when the case is
# registered; laboratory results and the case outcome are separate forms filled later, each saved
# as a child record of the case (shown on its own tab of the case summary).
LAB_FIELDS = [
    "cholera_culture_result", "cholera_serogroup", "cholera_serotype", "cholera_ast_done", "cholera_ast_results",
    "preliminary_result", "preliminary_tests_done", "date_of_preliminary_result", "preliminary_laboratory_result",
    "preliminary_laboratory_result_narration", "preliminary_laboratory_facility",
    "final_result", "final_laboratory_result", "date_of_final_laboratory_result",
    "final_laboratory_result_narration", "final_laboratory_facility", "final_classification",
    "automatically_updated",
]
OUTCOME_FIELDS = ["outcome_of_case", "date_of_death", "place_of_death", "status_of_case", "date_of_discharge"]
# The CIF's specimen collection page, in the order it is asked.
SPECIMEN_FIELDS = [
    "sample_collected", "cholera_sample_type", "type_of_sample", "type_of_sample_other", "specimen_id",
    "date_of_collection", "cholera_transport_medium", "laboratory_tests", "laboratory_tests_other",
    "cholera_rdt_done", "cholera_rdt_result",
]
# Asked only when a sample was collected (in the CIF).
SPECIMEN_FOLLOW_UPS = {"cholera_sample_type", "cholera_transport_medium", "cholera_rdt_done"}

all_items = {}


def index_items(items):
    for it in items:
        all_items[it["linkId"]] = it
        index_items(it.get("item", []))


index_items(sections)


def take(link_ids):
    return [copy.deepcopy(all_items[l]) for l in link_ids]


def plain_group(link_id, form_name, text, items):
    return {"linkId": link_id,
            "code": [{"system": DICT_SYSTEM, "code": form_name, "display": SECTION_TITLES[form_name]}],
            "text": text, "type": "group", "item": items}


moved = set(LAB_FIELDS) | set(OUTCOME_FIELDS) | set(SPECIMEN_FIELDS)
cif_sections = []
for section in sections:
    if section["linkId"] in ("laboratory_information_cholera", "laboratory"):
        continue

    def keep(items):
        out = []
        for it in items:
            if it["linkId"] in moved:
                continue
            if it.get("item"):
                it = dict(it, item=keep(it["item"]))
            out.append(it)
        return out

    cif_sections.append(dict(section, item=keep(section["item"])))

specimen = take(SPECIMEN_FIELDS)
for it in specimen:
    if it["linkId"] in SPECIMEN_FOLLOW_UPS:
        it["enableWhen"] = [eq("sample_collected", "Yes")]
specimen_page = copy.deepcopy(next(s for s in sections if s["linkId"] == "laboratory"))
specimen_page["text"] = "Specimen Collection"
specimen_page["item"] = specimen
cif_sections.append(specimen_page)

lab_items = take(LAB_FIELDS)
for it in lab_items:
    # The lab form stands alone: its questions show whatever the CIF says about samples.
    it["enableWhen"] = [e for e in it.get("enableWhen", []) if e["question"] != "sample_collected"]
    if not it["enableWhen"]:
        del it["enableWhen"]
        it.pop("enableBehavior", None)
lab_sections = [
    plain_group("laboratory_information_cholera", "laboratory_information_cholera", "Culture & Serotyping",
                lab_items[:5]),
    plain_group("laboratory", "laboratory", "Laboratory Results", lab_items[5:]),
]
outcome_sections = [
    plain_group("clinical_care_cholera", "clinical_care_cholera", "Case Outcome", take(OUTCOME_FIELDS)),
]


def child_form(title, items):
    return {"resourceType": "Questionnaire", "meta": copy.deepcopy(mpox["meta"]), "title": title,
            "status": "draft", "item": items}


questionnaire = {
    "resourceType": "Questionnaire",
    "meta": copy.deepcopy(mpox["meta"]),
    "extension": copy.deepcopy(mpox["extension"]),
    "contained": copy.deepcopy(mpox["contained"]),
    "title": "Cholera Case Investigation Form",
    "status": "draft",
    "item": cif_sections,
}
# Residence and travel destination location lists.
variables = questionnaire["extension"]
entry_mode = variables.pop()  # entryMode stays last
assert entry_mode["url"].endswith("entryMode"), entry_mode
variables.append({"url": "http://hl7.org/fhir/StructureDefinition/variable", "valueExpression": {
    "name": "destinationCountyName", "language": "text/fhirpath",
    "expression": "%resource.descendants().where(linkId='destination_county').answer.value.reference"}})
variables.append(entry_mode)

forms = {
    "cholera-case.json": questionnaire,
    "cholera-lab-results.json": child_form("Cholera Lab Information", lab_sections),
    "cholera-case-outcome.json": child_form("Cholera Case Outcome", outcome_sections),
}

# Every dictionary field is in exactly one form (by code).
codes = []


def collect(items):
    for i in items:
        if i["type"] != "group":
            for c in i.get("code", []):
                codes.append(c["code"])
        collect(i.get("item", []))


for form in forms.values():
    collect(form["item"])
missing = set(row_by_name) - set(codes)
assert not missing, missing

def direct_lookups(form):
    """Points calculation variables straight at their question (%resource.item.where(...)...)
    instead of searching the whole response with descendants(): fewer nodes visited and far less
    garbage on every answer, which matters because the SDK recalculates on every keystroke."""
    paths = {}

    def walk(items, path, repeats):
        for i in items:
            step = f"{path}.item.where(linkId='{i['linkId']}')"
            here = repeats or i.get("repeats", False)
            paths[i["linkId"]] = None if repeats else step
            # A question's sub-questions sit under its answer; a group's under the group.
            walk(i.get("item", []), step if i["type"] == "group" else f"{step}.answer", here)

    walk(form["item"], "%resource", False)

    def rewrite(items):
        for i in items:
            if any(e["url"] == CALC for e in i.get("extension", [])):
                for e in i["extension"]:
                    if e["url"] != VARIABLE:
                        continue
                    m = re.fullmatch(r"%resource\.descendants\(\)\.where\(linkId='([^']+)'\)(\..*)",
                                     e["valueExpression"]["expression"])
                    if m and paths.get(m.group(1)):
                        e["valueExpression"]["expression"] = paths[m.group(1)] + m.group(2)
            rewrite(i.get("item", []))

    rewrite(form["item"])


for name, form in forms.items():
    direct_lookups(form)
    out = ASSETS / name
    out.write_text(json.dumps(form, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote", out)
print("dictionary fields:", len(set(codes)))
