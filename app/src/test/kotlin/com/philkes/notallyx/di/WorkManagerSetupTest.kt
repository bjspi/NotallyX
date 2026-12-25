package com.philkes.notallyx.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.utils.AutoRemoveDeletedNotesWorker
import com.philkes.notallyx.utils.backup.drive.DriveBackupWorker
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShadowContextImplMedia::class])
class WorkManagerSetupTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun <W : ListenableWorker> create(worker: Class<W>): ListenableWorker =
        TestListenableWorkerBuilder.from(app, worker)
            .setWorkerFactory(WorkManager.getInstance(app).configuration.workerFactory)
            .build()

    @Test
    fun `the app can create workers with injected parameters`() {
        FakeAndroidKeyStore.setup
        assertThat(create(DriveBackupWorker::class.java))
            .isInstanceOf(DriveBackupWorker::class.java)
        assertThat(create(AutoRemoveDeletedNotesWorker::class.java))
            .isInstanceOf(AutoRemoveDeletedNotesWorker::class.java)
    }
}
