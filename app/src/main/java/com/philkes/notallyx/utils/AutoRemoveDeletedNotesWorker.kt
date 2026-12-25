package com.philkes.notallyx.utils

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.model.Converters
import com.philkes.notallyx.presentation.format
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import java.util.Date

class AutoRemoveDeletedNotesWorker(
    private val context: Context,
    params: WorkerParameters,
    private val preferences: NotallyXPreferences,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return (context.applicationContext as ContextWrapper).removeOldDeletedNotes(preferences)
    }

    companion object {
        const val TAG = "AutoRemoveDeletedNotes"
    }
}

private const val ONE_DAY_MILLIS = 24 * 60 * 60 * 1000L

suspend fun ContextWrapper.removeOldDeletedNotes(
    preferences: NotallyXPreferences
): ListenableWorker.Result {
    val days = preferences.autoRemoveDeletedNotesAfterDays.value
    if (days <= 0) return ListenableWorker.Result.success()

    val now = System.currentTimeMillis()
    val before = now - (days * ONE_DAY_MILLIS)

    Log.d(
        AutoRemoveDeletedNotesWorker.TAG,
        "Removing notes that have been deleted for $days days or more (since: ${Date(before).format()})",
    )

    val database =
        NotallyDatabase.getDatabase(this@removeOldDeletedNotes).value
            ?: return ListenableWorker.Result.failure()
    val baseNoteDao = database.getBaseNoteDao()

    return try {
        // A note that is restored from the bin in the meantime must not be deleted.
        val (ids, attachments) =
            database.withTransaction {
                val ids = baseNoteDao.getDeletedNoteIdsOlderThan(before)
                val files = baseNoteDao.getImages(ids) + baseNoteDao.getFiles(ids)
                val attachments =
                    files.flatMap { json -> Converters.jsonToFiles(json) } +
                        baseNoteDao.getAudios(ids).flatMap { json -> Converters.jsonToAudios(json) }
                baseNoteDao.delete(ids)
                ids to attachments
            }
        if (ids.isNotEmpty()) {
            deleteAttachments(attachments, ids)
            log(
                AutoRemoveDeletedNotesWorker.TAG,
                msg = "Auto removed ${ids.size} deleted notes after $days days",
            )
        }
        ListenableWorker.Result.success()
    } catch (e: Exception) {
        log(
            AutoRemoveDeletedNotesWorker.TAG,
            msg = "Auto remove deleted notes after $days days failed",
            throwable = e,
        )
        ListenableWorker.Result.failure()
    }
}
