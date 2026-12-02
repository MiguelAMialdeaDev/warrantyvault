package com.miguelcode.warrantyvault.database.repository

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.miguelcode.warrantyvault.domain.repository.PreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.miguelcode.warrantyvault.domain.util.PremiumValidity
import java.io.File
import java.io.IOException

/**
 * El `catch` de [PreferencesRepositoryImpl.safeData] solo cubre las lecturas: un `edit`
 * sobre un fichero corrupto seguía lanzando CorruptionException (al arrancar, desde la
 * sincronización de compras), y la app volvía al crash loop. El handler sustituye el
 * fichero por uno vacío antes de que la excepción llegue a nadie.
 */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "warranty_vault_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * El premium vive aparte, en noBackupFilesDir, que Android no mete NUNCA en la copia de
 * seguridad ni en el traspaso entre móviles. En el DataStore normal viajaba en la copia:
 * en Android 8 a 11 bastaba editar un `adb backup`, restaurarlo y bloquear Play para
 * ponerse premium sin pagar. En un móvil nuevo no se pierde nada: Play lo restaura en
 * el primer arranque.
 *
 * DataStore exige una sola instancia por fichero en todo el proceso.
 */
private object BillingCacheStore {
    @Volatile private var instance: DataStore<Preferences>? = null

    fun get(context: Context): DataStore<Preferences> =
        instance ?: synchronized(this) {
            instance ?: PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { File(context.applicationContext.noBackupFilesDir, "billing_cache.preferences_pb") }
            ).also { instance = it }
        }
}

