package com.philkes.notallyx.utils.backup.drive

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.viewmodel.preference.StaticTextProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val DRIVE_TAG = "driveBackup"
private const val NOW_TAG = "driveBackupNow"
internal const val DRIVE_MANUAL_TAG = "driveBackupManual"

private const val NOW_WORK = "com.philkes.notallyx.DriveBackupNow"
private const val CHANGES_WORK = "com.philkes.notallyx.DriveBackupAfterChanges"
private const val PERIODIC_WORK = "com.philkes.notallyx.DriveBackupPeriodic"

/** Every further change starts the wait again, so one editing session ends up in one backup. */
private const val MINUTES_AFTER_LAST_CHANGE = 5L

enum class DriveSchedule(override val textResId: Int) : StaticTextProvider {
    AFTER_CHANGES(R.string.drive_schedule_after_changes),
    PERIODIC(R.string.drive_schedule_periodic),
    MANUAL(R.string.drive_schedule_manual),
}

enum class DriveActivity {
    IDLE,
    WAITING_FOR_NETWORK,
    RETRYING,
    RUNNING,
}

data class DriveScheduleSettings(
    val isConnected: Boolean,
    val schedule: DriveSchedule,
    val periodInDays: Int,
    val wifiOnly: Boolean,
)

fun WorkManager.driveActivity(): Flow<DriveActivity> =
    getWorkInfosByTagFlow(DRIVE_TAG).map { works ->
        when {
            works.any { it.state == WorkInfo.State.RUNNING } -> DriveActivity.RUNNING
            works.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 } ->
                DriveActivity.RETRYING
            works.any { it.state == WorkInfo.State.ENQUEUED && NOW_TAG in it.tags } ->
                DriveActivity.WAITING_FOR_NETWORK
            else -> DriveActivity.IDLE
        }
    }

/**
 * @param manual also creates a backup if nothing changed since the last one, but does not start a
 *   running one all over again
 */
suspend fun WorkManager.backUpToDriveNow(wifiOnly: Boolean, manual: Boolean) {
    val isRunning = getUniqueWork(NOW_WORK).any { it.state == WorkInfo.State.RUNNING }
    enqueueUniqueWork(
        NOW_WORK,
        if (manual && isRunning) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
        nowRequest(wifiOnly, manual).build(),
    )
}

/** A running upload is completed, the change is part of a second backup after it. */
suspend fun WorkManager.backUpToDriveAfterChange(wifiOnly: Boolean) {
    val works = getUniqueWork(CHANGES_WORK)
    val policy =
        when {
            works.none { it.state == WorkInfo.State.RUNNING } -> ExistingWorkPolicy.REPLACE
            works.any { it.state == WorkInfo.State.BLOCKED } -> ExistingWorkPolicy.KEEP
            else -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
    enqueueUniqueWork(CHANGES_WORK, policy, afterChangeRequest(wifiOnly).build())
}

/** For changes that were not observed. A backup that is already planned includes them. */
fun WorkManager.backUpMissedChangesToDrive(wifiOnly: Boolean) {
    enqueueUniqueWork(CHANGES_WORK, ExistingWorkPolicy.KEEP, afterChangeRequest(wifiOnly).build())
}

/** Brings the planned backups in line with the settings, can be called any time. */
suspend fun WorkManager.applyDriveSchedule(settings: DriveScheduleSettings) {
    if (settings.isConnected && settings.schedule == DriveSchedule.PERIODIC) {
        val request =
            PeriodicWorkRequest.Builder(
                    DriveBackupWorker::class.java,
                    settings.periodInDays.coerceAtLeast(1).toLong(),
                    TimeUnit.DAYS,
                )
                .configure(settings.wifiOnly)
                .build()
        // UPDATE has no effect on work that failed for good.
        val hasFailed = getUniqueWork(PERIODIC_WORK).any { it.state == WorkInfo.State.FAILED }
        val policy =
            if (hasFailed) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
            else ExistingPeriodicWorkPolicy.UPDATE
        enqueueUniquePeriodicWork(PERIODIC_WORK, policy, request)
    } else {
        cancelUniqueWork(PERIODIC_WORK)
    }

    if (!settings.isConnected || settings.schedule != DriveSchedule.AFTER_CHANGES) {
        cancelUniqueWork(CHANGES_WORK)
    } else {
        updateWaiting(CHANGES_WORK) { afterChangeRequest(settings.wifiOnly) }
    }

    val isAutomaticBackupWaiting =
        getUniqueWork(NOW_WORK).any {
            it.state == WorkInfo.State.ENQUEUED && DRIVE_MANUAL_TAG !in it.tags
        }
    if (
        !settings.isConnected ||
            (settings.schedule == DriveSchedule.MANUAL && isAutomaticBackupWaiting)
    ) {
        cancelUniqueWork(NOW_WORK)
    } else {
        updateWaiting(NOW_WORK) { nowRequest(settings.wifiOnly, DRIVE_MANUAL_TAG in it.tags) }
    }
}

/** A backup that already waits for Wi-Fi may no longer need it, or the other way round. */
private suspend fun WorkManager.updateWaiting(
    name: String,
    request: (WorkInfo) -> OneTimeWorkRequest.Builder,
) {
    getUniqueWork(name)
        .filter { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        .forEach { updateWork(request(it).setId(it.id).build()) }
}

private suspend fun WorkManager.getUniqueWork(name: String): List<WorkInfo> =
    getWorkInfosForUniqueWorkFlow(name).first()

private fun nowRequest(wifiOnly: Boolean, manual: Boolean): OneTimeWorkRequest.Builder =
    OneTimeWorkRequest.Builder(DriveBackupWorker::class.java)
        .configure(wifiOnly)
        .addTag(NOW_TAG)
        .apply { if (manual) addTag(DRIVE_MANUAL_TAG) }

private fun afterChangeRequest(wifiOnly: Boolean): OneTimeWorkRequest.Builder =
    OneTimeWorkRequest.Builder(DriveBackupWorker::class.java)
        .configure(wifiOnly)
        .setInitialDelay(MINUTES_AFTER_LAST_CHANGE, TimeUnit.MINUTES)

private fun <B : WorkRequest.Builder<B, *>> B.configure(wifiOnly: Boolean): B =
    addTag(DRIVE_TAG)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
        .setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(
                    if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                )
                .build()
        )
