package com.philkes.notallyx.presentation.activity.main.fragment.settings

import android.Manifest
import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.philkes.notallyx.R
import com.philkes.notallyx.databinding.DialogDrivePasswordBinding
import com.philkes.notallyx.databinding.FragmentSettingsBinding
import com.philkes.notallyx.presentation.format
import com.philkes.notallyx.presentation.getQuantityString
import com.philkes.notallyx.presentation.repeatOnLifecycleScope
import com.philkes.notallyx.presentation.setCancelButton
import com.philkes.notallyx.presentation.setupProgressDialog
import com.philkes.notallyx.presentation.showAndFocus
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.presentation.view.misc.MenuDialog
import com.philkes.notallyx.presentation.viewmodel.main.fragment.DriveBackupViewModel
import com.philkes.notallyx.utils.backup.drive.DRIVE_SCOPE
import com.philkes.notallyx.utils.backup.drive.DriveActivity
import com.philkes.notallyx.utils.backup.drive.DriveBackup
import com.philkes.notallyx.utils.backup.drive.DriveException
import com.philkes.notallyx.utils.backup.drive.DriveProblem
import com.philkes.notallyx.utils.backup.drive.DriveSchedule
import com.philkes.notallyx.utils.backup.drive.driveAuthorizationRequest
import com.philkes.notallyx.utils.backup.isBackupPasswordSet
import java.util.Date
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The Google Drive section of the settings. Has to be created in [Fragment.onCreateView]. */
class DriveBackupSettings(
    private val fragment: Fragment,
    private val binding: FragmentSettingsBinding,
    private val model: DriveBackupViewModel,
    private val importZip: (zip: Uri, onImported: () -> Unit) -> Unit,
) {
    private val preferences = model.preferences

    private val signInLauncher =
        fragment.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            result ->
            onSignInResult(result.data)
        }

    private val context: Context
        get() = fragment.requireContext()

    fun setup() {
        binding.DriveAccount.Title.setText(R.string.drive_account)
        binding.DriveAccount.root.setOnClickListener {
            if (preferences.driveAccount.value.isEmpty()) connect() else showMenu()
        }
        binding.DriveBackUpNow.setOnClickListener {
            if (model.isEncryptionDecided) model.backUpNow()
            else askForPassword { model.backUpNow() }
        }
        binding.DriveEncryption.Title.setText(R.string.drive_encryption)
        binding.DriveEncryption.root.setOnClickListener {
            if (isBackupPasswordSet(preferences.backupPassword.value)) {
                binding.BackupPassword.root.performClick()
            } else askForPassword {}
        }
        binding.DrivePeriodInDays.setup(preferences.drivePeriodInDays, context) {
            model.savePreference(preferences.drivePeriodInDays, it)
        }
        binding.DriveMaxBackups.setup(preferences.driveMaxBackups, context) {
            model.savePreference(preferences.driveMaxBackups, it)
        }
        observePreferences()
        observeModel()
    }

    private fun observePreferences() {
        fragment.viewLifecycleOwner.repeatOnLifecycleScope {
            launch {
                preferences.driveAccount.flow.collect { account ->
                    binding.DriveAccount.Value.text = account.ifEmpty {
                        context.getString(R.string.tap_to_set_up)
                    }
                    binding.DriveOptions.isVisible = account.isNotEmpty()
                }
            }
            launch {
                preferences.driveSchedule.flow.collect { schedule ->
                    binding.DriveSchedule.setup(
                        preferences.driveSchedule,
                        schedule,
                        context,
                        model::saveSchedule,
                    )
                    binding.DrivePeriodInDays.root.isVisible = schedule == DriveSchedule.PERIODIC
                }
            }
            launch {
                preferences.driveWifiOnly.flow.collect { wifiOnly ->
                    binding.DriveWifiOnly.setup(
                        preferences.driveWifiOnly,
                        wifiOnly,
                        context,
                        fragment.layoutInflater,
                        R.string.drive_wifi_only_description,
                        onSave = model::saveWifiOnly,
                    )
                }
            }
            launch {
                combine(preferences.backupPassword.flow, preferences.driveWithoutPassword.flow) {
                        password,
                        withoutPassword ->
                        when {
                            isBackupPasswordSet(password) -> R.string.drive_encryption_on
                            withoutPassword -> R.string.drive_encryption_off
                            else -> R.string.drive_encryption_undecided
                        }
                    }
                    .collect { binding.DriveEncryption.Value.setText(it) }
            }
            launch {
                model.activity.collect {
                    binding.DriveBackUpNow.isEnabled = it != DriveActivity.RUNNING
                }
            }
            launch {
                combine(
                        model.activity,
                        preferences.driveProblem.flow,
                        preferences.driveLastBackup.flow,
                        preferences.driveWifiOnly.flow,
                        ::statusText,
                    )
                    .collect { binding.DriveStatus.text = it }
            }
        }
    }

    private fun observeModel() {
        model.progress.setupProgressDialog(fragment)
        fragment.viewLifecycleOwner.repeatOnLifecycleScope {
            launch {
                model.backups.collect { backups ->
                    if (backups != null) {
                        model.onBackupsShown()
                        chooseBackup(backups)
                    }
                }
            }
            launch {
                model.download.collect { zip ->
                    if (zip != null) {
                        model.onDownloadShown()
                        importZip(zip.toUri()) { zip.delete() }
                    }
                }
            }
        }
    }

    private fun statusText(
        activity: DriveActivity,
        problem: DriveProblem,
        lastBackup: Long,
        wifiOnly: Boolean,
    ): String {
        val state =
            when (activity) {
                DriveActivity.RUNNING -> R.string.drive_status_running
                DriveActivity.RETRYING -> R.string.drive_status_retrying
                DriveActivity.WAITING_FOR_NETWORK ->
                    if (wifiOnly) R.string.drive_status_waiting_wifi
                    else R.string.drive_status_waiting_network
                DriveActivity.IDLE -> problem.textResId.takeIf { problem != DriveProblem.NONE }
            }
        val last =
            if (lastBackup > 0) {
                context.getString(R.string.drive_status_last_backup, formatDate(lastBackup))
            } else context.getString(R.string.drive_status_no_backup)
        return listOfNotNull(state?.let { context.getString(it) }, last).joinToString("\n")
    }

    private fun formatDate(time: Long) =
        Date(time)
            .format(
                preferences.dateFormatOverview.value,
                preferences.timeFormatOverview.value,
                ensureFullFormat = true,
            )

    private fun showMenu() {
        MenuDialog(context)
            .apply {
                if (preferences.driveProblem.value == DriveProblem.SIGN_IN_REQUIRED) {
                    add(R.string.drive_sign_in_again) { signIn(preferences.driveAccount.value) }
                }
                add(R.string.drive_restore) { model.loadBackups() }
                add(R.string.drive_disconnect) { confirmDisconnect() }
            }
            .show()
    }

    private fun confirmDisconnect() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.drive_disconnect)
            .setMessage(R.string.drive_disconnect_message)
            .setPositiveButton(R.string.drive_disconnect) { _, _ -> model.disconnect() }
            .setCancelButton()
            .show()
    }

    private fun connect() {
        if (model.isEncryptionDecided) signIn() else askForPassword { signIn() }
    }

    private fun askForPassword(onDecided: () -> Unit) {
        val layout = DialogDrivePasswordBinding.inflate(fragment.layoutInflater)
        val dialog =
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.drive_password_title)
                .setView(layout.root)
                .setPositiveButton(R.string.continue_) { _, _ ->
                    val password = layout.Password.text.toString()
                    model.decideEncryption(
                        password.takeUnless { layout.WithoutPassword.isChecked }
                    ) {
                        if (fragment.isAdded) onDecided()
                    }
                }
                .setCancelButton()
                .showAndFocus(allowFullSize = true)

        fun update() {
            val withoutPassword = layout.WithoutPassword.isChecked
            val password = layout.Password.text.toString()
            val repeated = layout.Repeat.text.toString()
            layout.PasswordLayout.isEnabled = !withoutPassword
            layout.RepeatLayout.isEnabled = !withoutPassword
            layout.WithoutPasswordWarning.isVisible = withoutPassword
            val isMismatch = !withoutPassword && !password.startsWith(repeated)
            layout.RepeatLayout.error =
                if (isMismatch) context.getString(R.string.drive_password_mismatch) else null
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled =
                withoutPassword || (isBackupPasswordSet(password) && password == repeated)
        }
        layout.Password.doAfterTextChanged { update() }
        layout.Repeat.doAfterTextChanged { update() }
        layout.WithoutPassword.setOnCheckedChangeListener { _, _ -> update() }
        update()
    }

    /** @param account the account that has to confirm the access again, null to choose one */
    private fun signIn(account: String? = null) {
        val activity = fragment.requireActivity()
        val request = driveAuthorizationRequest {
            if (account != null) setAccount(Account(account, "com.google"))
            else setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        }
        Identity.getAuthorizationClient(activity)
            .authorize(request)
            .addOnSuccessListener(activity) { result ->
                if (!fragment.isAdded) return@addOnSuccessListener
                val signInIntent = result.pendingIntent
                if (result.hasResolution() && signInIntent != null) {
                    signInLauncher.launch(
                        IntentSenderRequest.Builder(signInIntent.intentSender).build()
                    )
                } else onSignedIn(result)
            }
            .addOnFailureListener(activity, model::showProblem)
    }

    private fun onSignInResult(data: Intent?) {
        // Without data the user left the dialog.
        if (data == null) return
        try {
            onSignedIn(
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            )
        } catch (e: ApiException) {
            if (e.statusCode != CommonStatusCodes.CANCELED) model.showProblem(e)
        }
    }

    private fun onSignedIn(result: AuthorizationResult) {
        val token = result.accessToken
        if (token == null || DRIVE_SCOPE !in result.grantedScopes) {
            model.showProblem(DriveException(DriveProblem.SIGN_IN_REQUIRED))
            return
        }
        model.connect(token) { fragment.activity?.askForNotifications() }
    }

    private fun Activity.askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.please_grant_notally_notification_auto_backup)
            .setNegativeButton(R.string.skip, null)
            .setPositiveButton(R.string.continue_) { _, _ ->
                requestPermissions(arrayOf(permission), 0)
            }
            .show()
    }

    private fun chooseBackup(backups: List<DriveBackup>) {
        if (backups.isEmpty()) {
            fragment.showToast(R.string.drive_no_backups)
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.drive_choose_backup)
            .setItems(backups.map { describe(it) }.toTypedArray()) { _, which ->
                model.downloadBackup(backups[which])
            }
            .setCancelButton()
            .show()
    }

    private fun describe(backup: DriveBackup): String {
        val details =
            listOfNotNull(
                backup.notes?.let { context.getQuantityString(R.plurals.drive_backup_notes, it) },
                Formatter.formatShortFileSize(context, backup.size),
                backup.device,
            )
        return "${formatDate(backup.createdAt)}\n${details.joinToString(" · ")}"
    }
}
