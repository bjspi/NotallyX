package com.philkes.notallyx.utils.backup.drive

import java.util.TimeZone
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class BackupsToDeleteTest {

    private fun backup(day: Int, hour: Int) =
        DriveBackup(
            id = "day $day, $hour:00",
            name = "",
            createdAt =
                TimeUnit.DAYS.toMillis(day.toLong()) + TimeUnit.HOURS.toMillis(hour.toLong()),
            size = 1,
            md5 = null,
            installation = null,
            device = null,
            notes = null,
        )

    private fun kept(backups: List<DriveBackup>, max: Int): List<DriveBackup> =
        backups - backupsToDelete(backups, max, TimeZone.getTimeZone("UTC")).toSet()

    @Test
    fun `nothing is deleted up to the limit`() {
        val backups = listOf(backup(1, 8), backup(1, 9), backup(2, 8))
        assertThat(kept(backups, max = 3)).isEqualTo(backups)
    }

    @Test
    fun `many backups on one day do not push out earlier days`() {
        val earlierDays = (1..4).map { backup(it, 20) }
        val today = (8..20).map { backup(5, it) }
        assertThat(kept(earlierDays + today, max = 6))
            .containsExactlyInAnyOrderElementsOf(
                listOf(backup(5, 20), backup(5, 19), backup(5, 18), backup(5, 17)) +
                    listOf(backup(4, 20), backup(3, 20))
            )
    }

    @Test
    fun `free places are filled with the newest backups`() {
        val today = (8..20).map { backup(5, it) }
        assertThat(kept(today, max = 6)).isEqualTo(today.takeLast(6))
    }

    @Test
    fun `a single backup is always the newest one`() {
        val backups = listOf(backup(1, 8), backup(2, 8), backup(3, 8))
        assertThat(kept(backups, max = 1)).containsExactly(backup(3, 8))
    }
}
