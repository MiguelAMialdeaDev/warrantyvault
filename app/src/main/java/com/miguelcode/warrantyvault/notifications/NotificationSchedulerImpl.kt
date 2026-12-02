package com.miguelcode.warrantyvault.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.miguelcode.warrantyvault.R
import com.miguelcode.warrantyvault.domain.model.Warranty
import com.miguelcode.warrantyvault.domain.notification.NotificationScheduler
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Un único trabajo diario revisa todas las garantías. Hasta la 1.0.4 había un trabajo por
 * garantía y aviso, con esperas de hasta años, y WorkManager solo entrega 20 trabajos a la
 * vez al sistema: con 6 garantías los 20 huecos quedaban ocupados por avisos lejanos y los
 * que vencían antes no salían con la app cerrada. La revisión diaria no depende de cuántas
 * garantías haya, recupera los avisos perdidos y sigue la hora local al viajar.
 */
class NotificationSchedulerImpl(
    private val context: Context,
    private val deliveredAlerts: DeliveredAlertsStore
) : NotificationScheduler {

    private val workManager = WorkManager.getInstance(context)
    private val dailyEnsured = AtomicBoolean(false)

    init {
        createChannel()
        workManager.cancelAllWorkByTag(NotificationConstants.LEGACY_WORK_TAG)
    }

    override fun scheduleExpirationAlerts(warranty: Warranty) {
        val today = LocalDate.now()
        val clockWentBack = deliveredAlerts.startChecking(today)
        if (dailyEnsured.compareAndSet(false, true)) {
            // Con el reloj adelantado y devuelto, el diario quedaba fijado en el futuro y la
            // app sin avisos hasta entonces: en ese caso se vuelve a apuntar a las 9:00.
            enqueueDaily(
                workManager,
                if (clockWentBack) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            )
        }
        val due = AlertRules.due(
            endDate = warranty.warrantyEndDate,
            today = today,
            lastCheck = deliveredAlerts.lastCheck() ?: today,
            isDelivered = { deliveredAlerts.isDelivered(warranty.id, it) }
        )
        if (due.isNotEmpty() && AlertRules.isAlertTime(LocalTime.now())) {
            // REPLACE con una espera corta: al sincronizar muchas de golpe, sale una sola
            // revisión cuando ya están todas.
            workManager.enqueueUniqueWork(
                NotificationConstants.NOW_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WarrantyExpirationWorker>()
                    .setInitialDelay(NOW_DELAY_SECONDS, TimeUnit.SECONDS)
                    .build()
            )
        }
    }

    /** La revisión lee Room, así que una garantía borrada o archivada deja de avisar sola. */
    override fun cancelAlerts(warrantyId: Long, forgetDelivered: Boolean) {
        // Al borrar la garantía o cambiar su fecha de fin, el registro de avisos entregados
        // ya no sirve y se borra. Si la fecha no cambió se conserva: borrarlo hacía
        // reaparecer el aviso de hoy al corregir, por ejemplo, las notas.
        if (forgetDelivered) deliveredAlerts.clearFor(warrantyId)
        // El aviso ya mostrado se quedaba en la bandeja con datos viejos: al tocarlo tras
        // borrar la garantía no abría nada, y tras cambiar la fecha anunciaba la antigua.
        // Se retira también al editar sin cambiar la fecha; quien edita ya lo ha visto.
        dismissShown(warrantyId)
    }

    private fun dismissShown(warrantyId: Long) {
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val tag = WarrantyExpirationWorker.notificationTag(warrantyId)
            manager.activeNotifications
                .filter { it.tag == tag }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    override fun cancelAll() {
        dailyEnsured.set(false)
        workManager.cancelUniqueWork(NotificationConstants.DAILY_WORK_NAME)
        workManager.cancelUniqueWork(NotificationConstants.NOW_WORK_NAME)
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            NotificationConstants.CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_description)
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    internal companion object {
        private const val NOW_DELAY_SECONDS = 2L

        /**
         * Con UPDATE, el propio worker vuelve a apuntar a las 9:00 al terminar: un trabajo
         * periódico a secas arrastra los retrasos de Doze y se va corriendo de hora.
         */
        fun enqueueDaily(workManager: WorkManager, policy: ExistingPeriodicWorkPolicy) {
            val next = AlertRules.nextCheck(ZonedDateTime.now()).toInstant().toEpochMilli()
            workManager.enqueueUniquePeriodicWork(
                NotificationConstants.DAILY_WORK_NAME,
                policy,
                PeriodicWorkRequestBuilder<WarrantyExpirationWorker>(1, TimeUnit.DAYS)
                    .setNextScheduleTimeOverride(next)
                    .build()
            )
        }
    }
}
