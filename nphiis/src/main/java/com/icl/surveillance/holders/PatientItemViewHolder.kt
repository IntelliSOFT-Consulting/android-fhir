package com.icl.surveillance.holders

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.icl.surveillance.fhir.forms.FormFields
import com.icl.surveillance.R
import com.icl.surveillance.databinding.PatientListItemViewBinding
import com.icl.surveillance.fhir.forms.toCaseSlug
import com.icl.surveillance.ui.patients.PatientListViewModel
import com.icl.surveillance.utils.FormatterClass
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.WeekFields
import java.util.Locale
import timber.log.Timber

class PatientItemViewHolder(binding: PatientListItemViewBinding) :
    RecyclerView.ViewHolder(binding.root) {
    private val nameView: TextView = binding.name
    private val parentLayout: LinearLayout = binding.lnParentHolder
    private val parentOriginal: LinearLayout = binding.lnParentOriginal
    private val epid: TextView = binding.epid
    private val county: TextView = binding.county
    private val subCounty: TextView = binding.subCounty
    private val dateReported: TextView = binding.dateReported
    private val status: TextView = binding.tvFinal
    private val labResults: TextView = binding.labResults
    private val tvLabLabel: TextView = binding.tvLabLabel
    private val tvFinalClassificationLabel: TextView = binding.tvFinalClassificationLabel
    private val tvPatientNameLabel: TextView = binding.tvPatientNameLabel
    private val tvDateLabel: TextView = binding.tvDateLabel
    private val lnNameAndEpid: LinearLayout = binding.lnNameAndEpid
    private val lnFinalClassification: LinearLayout = binding.lnFinalClassification


    private val mpoxCounty: TextView = binding.mpoxCounty
    private val mpoxSubCounty: TextView = binding.mpoxSubCounty
    private val date: TextView = binding.date
    private val type: TextView = binding.type
    private val tvType: TextView = binding.tvType
    private val teamNumber: TextView = binding.teamNumber
    private val supervisorName: TextView = binding.supervisorName
    private val tvTeamNumberLabel: TextView = binding.tvTeamNumberLabel
    private val lnDateResultsLabel: LinearLayout = binding.tvDateResultsLabel
    private val tvDateResultsValue: LinearLayout = binding.tvDateResultsValue
    private val tvEpidLabel: TextView = binding.tvEpidLabel
    private val lnCountyLabels: LinearLayout = binding.lnCountyLabels
    private val lnCountyDetails: LinearLayout = binding.lnCountyDetails


    fun bindTo(
        patientItem: PatientListViewModel.PatientItem,
        onItemClicked: (PatientListViewModel.PatientItem) -> Unit,
        listingTitle: String,
        context: Context
    ) {
        this.nameView.text = patientItem.name
        // Until the server adds the case number the device holds only the prefix ("...-CHL-").
        this.epid.text = patientItem.epid.takeUnless { it.trim().endsWith("-") } ?: "Pending sync"
        this.county.text = patientItem.county
        this.subCounty.text = patientItem.subCounty
        this.dateReported.text = patientItem.caseOnsetDate
        this.labResults.text = patientItem.labResults


        try {
            if (listingTitle.isNotEmpty()) {
                if (listingTitle.contains("VL Case List")) {
                    this.tvFinalClassificationLabel.text = "Final Diagnosis"
                }
            }
        } catch (e: Exception) {
            Timber.e(e)
        }

        // what is the current case we are dealing with?
        val current = FormatterClass().getSharedPref("currentCase", context)

        if (current != null) {
            val slug = current.toCaseSlug()
            when (slug) {
                "mpox-register" -> {
                    if (!patientItem.epid.startsWith("KEN")) {
                        this.lnCountyLabels.visibility = View.GONE
                        this.lnCountyDetails.visibility = View.GONE
                        this.labResults.text = patientItem.subCounty
                    }

                    this.lnFinalClassification.visibility = View.GONE
                    this.tvDateLabel.text = "Occupation"
                    this.tvLabLabel.text = "Vaccination Center"
                    this.labResults.text = patientItem.vaccinationCenter
                    this.dateReported.text = patientItem.occupation
                    this.tvEpidLabel.text = "Serial Number"
                }

                "mpox-supervisor-checklist", "mpox-tally-sheet" -> {
                    this.parentLayout.visibility = View.VISIBLE
                    this.parentOriginal.visibility = View.GONE
                    this.mpoxCounty.text = patientItem.county
                    this.mpoxSubCounty.text = patientItem.subCounty
                    this.date.text = patientItem.caseOnsetDate
                    if (slug == "mpox-tally-sheet") {
                        this.tvType.text = "Campaign Day"
                        this.tvTeamNumberLabel.text = "Team Number"
                    }
                    this.type.text = patientItem.campaignDate
                    this.supervisorName.text = patientItem.supervisorName
                    this.teamNumber.text = patientItem.teamNumber


                }

                // Alerts have no illness dates, lab results or classification.
                "alert-rumor-log" -> {
                    this.lnFinalClassification.visibility = View.GONE
                    this.tvEpidLabel.text = "Alert No"
                    this.tvDateLabel.text = "Date of Alert"
                    this.tvPatientNameLabel.text = "Alert"
                    // Alerts saved with the earlier Alert Log show whether it is a suspected case.
                    this.tvLabLabel.text =
                        if (patientItem.labResults.isBlank() || patientItem.labResults in FormFields.AlertLog.RISK_LEVELS) {
                            "Risk Level"
                        } else {
                            "Suspected case"
                        }
                    this.labResults.text = patientItem.labResults
                }

                // Mpox cases: the type of case on the date line (contacts are listed by date of contact).
                "mpox-case-investigation" -> {
                    this.tvDateLabel.text =
                        if (com.icl.surveillance.fhir.forms.MpoxCases.isContact(patientItem.caseType)) "Date of Contact"
                        else "Date of Onset"
                    this.tvLabLabel.text = "Lab Result"
                    this.tvFinalClassificationLabel.text = "Final Classification"
                }

                // Cholera cases: lab result from the form's laboratory sections, and the final
                // classification (the type of case until the laboratory classifies it).
                "cholera-case-investigation" -> {
                    this.tvDateLabel.text = "Date of Onset"
                    this.tvLabLabel.text = "Lab Result"
                    this.labResults.text = patientItem.labResults
                    this.tvFinalClassificationLabel.text = "Final Classification"
                }

                // Mpox preparedness: the county's readiness score and whether it has a confirmed case.
                "mpox-preparedness-assessment" -> {
                    this.tvPatientNameLabel.text = "Assessment"
                    this.tvEpidLabel.text = "County"
                    this.epid.text = patientItem.county.trim()
                    this.tvDateLabel.text = "Date of Entry"
                    this.tvLabLabel.text = "Readiness Score"
                    this.labResults.text = patientItem.labResults
                    this.tvFinalClassificationLabel.text = "Confirmed Case in County"
                }

                // FVD alerts: when notified, what was reported and the verification conclusion.
                // Watch Log calls: serial, call type and priority, and the call's status.
                "watch-log" -> {
                    this.tvPatientNameLabel.text = "Caller"
                    this.tvEpidLabel.text = "Serial No"
                    this.epid.text = patientItem.epid
                    this.tvDateLabel.text = "Call Date"
                    this.tvLabLabel.text = "Type · Priority"
                    this.labResults.text = patientItem.labResults
                    this.tvFinalClassificationLabel.text = "Status"
                }

                "fvd-alert-notification" -> {
                    this.tvPatientNameLabel.text = "Alert"
                    this.tvEpidLabel.text = "Alert No"
                    this.epid.text = patientItem.epid.ifBlank { "Pending sync" }
                    this.tvDateLabel.text = "Notification Date"
                    this.tvLabLabel.text = "Nature of Alert"
                    this.labResults.text = patientItem.labResults
                    this.tvFinalClassificationLabel.text = "Verification"
                }

                // A sub-county's daily counts: no person, lab results or classification. The EPID
                // number is assigned by the HIE and arrives with the next sync.
                "evd-daily-snapshot" -> {
                    this.tvPatientNameLabel.text = "Report"
                    this.nameView.text = "EVD Daily Snapshot"
                    this.epid.text = patientItem.epid.ifBlank { "Pending sync" }
                    this.tvDateLabel.text = "Reporting Date"
                    this.tvLabLabel.text = "Alerts · Suspected · Positive"
                    this.labResults.text = patientItem.labResults
                    this.tvFinalClassificationLabel.text = "Contacts followed up"
                    this.status.text = patientItem.status
                }

                "moh-505-reporting-form" -> {
                    this.lnFinalClassification.visibility = View.GONE
                    this.lnNameAndEpid.visibility = View.GONE
                    this.tvDateLabel.text = "Week Ending Date"
                    this.tvLabLabel.text = "Epi Week"

                    val weekOfYear = getWeekOfYear(patientItem.caseOnsetDate)
                    this.labResults.text = "$weekOfYear"
                }
            }
        }

        // VHF Contact List: the columns of the contact form instead of the case columns.
        val isContactList = listingTitle.contains(CONTACT_LIST_TITLE)
        if (isContactList) {
            // The HIE's contact number (CONTACT_ID), else the EPID number until it arrives.
            this.tvEpidLabel.text = "Contact ID"
            this.epid.text = patientItem.contactId.ifBlank { patientItem.epid }
            this.tvDateLabel.text = "Date of Last Contact"
            this.dateReported.text = patientItem.contactDate.ifBlank { "-" }
            // No lab or source-case column on a contact row.
            this.tvLabLabel.visibility = View.GONE
            this.labResults.visibility = View.GONE
            this.tvFinalClassificationLabel.text = "Follow-up Status"
        }

        var final = patientItem.status

        if (!isContactList && patientItem.caseList.trim() != "Case") {
            this.tvLabLabel.visibility = View.INVISIBLE
            this.labResults.visibility = View.INVISIBLE
            final = "Confirmed by EPI Linkage"
        }
        this.status.text = final
        val defaultCaseTextColor = this.status.context.getColor(R.color.case_item_primary_text)
        this.status.setTextColor(defaultCaseTextColor)
        this.labResults.setTextColor(defaultCaseTextColor)
        when (final.trim()) {
            "Confirmed by lab" -> {
                this.status.setTextColor(this.status.context.getColor(R.color.red))
            }

            "Discarded" -> {
                this.status.setTextColor(this.status.context.getColor(R.color.discarded))
            }

            "Compatible/Clinical/Probable" -> {
                this.status.setTextColor(this.status.context.getColor(R.color.compatible))
            }

            "Confirmed by EPI Linkage" -> {
                this.status.setTextColor(this.status.context.getColor(R.color.blue))
            }

            // Snapshot counts ("8 of 10 due") are figures, not a pending status.
            else -> if (current?.toCaseSlug() != "evd-daily-snapshot") {
                // A VHF contact who became symptomatic during the 21-day follow up stands out.
                val color =
                    if (final.trim().startsWith("Symptomatic")) R.color.red else R.color.pending
                this.status.setTextColor(this.status.context.getColor(color))
            }
        }

        if (patientItem.labResults.trim() == "Positive") {
            this.labResults.setTextColor(this.labResults.context.getColor(R.color.red))
        }

        this.itemView.setOnClickListener { onItemClicked(patientItem) }
    }

    private fun getWeekOfYear(dateString: String, pattern: String = "yyyy-MM-dd"): String {
        return try {
            val formatter = DateTimeFormatter.ofPattern(pattern)
            val date = LocalDate.parse(dateString, formatter)
            val weekFields = WeekFields.of(Locale.getDefault())
            date.get(weekFields.weekOfWeekBasedYear())
                .toString()
                .padStart(2, '0') // Ensure two digits for week number
        } catch (e: DateTimeParseException) {
            Timber.d("Invalid date format: ${e.message}")
            ""
        }
    }

    companion object {
        /** Listing title of the VHF contacts list (CaseSelectionFragment). */
        const val CONTACT_LIST_TITLE = "Contact List"
    }

    /** The new ui just shows shortened id with just last 3 characters. */
    private fun getTruncatedId(patientItem: PatientListViewModel.PatientItem): String {
        return patientItem.resourceId.takeLast(3)
    }
}
