package com.miguelcode.warrantyvault.notifications

import android.content.Context
import java.time.LocalDate

/**
 * Recuerda qué avisos ya se mostraron para no repetirlos.
 *
 * Hace falta desde que los avisos del día en curso se lanzan aunque su hora ya haya
 * pasado: como el sync se ejecuta en cada arranque, abrir la app varias veces el mismo día
 * volvía a encolar un aviso ya entregado y el usuario lo veía reaparecer después de
 * descartarlo.
 *
 * Cada combinación de garantía y días de antelación se muestra una sola vez en la vida de
 * la garantía, así que la clave no necesita fecha.
 *
 * Va en SharedPreferences y no en DataStore a propósito: lo lee un worker que puede
 * ejecutarse con la app cerrada, y aquí la lectura síncrona es una ventaja.
 */
class DeliveredAlertsStore(context: Context) {

    private val prefs = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun isDelivered(warrantyId: Long, daysBefore: Long): Boolean =
        prefs.getBoolean(keyFor(warrantyId, daysBefore), false)

    fun markDelivered(warrantyId: Long, daysBefore: Long) {
        prefs.edit().putBoolean(keyFor(warrantyId, daysBefore), true).apply()
    }

    /**
     * Se llama al borrar una garantía o al cambiarle la fecha de fin: sus avisos vuelven a
     * estar disponibles y, si no, las claves quedarían ahí para siempre.
     */
    fun clearFor(warrantyId: Long) {
        val prefix = "$warrantyId$SEPARATOR"
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
    }

    /** Último día en que se revisaron todas las garantías con los avisos permitidos. */
    fun lastCheck(): LocalDate? =
        prefs.getLong(KEY_LAST_CHECK, NO_DATE).takeIf { it != NO_DATE }?.let(LocalDate::ofEpochDay)

    fun setLastCheck(day: LocalDate) {
        prefs.edit().putLong(KEY_LAST_CHECK, day.toEpochDay()).apply()
    }

    /**
     * Fija el punto de partida la primera vez, para no perder avisos si tarda en revisarse.
     * Devuelve true si la última revisión quedó en el futuro: alguien adelantó el reloj y lo
     * devolvió, y sin corregirla no habría avisos hasta esa fecha.
     */
    fun startChecking(today: LocalDate): Boolean {
        val last = lastCheck()
        val inFuture = last != null && last.isAfter(today)
        if (last == null || inFuture) setLastCheck(today)
        return inFuture
    }

    private fun keyFor(warrantyId: Long, daysBefore: Long) = "$warrantyId$SEPARATOR$daysBefore"

    private companion object {
        const val FILE_NAME = "delivered_alerts"
        const val SEPARATOR = "_"
        const val KEY_LAST_CHECK = "last_check_epoch_day"
        const val NO_DATE = Long.MIN_VALUE
    }
}
