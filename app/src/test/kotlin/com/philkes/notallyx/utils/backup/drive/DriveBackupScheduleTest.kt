package com.philkes.notallyx.utils.backup.drive

import android.app.Application
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.test.FakeAndroidKeyStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], shadows = [ShadowContextImplMedia::class])
class DriveBackupScheduleTest {

    private lateinit var app: Application
    private lateinit var workManager: WorkManager
    private lateinit var preferences: NotallyXPreferences
    private val driveBackups = mockk<DriveBackups>(relaxed = true)

    @Before
    fun setUp() {
        FakeAndroidKeyStore.setup
        app = ApplicationProvider.getApplicationContext()
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        NotallyXPreferences.clearInstance()
        preferences = NotallyXPreferences.getInstance(app)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        workManager = WorkManager.getInstance(app)
        every { driveBackups.isConnected } returns true
    }

    private fun settings(
        schedule: DriveSchedule,
        isConnected: Boolean = true,
        periodInDays: Int = 1,
        wifiOnly: Boolean = false,
    ) = DriveScheduleSettings(isConnected, schedule, periodInDays, wifiOnly)

    private suspend fun planned(): List<WorkInfo> =
        workManager.getWorkInfosByTagFlow("driveBackup").first().filter {
            it.state == WorkInfo.State.ENQUEUED
        }

    @Test
    fun `regular backups follow the period and the network setting`() =
        runBlocking<Unit> {
            workManager.applyDriveSchedule(settings(DriveSchedule.PERIODIC, periodInDays = 3))
            val first = planned().single()
            assertThat(first.periodicityInfo!!.repeatIntervalMillis)
                .isEqualTo(TimeUnit.DAYS.toMillis(3))
            assertThat(first.constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)

            workManager.applyDriveSchedule(settings(DriveSchedule.PERIODIC, wifiOnly = true))
            val updated = planned().single()
            assertThat(updated.id).isEqualTo(first.id)
            assertThat(updated.periodicityInfo!!.repeatIntervalMillis)
                .isEqualTo(TimeUnit.DAYS.toMillis(1))
            assertThat(updated.constraints.requiredNetworkType).isEqualTo(NetworkType.UNMETERED)

            workManager.applyDriveSchedule(settings(DriveSchedule.MANUAL))
            assertThat(planned()).isEmpty()
        }

    @Test
    fun `a regular backup that failed for good is planned again`() =
        runBlocking<Unit> {
            val failed = WorkInfo(UUID.randomUUID(), WorkInfo.State.FAILED, emptySet())
            val workManager = mockk<WorkManager>(relaxed = true)
            every { workManager.getWorkInfosForUniqueWorkFlow(any()) } returns
                flowOf(listOf(failed))

            workManager.applyDriveSchedule(settings(DriveSchedule.PERIODIC))

            verify {
                workManager.enqueueUniquePeriodicWork(
                    any(),
                    ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                    any(),
                )
            }
        }

    @Test
    fun `changes are collected into one backup after a pause`() =
        runBlocking<Unit> {
            repeat(3) { workManager.backUpToDriveAfterChange(wifiOnly = false) }
            assertThat(planned().single().initialDelayMillis)
                .isEqualTo(TimeUnit.MINUTES.toMillis(5))

            workManager.applyDriveSchedule(settings(DriveSchedule.AFTER_CHANGES, wifiOnly = true))
            assertThat(planned().single().constraints.requiredNetworkType)
                .isEqualTo(NetworkType.UNMETERED)
        }

    @Test
    fun `a waiting manual backup survives a new network setting`() =
        runBlocking<Unit> {
            workManager.backUpToDriveNow(wifiOnly = true, manual = true)
            assertThat(workManager.driveActivity().first())
                .isEqualTo(DriveActivity.WAITING_FOR_NETWORK)

            workManager.applyDriveSchedule(settings(DriveSchedule.MANUAL, wifiOnly = false))

            val waiting = planned().single()
            assertThat(waiting.tags).contains(DRIVE_MANUAL_TAG)
            assertThat(waiting.constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)
        }

    @Test
    fun `without a schedule no automatic backup is left waiting`() =
        runBlocking<Unit> {
            workManager.backUpToDriveNow(wifiOnly = true, manual = false)

            workManager.applyDriveSchedule(settings(DriveSchedule.MANUAL))

            assertThat(planned()).isEmpty()
        }

    private fun workManagerWith(vararg states: WorkInfo.State): WorkManager {
        val works = states.map { WorkInfo(UUID.randomUUID(), it, emptySet()) }
        return mockk(relaxed = true) {
            every { getWorkInfosForUniqueWorkFlow(any()) } returns flowOf(works)
        }
    }

