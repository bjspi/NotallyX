package com.philkes.notallyx.presentation.activity.main

import android.view.View
import android.widget.Button
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.recyclerview.widget.RecyclerView
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.philkes.notallyx.R
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.createDummyImageFile
import com.philkes.notallyx.test.database
import io.mockk.clearStaticMockk
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper.idleMainLooper

/** Noon, 1 December 2026 in Central Europe */
private const val IMAGE_DATE = 1_796_122_800_000

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    manifest = Config.NONE,
    sdk = [35],
    shadows = [ShadowContextImplMedia::class],
    qualifiers = RobolectricDeviceQualifiers.Pixel5,
)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class OrphanedImagesActivityTest {

    @Before
    fun setUp() {
        FakeAndroidKeyStore.setup
    }

    @After
    fun tearDown() {
        clearStaticMockk(EncryptedSharedPreferences::class)
        // Koin would keep the application and with it the folders of this test.
        stopKoin()
    }

    private fun withImages(test: (OrphanedImagesActivity) -> Unit) {
        ActivityScenario.launch(OrphanedImagesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                waitUntil { !activity.findViewById<View>(R.id.Searching).isShown }
                test(activity)
            }
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(500) {
            // Layout passes only run when the clock moves on.
            idleMainLooper(20, TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out")
    }

    /** Windows, unlike Android, keeps files that the image decoder has not closed yet. */
    private fun File.canBeDeleted(): Boolean {
        System.gc()
        val other = File(parentFile, "other")
        return renameTo(other) && other.renameTo(this)
    }

    @Test
    fun `nothing to clean up`() = withImages { activity ->
        assertThat(activity.findViewById<View>(R.id.EmptyView).isShown).isTrue()
        assertThat(activity.findViewById<View>(R.id.Delete).isShown).isFalse()
    }

    @Test
    fun `only the selected image is deleted after a confirmation`() {
        val files =
            listOf("inline-a.jpg" to 900, "inline-b.jpg" to 300).map { (name, size) ->
                createDummyImageFile(app, name, size, size).also { it.setLastModified(IMAGE_DATE) }
            }
        val images = files.map { FileAttachment(it.name, it.name, "image/jpeg") }
        database.runInTransaction {
            runBlocking {
                database
                    .getBaseNoteDao()
                    .insert(createBaseNote(title = "Holiday", body = "Text", images = images))
            }
        }

        withImages { activity ->
            val list = activity.findViewById<RecyclerView>(R.id.MainListView)
            val delete = activity.findViewById<Button>(R.id.Delete)
            waitUntil { list.childCount == 2 }
            assertThat(delete.isEnabled).isFalse()

            // The largest one comes first.
            list.getChildAt(0).findViewById<View>(R.id.Selected).performClick()
            waitUntil { delete.isEnabled }
            waitUntil {
                list.children.all { it.findViewById<ImageView>(R.id.ImageView).drawable != null }
            }
            list.jumpDrawablesToCurrentState()
            // The first drawing starts to fade in the previews.
            list.drawToBitmap()
            idleMainLooper(1, TimeUnit.SECONDS)
            onView(isRoot()).captureRoboImage("OrphanedImagesActivityTest/selected.png")

            waitUntil { files[0].canBeDeleted() }
            delete.performClick()
            idleMainLooper()
            assertThat(files).allMatch { it.exists() }
            (ShadowDialog.getLatestDialog() as AlertDialog)
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .performClick()
            waitUntil { list.adapter!!.itemCount == 1 }

            assertThat(files[0]).doesNotExist()
            assertThat(files[1]).exists()
        }
    }
}
