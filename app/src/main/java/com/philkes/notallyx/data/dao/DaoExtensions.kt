package com.philkes.notallyx.data.dao

import android.content.Context
import com.philkes.notallyx.R
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.deepCopy
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.utils.cancelPinAndReminders
import com.philkes.notallyx.utils.pinAndScheduleReminders

/** Saves copies of [notes] and activates their reminders. */
suspend fun Context.duplicateNotes(
    baseNoteDao: BaseNoteDao,
    notes: Collection<BaseNote>,
): List<Long> {
    val now = System.currentTimeMillis()
    val copies = notes.map { original ->
        original
            .deepCopy()
            .copy(
                id = 0L,
                title =
                    if (original.title.isNotEmpty())
                        "${original.title} (${getString(R.string.copy)})"
                    else getString(R.string.copy),
                timestamp = now,
                modifiedTimestamp = now,
                isPinnedToStatus = false,
            )
    }
    val ids = baseNoteDao.insert(copies)
    // Only reminders of notes in NOTES folder are active
    pinAndScheduleReminders(
        copies.zip(ids) { copy, id -> copy.copy(id = id) }.filter { it.folder == Folder.NOTES }
    )
    return ids
}

suspend fun Context.moveBaseNotes(baseNoteDao: BaseNoteDao, ids: LongArray, folder: Folder) {
    // Only reminders of notes in NOTES folder are active
    if (folder == Folder.DELETED) {
        baseNoteDao.move(ids, folder, System.currentTimeMillis())
    } else {
        baseNoteDao.move(ids, folder)
    }
    val notes = baseNoteDao.getByIds(ids)
    // Only reminders of notes in NOTES folder are active
    when (folder) {
        Folder.NOTES -> pinAndScheduleReminders(notes)
        else -> cancelPinAndReminders(notes)
    }
    WidgetProvider.sendBroadcast(this, ids)
}
