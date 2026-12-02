package com.miguelcode.warrantyvault

import android.app.UiModeManager
import android.content.Context
import android.os.Build

/**
 * Copia del modo de tema que se puede leer de forma síncrona en `onCreate`.
 *
 * La preferencia real vive en DataStore, que es asíncrono: cuando llega su primer valor la
 * ventana ya está creada con el tema de la plataforma. Con `values-night` se arregla el
 * caso de seguir al sistema, pero no el de un usuario que fuerza "Oscuro" con el sistema
 * en claro: seguía viendo un fotograma claro en cada arranque en frío.
 *
 * Aquí solo se guarda el modo elegido, nunca se decide nada con él más allá de qué tema de
 * ventana aplicar antes de la primera composición.
 */
object ThemeModeCache {

    fun read(context: Context): String =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_SYSTEM) ?: MODE_SYSTEM

    fun write(context: Context, mode: String) {
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode)
            .apply()
        applyToSplash(context, mode)
    }

    /**
     * La pantalla de arranque con el logo la pinta el sistema antes de que exista la app,
     * con el tema del sistema: con "Oscuro" elegido y el móvil en claro salía medio segundo
     * blanco en cada arranque. Desde Android 12 se le puede decir al sistema el tema de la
     * app y lo recuerda para la siguiente vez. Si cambia, Android recrea la pantalla.
     */
    private fun applyToSplash(context: Context, mode: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val nightMode = when (mode) {
            MODE_DARK -> UiModeManager.MODE_NIGHT_YES
            MODE_LIGHT -> UiModeManager.MODE_NIGHT_NO
            else -> UiModeManager.MODE_NIGHT_AUTO
        }
        runCatching {
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(nightMode)
        }
    }

    const val MODE_SYSTEM = "system"
    const val MODE_DARK = "dark"
    const val MODE_LIGHT = "light"

    private const val FILE_NAME = "theme_mode_cache"
    private const val KEY_MODE = "theme_mode"
}
