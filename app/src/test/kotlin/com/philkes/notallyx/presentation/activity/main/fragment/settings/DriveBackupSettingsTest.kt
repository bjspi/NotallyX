package com.philkes.notallyx.presentation.activity.main.fragment.settings

import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.navigation.findNavController
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.android.material.navigation.NavigationView
import com.google.android.material.textfield.TextInputLayout
import com.philkes.notallyx.R
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.presentation.activity.main.MainActivity
import com.philkes.notallyx.presentation.format
import com.philkes.notallyx.presentation.viewmodel.preference.Constants.PASSWORD_EMPTY
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.context
import com.philkes.notallyx.test.preferences
import com.philkes.notallyx.test.toMillis
import com.philkes.notallyx.utils.backup.drive.DRIVE_MANUAL_TAG
import com.philkes.notallyx.utils.backup.drive.DriveProblem
import com.philkes.notallyx.utils.backup.drive.DriveSchedule
import io.mockk.clearStaticMockk
import java.util.Date
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper.idleMainLooper

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    manifest = Config.NONE,
    sdk = [35],
    shadows = [ShadowContextImplMedia::class],
    qualifiers = RobolectricDeviceQualifiers.Pixel5,
)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DriveBackupSettingsTest {

    @Before
    fun setUp() {
        FakeAndroidKeyStore.setup
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        preferences.backupPassword.save(PASSWORD_EMPTY)
        preferences.driveAccount.save("")
        preferences.driveSchedule.save(DriveSchedule.PERIODIC)
        preferences.driveProblem.save(DriveProblem.NONE)
        preferences.driveLastBackup.save(-1)
        preferences.driveWithoutPassword.save(false)
    }

    @After fun tearDown() = clearStaticMockk(EncryptedSharedPreferences::class)

    private fun withSettings(test: (MainActivity) -> Unit) = withFragment(R.id.Settings, test)

    private fun withFragment(id: Int, test: (MainActivity) -> Unit) {
        val intent =
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_FRAGMENT_TO_OPEN, id)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            idleMainLooper()
            scenario.onActivity(test)
        }
    }

    private fun MainActivity.scrollTo(view: View) {
        var top = 0
        var current = view
        val scrollView = findViewById<View>(R.id.NestedScrollView)
        while (current !== scrollView) {
            top += current.top
            current = current.parent as View
        }
        scrollView.scrollTo(0, top - 400)
        idleMainLooper()
    }

    private fun View.value() = findViewById<TextView>(R.id.Value).text.toString()

    private fun capture(name: String) =
        onView(isRoot()).captureRoboImage("DriveBackupSettingsTest/$name.png")

    @Test
    fun `without an account only the setup is offered`() = withSettings { activity ->
        val account = activity.findViewById<View>(R.id.DriveAccount)
        assertThat(account.value()).isEqualTo(context.getString(R.string.tap_to_set_up))
        assertThat(activity.findViewById<View>(R.id.DriveOptions).isVisible).isFalse()
    }

    @Test
    fun `a password is required unless the user skips it`() = withSettings { activity ->
        activity.findViewById<View>(R.id.DriveAccount).performClick()
        idleMainLooper()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val password = dialog.findViewById<TextView>(R.id.Password)!!
        val repeat = dialog.findViewById<TextView>(R.id.Repeat)!!
        val repeatLayout = dialog.findViewById<TextInputLayout>(R.id.RepeatLayout)!!
        val withoutPassword = dialog.findViewById<CheckBox>(R.id.WithoutPassword)!!
        val button: Button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

        assertThat(button.isEnabled).isFalse()
        password.text = "secret"
        assertThat(button.isEnabled).isFalse()
        repeat.text = "sek"
        assertThat(repeatLayout.error).isNotNull()
        repeat.text = "sec"
        assertThat(repeatLayout.error).isNull()
        assertThat(button.isEnabled).isFalse()
        repeat.text = "secret"
        assertThat(button.isEnabled).isTrue()

        // The stored value of a missing password.
        password.text = PASSWORD_EMPTY
        repeat.text = PASSWORD_EMPTY
        assertThat(button.isEnabled).isFalse()

        withoutPassword.isChecked = true
        assertThat(button.isEnabled).isTrue()
        assertThat(password.isEnabled).isFalse()
        withoutPassword.isChecked = false
        assertThat(button.isEnabled).isFalse()
    }

    @Test
    fun `the password dialog`() = withSettings { activity ->
        activity.findViewById<View>(R.id.DriveAccount).performClick()
        idleMainLooper()
        onView(isRoot()).inRoot(isDialog()).captureRoboImage("DriveBackupSettingsTest/password.png")
    }

    @Test
    fun `a connected account shows its state and options`() {
        preferences.backupPassword.save("secret")
        preferences.driveAccount.save("me@example.com")
        val lastBackup = "2026-01-02 12:00".toMillis()
        preferences.driveLastBackup.save(lastBackup)
        withSettings { activity ->
            assertThat(activity.findViewById<View>(R.id.DriveAccount).value())
                .isEqualTo("me@example.com")
            assertThat(activity.findViewById<TextView>(R.id.DriveStatus).text.toString())
                .isEqualTo("Last backup: ${Date(lastBackup).format()}")
            assertThat(activity.findViewById<View>(R.id.DriveWifiOnly).value())
                .isEqualTo(context.getString(R.string.disabled))
            assertThat(activity.findViewById<View>(R.id.DriveEncryption).value())
                .isEqualTo(context.getString(R.string.drive_encryption_on))
            activity.scrollTo(activity.findViewById(R.id.DriveAccount))
            capture("connected")
        }
    }

    @Test
    fun `the button creates a backup even if nothing changed`() {
        preferences.backupPassword.save("secret")
        preferences.driveAccount.save("me@example.com")
        withSettings { activity ->
            activity.findViewById<View>(R.id.DriveBackUpNow).performClick()
            idleMainLooper()
            assertThat(manualBackups()).hasSize(1)
        }
    }

    @Test
    fun `the button asks for the password if there is none yet`() {
        preferences.driveAccount.save("me@example.com")
        withSettings { activity ->
            activity.findViewById<View>(R.id.DriveBackUpNow).performClick()
            idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertThat(dialog.findViewById<View>(R.id.Password)).isNotNull()
            assertThat(manualBackups()).isEmpty()
        }
    }

    @Test
    fun `the backup starts once the password is decided, also without a schedule`() {
        preferences.driveAccount.save("me@example.com")
        preferences.driveSchedule.save(DriveSchedule.MANUAL)
        withSettings { activity ->
            activity.findViewById<View>(R.id.DriveBackUpNow).performClick()
            idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.findViewById<CompoundButton>(R.id.WithoutPassword)!!.performClick()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            repeat(100) {
                idleMainLooper()
                if (manualBackups().isEmpty()) Thread.sleep(20)
            }
            assertThat(manualBackups()).hasSize(1)
        }
    }

    @Test
    fun `the main menu creates a backup and stays on the screen`() {
        preferences.backupPassword.save("secret")
        preferences.driveAccount.save("me@example.com")
        withFragment(R.id.Labels) { activity ->
            activity.tapBackUpNowInMenu()
            assertThat(manualBackups()).hasSize(1)
            assertThat(activity.openedFragment()).isEqualTo(R.id.Labels)
        }
    }

    @Test
    fun `the main menu opens the settings if Google Drive is not set up`() =
        withFragment(R.id.Labels) { activity ->
            activity.tapBackUpNowInMenu()
            assertThat(manualBackups()).isEmpty()
            assertThat(activity.openedFragment()).isEqualTo(R.id.Settings)
        }

    private fun MainActivity.tapBackUpNowInMenu() {
        findViewById<NavigationView>(R.id.NavigationView)
            .menu
            .performIdentifierAction(R.id.DriveBackUpNow, 0)
        idleMainLooper()
    }

    private fun MainActivity.openedFragment() =
        findNavController(R.id.NavHostFragment).currentDestination?.id

    private fun manualBackups() =
        WorkManager.getInstance(context).getWorkInfosByTag(DRIVE_MANUAL_TAG).get()

    @Test
    fun `backups can be restored and stopped`() {
        preferences.driveAccount.save("me@example.com")
        preferences.driveProblem.save(DriveProblem.SIGN_IN_REQUIRED)
        withSettings { activity ->
            activity.findViewById<View>(R.id.DriveAccount).performClick()
            idleMainLooper()
            onView(isRoot()).inRoot(isDialog()).captureRoboImage("DriveBackupSettingsTest/menu.png")
        }
    }

    @Test
    fun `a problem and a cleared password are visible`() {
        preferences.driveAccount.save("me@example.com")
        preferences.driveSchedule.save(DriveSchedule.AFTER_CHANGES)
        preferences.driveProblem.save(DriveProblem.PASSWORD_MISSING)
        withSettings { activity ->
            assertThat(activity.findViewById<TextView>(R.id.DriveStatus).text.toString())
                .startsWith(context.getString(R.string.drive_problem_password_missing))
            assertThat(activity.findViewById<View>(R.id.DriveEncryption).value())
                .isEqualTo(context.getString(R.string.drive_encryption_undecided))
            assertThat(activity.findViewById<View>(R.id.DrivePeriodInDays).isVisible).isFalse()
        }
    }
}
