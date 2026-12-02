package com.miguelcode.warrantyvault.notifications

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.miguelcode.warrantyvault.R
import com.miguelcode.warrantyvault.domain.analytics.AnalyticsEvents
import com.miguelcode.warrantyvault.domain.analytics.AnalyticsTracker
import com.miguelcode.warrantyvault.domain.repository.PreferencesRepository
import com.miguelcode.warrantyvault.domain.repository.WarrantyRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Revisa todas las garantías y muestra los avisos que tocan (ver NotificationSchedulerImpl). */
class WarrantyExpirationWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params), KoinComponent {

    private val analytics: AnalyticsTracker by inject()
    private val preferencesRepository: PreferencesRepository by inject()
    private val deliveredAlerts: DeliveredAlertsStore by inject()
    private val warrantyRepository: WarrantyRepository by inject()

    override suspend fun doWork(): Result {
        val result = check()
        // Reintentar con una fecha ya fijada esperaba hasta mañana en vez de unos segundos.
        if (result == Result.retry()) return result
        // La revisión diaria vuelve a apuntar a las 9:00 locales, haya corrido tarde o en
        // otra zona horaria.
        if (preferencesRepository.notificationsEnabledFlow.first()) {
            NotificationSchedulerImpl.enqueueDaily(
                WorkManager.getInstance(applicationContext),
                ExistingPeriodicWorkPolicy.UPDATE
            )
        }
        return result
    }

    private suspend fun check(): Result {
        if (!preferencesRepository.notificationsEnabledFlow.first()) return Result.success()
        // Al viajar hacia el oeste, las 9:00 de antes pueden ser las 3:00 de ahora.
        if (!AlertRules.isAlertTime(LocalTime.now())) return Result.success()
        // Sin permiso o con el canal apagado no se marca nada como entregado ni avanza la
        // última revisión: cuando el usuario los vuelva a permitir, sale lo pendiente.
        if (!canNotify()) return Result.success()

        val today = LocalDate.now()
        val lastCheck = deliveredAlerts.lastCheck() ?: today
        // Un fallo pasajero de la base de datos se reintenta en lugar de perder los avisos.
        val warranties = try {
            warrantyRepository.getAllWarranties().first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Result.retry()
        }
        warranties.filterNot { it.isArchived }.forEach { warranty ->
            val due = AlertRules.due(warranty.warrantyEndDate, today, lastCheck, isDelivered = {
                deliveredAlerts.isDelivered(warranty.id, it)
            })
            if (due.isEmpty()) return@forEach
            val daysLeft = ChronoUnit.DAYS.between(today, warranty.warrantyEndDate)
            // Si se acumularon varios, uno solo con los días reales.
            showNotification(warranty.id, warranty.productName, daysLeft)
            due.forEach { deliveredAlerts.markDelivered(warranty.id, it) }
            analytics.logEvent(AnalyticsEvents.NOTIFICATION_RECEIVED, mapOf("days_left" to daysLeft))
        }
        deliveredAlerts.setLastCheck(today)
        return Result.success()
    }

    /** Permiso (Android 13+), interruptor de la app en el sistema y canal. */
    private fun canNotify(): Boolean {
        val manager = NotificationManagerCompat.from(applicationContext)
        val channel = manager.getNotificationChannel(NotificationConstants.CHANNEL_ID)
        return manager.areNotificationsEnabled() &&
            channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    // El permiso lo comprueba canNotify() antes de llegar aquí.
    @SuppressLint("MissingPermission")
    private fun showNotification(warrantyId: Long, productName: String, daysLeft: Long) {
        val context = applicationContext

        // Tocar el aviso lleva a la garantía que vence, no a la lista: es lo que el
        // usuario quiere ver en ese momento. Va por el alias no exportado para que
        // MainActivity pueda fiarse del id.
        val intent = NotificationEntry.openWarrantyIntent(context, warrantyId).apply {
            // Como el intent del lanzador: si no, pulsar luego el icono apilaba otra MainActivity.
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            // SINGLE_TOP y no CLEAR_TASK: con CLEAR_TASK se destruía la pila entera y quien
            // estaba a medias creando o editando una garantía perdía el formulario. Ahora el
            // aviso llega a la actividad que ya existe (onNewIntent) y el detalle se abre
            // encima. El alias resuelve a MainActivity, así que cuenta como la misma.
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            warrantyId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (daysLeft) {
            0L -> context.getString(R.string.notif_title_expires_today)
            1L -> context.getString(R.string.notif_title_last_day)
            in 2L..7L -> context.getString(R.string.notif_title_days_left, daysLeft)
            else -> context.getString(R.string.notif_title_expiring)
        }

        val message = when (daysLeft) {
            0L -> context.getString(R.string.notif_message_expires_today, productName)
            1L -> context.getString(R.string.notif_message_last_day, productName)
            else -> context.getString(R.string.notif_message_days_left, productName, daysLeft)
        }

        val notification = NotificationCompat.Builder(context, NotificationConstants.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            // El aviso del día en curso puede reencolarse al abrir la app; con el mismo
            // id, esto actualiza la notificación en silencio en vez de volver a sonar.
            // Con "ocultar contenido sensible" en la pantalla de bloqueo se ve esta versión
            // sin el nombre del producto, en lugar de un aviso vacío.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, NotificationConstants.CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(context.getString(R.string.notif_message_public))
                    .build()
            )
            .setOnlyAlertOnce(true)
            .build()

        NotificationManagerCompat.from(context).notify(
            // La etiqueta permite retirar los avisos de una garantía al borrarla o editarla.
            notificationTag(warrantyId),
            notificationIdFor(warrantyId, daysLeft),
            notification
        )
    }

    internal companion object {
        fun notificationTag(warrantyId: Long): String = "warranty:$warrantyId"

        /**
         * Id único por garantía y día de aviso. Concatenar los dos números como texto
         * chocaba: la garantía 1 a 14 días y la 11 a 4 días daban "114", y un aviso
         * sustituía al otro. Los días restantes nunca llegan a 1000, así que el id es
         * exacto hasta ~2 millones de garantías.
         */
        fun notificationIdFor(warrantyId: Long, daysLeft: Long): Int =
            (warrantyId * 1000 + daysLeft).hashCode()
    }
}
