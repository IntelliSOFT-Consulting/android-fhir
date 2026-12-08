package com.icl.surveillance.ui.home

import android.app.Application
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import com.icl.surveillance.R


class HomeViewModel(application: Application, private val state: SavedStateHandle) :
    AndroidViewModel(application) {

    fun getLayoutList(): List<Layout> {
        return Layout.values().toList()
    }

    fun getDiseasesList(int: Int): List<Diseases> {
        return Diseases.values().filter { it.count == int }.toList()
    }


    fun getNotifiableList(): List<Diseases> {
        return Diseases.values().filter { it.count == 0 }.toList()
    }

    fun getMassList(): List<Diseases> {
        return Diseases.values().filter { it.count == 1 }.toList()
    }

    fun getCaseList(): List<Diseases> {
        return Diseases.values().filter { it.count == 2 }.toList()
    }

    fun getSocialList(): List<Diseases> {
        return Diseases.values().filter { it.count == 3 }.toList()
    }

    fun getMOHList(): List<Diseases> {
        return Diseases.values().filter { it.count == 100 }.toList()
    }

    /** Tools of the ADaM module (home tile [Layout.ADAM]). */
    fun getAdamList(): List<Diseases> {
        return Diseases.values().filter { it.count == ADAM_STAGE && it !in HIDDEN }.toList()
    }

    /** Tools of the EOC module (home tile [Layout.EOC]). */
    fun getEocList(): List<Diseases> {
        return Diseases.values().filter { it.count == EOC_STAGE }.toList()
    }

    fun getAssessmentList(): List<Diseases> {
        return Diseases.values().filter { it.count == 4 }.toList()
    }


    enum class Diseases(
        @DrawableRes val iconId: Int,
        @StringRes val textId: Int,
        val count: Int,
        val level: Int
    ) {

        RUMOR_TOOL(
            R.drawable.searching,
            R.string.rumor_tool, 3, 30
        ),
        SOCIAL_INV(
            R.drawable.searching,
            R.string.social_inv, 3, 31
        ),
        VL_FORM(
            R.drawable.searching,
            R.string.vl_form, 2, 20
        ),

        // ADaM
        VHF(
            R.drawable.searching,
            R.string.vhf_form, HomeViewModel.ADAM_STAGE, 50
        ),

        // Same VHF workflow for practice; records are marked test_xxxx (VhfTraining).
        TRAININGS(
            R.drawable.searching,
            R.string.trainings, HomeViewModel.ADAM_STAGE, 51
        ),

        // Alert triage (Public Health Alert Intake and Triage Form).
        ALERT_LOG(
            R.drawable.searching,
            R.string.alert_log, HomeViewModel.ADAM_STAGE, 52
        ),

        // Sub-County Daily Enhanced EVD Surveillance Snapshot (aggregate daily counts).
        EVD_SNAPSHOT(
            R.drawable.searching,
            R.string.evd_snapshot, HomeViewModel.ADAM_STAGE, 53
        ),

        // Alert Management (FVD Alert Notification Form).
        FVD_ALERT(
            R.drawable.searching,
            R.string.fvd_alert, HomeViewModel.ADAM_STAGE, 80
        ),

        // Mpox case investigation (Data Dictionary Mpox), with contacts' daily follow up.
        MPOX_CASE(
            R.drawable.searching,
            R.string.mpox_case, HomeViewModel.ADAM_STAGE, 54
        ),

        // Cholera case investigation (Data Dictionary Cholera Outbreak).
        CHOLERA_CASE(
            R.drawable.searching,
            R.string.cholera_case, HomeViewModel.ADAM_STAGE, 55
        ),

        // County Mpox preparedness assessment (EOC readiness).
        MPOX_PREPAREDNESS(
            R.drawable.searching,
            R.string.mpox_preparedness, HomeViewModel.EOC_STAGE, 82
        ),

        // Emergency Operations Centre: Watch Log Tool (PHEOC call log).
        WATCH_LOG(
            R.drawable.searching,
            R.string.watch_log, HomeViewModel.EOC_STAGE, 81
        ),

        // Mass

        MPOX(
            R.drawable.searching,
            R.string.mpox, 1, 13
        ),
        POLIO(
            R.drawable.searching,
            R.string.polio, 1, 10
        ),
        MEASLES_IMM(
            R.drawable.searching,
            R.string.measles_imm, 1, 11
        ),
        CHOLERA(
            R.drawable.searching,
            R.string.cholera, 1, 12
        ),


        // Weekly Reportable Diseases
        MOH_505(
            R.drawable.searching,
            R.string.moh505_form, 100, 100
        ),


        // Top Layer

        IMMEDIATE(
            R.drawable.searching,
            R.string.immediate_reportable, 0, 0
        ),
        WEEKLY(
            R.drawable.searching,
            R.string.weekly_reported, 0, 1
        ),
        MONTHLY(
            R.drawable.searching,
            R.string.monthly_reported, 0, 2
        ),


        MEASLES(
            R.drawable.searching,
            R.string.measles, 6, 0
        ),
        AFP(
            R.drawable.searching,
            R.string.afp, 6, 0
        ),

//
//        MPOX_REGISTER(
//            R.drawable.searching,
//            R.string.mpox_register, 700, 0
//        ),
        TALLY_SHEET(
            R.drawable.searching,
            R.string.tally, 700, 0
        ),
        SUPERVISOR_CHECKLIST(
            R.drawable.searching,
            R.string.supervisor, 700, 0
        ),

        RUMOR(
            R.drawable.searching,
            R.string.rumor_tracking, 7, 0
        ),
    }

    enum class Layout(
        @DrawableRes val iconId: Int,
        @StringRes val textId: Int,
        val count: Int,
    ) {

        NOTIFIABLE(
            R.drawable.virus,
            R.string.notifiable,
            0
        ),
        MASS(
            R.drawable.syringe,
            R.string.mass, 1
        ),
        CASE(
            R.drawable.clipboard,
            R.string.case_management, 2
        ),
        SOCIAL(
            R.drawable.people,
            R.string.social, 3
        ),
        SURVEY(
            R.drawable.presentation,
            R.string.surveys, 4
        ),
        ADAM(
            R.drawable.virus,
            R.string.adam, HomeViewModel.ADAM_STAGE
        ),
        EOC(
            R.drawable.ic_emergency,
            R.string.eoc, HomeViewModel.EOC_STAGE
        )
    }

    companion object {
        /** Stage/count shared by the ADaM home tile and its tools. */
        const val ADAM_STAGE = 5

        /** Stage/count shared by the EOC home tile and its tools. */
        const val EOC_STAGE = 8

        /** Tools kept in the code but not shown on the home screens (Alert Triage, EVD Daily Snapshot). */
        private val HIDDEN = setOf(Diseases.ALERT_LOG, Diseases.EVD_SNAPSHOT)
    }
}