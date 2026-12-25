package com.philkes.notallyx.utils

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.dao.BaseNoteDao.Companion.MAX_BODY_CHAR_LENGTH
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.Audio
import com.philkes.notallyx.data.model.Converters
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.SpanRepresentation
import com.philkes.notallyx.data.model.getNoteIdFromUrl
import com.philkes.notallyx.test.app
import com.philkes.notallyx.utils.backup.readBaseNotes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRestoreTest {
    private val database by lazy {
        Room.inMemoryDatabaseBuilder(app, NotallyDatabase::class.java).build()
    }

    @After fun closeDatabase() = database.close()

    @Test
    fun duplicateCheckKeepsDifferentRecordingsEvenWithoutTitlesOrText() =
        runBlocking(Dispatchers.IO) {
            val notes =
                listOf("first.m4a", "second.m4a").map { name ->
                    createBaseNote(title = "", audios = listOf(Audio(name, 1000L, 10L)))
                }
            val result =
                database
                    .getCommonDao()
                    .importBackup(
                        notes + notes.first(),
                        listOf(42L, 43L, 44L),
                        emptyList(),
                        0,
                        true,
                    )
            assertEquals(2, result.inserted)
            assertEquals(1, result.duplicates)
            assertEquals(
                notes.flatMap { it.audios },
                database.getBaseNoteDao().getAll().flatMap { it.audios },
            )
        }

    @Test
    fun linksInMarkdownLeadToTheRestoredNotes() =
        runBlocking(Dispatchers.IO) {
            val dao = database.getBaseNoteDao()
            // Takes the ID that a note of the backup had
            dao.insert(createBaseNote(title = "Other", body = "x"))
            val notes =
                listOf(
                    createBaseNote(title = "Target", body = "t"),
                    createBaseNote(title = "Index", body = "[T](note://1/NOTE) [X](note://77/LIST)")
                        .copy(format = NoteFormat.MARKDOWN),
                    createBaseNote(title = "Text", body = "[T](note://1/NOTE)"),
                )
            suspend fun restore() =
                database
                    .getCommonDao()
                    .importBackup(notes, listOf(1L, 2L, 3L), emptyList(), 0, true)
            assertEquals(3, restore().inserted)
            val target = dao.getByTitle("Target").single().id
            assertTrue(target != 1L)
            assertEquals(
                "[T](note://$target/NOTE) [X](note://77/LIST)",
                dao.getByTitle("Index").single().body,
            )
            assertEquals("[T](note://1/NOTE)", dao.getByTitle("Text").single().body)
            // The changed IDs do not make it a different note
            assertEquals(3, restore().duplicates)
        }

    @Test
    fun largeBackupRestoresAllPartsAndFormattingWithoutRemappingGeneratedLinks() =
        runBlocking(Dispatchers.IO) {
            val file = File(app.cacheDir, "oversize.db")
            val boundary = MAX_BODY_CHAR_LENGTH - NoteSplitUtils.LINK_TEXT.length
            val body =
                "a".repeat(boundary - 1) +
                    "🙂" +
                    "b".repeat(MAX_BODY_CHAR_LENGTH) +
                    "final paragraph"
            val spans = listOf(SpanRepresentation(body.length - 5, body.length, bold = true))
            SQLiteDatabase.openOrCreateDatabase(file, null).use {
                it.execSQL("CREATE TABLE Label (value TEXT)")
                it.execSQL(
                    "CREATE TABLE BaseNote (id INTEGER, type TEXT, folder TEXT, color TEXT, title TEXT, pinned INTEGER, timestamp INTEGER, labels TEXT, body TEXT, spans TEXT, items TEXT)"
                )
                it.execSQL(
                    "INSERT INTO BaseNote VALUES (1,'NOTE','NOTES','DEFAULT','Book',0,1,'[]',?,?,'[]')",
                    arrayOf(body, Converters.spansToJson(spans)),
                )
            }
            val read = app.readBaseNotes(file)
            assertEquals(0, read.corruptedNotes)
            assertEquals(body, read.baseNotes.single().body)
            val result =
                database
                    .getCommonDao()
                    .importBackup(read.baseNotes, read.originalIds, read.labels, 0, true)
            assertEquals(1, result.inserted)
            val dao = database.getBaseNoteDao()
            val parts = dao.getAll()
            assertEquals(3, parts.size)
            var part = parts.single { it.title == "Book" }
            val restored = StringBuilder()
            repeat(2) {
                assertTrue(part.body.length <= MAX_BODY_CHAR_LENGTH)
                restored.append(part.body.removeSuffix(NoteSplitUtils.LINK_TEXT))
                val link = part.spans.single { it.link }
                part = checkNotNull(dao.get(link.linkData!!.getNoteIdFromUrl()))
            }
            assertEquals(body, restored.append(part.body).toString())
            val bold = part.spans.single { it.bold }
            assertEquals("graph", part.body.substring(bold.start, bold.end))
        }
}
