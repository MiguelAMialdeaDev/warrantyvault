package com.miguelcode.warrantyvault

import android.app.Application
import com.miguelcode.warrantyvault.crash.CrashReporting
import com.miguelcode.warrantyvault.domain.repository.PreferencesRepository
import com.miguelcode.warrantyvault.di.appModules
import com.miguelcode.warrantyvault.domain.billing.BillingManagerContract
import com.miguelcode.warrantyvault.domain.notification.NotificationScheduler
import com.miguelcode.warrantyvault.domain.repository.WarrantyRepository
import com.miguelcode.warrantyvault.domain.usecase.SyncExpirationAlertsUseCase
import com.miguelcode.warrantyvault.storage.ExifScrubber
import com.miguelcode.warrantyvault.storage.OrphanPhotoSweeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

class WarrantyVaultApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidLogger(Level.ERROR)
            androidContext(this@WarrantyVaultApp)
            modules(appModules)
        }
        // Fuerza la creación del scheduler → crea el canal de notificaciones
        get<NotificationScheduler>()
        // Billing conecta al arrancar, no solo al abrir el paywall. Es lo que revoca el
        // premium de quien ha cancelado, lo restaura tras reinstalar o cambiar de móvil,
        // y reintenta el acknowledge de compras que quedaran sin confirmar.
        get<BillingManagerContract>().connect()

        // Las alertas viven en WorkManager, que no viaja en la copia de seguridad: al
        // cambiar de móvil o reinstalar, el usuario recupera sus garantías pero se queda
        // sin un solo aviso programado. Esto las reconstruye en cada arranque. Va fuera
        // del hilo principal porque lee base de datos y DataStore, y es idempotente, así
        // que repetirlo en cada arranque no duplica nada.
        val syncAlerts = get<SyncExpirationAlertsUseCase>()
        val warrantyRepository = get<WarrantyRepository>()
        // Aplica la preferencia de informes de fallos ahora y cada vez que cambie.
        val preferences = get<PreferencesRepository>()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            preferences.crashReportsEnabledFlow.collect { enabled ->
                runCatching { CrashReporting.setEnabled(this@WarrantyVaultApp, enabled) }
            }
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            // Sin runCatching, cualquier fallo al leer la base de datos llegaba como
            // excepción no capturada y cerraba la app en CADA arranque, sin salida. Los
            // avisos se vuelven a intentar en el siguiente.
            runCatching { syncAlerts() }
            // Fotos copiadas al elegirlas pero nunca guardadas (salir sin guardar, cambiar
            // de foto): sin este barrido ocupaban espacio para siempre.
            runCatching {
                val referenced = warrantyRepository.getAllWarranties().first()
                    .mapNotNull { it.receiptPhotoPath }
                    .toSet()
                OrphanPhotoSweeper(File(filesDir, OrphanPhotoSweeper.PHOTOS_DIR_NAME))
                    .sweep(referenced)
            }
            // Si el proceso muere a mitad de una importación o exportación, sus temporales
            // (hasta 1 GB al importar) se quedaban en la caché. Al arrancar no hay ninguna en
            // marcha, así que se pueden borrar todos.
            runCatching {
                cacheDir.listFiles { f -> f.name.startsWith("import_") || f.name.startsWith("export_") }
                    ?.forEach { it.deleteRecursively() }
            }
            runCatching {
                ExifScrubber.runOnce(this@WarrantyVaultApp, File(filesDir, OrphanPhotoSweeper.PHOTOS_DIR_NAME))
            }
        }
    }
}
