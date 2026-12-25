package com.philkes.notallyx.utils.backup.drive

import android.app.Application
import android.net.Uri
import android.os.Environment
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.utils.backup.importZip
import com.philkes.notallyx.utils.getBackupDir
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], shadows = [ShadowContextImplMedia::class])
class DriveBackupsTest {

    private class FakeAuthorization : DriveAuthorization {
        val tokens = ArrayDeque(listOf("token"))
        val forgotten = mutableListOf<String>()

        override suspend fun accessToken(account: String) =
            tokens.firstOrNull() ?: throw DriveException(DriveProblem.SIGN_IN_REQUIRED)

        override suspend fun forgetToken(token: String) {
            forgotten.add(token)
            tokens.remove(token)
        }
    }

    private val drive = FakeDriveServer()
    private val authorization = FakeAuthorization()
    private lateinit var app: Application
    private lateinit var preferences: NotallyXPreferences
    private lateinit var database: NotallyDatabase
    private lateinit var driveBackups: DriveBackups

    @Before
    fun setUp() {
        FakeAndroidKeyStore.setup
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        app = ApplicationProvider.getApplicationContext()
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
        NotallyXPreferences.clearInstance()
        preferences = NotallyXPreferences.getInstance(app)
        NotallyDatabase.clearInstance()
        database =
            Room.databaseBuilder(app, NotallyDatabase::class.java, NotallyDatabase.DATABASE_NAME)
                .allowMainThreadQueries()
                .build()
                .also { NotallyDatabase.postInstance(it) }
        driveBackups = DriveBackups(app, preferences, authorization, drive.baseUrl)
        preferences.driveAccount.save("me@example.com")
        preferences.backupPassword.save("secret")
    }

    @After
    fun tearDown() {
        drive.close()
        NotallyDatabase.clearInstance()
        NotallyXPreferences.clearInstance()
        app.deleteDatabase(NotallyDatabase.DATABASE_NAME)
    }

    private suspend fun insertNote(title: String) =
        database.getBaseNoteDao().insert(createBaseNote(title = title, body = "Body of $title"))

    private suspend fun problemOf(block: suspend () -> Unit): DriveProblem? =
        try {
            block()
            null
        } catch (e: Exception) {
            e.toDriveProblem()
        }

    @Test
    fun `connecting stores the account of the token`() =
        runBlocking<Unit> {
            preferences.driveAccount.save("")
            preferences.driveFingerprint.save("old")

            driveBackups.connect("token")

            assertThat(preferences.driveAccount.value).isEqualTo("me@example.com")
            assertThat(preferences.driveFingerprint.value).isEmpty()
        }

    @Test
    fun `a refused token is not offered again on connecting`() =
        runBlocking<Unit> {
            val problem = problemOf { driveBackups.connect("expired") }

            assertThat(problem).isEqualTo(DriveProblem.SIGN_IN_REQUIRED)
            assertThat(authorization.forgotten).containsExactly("expired")
        }

    @Test
    fun `an encrypted backup can be restored with its password`() =
        runBlocking<Unit> {
            insertNote("Groceries")

            driveBackups.backUp(onlyIfChanged = true)

            val backup = driveBackups.list().single()
            assertThat(backup.notes).isEqualTo(1)
            assertThat(backup.name).startsWith("NotallyX_Backup_").endsWith(".zip")
            val zip = driveBackups.download(backup)
            assertThat(ZipFile(zip).isEncrypted).isTrue()
            assertThat(preferences.driveLastBackup.value).isPositive()

            database.getBaseNoteDao().deleteFrom(Folder.NOTES)
            val isWrongAccepted =
                app.importZip(
                    Uri.fromFile(zip),
                    app.getBackupDir(),
                    "wrong",
                    checkDuplicates = false,
                )
            assertThat(isWrongAccepted).isFalse()
            val isImported =
                app.importZip(
                    Uri.fromFile(zip),
                    app.getBackupDir(),
                    "secret",
                    checkDuplicates = false,
                )
            assertThat(isImported).isTrue()
            assertThat(database.getBaseNoteDao().getAll().map { it.title })
                .containsExactly("Groceries")
            assertThat(app.cacheDir.listFiles { file -> file.name.endsWith(".zip") }).isEmpty()
        }

