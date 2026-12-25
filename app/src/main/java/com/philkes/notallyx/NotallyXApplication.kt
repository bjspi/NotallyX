package com.philkes.notallyx

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.getSystemService
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import cat.ereza.customactivityoncrash.config.CaocConfig
import com.google.android.material.color.DynamicColors
import com.philkes.notallyx.NotallyXApplication.Companion.AUTO_REMOVE_DELETED_NOTES
import com.philkes.notallyx.NotallyXApplication.Companion.TAG
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.di.appModules
import com.philkes.notallyx.presentation.setEnabledSecureFlag
import com.philkes.notallyx.presentation.viewmodel.preference.BiometricLock
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences.Companion.EMPTY_PATH
import com.philkes.notallyx.presentation.viewmodel.preference.Theme
import com.philkes.notallyx.presentation.viewmodel.preference.withPrevious
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.utils.AutoRemoveDeletedNotesWorker
import com.philkes.notallyx.utils.PidCrashDataCollector
import com.philkes.notallyx.utils.PinnedNotificationManager
import com.philkes.notallyx.utils.backup.AUTO_BACKUP_WORK_NAME
import com.philkes.notallyx.utils.backup.autoBackupOnSave
import com.philkes.notallyx.utils.backup.autoBackupOnSaveFileExists
import com.philkes.notallyx.utils.backup.cancelAutoBackup
import com.philkes.notallyx.utils.backup.containsNonCancelled
import com.philkes.notallyx.utils.backup.createBackup
import com.philkes.notallyx.utils.backup.drive.DriveBackups
import com.philkes.notallyx.utils.backup.drive.DriveProblem
import com.philkes.notallyx.utils.backup.drive.DriveSchedule
import com.philkes.notallyx.utils.backup.drive.DriveScheduleSettings
import com.philkes.notallyx.utils.backup.drive.applyDriveSchedule
import com.philkes.notallyx.utils.backup.drive.backUpMissedChangesToDrive
import com.philkes.notallyx.utils.backup.drive.backUpToDriveAfterChange
import com.philkes.notallyx.utils.backup.drive.backUpToDriveNow
import com.philkes.notallyx.utils.backup.isBackupPasswordSet
import com.philkes.notallyx.utils.backup.isEqualTo
import com.philkes.notallyx.utils.backup.modifiedNoteBackupExists
import com.philkes.notallyx.utils.backup.scheduleAutoBackup
import com.philkes.notallyx.utils.backup.updateAutoBackup
import com.philkes.notallyx.utils.log
import com.philkes.notallyx.utils.security.UnlockReceiver
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

class NotallyXApplication : Application(), Application.ActivityLifecycleCallbacks {

    private val applicationScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var preferences: NotallyXPreferences
    private var unlockReceiver: UnlockReceiver? = null
    private val driveBackups: DriveBackups by inject()

    val locked = MutableStateFlow(true)

