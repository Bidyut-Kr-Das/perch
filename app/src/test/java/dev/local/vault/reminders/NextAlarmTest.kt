package dev.local.vault.reminders

import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Json
import dev.local.vault.data.TrackData
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class NextAlarmTest {
    private val metro = BalanceCard("m", "Metro", 1, 0, listOf(4000, 6000), LocalTime.of(21, 0), Json.WEEKDAYS)
    private val t = TrackData(listOf(metro), emptyList())
    private val never: (String) -> LocalDate? = { null }

    @Test
    fun picksEarliest() {
        // 2026-12-17 is a Thursday.
        assertEquals(LocalDateTime.of(2026, 12, 17, 9, 0), Reminders.nextAlarm(t, LocalDateTime.of(2026, 12, 17, 8, 0), never))
        assertEquals(LocalDateTime.of(2026, 12, 17, 21, 0), Reminders.nextAlarm(t, LocalDateTime.of(2026, 12, 17, 10, 0), never))
        assertEquals(LocalDateTime.of(2026, 12, 19, 9, 0), Reminders.nextAlarm(t, LocalDateTime.of(2026, 12, 18, 22, 0), never))
    }

    @Test
    fun noAskWhenNotificationsOff() {
        val off = TrackData(listOf(metro.copy(notify = false)), emptyList())
        assertEquals(LocalDateTime.of(2026, 12, 18, 9, 0), Reminders.nextAlarm(off, LocalDateTime.of(2026, 12, 17, 10, 0), never))
    }

    @Test
    fun asksOncePerDay() {
        val now = LocalDateTime.of(2026, 12, 17, 21, 30)
        assertEquals(listOf(metro), Reminders.asksDue(t, now, never))
        assertEquals(emptyList<Any>(), Reminders.asksDue(t, now) { LocalDate.of(2026, 12, 17) })
        assertEquals(emptyList<Any>(), Reminders.asksDue(t, LocalDateTime.of(2026, 12, 17, 20, 0), never))
        assertEquals(emptyList<Any>(), Reminders.asksDue(t, LocalDateTime.of(2026, 12, 19, 21, 30), never))
    }
}
