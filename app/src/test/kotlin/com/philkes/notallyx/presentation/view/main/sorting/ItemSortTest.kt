package com.philkes.notallyx.presentation.view.main.sorting

import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.Header
import com.philkes.notallyx.data.model.Item
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.SECTION_ARCHIVED
import com.philkes.notallyx.data.model.SECTION_OTHERS
import com.philkes.notallyx.data.model.SECTION_PINNED
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.viewmodel.preference.SortDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemSortTest {

    private val sort = BaseNoteModifiedDateSort(null, SortDirection.DESC)

    private fun note(id: Long, modified: Long, pinned: Boolean = false, archived: Boolean = false) =
        BaseNote(
            id,
            Type.NOTE,
            if (archived) Folder.ARCHIVED else Folder.NOTES,
            BaseNote.COLOR_DEFAULT,
            "Note $id",
            pinned,
            0,
            modified,
            emptyList(),
            "",
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList(),
            NoteViewMode.EDIT,
            false,
        )

    private fun List<Item>.sortedLabels() =
        sortedWith(sort::compare).map {
            when (it) {
                is Header -> it.label
                is BaseNote -> it.id.toString()
                else -> "?"
            }
        }

    @Test
    fun placesEachHeaderAboveItsSection() {
        val items =
            listOf(
                note(1, 50, archived = true),
                Header("Others", SECTION_OTHERS),
                note(2, 10),
                Header("Archived", SECTION_ARCHIVED),
                note(3, 99, pinned = true),
                Header("Pinned", SECTION_PINNED),
                note(4, 30),
            )

        assertEquals(
            listOf("Pinned", "3", "Others", "4", "2", "Archived", "1"),
            items.sortedLabels(),
        )
    }

    @Test
    fun ordersNotesWithEqualDatesByIdWhateverTheInputOrder() {
        val notes = listOf(note(1, 5), note(3, 5), note(2, 5))

        assertEquals(listOf("3", "2", "1"), notes.sortedLabels())
        assertEquals(listOf("3", "2", "1"), notes.reversed().sortedLabels())
    }
}