class PreferencesRepositoryImpl(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis
) : PreferencesRepository {

    private val billingCache: DataStore<Preferences> get() = BillingCacheStore.get(context)

    /**
     * `dataStore.data` lanza IOException si el fichero no se puede leer y
     * CorruptionException si no deserializa, y el contrato de DataStore es que lo capture
     * el consumidor. Sin este `catch`, un fichero de preferencias corrupto propagaba la
     * excepción a todos los colectores: la app quedaba en un crash loop nada más arrancar
     * y solo se salía borrando los datos. Volviendo a valores por defecto, como mucho se
     * pierden las preferencias.
     */
    private val safeData: Flow<Preferences>
        get() = context.dataStore.data.safe()

    private fun Flow<Preferences>.safe(): Flow<Preferences> = catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    private fun Preferences.premiumActive(): Boolean = PremiumValidity.isActive(
        flag = this[KEY_IS_PREMIUM] ?: false,
        lastVerifiedAtMillis = this[KEY_PREMIUM_VERIFIED_AT] ?: 0L,
        nowMillis = clock()
    )

    override val isPremiumFlow: Flow<Boolean>
        get() = billingCache.data.safe().map { it.premiumActive() }

    override val isOnboardingDoneFlow: Flow<Boolean>
        get() = safeData.map { it[KEY_ONBOARDING_DONE] ?: false }

    override val themeModeFlow: Flow<String>
        get() = safeData.map { it[KEY_THEME_MODE] ?: "system" }

    override val notificationsEnabledFlow: Flow<Boolean>
        get() = safeData.map { it[KEY_NOTIFICATIONS_ENABLED] ?: notificationsDefault }

    /**
     * Por debajo de API 33 no existe el permiso runtime de notificaciones: el sistema las
     * concede de serie y no hay diálogo cuyo resultado ponga la preferencia a true. Con un
     * default en false, las alertas de vencimiento (la función central de la app) quedaban
     * apagadas para siempre en todo Android 8.0-12 salvo que el usuario descubriese el
     * interruptor de Ajustes.
     *
     * En API 33+ manda el permiso, pero leído en vivo y no como un false fijo: quien
     * instaló en Android 12 y nunca tocó el interruptor no tiene nada guardado, y al
     * actualizar a 13 el sistema le concede el permiso de oficio. Con el false fijo, el
     * siguiente arranque cancelaba todas sus alertas sin avisar.
     *
     * Solo es el valor por defecto; en cuanto el usuario toca el interruptor, gana lo
     * guardado.
     */
    private val notificationsDefault: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.getSystemService(NotificationManager::class.java)
                ?.areNotificationsEnabled() == true

    override suspend fun isPremium(): Boolean =
        billingCache.data.safe().first().premiumActive()

    /** Solo se llama con una respuesta de Play, así que también renueva la caducidad. */
    override suspend fun setIsPremium(value: Boolean) {
        // Con el almacenamiento lleno la escritura falla, y esto corre en cada arranque: sin
        // capturarlo la app se cerraba al abrirse. Play lo vuelve a confirmar la próxima vez.
        try {
            billingCache.edit {
                it[KEY_IS_PREMIUM] = value
                it[KEY_PREMIUM_VERIFIED_AT] = clock()
            }
            // Restos de la 1.0.1, que lo guardaba en el DataStore que sí va en la copia.
            context.dataStore.edit { it.remove(KEY_IS_PREMIUM) }
        } catch (_: IOException) {
        }
    }

    override suspend fun setOnboardingDone() {
        safeEdit { it[KEY_ONBOARDING_DONE] = true }
    }

    override suspend fun setThemeMode(mode: String) {
        safeEdit { it[KEY_THEME_MODE] = mode }
    }

    override suspend fun setNotificationsEnabled(enabled: Boolean) {
        safeEdit {
            it[KEY_NOTIFICATIONS_ENABLED] = enabled
            it.remove(KEY_NOTIFICATIONS_OFF_BY_SYSTEM)
        }
    }

    override suspend fun syncNotificationsWithPermission(granted: Boolean): Boolean {
        var turnedOn = false
        // Corre en cada vuelta a primer plano: un fallo de disco no debe cerrar la app.
        try {
            context.dataStore.edit {
                if (!granted) {
                    if (it[KEY_NOTIFICATIONS_ENABLED] != false) {
                        it[KEY_NOTIFICATIONS_ENABLED] = false
                        it[KEY_NOTIFICATIONS_OFF_BY_SYSTEM] = true
                    }
                } else if (it[KEY_NOTIFICATIONS_OFF_BY_SYSTEM] == true) {
                    it[KEY_NOTIFICATIONS_ENABLED] = true
                    it.remove(KEY_NOTIFICATIONS_OFF_BY_SYSTEM)
                    turnedOn = true
                }
            }
        } catch (_: IOException) {
            return false
        }
        return turnedOn
    }

    override val crashReportsEnabledFlow: Flow<Boolean>
        get() = safeData.map { it[KEY_CRASH_REPORTS] ?: false }

    override suspend fun setCrashReportsEnabled(enabled: Boolean) {
        safeEdit { it[KEY_CRASH_REPORTS] = enabled }
    }

    override val keepAlertsDismissedFlow: Flow<Boolean>
        get() = safeData.map { it[KEY_KEEP_ALERTS_DISMISSED] ?: false }

    override suspend fun setKeepAlertsDismissed() {
        safeEdit { it[KEY_KEEP_ALERTS_DISMISSED] = true }
    }

    /**
     * Escritura que no cierra la app con el almacenamiento lleno: DataStore lanza
     * IOException y, sin capturarla, terminar el onboarding, tocar un interruptor de Ajustes
     * o conceder el permiso de avisos cerraban la app en cada intento. La preferencia se
     * queda como estaba; la pantalla sigue a lo que de verdad hay guardado.
     */
    private suspend fun safeEdit(transform: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        try {
            context.dataStore.edit(transform)
        } catch (_: IOException) {
        }
    }

    companion object {
        private val KEY_IS_PREMIUM = booleanPreferencesKey("is_premium")
        private val KEY_PREMIUM_VERIFIED_AT = longPreferencesKey("premium_verified_at")
        private val KEY_ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        private val KEY_NOTIFICATIONS_OFF_BY_SYSTEM = booleanPreferencesKey("notifications_off_by_system")
        private val KEY_KEEP_ALERTS_DISMISSED = booleanPreferencesKey("keep_alerts_dismissed")
        private val KEY_CRASH_REPORTS = booleanPreferencesKey("crash_reports_enabled")
    }
}