    override fun onCreate() {
        super.onCreate()
        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidLogger(Level.DEBUG)
                androidContext(this@NotallyXApplication)
                // The error screen has its own process, where nothing may run in the background.
                if (isMainProcess()) workManagerFactory()
                modules(appModules)
            }
        }
        CaocConfig.Builder.create().customCrashDataCollector(PidCrashDataCollector()).apply()
        registerActivityLifecycleCallbacks(this)
        preferences = NotallyXPreferences.getInstance(this)
        if (preferences.useDynamicColors.value) {
            if (DynamicColors.isDynamicColorAvailable()) {
                DynamicColors.applyToActivitiesIfAvailable(this)
            }
        } else {
            setTheme(R.style.AppTheme)
        }
        if (isTestRunner()) return
        restorePinnedNotifications()

        applicationScope.launch {
            preferences.theme.flow.withPrevious().collect { (oldTheme, theme) ->
                when (theme) {
                    Theme.DARK,
                    Theme.SUPER_DARK ->
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)

                    Theme.LIGHT ->
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)

                    Theme.FOLLOW_SYSTEM ->
                        AppCompatDelegate.setDefaultNightMode(
                            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        )
                }
                if (oldTheme != null) {
                    WidgetProvider.updateWidgets(
                        this@NotallyXApplication,
                        locked = preferences.isLockEnabled && locked.value,
                    )
                }
            }
        }

        applicationScope.launch {
            preferences.backupsFolder.flow.withPrevious().collect {
                (backupFolderBefore, backupFolder) ->
                checkUpdatePeriodicBackup(
                    backupFolderBefore,
                    backupFolder,
                    preferences.periodicBackups.value.periodInDays.toLong(),
                    execute = true,
                )
                checkUpdateAutoBackupOnSave(backupFolderBefore, backupFolder)
            }
        }

        applicationScope.launch {
            preferences.periodicBackups.flow.collect { value ->
                val backupFolder = preferences.backupsFolder.value
                checkUpdatePeriodicBackup(backupFolder, backupFolder, value.periodInDays.toLong())
            }
        }

        applicationScope.launch { scheduleDriveBackups() }
        applicationScope.launch { backUpNoteChangesToDrive() }
        applicationScope.launch { backUpPasswordChangesToDrive() }

        applicationScope.launch {
            preferences.autoRemoveDeletedNotesAfterDays.flow.collect { value ->
                checkUpdateAutoRemoveOldDeletedNotes(value)
            }
        }

        val filter = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF) }
        applicationScope.launch {
            preferences.biometricLock.flow.collect { biometricLock ->
                if (biometricLock == BiometricLock.ENABLED) {
                    if (unlockReceiver == null) {
                        unlockReceiver = UnlockReceiver(this@NotallyXApplication)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            registerReceiver(unlockReceiver, filter, RECEIVER_NOT_EXPORTED)
                        } else {
                            registerReceiver(unlockReceiver, filter)
                        }
                    }
                } else {
                    unlockReceiver?.let { unregisterReceiver(it) }
                    unlockReceiver = null
                    if (locked.value) {
                        locked.value = false
                    }
                }
            }
        }

        applicationScope.launch {
            locked.collect { isLocked ->
                WidgetProvider.updateWidgets(
                    this@NotallyXApplication,
                    locked = preferences.isLockEnabled && isLocked,
                )
            }
        }

        applicationScope.launch {
            preferences.backupPassword.flow.withPrevious().collect {
                (previousBackupPassword, backupPassword) ->
                if (preferences.backupOnSave.value) {
                    val backupPath = preferences.backupsFolder.value
                    if (backupPath != EMPTY_PATH) {
                        if (
                            !modifiedNoteBackupExists(backupPath) ||
                                (previousBackupPassword != null &&
                                    previousBackupPassword != backupPassword)
                        ) {
                            runOnIODispatcher {
                                autoBackupOnSave(
                                    backupPath,
                                    savedNote = null,
                                    password = backupPassword,
                                    previousPassword = previousBackupPassword ?: backupPassword,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun folderChanged(folderBefore: String?, folderAfter: String): Boolean {
        if (folderBefore == null || folderAfter == EMPTY_PATH) {
            return false
        }
        return folderBefore != folderAfter
    }

    internal fun restorePinnedNotifications() {
        val database =
            try {
                NotallyDatabase.getDatabase(this@NotallyXApplication)
            } catch (e: Exception) {
                log(
                    TAG,
                    "Could not restore pinned notifications since failed to get database",
                    throwable = e,
                )
                return
            }
        runOnIODispatcher {
            val allPinnedToStatusNotes =
                try {
                    database.value!!.getBaseNoteDao().getAllPinnedToStatusNotes()
                } catch (e: Exception) {
                    log(TAG, "Could not restore pinned notifications", throwable = e)
                    return@runOnIODispatcher
                }
            allPinnedToStatusNotes.forEach { note ->
                if (note.isPinnedToStatus) {
                    PinnedNotificationManager.notify(this@NotallyXApplication, note)
                }
            }
            Log.d(TAG, "Restored ${allPinnedToStatusNotes.size} pinned notifications")
        }
    }

    private fun checkUpdatePeriodicBackup(
        backupFolderBefore: String?,
        backupFolder: String,
        periodInDays: Long,
        execute: Boolean = false,
    ) {
        val workManager = getWorkManagerSafe() ?: return
        applicationScope.launch {
            val workInfos = workManager.getWorkInfosForUniqueWorkFlow(AUTO_BACKUP_WORK_NAME).first()
            if (backupFolder == EMPTY_PATH || periodInDays < 1) {
                if (workInfos?.containsNonCancelled() == true) {
                    workManager.cancelAutoBackup()
                }
            } else if (
                workInfos.isNullOrEmpty() ||
                    workInfos.all { it.state == WorkInfo.State.CANCELLED } ||
                    folderChanged(backupFolderBefore, backupFolder)
            ) {
                workManager.scheduleAutoBackup(this@NotallyXApplication, periodInDays)
                if (execute) {
                    runOnIODispatcher { createBackup() }
                }
            } else if (
                workInfos.first().periodicityInfo?.isEqualTo(periodInDays, TimeUnit.DAYS) == false
            ) {
                workManager.updateAutoBackup(workInfos, periodInDays)
                if (execute) {
                    runOnIODispatcher { createBackup() }
                }
            }
        }
    }

    private fun checkUpdateAutoBackupOnSave(backupFolderBefore: String?, backupFolder: String) {
        if (!preferences.backupOnSave.value || backupFolder == EMPTY_PATH) {
            return
        }
        val initialBackupMissing =
            backupFolderBefore == null && !autoBackupOnSaveFileExists(backupFolder)
        if (initialBackupMissing || folderChanged(backupFolderBefore, backupFolder)) {
            runOnIODispatcher {
                autoBackupOnSave(backupFolder, preferences.backupPassword.value, null)
            }
        }
    }

    private suspend fun scheduleDriveBackups() {
        combine(
                preferences.driveAccount.flow,
                preferences.driveSchedule.flow,
                preferences.drivePeriodInDays.flow,
                preferences.driveWifiOnly.flow,
            ) { account, schedule, periodInDays, wifiOnly ->
                DriveScheduleSettings(account.isNotEmpty(), schedule, periodInDays, wifiOnly)
            }
            .dropWhile { !it.isConnected }
            .distinctUntilChanged()
            .collect { getWorkManagerSafe()?.applyDriveSchedule(it) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun backUpNoteChangesToDrive() {
        combine(preferences.driveAccount.flow, preferences.driveSchedule.flow) { account, schedule
                ->
                account.isNotEmpty() && schedule == DriveSchedule.AFTER_CHANGES
            }
            .distinctUntilChanged()
            .flatMapLatest { isEnabled -> if (isEnabled) noteChanges() else emptyFlow() }
            .conflate()
            .onEach { isObserved ->
                val workManager = getWorkManagerSafe() ?: return@onEach
                val wifiOnly = preferences.driveWifiOnly.value
                if (isObserved) {
                    workManager.backUpToDriveAfterChange(wifiOnly)
                } else if (
                    driveBackups.hasUnsavedChanges() &&
                        preferences.driveProblem.value == DriveProblem.NONE
                ) {
                    workManager.backUpMissedChangesToDrive(wifiOnly)
                }
                // Auto save writes every few seconds, conflate() keeps the last change.
                delay(DRIVE_CHANGES_INTERVAL_MILLIS)
            }
            .retryWhen { cause, attempt ->
                log(TAG, "Could not observe note changes for Google Drive", cause)
                delay((attempt + 1).coerceAtMost(60) * DRIVE_RETRY_INTERVAL_MILLIS)
                true
            }
            .collect()
    }

    /**
     * Emits true for every change. It starts with false, since there may be changes from before the
     * observation, for example a checkbox in a widget that started the app, or a restored database.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun noteChanges(): Flow<Boolean> =
        NotallyDatabase.getDatabase(this).flatMapLatest { database ->
            database?.invalidationTracker?.createFlow("BaseNote", "Label")?.withIndex()?.map {
                it.index > 0
            } ?: emptyFlow()
        }

    private suspend fun backUpPasswordChangesToDrive() {
        preferences.backupPassword.flow.withPrevious().collect { (previousPassword, password) ->
            // Clearing the password later on needs a new decision.
            if (isBackupPasswordSet(password) && preferences.driveWithoutPassword.value) {
                withContext(Dispatchers.IO) { preferences.driveWithoutPassword.save(false) }
            }
            if (previousPassword == null || previousPassword == password) return@collect
            if (preferences.driveAccount.value.isEmpty()) return@collect
            withContext(Dispatchers.IO) { preferences.driveFingerprint.save("") }
            if (preferences.driveSchedule.value != DriveSchedule.MANUAL) {
                getWorkManagerSafe()
                    ?.backUpToDriveNow(preferences.driveWifiOnly.value, manual = false)
            }
        }
    }

    private fun checkUpdateAutoRemoveOldDeletedNotes(days: Int) {
        val workManager = getWorkManagerSafe() ?: return
        if (days > 0) {
            workManager.scheduleAutoRemoveOldDeletedNotes(this)
        } else {
            workManager.cancelAutoRemoveOldDeletedNotes()
        }
    }

    private fun getWorkManagerSafe(): WorkManager? {
        return try {
            WorkManager.getInstance(this)
        } catch (e: Exception) {
            // Happens in the process of the ErrorActivity
            null
        }
    }

    private fun isMainProcess(): Boolean {
        val name =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName()
            else
                getSystemService<ActivityManager>()
                    ?.runningAppProcesses
                    ?.firstOrNull { it.pid == Process.myPid() }
                    ?.processName
        // Other processes are named like "<package>:<name>"
        return name?.contains(':') != true
    }

    private fun <T> runOnIODispatcher(block: suspend CoroutineScope.() -> T) {
        MainScope().launch { withContext(Dispatchers.IO, block) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        activity.setEnabledSecureFlag(preferences.secureFlag.value)
    }

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityResumed(activity: Activity) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {}

    companion object {
        const val TAG = "NotallyXApplication"
        const val AUTO_REMOVE_DELETED_NOTES = "com.philkes.notallyx.AutoRemoveDeletedNotes"
        private const val DRIVE_CHANGES_INTERVAL_MILLIS = 5_000L
        private const val DRIVE_RETRY_INTERVAL_MILLIS = 60_000L

        fun isTestRunner(): Boolean {
            return Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        }
    }
}

fun WorkManager.scheduleAutoRemoveOldDeletedNotes(context: ContextWrapper) {
    Log.d(TAG, "Scheduling auto removal of old deleted notes")
    val request =
        PeriodicWorkRequest.Builder(AutoRemoveDeletedNotesWorker::class.java, 1, TimeUnit.DAYS)
            .build()
    try {
        enqueueUniquePeriodicWork(
            AUTO_REMOVE_DELETED_NOTES,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    } catch (e: IllegalStateException) {
        // only happens in Unit-Tests
        context.log(TAG, "Scheduling auto removal of old deleted notes failed", throwable = e)
    }
}

fun WorkManager.cancelAutoRemoveOldDeletedNotes() {
    Log.d(TAG, "Cancelling auto removal of old deleted notes")
    cancelUniqueWork(AUTO_REMOVE_DELETED_NOTES)
}
