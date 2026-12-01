package com.miguelcode.warrantyvault

import com.miguelcode.warrantyvault.notifications.AlertRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class AlertRulesTest {

    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 11, 27)
    private val yesterday = today.minusDays(1)

    private fun due(
        endDate: LocalDate,
        lastCheck: LocalDate = yesterday,
        delivered: Set<Long> = emptySet()
    ) = AlertRules.due(endDate, today, lastCheck, isDelivered = { it in delivered })

    @Test
    fun `each alert is due exactly on its day`() {
        listOf(30L, 14L, 7L, 1L).forEach { days ->
            assertEquals(listOf(days), due(today.plusDays(days)))
        }
    }

    @Test
    fun `nothing is due between alert days`() {
        assertTrue(due(today.plusDays(60)).isEmpty())
        assertTrue(due(today.plusDays(20)).isEmpty())
    }

    @Test
    fun `an alert already shown is not due again`() {
        assertTrue(due(today.plusDays(30), delivered = setOf(30L)).isEmpty())
    }

    @Test
    fun `a warranty added late does not bring back alerts older than the last check`() {
        assertTrue(due(today.plusDays(5), lastCheck = today).isEmpty())
    }

    @Test
    fun `alerts missed since the last check are recovered together`() {
        // Última revisión hace 40 días: cayeron los de 30, 14 y 7.
        assertEquals(listOf(30L, 14L, 7L), due(today.plusDays(3), lastCheck = today.minusDays(40)))
    }

    @Test
    fun `nothing is due for an expired warranty`() {
        assertTrue(due(yesterday, lastCheck = today.minusDays(40)).isEmpty())
    }

    @Test
    fun `the last day still warns`() {
        assertEquals(listOf(1L), due(today, lastCheck = yesterday))
    }

    @Test
    fun `with many warranties every due one is found`() {
        val ends = (1L..50L).map { today.plusYears(it) } + today.plusDays(7)
        assertEquals(1, ends.count { due(it).isNotEmpty() })
    }

    @Test
    fun `does not alert before 9`() {
        assertFalse(AlertRules.isAlertTime(LocalTime.of(8, 59)))
        assertTrue(AlertRules.isAlertTime(LocalTime.of(9, 0)))
        assertTrue(AlertRules.isAlertTime(LocalTime.of(23, 30)))
    }

    @Test
    fun `next check is today at 9 or tomorrow at 9`() {
        fun at(day: LocalDate, hour: Int) = ZonedDateTime.of(day.atTime(hour, 0), zone)
        assertEquals(at(today, 9), AlertRules.nextCheck(at(today, 3)))
        assertEquals(at(today.plusDays(1), 9), AlertRules.nextCheck(at(today, 9)))
        assertEquals(at(today.plusDays(1), 9), AlertRules.nextCheck(at(today, 18)))
    }
}
