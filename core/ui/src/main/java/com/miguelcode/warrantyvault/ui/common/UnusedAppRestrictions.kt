package com.miguelcode.warrantyvault.ui.common

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.PackageManagerCompat
import androidx.core.content.UnusedAppRestrictionsConstants
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Si el sistema puede pausar la app por falta de uso, y cómo llevar al usuario a evitarlo. */
class UnusedAppRestrictions(val active: Boolean, val openSettings: () -> Unit)

/**
 * Tras unos meses sin abrir la app, Android le quita los permisos y no la deja trabajar en
 * segundo plano. Aquí ese es el uso normal (se guarda una garantía y no se vuelve en años),
 * así que sin esta excepción no llegaría ningún aviso.
 */
@Composable
fun rememberUnusedAppRestrictions(): UnusedAppRestrictions {
    val context = LocalContext.current
    var active by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { /* Se vuelve a consultar al reanudar. */ }

    LifecycleResumeEffect(Unit) {
        val future = PackageManagerCompat.getUnusedAppRestrictionsStatus(context)
        future.addListener({
            val status = runCatching { future.get() }
                .getOrDefault(UnusedAppRestrictionsConstants.ERROR)
            active = status != UnusedAppRestrictionsConstants.ERROR &&
                status != UnusedAppRestrictionsConstants.FEATURE_NOT_AVAILABLE &&
                status != UnusedAppRestrictionsConstants.DISABLED
        }, ContextCompat.getMainExecutor(context))
        onPauseOrDispose { }
    }

    return UnusedAppRestrictions(active) {
        // La pantalla del sistema exige startActivityForResult.
        try {
            launcher.launch(
                IntentCompat.createManageUnusedAppRestrictionsIntent(context, context.packageName)
            )
        } catch (_: RuntimeException) {
            active = false
        }
    }
}
