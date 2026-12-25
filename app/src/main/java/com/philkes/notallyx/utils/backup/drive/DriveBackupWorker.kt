package com.philkes.notallyx.utils.backup.drive

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.activity.main.MainActivity
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.utils.backup.NOTIFICATION_CHANNEL_ID
import com.philkes.notallyx.utils.createChannelIfNotExists
import com.philkes.notallyx.utils.log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "DriveBackupWorker"
private const val NOTIFICATION_ID = 123420
private const val RUNNING_NOTIFICATION_ID = 123421
private const val MAX_ATTEMPTS = 5

class DriveBackupWorker(
    private val context: Context,
    params: WorkerParameters,
    private val driveBackups: DriveBackups,
    private val preferences: NotallyXPreferences,
) : CoroutineWorker(context, params) {

    private val app
        get() = context.applicationContext as ContextWrapper

    private val isManual
        get() = DRIVE_MANUAL_TAG in tags

    override suspend fun doWork(): Result {
        // The change that started this backup may be older than the switch to manual backups.
        if (!isManual && preferences.driveSchedule.value == DriveSchedule.MANUAL) {
            return Result.success()
        }
        return try {
            app.log(TAG, msg = "Starting attempt ${runAttemptCount + 1} (manual: $isManual)")
            if (isAppInForeground()) keepRunning()
            driveBackups.backUp(onlyIfChanged = !isManual)
            if (preferences.driveProblem.value == DriveProblem.NONE) {
                context.getSystemService<NotificationManager>()?.cancel(NOTIFICATION_ID)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A stopped job loses its connection, that is not a problem of the backup.
            currentCoroutineContext().ensureActive()
            app.log(TAG, msg = "Backup to Google Drive failed", throwable = e)
            val problem = e.toDriveProblem()
            if (problem.isTemporary && runAttemptCount + 1 < MAX_ATTEMPTS) return Result.retry()
            // The account may have been disconnected in the meantime.
            if (driveBackups.isConnected) {
                preferences.driveProblem.save(problem)
                context.notifyDriveProblem(problem)
            }
            Result.failure()
        }
    }

    /**
     * Samsung phones stop ordinary jobs for a moment whenever the notification shade or an app
     * opens, which aborts the upload. Foreground services are spared, but Android only allows to
     * start them while the app is open.
     */
    private suspend fun keepRunning() {
        try {
            setForeground(getForegroundInfo())
        } catch (e: IllegalStateException) {
            // The user left the app in the meantime.
            currentCoroutineContext().ensureActive()
            app.log(TAG, msg = "Could not start the foreground service", throwable = e)
        }
    }

    private fun isAppInForeground(): Boolean {
        val process = RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        return process.importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    override suspend fun getForegroundInfo() =
        ForegroundInfo(
            RUNNING_NOTIFICATION_ID,
            context
                .driveNotification()
                .setSmallIcon(R.drawable.save)
                .setContentTitle(context.getString(R.string.drive_status_running))
                .setContentText(context.getString(R.string.google_drive))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setSilent(true)
                .setForegroundServiceBehavior(
                    if (isManual) NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
                    else NotificationCompat.FOREGROUND_SERVICE_DEFAULT
                )
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
}

private fun Context.driveNotification(): NotificationCompat.Builder {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        getSystemService<NotificationManager>()?.createChannelIfNotExists(NOTIFICATION_CHANNEL_ID)
    }
    val openSettings =
        PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_FRAGMENT_TO_OPEN, R.id.Settings)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID).setContentIntent(openSettings)
}

private fun Context.notifyDriveProblem(problem: DriveProblem) {
    val text = problem.getText(this)
    val notification =
        driveNotification()
            .setSmallIcon(R.drawable.error)
            .setContentTitle(getString(R.string.drive_backup_failed))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
    getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, notification)
}
