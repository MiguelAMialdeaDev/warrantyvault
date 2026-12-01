package com.miguelcode.warrantyvault.notifications

object NotificationConstants {
    /** ID estable del canal — NO traducir, lo usa Android para identificar el canal. */
    const val CHANNEL_ID = "warranty_expiration"

    /** Revisión diaria de todas las garantías. */
    const val DAILY_WORK_NAME = "warranty_alerts_daily"

    /** Revisión inmediata, para lo que ya toca hoy cuando la diaria ya pasó. */
    const val NOW_WORK_NAME = "warranty_alerts_now"

    /**
     * Tag de las versiones hasta la 1.0.4, que encolaban un trabajo por garantía y aviso.
     * Solo se usa para cancelar los que quedaran encolados al actualizar.
     */
    const val LEGACY_WORK_TAG = "warranty_alert_all"

    // Días antes del vencimiento en los que se dispara la alerta
    val ALERT_DAYS_BEFORE = listOf(30L, 14L, 7L, 1L)

    /**
     * Hora local a partir de la que se avisa. El canal es IMPORTANCE_HIGH, así que
     * hacerlo a medianoche despertaba al usuario con sonido.
     */
    const val ALERT_HOUR = 9
}
