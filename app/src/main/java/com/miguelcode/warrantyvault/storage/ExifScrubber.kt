package com.miguelcode.warrantyvault.storage

import android.content.Context
import androidx.exifinterface.media.ExifInterface
import java.io.File

/**
 * Hasta la 1.0.3 las fotos de ticket se guardaban tal cual, con la ubicación GPS y el
 * modelo del móvil en el EXIF, y así salían al compartirlas o al exportar la copia. Desde
 * la 1.0.4 se recodifican sin metadatos, pero las antiguas seguían igual. Esto las limpia
 * una sola vez: la marca queda en unas SharedPreferences propias y los arranques
 * siguientes no vuelven a recorrer la carpeta.
 */
internal object ExifScrubber {

    private const val PREFS = "maintenance"
    private const val KEY_DONE = "exif_scrubbed_v1"

    private val sensitiveTags = listOf(
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE
    )

    fun runOnce(context: Context, photosDir: File) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return
        photosDir.listFiles { f -> f.isFile && f.extension.equals("jpg", ignoreCase = true) }
            ?.forEach { scrub(it) }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    /** Solo reescribe el fichero si de verdad lleva alguno de esos datos. */
    private fun scrub(file: File) {
        runCatching {
            val exif = ExifInterface(file.path)
            val present = sensitiveTags.filter { exif.getAttribute(it) != null }
            if (present.isEmpty()) return
            present.forEach { exif.setAttribute(it, null) }
            exif.saveAttributes()
        }
    }
}