    @Test
    fun `automatic backups are skipped without changes and manual ones are not`() =
        runBlocking<Unit> {
            insertNote("First")
            driveBackups.backUp(onlyIfChanged = true)
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(drive.backups).hasSize(1)

            driveBackups.backUp(onlyIfChanged = false)
            assertThat(drive.backups).hasSize(2)

            insertNote("Second")
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(drive.backups).hasSize(3)
            assertThat(drive.requests.count { it == "POST /drive/v3/files" })
                .describedAs("created folders")
                .isEqualTo(1)
        }

    @Test
    fun `only old backups of this installation are deleted`() =
        runBlocking<Unit> {
            insertNote("Note")
            preferences.driveInstallation.save("this")
            preferences.driveMaxBackups.save(2)
            preferences.driveLastBackup.save(1)
            val oldest = drive.addBackup(createdAt = 1_000, installation = "this")
            val newer = drive.addBackup(createdAt = 2_000, installation = "this")
            val otherPhone = drive.addBackup(createdAt = 500, installation = "other")

            driveBackups.backUp(onlyIfChanged = true)

            assertThat(drive.backups).hasSize(3).contains(newer, otherPhone).doesNotContain(oldest)
        }

    @Test
    fun `the first backup after connecting deletes nothing`() =
        runBlocking<Unit> {
            insertNote("First")
            preferences.driveInstallation.save("this")
            preferences.driveMaxBackups.save(1)
            driveBackups.connect("token")
            val previous = drive.addBackup(createdAt = 1_000, installation = "this")

            driveBackups.backUp(onlyIfChanged = true)
            assertThat(drive.backups).hasSize(2).contains(previous)

            insertNote("Second")
            drive.now++
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(drive.backups).hasSize(1).doesNotContain(previous)
        }

    @Test
    fun `changes since the last backup are noticed`() =
        runBlocking<Unit> {
            insertNote("First")
            assertThat(driveBackups.hasUnsavedChanges()).isTrue()
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(driveBackups.hasUnsavedChanges()).isFalse()
            insertNote("Second")
            assertThat(driveBackups.hasUnsavedChanges()).isTrue()
        }

    @Test
    fun `a password changed during the upload leads to another backup`() =
        runBlocking<Unit> {
            insertNote("Note")
            drive.onUpload = { preferences.backupPassword.save("new") }
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(driveBackups.hasUnsavedChanges()).isTrue()

            driveBackups.backUp(onlyIfChanged = true)
            assertThat(drive.backups).hasSize(2)
            assertThat(driveBackups.hasUnsavedChanges()).isFalse()
        }

    @Test
    fun `a backup without a password is not uploaded if one is set meanwhile`() =
        runBlocking<Unit> {
            insertNote("Note")
            preferences.backupPassword.save(preferences.backupPassword.defaultValue)
            preferences.driveWithoutPassword.save(true)
            drive.onFolder = { preferences.backupPassword.save("secret") }

            val problem = problemOf { driveBackups.backUp(onlyIfChanged = true) }

            assertThat(problem!!.isTemporary).isTrue()
            assertThat(drive.backups).isEmpty()
        }

    @Test
    fun `an incomplete backup does not replace the last complete one`() =
        runBlocking<Unit> {
            preferences.driveMaxBackups.save(1)
            insertNote("Complete")
            driveBackups.backUp(onlyIfChanged = true)
            val complete = drive.backups.single()

            val missing = FileAttachment("gone.jpg", "gone.jpg", "image/jpeg")
            val dao = database.getBaseNoteDao()
            dao.insert(createBaseNote(title = "Incomplete", images = listOf(missing)))
            drive.now++
            driveBackups.backUp(onlyIfChanged = true)

            assertThat(drive.backups).hasSize(2).contains(complete)
            assertThat(driveBackups.list().map { it.missingAttachments }).containsExactly(1, 0)
        }

