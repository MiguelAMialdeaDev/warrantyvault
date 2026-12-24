package com.miguelcode.warrantyvault.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.platform.UriHandler
import com.miguelcode.warrantyvault.ui.R

/** Enlaces externos que usan varias pantallas (paywall y ajustes). */
object AppLinks {

    /**
     * Página de suscripciones de Google Play filtrada a esta app. Es la vía que Play
     * pide ofrecer para cancelar sin tener que buscarlo a mano.
     */
    fun manageSubscriptions(packageName: String): String =
        "https://play.google.com/store/account/subscriptions?package=$packageName"

    /** Ficha de la app en Google Play, para compartirla. */
    fun storePage(packageName: String): String =
        "https://play.google.com/store/apps/details?id=$packageName"

    /**
     * Abre la ficha para valorar la app. No se usa la hoja de valoración dentro de la app:
     * Play limita cuántas veces la enseña y desde un botón podría no salir nada.
     */
    fun openStorePage(context: Context, uriHandler: UriHandler) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
            .setPackage("com.android.vending")
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            open(context, uriHandler, storePage(context.packageName))
        }
    }

    /**
     * Abre el enlace sin cerrar la app. En un móvil sin navegador (o con el navegador
     * desactivado) openUri lanza, y eso cerraba Ajustes o la pantalla de planes.
     *
     * Entonces se copia el enlace al portapapeles. Enseñarlo en el aviso no servía: Android
     * corta los avisos a dos líneas, la dirección salía a medias y no se podía copiar.
     */
    fun open(context: Context, uriHandler: UriHandler, url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: Exception) {
            val copied = runCatching {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(url, url))
                    ?: error("sin portapapeles")
            }.isSuccess
            val message = if (copied) R.string.link_no_browser_copied else R.string.link_no_browser
            Toast.makeText(context, context.getString(message), Toast.LENGTH_LONG).show()
        }
    }
}
