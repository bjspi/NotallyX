package com.philkes.notallyx.presentation.view.main.sorting

import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SortedListAdapterCallback
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Header
import com.philkes.notallyx.data.model.Item
import com.philkes.notallyx.data.model.section
import com.philkes.notallyx.presentation.viewmodel.preference.SortDirection

abstract class ItemSort(
    adapter: RecyclerView.Adapter<*>?,
    private val sortDirection: SortDirection,
) : SortedListAdapterCallback<Item>(adapter) {

    abstract fun compare(note1: BaseNote, note2: BaseNote, sortDirection: SortDirection): Int

    /**
     * Orders by section with its header first, then by the chosen sorting. Equal notes fall back to
     * their ID, so they never swap places when the list is refreshed.
     */
    override fun compare(item1: Item?, item2: Item?): Int {
        if (item1 == null || item2 == null) return compareValues(item1 != null, item2 != null)
        val sectionCompare = item1.section.compareTo(item2.section)
        if (sectionCompare != 0) return sectionCompare
        return when {
            item1 is Header && item2 is Header -> 0
            item1 is Header -> -1
            item2 is Header -> 1
            item1 is BaseNote && item2 is BaseNote -> {
                val sort = compare(item1, item2, sortDirection)
                if (sort != 0) sort else item2.id.compareTo(item1.id)
            }
            else -> 0
        }
    }

    override fun areContentsTheSame(oldItem: Item?, newItem: Item?): Boolean {
        return oldItem == newItem
    }

    override fun areItemsTheSame(item1: Item?, item2: Item?): Boolean {
        return when {
            item1 is BaseNote && item2 is BaseNote -> item1.id == item2.id
            item1 is Header && item2 is Header -> item1 == item2
            else -> false
        }
    }
}
