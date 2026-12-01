package com.miguelcode.warrantyvault.domain.repository

import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {
    val isPremiumFlow: Flow<Boolean>
    val isOnboardingDoneFlow: Flow<Boolean>
    val themeModeFlow: Flow<String> // "system", "light", "dark"
    val notificationsEnabledFlow: Flow<Boolean>
    /** Enviar informes de fallos (Crashlytics). Activado salvo que el usuario lo apague. */
    val crashReportsEnabledFlow: Flow<Boolean>
    /** El usuario ha cerrado el aviso de que Android puede pausar la app por falta de uso. */
    val keepAlertsDismissedFlow: Flow<Boolean>
    suspend fun isPremium(): Boolean
    suspend fun setIsPremium(value: Boolean)
    suspend fun setOnboardingDone()
    suspend fun setThemeMode(mode: String)
    suspend fun setNotificationsEnabled(enabled: Boolean)
    /**
     * Ajusta los avisos al permiso del sistema: los apaga si falta y los vuelve a encender al
     * concederlo, salvo que los apagara el usuario. Devuelve true si se han encendido.
     */
    suspend fun syncNotificationsWithPermission(granted: Boolean): Boolean
    suspend fun setCrashReportsEnabled(enabled: Boolean)
}
    suspend fun setKeepAlertsDismissed()
