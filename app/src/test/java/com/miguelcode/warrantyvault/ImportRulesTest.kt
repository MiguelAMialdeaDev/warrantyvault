package com.miguelcode.warrantyvault

import com.miguelcode.warrantyvault.backup.BackupCodec
import com.miguelcode.warrantyvault.backup.ImportRules
import com.miguelcode.warrantyvault.domain.model.Warranty
import com.miguelcode.warrantyvault.domain.model.WarrantyCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ImportRulesTest {

    private val today = LocalDate.of(2026, 12, 1)

    private fun warranty(name: String, end: LocalDate, created: LocalDateTime = LocalDateTime.MIN) = Warranty(
        productName = name,
        category = WarrantyCategory.OTHER,
        purchaseDate = end.minusYears(3),
        warrantyEndDate = end,
        createdAt = created
    )

    @Test
    fun `current warranties take the free slots before expired ones`() {
        val expired = warranty("expired", today.minusDays(1))
        val far = warranty("far", today.plusYears(2))
        val soon = warranty("soon", today)

        val order = ImportRules.inImportOrder(
            listOf(expired, far, soon).map { BackupCodec.Entry(it, null) }, today
        ).map { it.warranty.productName }

        assertEquals(listOf("soon", "far", "expired"), order)
    }

    @Test
    fun `matches by product and dates ignoring case`() {
        val existing = warranty("Lavadora", today)
        assertEquals(existing, ImportRules.findMatch(listOf(existing), warranty("LAVADORA", today)))
        assertNull(ImportRules.findMatch(listOf(existing), warranty("Lavadora", today.plusDays(1))))
    }

    @Test
    fun `between identical products prefers the one created at the same time`() {
        val t1 = LocalDateTime.of(2026, 1, 1, 10, 0)
        val a = warranty("Auriculares", today, t1)
        val b = warranty("Auriculares", today, t1.plusMinutes(1))
        assertEquals(b, ImportRules.findMatch(listOf(a, b), b.copy(id = 9)))
    }

    @Test
    fun `a match only gains the fields that are empty on the phone`() {
        val local = warranty("TV", today).copy(store = "Fnac", notes = "")
        val incoming = local.copy(
            store = "Otra", notes = "Serie 123", price = 499.0,
            tracking = com.miguelcode.warrantyvault.domain.model.WarrantyTracking.IN_CLAIM, trackingDate = today
        )

        val merged = ImportRules.mergeInto(local, incoming)

        assertEquals("Fnac", merged.store)
        assertEquals("Serie 123", merged.notes)
        assertEquals(499.0, merged.price!!, 0.001)
        assertEquals(com.miguelcode.warrantyvault.domain.model.WarrantyTracking.IN_CLAIM, merged.tracking)
    }
}
