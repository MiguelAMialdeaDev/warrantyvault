package com.miguelcode.warrantyvault.backup

import android.content.Context
import android.net.Uri
import com.miguelcode.warrantyvault.domain.backup.ImportSummary
import com.miguelcode.warrantyvault.domain.backup.InvalidBackupException
import com.miguelcode.warrantyvault.domain.backup.WarrantyBackup
import com.miguelcode.warrantyvault.domain.billing.BillingManagerContract
import com.miguelcode.warrantyvault.domain.model.Result
import com.miguelcode.warrantyvault.domain.model.WarrantyTracking
import com.miguelcode.warrantyvault.domain.repository.PreferencesRepository
import com.miguelcode.warrantyvault.domain.repository.WarrantyRepository
import com.miguelcode.warrantyvault.domain.usecase.CheckPremiumLimitUseCase
import com.miguelcode.warrantyvault.domain.usecase.SyncExpirationAlertsUseCase
import com.miguelcode.warrantyvault.feature.addedit.PhotoStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WarrantyBackupImpl(
    private val context: Context,
    private val repository: WarrantyRepository,
    private val preferences: PreferencesRepository,
    private val syncExpirationAlerts: SyncExpirationAlertsUseCase,
    private val pdfExporter: WarrantyPdfExporter,
    private val billing: BillingManagerContract
) : WarrantyBackup {


    override suspend fun exportZip(destinationUri: String): Result<Int> = io {
        val warranties = repository.getAllWarranties().first()
        writeVia(destinationUri) { raw ->
            ZipOutputStream(raw.buffered()).use { zip ->
                val entries = warranties.map { w ->
                    val photo = w.receiptPhotoPath?.let(::File)?.takeIf { it.isFile }
                    val entryName = photo?.let { "${BackupCodec.PHOTOS_DIR}${w.id}.jpg" }
                    if (photo != null && entryName != null) {
                        zip.putNextEntry(ZipEntry(entryName))
                        photo.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    BackupCodec.Entry(w, entryName)
                }
                zip.putNextEntry(ZipEntry(BackupCodec.JSON_ENTRY))
                zip.write(BackupCodec.encode(entries, LocalDateTime.now()).toByteArray())
                zip.closeEntry()
            }
        }
        warranties.size
    }

    override suspend fun importZip(sourceUri: String): Result<ImportSummary> = io {
        val workDir = File(context.cacheDir, "import_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val (json, photos) = unzip(sourceUri, workDir)
            val entries = BackupCodec.decode(json ?: throw InvalidBackupException("No warranties.json"))

            val existing = repository.getAllWarranties().first().toMutableList()
            var usedSlots = repository.getCount()
            val needsPremium = usedSlots + entries.count { !it.warranty.isArchived } >
                CheckPremiumLimitUseCase.MAX_FREE_WARRANTIES
            val isPremium = needsPremium && isPremiumAskingPlay()
            var imported = 0
            var duplicates = 0
            var archivedForLimit = 0
            var photosRestored = 0
            // Cada foto del ZIP se adopta una sola vez. Una copia manipulada con miles de
            // garantías apuntando a la misma foto de 20 MB la copiaba miles de veces y
            // llenaba la memoria del móvil. Las copias de la app nunca comparten foto
            // (cada una va con el id de su garantía), así que la segunda se queda sin ella.
            val usedPhotoEntries = mutableSetOf<String>()
            val takePhoto: (String?) -> String? = { entry ->
                entry?.takeIf { usedPhotoEntries.add(it) }?.let(photos::get)?.let(::adoptPhoto)
            }

            ImportRules.inImportOrder(entries, LocalDate.now()).forEach { (incoming, photoEntry) ->
                val match = ImportRules.findMatch(existing, incoming)
                if (match != null) {
                    // Cada garantía existente empareja con una sola de la copia: dos productos
                    // iguales comprados el mismo día son dos garantías.
                    existing -= match
                    duplicates++
                    // La copia de Google devuelve las garantías sin sus fotos: se recuperan aquí.
                    val path = if (match.receiptPhotoPath?.let { File(it).isFile } != true) {
                        takePhoto(photoEntry)
                    } else null
                    var merged = ImportRules.mergeInto(match, incoming)
                    if (path != null) merged = merged.copy(receiptPhotoPath = path)
                    if (merged != match) {
                        when (repository.updateWarranty(merged)) {
                            is Result.Success -> if (path != null) photosRestored++
                            is Result.Error -> path?.let { File(it).delete() }
                        }
                    }
                    return@forEach
                }
                // Una copia de un usuario Premium no debe perderse al restaurarla en el
                // plan gratuito: lo que no cabe entra archivado y se puede recuperar.
                var warranty = incoming.copy(id = 0)
                if (!warranty.isArchived) {
                    if (!isPremium && usedSlots >= CheckPremiumLimitUseCase.MAX_FREE_WARRANTIES) {
                        warranty = warranty.copy(
                            tracking = WarrantyTracking.ARCHIVED,
                            trackingDate = LocalDate.now()
                        )
                        archivedForLimit++
                    } else {
                        usedSlots++
                    }
                }
                val photoPath = takePhoto(photoEntry)
                when (repository.addWarranty(warranty.copy(receiptPhotoPath = photoPath))) {
                    is Result.Success -> imported++
                    is Result.Error -> photoPath?.let { File(it).delete() }
                }
            }
            // Los avisos no viajan en la copia: se programan para lo recién importado.
            syncExpirationAlerts()
            ImportSummary(imported, duplicates, archivedForLimit, photosRestored)
        } finally {
            workDir.deleteRecursively()
        }
    }

    override suspend fun exportPdf(destinationUri: String, warrantyId: Long?): Result<Int> = io {
        // El PDF es de Premium. Se comprueba aquí y no solo en cada pantalla: Ajustes no lo
        // volvía a mirar al volver del selector de documentos (Detalle sí).
        if (!preferences.isPremium()) throw IOException("Premium required")
        val all = repository.getAllWarranties().first()
        val warranties = if (warrantyId == null) all else all.filter { it.id == warrantyId }
        if (warranties.isEmpty() && warrantyId != null) throw IOException("Warranty not found")
        writeVia(destinationUri) { pdfExporter.write(warranties, it, single = warrantyId != null) }
        warranties.size
    }

    /**
     * Escribe primero en la caché y después copia: si algo falla a medias, el fichero que
     * ya hubiera en el destino (quizá la copia anterior) sigue intacto.
     */
    private fun writeVia(destinationUri: String, write: (OutputStream) -> Unit) {
        val temp = File.createTempFile("export_", null, context.cacheDir)
        try {
            temp.outputStream().use(write)
            // "wt" trunca: sin ello, sobrescribir un fichero más largo deja bytes viejos.
            val output = context.contentResolver.openOutputStream(Uri.parse(destinationUri), "wt")
                ?: throw IOException("Cannot open destination")
            output.use { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally {
            temp.delete()
        }
    }

    /**
     * En un móvil nuevo Play puede no haber confirmado aún la suscripción. Sin esperar un
     * momento, la importación archivaba garantías de quien sí paga.
     */
    private suspend fun isPremiumAskingPlay(): Boolean {
        if (preferences.isPremium()) return true
        billing.refreshPurchases()
        return withTimeoutOrNull(PREMIUM_WAIT_MS) { preferences.isPremiumFlow.first { it } } == true
    }

    /**
     * Lee el ZIP entero a la carpeta temporal. Los nombres del ZIP nunca se usan como
     * ruta (zip slip): cada foto se guarda con un nombre propio y se indexa por su
     * nombre dentro del ZIP. Todo lleva tope de tamaño por si el fichero es una bomba.
     */
    private fun unzip(sourceUri: String, workDir: File): Pair<String?, Map<String, File>> {
        var json: String? = null
        val photos = mutableMapOf<String, File>()
        var total = 0L
        val input = context.contentResolver.openInputStream(Uri.parse(sourceUri))
            ?: throw IOException("Cannot open source")
        input.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                var entryCount = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entryCount > MAX_ZIP_ENTRIES) throw InvalidBackupException("Too many entries")
                    if (entry.isDirectory) continue
                    val name = entry.name
                    when {
                        name == BackupCodec.JSON_ENTRY -> {
                            json = readLimited(zip, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                        }
                        name.startsWith(BackupCodec.PHOTOS_DIR) &&
                            BackupCodec.isSafeName(name.removePrefix(BackupCodec.PHOTOS_DIR)) &&
                            photos.size < MAX_PHOTOS -> {
                            val file = File(workDir, "p${photos.size}")
                            file.outputStream().use { copyLimited(zip, it, MAX_PHOTO_BYTES) }
                            total += file.length()
                            if (total > MAX_TOTAL_BYTES) throw InvalidBackupException("Backup too large")
                            photos[name] = file
                        }
                        else -> {
                            // Lo que no se usa también se descomprime al saltarlo: sin
                            // contarlo, una entrada de ceros de 10 GB dejaba el móvil
                            // ocupado mucho rato sin poder cancelar.
                            total += drainLimited(zip, MAX_TOTAL_BYTES - total)
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        return json to photos
    }

    /**
     * Pasa la foto por el mismo proceso que una foto nueva: reducida, girada y recodificada
     * como JPEG sin metadatos. Antes se copiaba tal cual, y una foto de una copia antigua
     * o editada a mano conservaba la ubicación GPS y podía tener cualquier tamaño.
     * Devuelve null si no es una imagen.
     */
    private fun adoptPhoto(file: File): String? =
        PhotoStorage.copyToInternal(context, Uri.fromFile(file))

    private fun readLimited(input: InputStream, max: Long): ByteArray =
        java.io.ByteArrayOutputStream().also { copyLimited(input, it, max) }.toByteArray()

    /** Lee la entrada hasta el final sin guardarla y devuelve cuántos bytes tenía. */
    private fun drainLimited(input: InputStream, max: Long): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var read = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return read
            read += n
            if (read > max) throw InvalidBackupException("Backup too large")
        }
    }

    private fun copyLimited(input: InputStream, output: OutputStream, max: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            copied += read
            if (copied > max) throw InvalidBackupException("Entry too large")
            output.write(buffer, 0, read)
        }
    }

    /**
     * NonCancellable: salir de Ajustes cortaba la importación a medias, sin aviso y sin
     * programar las alertas de lo ya importado.
     */
    private suspend fun <T> io(block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO + NonCancellable) {
            try {
                Result.Success(block())
            } catch (e: Exception) {
                Result.Error(e)
            } catch (e: OutOfMemoryError) {
                // Un PDF con muchísimos tickets en un móvil con poca memoria.
                Result.Error(IOException(e))
            }
        }

    private companion object {
        const val MAX_JSON_BYTES = 5L * 1024 * 1024
        const val MAX_PHOTO_BYTES = 20L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024
        const val MAX_PHOTOS = 5000
        // Fotos + el JSON + margen. Más que eso no lo genera nunca la app.
        const val MAX_ZIP_ENTRIES = MAX_PHOTOS + 10
        const val PREMIUM_WAIT_MS = 5_000L
    }
}
