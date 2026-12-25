package com.philkes.notallyx.presentation.viewmodel.main.fragment

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.presentation.view.misc.Progress
import com.philkes.notallyx.presentation.viewmodel.preference.IntPreference
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.utils.backup.drive.DriveActivity
import com.philkes.notallyx.utils.backup.drive.DriveBackup
import com.philkes.notallyx.utils.backup.drive.DriveBackups
import com.philkes.notallyx.utils.backup.drive.DriveProblem
import com.philkes.notallyx.utils.backup.drive.DriveSchedule
import com.philkes.notallyx.utils.backup.drive.backUpToDriveNow
import com.philkes.notallyx.utils.backup.drive.driveActivity
import com.philkes.notallyx.utils.backup.drive.toDriveProblem
import com.philkes.notallyx.utils.log
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val BYTES_PER_MEGABYTE = 1024 * 1024

class DriveBackupViewModel(
    private val app: Application,
    val preferences: NotallyXPreferences,
    private val driveBackups: DriveBackups,
) : AndroidViewModel(app) {

    private val workManager by lazy { WorkManager.getInstance(app) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val activity: Flow<DriveActivity> =
        preferences.driveAccount.flow.flatMapLatest { account ->
            if (account.isEmpty()) flowOf(DriveActivity.IDLE) else workManager.driveActivity()
        }

    val isEncryptionDecided
        get() = driveBackups.isEncryptionDecided

    val isSetUp
        get() = driveBackups.isConnected && isEncryptionDecided

    val progress: StateFlow<Progress?>
        field = MutableStateFlow<Progress?>(null)

    /** Backups to choose from, until [onBackupsShown]. */
    val backups: StateFlow<List<DriveBackup>?>
        field = MutableStateFlow<List<DriveBackup>?>(null)

    /** Downloaded ZIP that is ready to be imported, until [onDownloadShown]. */
    val download: StateFlow<File?>
        field = MutableStateFlow<File?>(null)

    fun connect(accessToken: String, onConnected: () -> Unit) {
        launchWithProgress(R.string.drive_connecting) {
            driveBackups.connect(accessToken)
            startAutomaticBackup()
            val isManual = preferences.driveSchedule.value == DriveSchedule.MANUAL
            app.showToast(
                if (isManual) R.string.drive_connected_manual else R.string.drive_connected
            )
            onConnected()
        }
    }

    fun disconnect() {
        viewModelScope.launch(Dispatchers.IO) { driveBackups.disconnect() }
    }

    /** @param password null to agree to backups without a password */
    fun decideEncryption(password: String?, onDecided: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                preferences.driveWithoutPassword.save(password == null)
                password?.let { preferences.backupPassword.save(it) }
                if (preferences.driveProblem.value == DriveProblem.PASSWORD_MISSING) {
                    preferences.driveProblem.save(DriveProblem.NONE)
                }
            }
            if (driveBackups.isConnected) startAutomaticBackup()
            onDecided()
        }
    }

    fun saveSchedule(schedule: DriveSchedule) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { preferences.driveSchedule.save(schedule) }
            // Earlier changes were not observed.
            if (schedule == DriveSchedule.AFTER_CHANGES) startAutomaticBackup()
        }
    }

    fun saveWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { preferences.driveWifiOnly.save(wifiOnly) }
    }

    fun savePreference(preference: IntPreference, value: Int) {
        viewModelScope.launch(Dispatchers.IO) { preference.save(value) }
    }

    fun backUpNow() {
        viewModelScope.launch {
            workManager.backUpToDriveNow(preferences.driveWifiOnly.value, manual = true)
        }
    }

    private suspend fun startAutomaticBackup() {
        if (preferences.driveSchedule.value == DriveSchedule.MANUAL) return
        workManager.backUpToDriveNow(preferences.driveWifiOnly.value, manual = false)
    }

    fun loadBackups() {
        launchWithProgress(R.string.drive_loading_backups) { backups.value = driveBackups.list() }
    }

    fun onBackupsShown() {
        backups.value = null
    }

    fun downloadBackup(backup: DriveBackup) {
        val total = backup.size.toMegabytes()
        launchWithProgress(R.string.drive_downloading) {
            download.value =
                driveBackups.download(backup) { bytes ->
                    val current = bytes.toMegabytes()
                    if (progress.value?.current != current) {
                        progress.value = DriveProgress(R.string.drive_downloading, current, total)
                    }
                }
        }
    }

    fun onDownloadShown() {
        download.value = null
    }

    fun showProblem(throwable: Throwable) {
        app.log(TAG, msg = "Google Drive request failed", throwable = throwable)
        val problem = throwable.toDriveProblem()
        if (problem == DriveProblem.SIGN_IN_REQUIRED && driveBackups.isConnected) {
            viewModelScope.launch(Dispatchers.IO) { preferences.driveProblem.save(problem) }
        }
        app.showToast(problem.textResId)
    }

    private fun launchWithProgress(titleId: Int, block: suspend () -> Unit) {
        if (progress.value != null) return
        progress.value = DriveProgress(titleId)
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showProblem(e)
            } finally {
                progress.value = null
            }
        }
    }

    private fun Long.toMegabytes() = (this / BYTES_PER_MEGABYTE).toInt()

    companion object {
        private const val TAG = "DriveBackupViewModel"
    }
}

private class DriveProgress(titleId: Int, current: Int = 0, total: Int = 0) :
    Progress(titleId, current, total, indeterminate = total == 0, countSuffix = "MB")
