package com.miguelcode.warrantyvault.ui.common

import android.content.Context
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

    /**
     * Abre el enlace sin cerrar la app. En un móvil sin navegador (o con el navegador
     * desactivado) openUri lanza, y eso cerraba Ajustes o la pantalla de planes. Entonces
     * se enseña la dirección para que el usuario pueda copiarla a mano.
     */
    fun open(context: Context, uriHandler: UriHandler, url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: Exception) {
            Toast.makeText(context, context.getString(R.string.link_no_browser, url), Toast.LENGTH_LONG).show()
        }
    }
}