    private fun WorkManager.verifyPolicy(policy: ExistingWorkPolicy) = verify {
        enqueueUniqueWork(any(), policy, any<OneTimeWorkRequest>())
    }

    @Test
    fun `a running upload is not interrupted by a change or another tap`() =
        runBlocking<Unit> {
            workManagerWith(WorkInfo.State.RUNNING).run {
                backUpToDriveAfterChange(wifiOnly = false)
                verifyPolicy(ExistingWorkPolicy.APPEND_OR_REPLACE)
            }
            workManagerWith(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED).run {
                backUpToDriveAfterChange(wifiOnly = false)
                verifyPolicy(ExistingWorkPolicy.KEEP)
            }
            workManagerWith(WorkInfo.State.RUNNING).run {
                backUpToDriveNow(wifiOnly = false, manual = true)
                verifyPolicy(ExistingWorkPolicy.KEEP)
            }
        }

    @Test
    fun `a new password replaces a running upload`() =
        runBlocking<Unit> {
            workManagerWith(WorkInfo.State.RUNNING).run {
                backUpToDriveNow(wifiOnly = false, manual = false)
                verifyPolicy(ExistingWorkPolicy.REPLACE)
            }
        }

    @Test
    fun `disconnecting cancels everything`() =
        runBlocking<Unit> {
            workManager.applyDriveSchedule(settings(DriveSchedule.PERIODIC))
            workManager.backUpToDriveNow(wifiOnly = false, manual = false)
            workManager.backUpToDriveAfterChange(wifiOnly = false)

            workManager.applyDriveSchedule(settings(DriveSchedule.PERIODIC, isConnected = false))

            assertThat(planned()).isEmpty()
            assertThat(workManager.driveActivity().first()).isEqualTo(DriveActivity.IDLE)
        }

    @Test
    fun `the notification of a running backup can be shown`() =
        runBlocking<Unit> {
            val info =
                TestListenableWorkerBuilder<DriveBackupWorker>(app)
                    .setWorkerFactory(factory)
                    .setTags(listOf(DRIVE_MANUAL_TAG))
                    .build()
                    .getForegroundInfo()
            assertThat(info.foregroundServiceType)
                .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            assertThat(info.notification.smallIcon).isNotNull()
        }

    private val factory =
        object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ) = DriveBackupWorker(appContext, workerParameters, driveBackups, preferences)
        }

    private fun runWorker(attempt: Int = 0, tags: List<String> = emptyList()) = runBlocking {
        TestListenableWorkerBuilder<DriveBackupWorker>(app)
            .setWorkerFactory(factory)
            .setRunAttemptCount(attempt)
            .setTags(tags)
            .build()
            .doWork()
    }

    @Test
    fun `connection problems are retried before they are shown`() {
        coEvery { driveBackups.backUp(any()) } throws IOException("offline")

        assertThat(runWorker(attempt = 0)).isEqualTo(ListenableWorker.Result.retry())
        assertThat(preferences.driveProblem.value).isEqualTo(DriveProblem.NONE)

        assertThat(runWorker(attempt = 4)).isEqualTo(ListenableWorker.Result.failure())
        assertThat(preferences.driveProblem.value).isEqualTo(DriveProblem.UNREACHABLE)
    }

    @Test
    fun `problems only the user can solve are shown at once`() {
        coEvery { driveBackups.backUp(any()) } throws DriveException(DriveProblem.SIGN_IN_REQUIRED)

        assertThat(runWorker()).isEqualTo(ListenableWorker.Result.failure())
        assertThat(preferences.driveProblem.value).isEqualTo(DriveProblem.SIGN_IN_REQUIRED)
    }

    @Test
    fun `automatic backups stop as soon as only manual ones are wanted`() {
        preferences.driveSchedule.save(DriveSchedule.MANUAL)
        runWorker()
        coVerify(exactly = 0) { driveBackups.backUp(any()) }

        runWorker(tags = listOf(DRIVE_MANUAL_TAG))
        coVerify(exactly = 1) { driveBackups.backUp(onlyIfChanged = false) }
    }

    @Test
    fun `the network setting also applies to a backup planned during an upload`() =
        runBlocking<Unit> {
            val workManager = workManagerWith(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)

            workManager.applyDriveSchedule(settings(DriveSchedule.AFTER_CHANGES, wifiOnly = true))

            verify {
                workManager.updateWork(
                    match { it.workSpec.constraints.requiredNetworkType == NetworkType.UNMETERED }
                )
            }
        }

    @Test
    fun `only manual backups are created without changes`() {
        runWorker()
        coVerify(exactly = 1) { driveBackups.backUp(onlyIfChanged = true) }

        runWorker(tags = listOf(DRIVE_MANUAL_TAG))
        coVerify(exactly = 1) { driveBackups.backUp(onlyIfChanged = false) }
    }
}
