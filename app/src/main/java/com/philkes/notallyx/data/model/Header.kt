package com.philkes.notallyx.data.model

/**
 * Title above a section of notes in the overview.
 *
 * @param section position of the section, see [Item.section]
 */
data class Header(val label: String, val section: Int) : Item

const val SECTION_PINNED = 0
const val SECTION_OTHERS = 1
const val SECTION_ARCHIVED = 2

/** Section of the overview an item belongs to: pinned notes first, archived ones last. */
val Item.section: Int
    get() =
        when (this) {
            is Header -> section
            is BaseNote ->
                when {
                    pinned -> SECTION_PINNED
                    folder == Folder.ARCHIVED -> SECTION_ARCHIVED
                    else -> SECTION_OTHERS
                }
            else -> SECTION_OTHERS
        }
