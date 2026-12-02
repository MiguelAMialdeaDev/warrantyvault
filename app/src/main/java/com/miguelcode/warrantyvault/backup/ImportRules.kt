package com.miguelcode.warrantyvault.backup

import com.miguelcode.warrantyvault.domain.model.Warranty
import com.miguelcode.warrantyvault.domain.model.WarrantyTracking
import java.time.LocalDate

/** Decisiones de la importación, sin Android, para probarlas en la JVM. */
internal object ImportRules {

    /**
     * Las vigentes primero, por la que antes vence, y las vencidas al final. En el plan
     * gratis solo caben 3 en uso y, en el orden del fichero, las ocupaban las vencidas.
     */
    fun inImportOrder(entries: List<BackupCodec.Entry>, today: LocalDate): List<BackupCodec.Entry> =
        entries.sortedWith(
            compareBy(
                { it.warranty.warrantyEndDate.isBefore(today) },
                { it.warranty.warrantyEndDate }
            )
        )

    /**
     * Completa la garantía que ya existe con lo que trae la copia, sin pisar nada: solo se
     * rellena lo que en el móvil está vacío. Antes se descartaba la copia entera y, si la
     * de Google había devuelto una versión anterior, se perdían las notas o el seguimiento.
     */
    fun mergeInto(local: Warranty, incoming: Warranty): Warranty = local.copy(
        store = local.store.ifBlank { incoming.store },
        notes = local.notes.ifBlank { incoming.notes },
        price = local.price ?: incoming.price,
        tracking = if (local.tracking == WarrantyTracking.NONE) incoming.tracking else local.tracking,
        trackingDate = if (local.tracking == WarrantyTracking.NONE) incoming.trackingDate else local.trackingDate
    )

    /** Garantía que ya está: mismo producto y fechas. Entre iguales, la creada a la vez. */
    fun findMatch(existing: List<Warranty>, incoming: Warranty): Warranty? {
        val same = existing.filter {
            it.productName.equals(incoming.productName, ignoreCase = true) &&
                it.purchaseDate == incoming.purchaseDate &&
                it.warrantyEndDate == incoming.warrantyEndDate
        }
        return same.firstOrNull { it.createdAt == incoming.createdAt } ?: same.firstOrNull()
    }
}
