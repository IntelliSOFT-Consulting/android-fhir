package com.icl.surveillance.ui.profile

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingWorkPolicy
import com.google.android.fhir.sync.Sync
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.icl.surveillance.BuildConfig
import com.icl.surveillance.R
import com.icl.surveillance.auth.LoginActivity
import com.icl.surveillance.auth.PinLockActivity
import com.icl.surveillance.fhir.AppFhirSyncWorker
import com.icl.surveillance.databinding.FragmentProfileBinding
import com.icl.surveillance.debug.SyntheticDataDialogs
import com.icl.surveillance.databinding.ItemLabelValueModernBinding
import com.icl.surveillance.fhir.DemoDataStore
import com.icl.surveillance.fhir.FhirApplication
import com.icl.surveillance.fhir.forms.LocalWins
import com.icl.surveillance.fhir.forms.ManagingLocation
import com.icl.surveillance.clients.SyncActivity
import com.icl.surveillance.utils.DialogHelper
import com.icl.surveillance.models.UserProfilePrefs
import com.icl.surveillance.models.LocationLevel
import com.icl.surveillance.models.UserRole
import com.icl.surveillance.network.SessionManager
import com.icl.surveillance.utils.FormatterClass
import com.icl.surveillance.utils.NetworkUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null

    // This property is only valid between onCreateView and
    // onDestroyView.
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {

        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        val root: View = binding.root


        return root
    }

    fun setLabelValue(
        bindingSection: ItemLabelValueModernBinding,
        labelText: String,
        valueText: String
    ) {
        bindingSection.tvLabel.text = labelText
        bindingSection.tvValue.text = valueText
    }

    private fun deleteDir(dir: File?): Boolean {
        if (dir != null && dir.isDirectory) {
            val children = dir.list()
            for (child in children!!) {
                val success = deleteDir(File(dir, child))
                if (!success) return false
            }
            return dir.delete()
        } else if (dir != null && dir.isFile) {
            return dir.delete()
        }
        return false
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupProfileSettingsBottomSheetResult()
        setupProfileMenu()
        binding.apply {

            mapUserData()

            btnSync.setOnClickListener {
                if (NetworkUtils.isInternetAvailable(requireContext())) {
                    startActivity(Intent(requireContext(), SyncActivity::class.java))
                } else {
                    DialogHelper.showSyncRequiresInternetDialog(requireContext())
                }
            }

            btnUpdateData.setOnClickListener {
                showConfirmationDialog(
                    title = getString(R.string.update_data),
                    message = getString(R.string.update_data_confirm),
                    onConfirm = { updateLocalData() }
                )
            }

            btnResetSync.setOnClickListener {
                if (!NetworkUtils.isInternetAvailable(requireContext())) {
                    DialogHelper.showSyncRequiresInternetDialog(requireContext())
                    return@setOnClickListener
                }
                showConfirmationDialog(
                    title = getString(R.string.reset_sync),
                    message = getString(R.string.reset_sync_confirm),
                    onConfirm = { resetResourceSyncInBackground() }
                )
            }

            btnClearCache.setOnClickListener {
                showConfirmationDialog(
                    title = "Confirmation?",
                    message = "Are you sure you want to clear App Cache?",
                    onConfirm = { clearAppCache() }
                )
            }

            btnClearData.setOnClickListener {
                showConfirmationDialog(
                    title = "Confirmation?",
                    message = "Are you sure you want to clear App Data?",
                    onConfirm = { clearAppData() }
                )
            }
            if (BuildConfig.DEBUG) {
                btnUpdateData.visibility = View.GONE
                btnGenerateSyntheticData.visibility = View.GONE
                btnGenerateSyntheticData.setOnClickListener {
                    SyntheticDataDialogs.open(this@ProfileFragment)
                }
            }
            btnLogout.setOnClickListener {
                showConfirmationDialog(
                    title = "Logout Confirmation?",
                    message = "Are you sure you want to Logout?",
                    onConfirm = { logoutUser() }
                )
            }
            btnChangePassword.setOnClickListener {
                startActivity(
                    Intent(requireContext(), PinLockActivity::class.java).apply {
                        putExtra(PinLockActivity.EXTRA_IS_PROFILE_PASSWORD_CHANGE, true)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mapUserData()
    }

    fun getUserPrefs(context: Context): UserProfilePrefs {
        val f = FormatterClass()
         return UserProfilePrefs(
            f.getSharedPref("firstName", context) ?: "N/A",
            f.getSharedPref("lastName", context) ?: "N/A",
            f.getSharedPref("fullNames", context) ?: "N/A",
            f.getSharedPref("email", context) ?: "",
            f.getSharedPref("phone", context) ?: "-",
            f.getSharedPref("idNumber", context) ?: "",
            f.getSharedPref("role", context) ?: "",
            f.getSharedPref("county", context) ?: "",
            f.getSharedPref("countyName", context) ?: "",
            f.getSharedPref("subCounty", context) ?: "",
            f.getSharedPref("subCountyName", context) ?: "",
            f.getSharedPref("ward", context) ?: "",
            f.getSharedPref("wardName", context) ?: "",
            f.getSharedPref("facility", context) ?: "",
            f.getSharedPref("facilityName", context) ?: ""
        )
    }

    fun safeText(value: String?): String {
        return if (value.isNullOrBlank() || value == "null" || value.equals("NULL", true)) {
            "-"
        } else {
            value
        }
    }

    private fun setupProfileMenu() {
        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    // Settings (reset sync, bulk upload, debug tools) is for administrators on debug builds only.
                    if (canOpenSettings()) menuInflater.inflate(R.menu.menu_profile, menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    return when (menuItem.itemId) {
                        R.id.action_profile_settings -> {
                            if (canOpenSettings()) ProfileSettingsBottomSheet.show(childFragmentManager)
                            true
                        }

                        else -> false
                    }
                }
            },
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    /** Settings is hidden and unreachable in release builds. */
    private fun canOpenSettings(): Boolean = BuildConfig.DEBUG && isAdministrator()

    private fun isAdministrator(): Boolean {
        val formatter = FormatterClass()
        val stored = formatter.getSharedPref("practitionerRole", requireContext())
            ?.takeIf { it.isNotBlank() }
            ?: formatter.getSharedPref("role", requireContext())
            ?: return false
        return UserRole.fromAny(stored) == UserRole.ADMINISTRATOR
    }

    private fun setupProfileSettingsBottomSheetResult() {
        childFragmentManager.setFragmentResultListener(
            ProfileSettingsBottomSheet.RESULT_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            if (!BuildConfig.DEBUG) return@setFragmentResultListener
            when (bundle.getInt(ProfileSettingsBottomSheet.RESULT_ACTION)) {
                ProfileSettingsBottomSheet.ACTION_RESET_RESOURCE_SYNC -> {
                    resetResourceSyncInBackground()
                }

                ProfileSettingsBottomSheet.ACTION_BULK_UPLOAD -> {
                    startActivity(Intent(requireContext(), com.icl.surveillance.bulk.BulkUploadActivity::class.java))
                }

                ProfileSettingsBottomSheet.ACTION_MIGRATE_CONTACTS -> {
                    startActivity(Intent(requireContext(), com.icl.surveillance.bulk.ContactMigrationActivity::class.java))
                }

                ProfileSettingsBottomSheet.ACTION_SIMULATE_VHF_WORKFLOW -> {
                    com.icl.surveillance.debug.VhfWorkflowDialogs.open(this)
                }

                ProfileSettingsBottomSheet.ACTION_PROCESS_FLAGGED_VHF -> {
                    com.icl.surveillance.debug.VhfFlaggedWorkflowDialogs.open(this)
                }
            }
        }
    }

    private fun resetResourceSyncInBackground() {
        val appContext = requireContext().applicationContext
        val resourceTypes = DemoDataStore.backgroundResettableResourceTypes
        lifecycleScope.launch {
            runCatching {
                DemoDataStore(appContext).clearTimestamps(resourceTypes)
                Sync.oneTimeSync<AppFhirSyncWorker>(
                    context = appContext,
                    existingWorkPolicy = ExistingWorkPolicy.REPLACE,
                )
            }.onSuccess {
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.resource_sync_reset_success),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }.onFailure {
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.resource_sync_reset_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun mapUserData() {
        try {
            binding.apply {
                val formatter = FormatterClass()
                val firstName = formatter.getSharedPref("firstName", requireContext())
                val lastName = formatter.getSharedPref("lastName", requireContext())

                val phone = formatter.getSharedPref("phone", requireContext())
                val email = formatter.getSharedPref("email", requireContext())
                val role = formatter.getSharedPref("role", requireContext())
                val fullNames = formatter.getSharedPref("fullNames", requireContext())

                tvUserName.text = "${safeText(firstName)} ${safeText(lastName)}"
                tvEmail.text = " ${safeText(email)}"
                tvPhone.text = " ${safeText(phone)}"
                profileInitials.text = formatter.generateUserAvatarInitials(firstName, lastName, fullNames)


                // Set reusable items
                val user = getUserPrefs(requireContext())

                setLabelValue(idItem, "ID Number:", user.idNumber)
                setLabelValue(roleItem, "Role:", user.role)
                setLabelValue(
                    countyItem,
                    "County:", user.countyName
                )
                setLabelValue(
                    subCountyItem,
                    "Sub-county:", user.subCountyName
                )
                setLabelValue(
                    wardItem,
                    "Ward:", user.wardName
                )
                setLabelValue(
                    facilityItem,
                    "Facility:", user.facilityName
                )
                val userRole = UserRole.fromAny(user.role)

                when (userRole?.scope) {
                    LocationLevel.NATIONAL -> {
                        countyItem.lnParent.visibility = View.GONE
                        subCountyItem.lnParent.visibility = View.GONE
                        wardItem.lnParent.visibility = View.GONE
                        facilityItem.lnParent.visibility = View.GONE
                    }

                    LocationLevel.COUNTY -> {
                        countyItem.lnParent.visibility = View.VISIBLE
                        subCountyItem.lnParent.visibility = View.GONE
                        wardItem.lnParent.visibility = View.GONE
                        facilityItem.lnParent.visibility = View.GONE

                    }

                    LocationLevel.SUB_COUNTY -> {
                        countyItem.lnParent.visibility = View.VISIBLE
                        subCountyItem.lnParent.visibility = View.VISIBLE
                        wardItem.lnParent.visibility = View.GONE
                        facilityItem.lnParent.visibility = View.GONE

                    }

                    LocationLevel.WARD -> {
                        countyItem.lnParent.visibility = View.VISIBLE
                        subCountyItem.lnParent.visibility = View.VISIBLE
                        wardItem.lnParent.visibility = View.VISIBLE
                        facilityItem.lnParent.visibility = View.GONE
                    }

                    LocationLevel.FACILITY -> {

                    }

                    null -> {
                    }
                }

            }

        } catch (e: Exception) {
            Timber.e(e)
         }
    }

    /**
     * "Update Data": corrects records saved on this device that the server cannot accept (an
     * empty facility reference), then starts a sync so they upload.
     */
    private fun updateLocalData() {
        val appContext = requireContext().applicationContext
        val progress = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.update_data)
            .setMessage(R.string.update_data_progress)
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val (result, resaved) = withContext(Dispatchers.IO) {
                val engine = FhirApplication.fhirEngine(appContext)
                val repaired = ManagingLocation.repairLocalRecords(appContext, engine, force = true)
                // Edits the server would refuse as out of date (HTTP 409) upload as replacements.
                repaired to LocalWins.replacePendingUpdates(appContext, engine, force = true)
            }
            progress.dismiss()
            if (!isAdded) return@launch
            val failed = result == null || result.error != null
            if (!failed) {
                Sync.oneTimeSync<AppFhirSyncWorker>(
                    context = appContext,
                    existingWorkPolicy = ExistingWorkPolicy.REPLACE,
                )
            }
            val fixed = (result?.fixed ?: 0) + (resaved ?: 0)
            val message = when {
                failed -> getString(R.string.update_data_failed)
                fixed == 0 -> getString(R.string.update_data_none)
                else -> getString(R.string.update_data_done, fixed)
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.update_data)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun showConfirmationDialog(
        title: String,
        message: String,
        confirmText: String = "Yes, Proceed!",
        onConfirm: () -> Unit
    ) {

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(confirmText) { dialog, _ ->
                onConfirm()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel) { dialog, _ ->
                dialog.dismiss()
            }
            .setCancelable(true)
            .show()

    }

    private fun clearAppCache() {
        val cacheDir = requireActivity().cacheDir
        if (deleteDir(cacheDir)) {
            Toast.makeText(requireContext(), "Cache cleared", Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearAppData() {
        val activityManager =
            requireActivity().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        activityManager.clearApplicationUserData()
        startActivity(
            Intent(requireContext(), LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        requireActivity().finish()
    }

    private fun logoutUser() {
        val activity = requireActivity()
        val appContext = requireContext().applicationContext

        lifecycleScope.launch {
            SessionManager.clearAuthenticatedSession(appContext)
            activity.startActivity(
                Intent(activity, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            activity.finish()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
