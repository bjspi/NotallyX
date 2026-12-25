package com.philkes.notallyx.utils.backup.drive

import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.utils.backup.copyDatabase
import com.philkes.notallyx.utils.backup.exportAsZip
import com.philkes.notallyx.utils.backup.isBackupPasswordSet
import com.philkes.notallyx.utils.log
import com.philkes.notallyx.utils.sha256Hash
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "DriveBackups"
private const val RESTORE_FOLDER = "drive_restore"

/** Creates, lists and downloads backup ZIPs in the Google Drive of the connected account. */
class DriveBackups(
    private val app: ContextWrapper,
    private val preferences: NotallyXPreferences,
    private val authorization: DriveAuthorization,
    private val baseUrl: String = DriveApi.GOOGLE_APIS,
) {
    private val mutex = Mutex()

    val isConnected
        get() = preferences.driveAccount.value.isNotEmpty()

    /** Without a password the user has to agree to unencrypted backups explicitly. */
    val isEncryptionDecided
        get() =
            isBackupPasswordSet(preferences.backupPassword.value) ||
                preferences.driveWithoutPassword.value

    suspend fun connect(accessToken: String) {
        val email = DriveApi(accessToken, baseUrl).accountEmail()
        withContext(Dispatchers.IO) {
            forgetLastBackup()
            preferences.driveAccount.save(email)
        }
    }

    /** Backups in the Drive are kept, only this app forgets the account. */
    fun disconnect() {
        preferences.driveAccount.save("")
        preferences.driveWithoutPassword.save(false)
        forgetLastBackup()
        File(app.cacheDir, RESTORE_FOLDER).deleteRecursively()
    }

    private fun forgetLastBackup() {
        preferences.driveFingerprint.save("")
        preferences.driveLastBackup.save(-1)
        preferences.driveProblem.save(DriveProblem.NONE)
    }

    /** @param onlyIfChanged skips the upload when the notes are the same as in the last backup */
    suspend fun backUp(onlyIfChanged: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) { createBackup(onlyIfChanged) }
    }

    private suspend fun createBackup(onlyIfChanged: Boolean) {
        val account = preferences.driveAccount.value
        if (account.isEmpty()) return
        if (!isEncryptionDecided) throw DriveException(DriveProblem.PASSWORD_MISSING)

        val zip = File.createTempFile("drive", ".zip", app.cacheDir)
        try {
            // Taken before the export, so that a change in between leads to another backup.
            val fingerprint = localStep { databaseFingerprint() }
            if (onlyIfChanged && fingerprint == preferences.driveFingerprint.value) {
                app.log(TAG, msg = "Nothing changed since the last backup, skipping the backup")
                preferences.driveProblem.save(DriveProblem.NONE)
                return
            }
            val (notes, _) =
                localStep {
                    app.exportAsZip(
                        Uri.fromFile(zip),
                        compress = true,
                        password = preferences.backupPassword.value,
                    )
                }
            app.log(TAG, msg = "Uploading a backup with $notes notes (${zip.length()} bytes)")
            val isUploaded = withDrive(account) { it.replaceOldest(zip, notes) }
            if (preferences.driveAccount.value != account) return
            if (isUploaded) preferences.driveLastBackup.save(System.currentTimeMillis())
            preferences.driveFingerprint.save(fingerprint)
            preferences.driveProblem.save(DriveProblem.NONE)
        } finally {
            zip.delete()
        }
    }

    private suspend fun DriveApi.replaceOldest(zip: File, notes: Int): Boolean {
        val existing = listBackups()
        if (notes == 0 && existing.isNotEmpty()) {
            app.log(TAG, msg = "There are no notes but previous backups, skipping the backup")
            return false
        }
        val uploaded =
            upload(
                file = zip,
                name = "NotallyX_Backup_${fileTimestamp()}.zip",
                folderId = findOrCreateFolder(),
                installation = installationId(),
                device = Build.MODEL.orEmpty().take(40),
                notes = notes,
            )
        if (uploaded.size != zip.length() || uploaded.md5 != zip.md5()) {
            delete(uploaded.id)
            throw IOException("The uploaded backup differs from the local one")
        }
        app.log(TAG, msg = "Uploaded and verified the backup '${uploaded.name}'")
        deleteOldBackups(existing + uploaded)
        return true
    }

    /** The new backup is safe at this point, leftovers are removed by the next one. */
    private suspend fun DriveApi.deleteOldBackups(backups: List<DriveBackup>) {
        val ownBackups = backups.filter { it.installation == installationId() }
        try {
            backupsToDelete(ownBackups, preferences.driveMaxBackups.value.coerceAtLeast(1))
                .forEach {
                    delete(it.id)
                    app.log(TAG, msg = "Deleted the old backup '${it.name}'")
                }
        } catch (e: IOException) {
            app.log(TAG, msg = "Could not delete old backups", throwable = e)
        }
    }

    suspend fun list(): List<DriveBackup> =
        withDrive(preferences.driveAccount.value) { it.listBackups() }

    /** An already downloaded backup is reused, for example after a wrong password. */
    suspend fun download(backup: DriveBackup, onProgress: (bytes: Long) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            val folder = File(app.cacheDir, RESTORE_FOLDER)
            val file = File(folder, "${backup.id}.zip")
            if (file.exists() && file.md5() == backup.md5) return@withContext file
            folder.deleteRecursively()
            folder.mkdirs()
            withDrive(preferences.driveAccount.value) { it.download(backup.id, file, onProgress) }
            if (backup.md5 != null && file.md5() != backup.md5) {
                file.delete()
                throw IOException("The downloaded backup is damaged")
            }
            file
        }

    private suspend fun <T> withDrive(account: String, block: suspend (DriveApi) -> T): T {
        val token = authorization.accessToken(account)
        return try {
            block(DriveApi(token, baseUrl))
        } catch (e: DriveHttpException) {
            if (e.status != 401) throw e
            authorization.forgetToken(token)
            block(DriveApi(authorization.accessToken(account), baseUrl))
        }
    }

    private suspend fun databaseFingerprint(): String {
        if (NotallyDatabase.isBeingReplaced()) throw IOException("The database is being replaced")
        val (_, copy) = app.copyDatabase()
        return try {
            copy.sha256Hash().joinToString("") { "%02x".format(it) }
        } finally {
            copy.delete()
        }
    }

    private suspend fun <T> localStep(block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DriveException(DriveProblem.EXPORT_FAILED, e)
        }

    /** Tells the backups of this installation apart from those of other devices. */
    private fun installationId(): String =
        preferences.driveInstallation.value.ifEmpty {
            UUID.randomUUID().toString().also { preferences.driveInstallation.save(it) }
        }

    private fun fileTimestamp() =
        SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
}

/**
 * The newest backups are always kept. Of the older ones, only the last of a day comes first, so
 * that many backups on one day do not push out all previous days.
 */
internal fun backupsToDelete(
    backups: List<DriveBackup>,
    max: Int,
    timeZone: TimeZone = TimeZone.getDefault(),
): List<DriveBackup> {
    if (backups.size <= max) return emptyList()
    val newestFirst = backups.sortedByDescending { it.createdAt }
    val newest = newestFirst.take((max / 2).coerceIn(1, 3))
    val lastOfEachDay =
        newestFirst.drop(newest.size).distinctBy { backup ->
            val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = backup.createdAt }
            calendar.get(Calendar.YEAR) to calendar.get(Calendar.DAY_OF_YEAR)
        }
    val kept = (newest + lastOfEachDay + newestFirst).distinct().take(max).toSet()
    return newestFirst.filterNot { it in kept }
}
