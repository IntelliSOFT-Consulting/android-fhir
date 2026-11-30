package com.icl.surveillance.fhir.forms

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.icl.surveillance.models.QuestionnaireAnswer
import com.icl.surveillance.utils.FormatterClass
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.hl7.fhir.r4.model.HumanName

/** Watch Log Tool (PHEOC call log): serial numbers, record names and triage rules. */
object WatchLogs {

    private const val PREFIX = "PHEOC"
    private const val PREF_LAST = "watchLogLastSerial-"
    private val DAY = DateTimeFormatter.BASIC_ISO_DATE

    /** Answers (display) of a signal call that make it a Public Health Signal (SOP 5). */
    private val SIGNAL_ANSWERS = setOf("Yes", "Unsure")

    /**
     * `PHEOC-<yyyyMMdd>-<device>-<NNNN>`: numbered per device and day, so devices logging offline
     * never give two calls the same number.
     */
    fun serial(date: LocalDate, device: String, number: Int): String =
        "$PREFIX-${date.format(DAY)}-${device.uppercase()}-${number.toString().padStart(4, '0')}"

    /** The call number of [serial], or null when it is not a Watch Log serial. */
    fun numberOf(serial: String?): Int? =
        serial?.trim()?.takeIf { it.startsWith("$PREFIX-") }?.substringAfterLast('-')?.toIntOrNull()

    /** The serial the next call logged today on this device gets (not reserved until saved). */
    fun nextSerial(context: Context, date: LocalDate = LocalDate.now()): String {
        val last = FormatterClass().getSharedPref(PREF_LAST + date.format(DAY), context)?.toIntOrNull() ?: 0
        return serial(date, deviceCode(context), last + 1)
    }

    /** Records [serial] as used, so the next call gets the number after it. */
    fun markUsed(context: Context, serial: String?) {
        val number = numberOf(serial) ?: return
        val day = serial!!.trim().split('-').getOrNull(1) ?: return
        val formatter = FormatterClass()
        val last = formatter.getSharedPref(PREF_LAST + day, context)?.toIntOrNull() ?: 0
        if (number > last) formatter.saveSharedPref(PREF_LAST + day, number.toString(), context)
    }

    /** Four characters identifying this device (from its Android ID). */
    @SuppressLint("HardwareIds")
    private fun deviceCode(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.filter { it.isLetterOrDigit() }?.takeLast(4)?.takeIf { it.length == 4 } ?: "0000"

    /** Whether the screening answer makes the call a Public Health Signal ("If in doubt, escalate"). */
    fun isSignal(signalAnswer: String?): Boolean = signalAnswer?.trim() in SIGNAL_ANSWERS

    /** The call's priority: High for any signal (the Priority question is then not asked). */
    fun priorityOf(signalAnswer: String?, priority: String?): String =
        if (isSignal(signalAnswer)) "High" else priority.orEmpty()

    /** The record is named after the caller; "Declined Caller" or "Unknown Caller" otherwise. */
    fun nameOf(answers: List<QuestionnaireAnswer>): HumanName {
        val name = HumanName()
        answers.answerOf(FormFields.WatchLog.CALLER_NAME)?.trim()?.takeIf { it.isNotEmpty() }?.let { caller ->
            val words = caller.split(Regex("\\s+"))
            name.family = words.last()
            words.dropLast(1).forEach { name.addGiven(it) }
            return name
        }
        val declined = answers.answerOf(FormFields.WatchLog.CALLER_NAME_STATUS) == "Declined"
        name.family = "Caller"
        name.addGiven(if (declined) "Declined" else "Unknown")
        return name
    }
}
