package com.miguelcode.warrantyvault.notifications

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Reglas de los avisos de caducidad, sin Android de por medio. El worker solo traduce esto
 * a notificaciones, y los tests prueban aquí lo que de verdad decide si un aviso sale o no.
 */
internal object AlertRules {

    /**
     * Antelaciones que toca avisar hoy para una garantía. Incluye las que cayeron desde la
     * última revisión y no llegaron a salir (móvil apagado, app hibernada, permiso quitado),
     * pero no las anteriores: dar de alta algo que vence en 5 días no avisa de los 30.
     *
     * Vacío si ya venció: el aviso previo no aplica.
     */
    fun due(
        endDate: LocalDate,
        today: LocalDate,
        lastCheck: LocalDate,
        isDelivered: (daysBefore: Long) -> Boolean,
        daysBefore: List<Long> = NotificationConstants.ALERT_DAYS_BEFORE
    ): List<Long> {
        if (endDate.isBefore(today)) return emptyList()
        return daysBefore.filter { days ->
            val alertDate = endDate.minusDays(days)
            !alertDate.isAfter(today) && !alertDate.isBefore(lastCheck) && !isDelivered(days)
        }
    }

    /** Antes de esta hora no se avisa: el canal suena y despertaría al usuario. */
    fun isAlertTime(time: LocalTime, alertHour: Int = NotificationConstants.ALERT_HOUR): Boolean =
        time.hour >= alertHour

    /** Próxima revisión: hoy a las 9:00 si aún no ha llegado, o mañana. */
    fun nextCheck(now: ZonedDateTime, alertHour: Int = NotificationConstants.ALERT_HOUR): ZonedDateTime {
        val todayAt = now.toLocalDate().atTime(alertHour, 0).atZone(now.zone)
        return if (todayAt.isAfter(now)) todayAt
        else now.toLocalDate().plusDays(1).atTime(alertHour, 0).atZone(now.zone)
    }
}
