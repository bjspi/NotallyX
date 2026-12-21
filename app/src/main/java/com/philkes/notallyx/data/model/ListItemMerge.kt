package com.philkes.notallyx.data.model

/**
 * Apply editor changes to a list also edited by a widget. The editor owns the arrangement of its
 * rows. Widget additions are top-level items, placed before the next surviving parent. Preserve
 * both texts if the same row was independently renamed in both places.
 */
internal fun mergeListItems(
    original: List<ListItem>,
    edited: List<ListItem>,
    stored: List<ListItem>,
): List<ListItem> {
    if (edited == original) return stored
    if (stored == original || stored == edited) return edited
    val before = original.associateBy { it.stableId }
    val current = stored.associateBy { it.stableId }
    val localIds = edited.mapTo(mutableSetOf()) { it.stableId }
    val additions = mutableMapOf<String?, MutableList<ListItem>>()
    var anchor: String? = null
    for (row in stored.asReversed()) {
        val old = before[row.stableId]
        if (row.stableId in localIds) {
            if (!row.isChild) anchor = row.stableId
        } else if (old == null || row.body != old.body) {
            additions.getOrPut(anchor) { mutableListOf() }.add(row.copy(isChild = false))
        }
    }

    val merged = buildList {
        val conflicts = mutableListOf<ListItem>()
        var parentDeleted = false
        for (local in edited) {
            val row = if (local.isChild && parentDeleted) local.copy(isChild = false) else local
            additions.remove(row.stableId)?.let { addAll(it.asReversed()) }
            val old = before[row.stableId]
            val remote = current[row.stableId]
            if (!local.isChild) {
                parentDeleted =
                    old != null &&
                        remote == null &&
                        row.body == old.body &&
                        row.checked == old.checked
            }
            when {
                old == null -> add(row)
                remote == null -> {
                    // Respect a widget deletion unless this row was also edited locally.
                    if (row.body != old.body || row.checked != old.checked) add(row)
                }
                else -> {
                    val keepCheck = row.checked == old.checked
                    add(
                        row.copy(
                            body = if (row.body == old.body) remote.body else row.body,
                            checked = if (keepCheck) remote.checked else row.checked,
                            checkedTimestamp =
                                if (keepCheck) remote.checkedTimestamp else row.checkedTimestamp,
                        )
                    )
                    if (
                        row.body != old.body && remote.body != old.body && row.body != remote.body
                    ) {
                        // Keep a second version outside this group so children retain their parent.
                        conflicts.add(
                            remote.copy(
                                stableId = java.util.UUID.randomUUID().toString(),
                                isChild = false,
                            )
                        )
                    }
                }
            }
        }
        additions[null]?.let { addAll(it.asReversed()) }
        addAll(conflicts)
    }
    // Two writers can both have allocated the same next order.
    val used = mutableSetOf<Int>()
    var next = (merged.maxOfOrNull { it.order ?: -1 } ?: -1) + 1
    return merged.map { item ->
        val order = item.order
        if (order != null && used.add(order)) item else item.copy(order = next++)
    }
}