    @Test
    fun `a skipped backup does not hide that the sign-in is missing`() =
        runBlocking<Unit> {
            insertNote("Note")
            driveBackups.backUp(onlyIfChanged = true)

            preferences.driveProblem.save(DriveProblem.UNREACHABLE)
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(preferences.driveProblem.value).isEqualTo(DriveProblem.NONE)

            preferences.driveProblem.save(DriveProblem.SIGN_IN_REQUIRED)
            driveBackups.backUp(onlyIfChanged = true)
            assertThat(preferences.driveProblem.value).isEqualTo(DriveProblem.SIGN_IN_REQUIRED)
        }

    @Test
    fun `an app without notes does not push out earlier backups`() =
        runBlocking<Unit> {
            drive.addBackup(createdAt = 1_000, installation = "this")

            driveBackups.backUp(onlyIfChanged = false)

            assertThat(drive.backups).hasSize(1)
            assertThat(preferences.driveLastBackup.value).isEqualTo(-1)
        }

    @Test
    fun `a damaged upload is removed and older backups stay`() =
        runBlocking<Unit> {
            insertNote("Note")
            preferences.driveInstallation.save("this")
            preferences.driveMaxBackups.save(1)
            preferences.driveLastBackup.save(1)
            val previous = drive.addBackup(createdAt = 1_000, installation = "this")
            drive.damagesUploads = true

            val problem = problemOf { driveBackups.backUp(onlyIfChanged = true) }

            assertThat(problem).isEqualTo(DriveProblem.UNREACHABLE)
            assertThat(drive.backups).containsExactly(previous)
            assertThat(preferences.driveFingerprint.value).isEmpty()
        }

    @Test
    fun `an expired token is replaced once`() =
        runBlocking<Unit> {
            insertNote("Note")
            authorization.tokens.addFirst("expired")

            driveBackups.backUp(onlyIfChanged = true)

            assertThat(authorization.forgotten).containsExactly("expired")
            assertThat(drive.backups).hasSize(1)
        }

    @Test
    fun `problems are told apart`() =
        runBlocking<Unit> {
            insertNote("Note")
            val backUp: suspend () -> Unit = { driveBackups.backUp(onlyIfChanged = true) }

            drive.uploadError = 403 to "storageQuotaExceeded"
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.STORAGE_FULL)
            drive.uploadError = 403 to "userRateLimitExceeded"
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.UNREACHABLE)
            drive.uploadError = 503 to "backendError"
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.UNREACHABLE)
            drive.uploadError = 400 to "badRequest"
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.REFUSED)
            authorization.tokens.clear()
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.SIGN_IN_REQUIRED)
            drive.close()
            authorization.tokens.add("token")
            assertThat(problemOf(backUp)).isEqualTo(DriveProblem.UNREACHABLE)
        }

    @Test
    fun `without a password nothing leaves the phone unless the user agreed`() =
        runBlocking<Unit> {
            insertNote("Note")
            preferences.backupPassword.save(preferences.backupPassword.defaultValue)

            val problem = problemOf { driveBackups.backUp(onlyIfChanged = true) }
            assertThat(problem).isEqualTo(DriveProblem.PASSWORD_MISSING)
            assertThat(drive.requests).isEmpty()

            preferences.driveWithoutPassword.save(true)
            driveBackups.backUp(onlyIfChanged = true)
            val zip = driveBackups.download(driveBackups.list().single())
            assertThat(ZipFile(zip).isEncrypted).isFalse()
        }

    @Test
    fun `a download is reused and removed on disconnecting`() =
        runBlocking<Unit> {
            insertNote("Note")
            driveBackups.backUp(onlyIfChanged = true)
            val backup = driveBackups.list().single()

            val zip = driveBackups.download(backup)
            driveBackups.download(backup)
            assertThat(drive.requests.count { it == "GET /drive/v3/files/${backup.id}" })
                .isEqualTo(1)

            driveBackups.disconnect()
            assertThat(zip).doesNotExist()
            assertThat(preferences.driveAccount.value).isEmpty()
            assertThat(drive.backups).hasSize(1)
            driveBackups.backUp(onlyIfChanged = false)
            assertThat(drive.backups).hasSize(1)
        }

    @Test
    fun `the account stays out of exported settings`() {
        preferences.driveInstallation.save("this")
        preferences.driveWifiOnly.save(true)

        assertThat(preferences.toJsonString())
            .contains("driveWifiOnly")
            .doesNotContain("me@example.com", "driveInstallation", "driveFingerprint")
    }
}
