package com.miguelcode.warrantyvault

import com.miguelcode.warrantyvault.feature.addedit.receipt.ReceiptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ReceiptParserTest {

    private val today = LocalDate.of(2026, 11, 27)

    @Test
    fun `reads store, date and total from a typical Spanish receipt`() {
        val lines = listOf(
            "MEDIA MARKT VALENCIA",
            "C.I.F. A-12345678",
            "C/ Colón 12, Valencia",
            "FACTURA SIMPLIFICADA 0012-345",
            "Fecha: 14/03/2026 Hora: 18:22",
            "TELEVISOR LG 55\" 1 599,00",
            "SUBTOTAL 495,04",
            "IVA 21% 103,96",
            "TOTAL 599,00",
            "ENTREGADO 600,00",
            "CAMBIO 1,00"
        )

        val guess = ReceiptParser.parse(lines, today)

        assertEquals("Media Markt Valencia", guess.store)
        assertEquals(LocalDate.of(2026, 3, 14), guess.purchaseDate)
        assertEquals(599.0, guess.total!!, 0.001)
    }

    @Test
    fun `reads thousands with a dot and a total on the next line`() {
        val lines = listOf("El Corte Inglés", "15-01-25", "IMPORTE TOTAL", "1.299,95 EUR")

        val guess = ReceiptParser.parse(lines, today)

        assertEquals("El Corte Inglés", guess.store)
        assertEquals(LocalDate.of(2025, 1, 15), guess.purchaseDate)
        assertEquals(1299.95, guess.total!!, 0.001)
    }

    @Test
    fun `reads a date with the spaces the OCR adds around the slashes`() {
        // Texto real de ML Kit sobre un ticket de prueba.
        val lines = listOf("MEDIA MARKT VALENCIA", "Fecha: 14/03/ 2026 18:22", "TOTAL 599,00", "ENTREGADO 600,0e")

        assertEquals(LocalDate.of(2026, 3, 14), ReceiptParser.parse(lines, today).purchaseDate)
    }

    @Test
    fun `ignores future and impossible dates`() {
        assertNull(ReceiptParser.parse(listOf("31/02/2026", "01/01/2030"), today).purchaseDate)
    }

    @Test
    fun `returns nothing it is not sure about`() {
        val guess = ReceiptParser.parse(listOf("12345", "****"), today)

        assertNull(guess.store)
        assertNull(guess.purchaseDate)
        assertNull(guess.total)
    }

    private fun total(vararg lines: String) = ReceiptParser.parse(lines.toList(), LocalDate.of(2026, 12, 1)).total
    private fun store(vararg lines: String) = ReceiptParser.parse(lines.toList(), LocalDate.of(2026, 12, 1)).store
    private fun date(vararg lines: String) = ReceiptParser.parse(lines.toList(), LocalDate.of(2026, 12, 1)).purchaseDate

    @Test
    fun `units before the price are not thousands`() {
        assertEquals(599.0, total("DESCRIPCION CANT IMPORTE", "TELEVISOR LG 55\" 2 599,00", "TOTAL 599,00"))
        assertEquals(189.0, total("ARTICULO PRECIO IMPORTE", "MONITOR AOC 27 189,00 189,00", "TOTAL 189,00"))
    }

    @Test
    fun `total with VAT included is the total`() {
        assertEquals(129.95, total("FREIDORA 129,95", "TOTAL IVA INCLUIDO 129,95"))
        assertEquals(129.95, total("FREIDORA 129,95", "TOTAL (IVA INCL.) 129,95"))
    }

    @Test
    fun `cash given and change are not the total`() {
        assertEquals(47.5, total("TOTAL", "47,50", "ENTREGADO 50,00", "CAMBIO 2,50"))
        assertEquals(null, total("TOTAL", "EFECTIVO 650,00"))
    }

    @Test
    fun `subtotal, base and VAT amounts are ignored`() {
        assertEquals(1299.95, total("SUBTOTAL 1.500,00", "BASE 1.074,34 IVA 21% 225,61", "TOTAL 1.299,95"))
        assertEquals(12.99, total("TOTAL ARTICULOS 3,00", "TOTAL IVA 2,25", "TOTAL A PAGAR 12,99"))
    }

    @Test
    fun `the company name is kept and the address skipped`() {
        assertEquals("El Corte Ingles", store("EL CORTE INGLES, S.A.", "HERMOSILLA 112", "28009 MADRID"))
        assertEquals("Leroy Merlin España", store("LEROY MERLIN ESPAÑA, S.L.U.", "C.C. BONAIRE"))
        assertEquals("Televisores Y Hogar", store("TELEVISORES Y HOGAR SL"))
        assertEquals("Hotel Astoria", store("HOTEL ASTORIA"))
        assertEquals("Fnac", store("CALLE COLON 30", "46004 VALENCIA", "FNAC"))
    }

    @Test
    fun `reads ISO dates and rejects mixed separators`() {
        assertEquals(LocalDate.of(2026, 3, 14), date("2026-03-14 18:22"))
        assertEquals(null, date("12.11-25"))
    }

    private fun product(vararg lines: String) = ReceiptParser.parse(lines.toList(), LocalDate.of(2026, 12, 1)).product

    @Test
    fun `proposes the most expensive item as the product`() {
        assertEquals(
            "Auriculares BT NC700",
            product(
                "ELECTROHOGAR TURIA", "Fecha: 14/11/2026 Hora: 18:42", "CANT DESCRIPCION IMPORTE",
                "1 AURICULARES BT NC700 89,99", "Ref. 8435123456789", "1 CABLE USB-C 2M 9,99",
                "1 FUNDA AURICULARES 7,50", "TOTAL (IVA incl.) 107,48 EUR", "TARJETA ****1234 107,48"
            )
        )
        assertEquals("Televisor LG 55\"", product("MEDIA MARKT", "TELEVISOR LG 55\" 1 599,00", "SUBTOTAL 495,04", "TOTAL 599,00"))
    }

    @Test
    fun `no product when the lines carry no price or are payments`() {
        assertNull(product("FNAC", "PORTATIL HP", "TOTAL 699,00"))
        assertNull(product("TARJETA VISA 50,00", "TOTAL 50,00"))
        assertNull(product("IVA 21% 10,00", "TOTAL 57,62"))
    }

    @Test
    fun `VAT after the total is not the total and spaced thousands are not guessed`() {
        assertEquals(599.0, total("TOTAL 599,00 IVA 21% 103,90"))
        assertEquals(null, total("TOTAL 1 299,00"))
    }
}
