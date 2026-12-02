package com.miguelcode.warrantyvault.feature.addedit.receipt

import java.text.Normalizer
import java.time.LocalDate

/** Lo que se ha podido sacar de un ticket. Cualquier campo puede faltar. */
data class ReceiptGuess(
    val store: String? = null,
    val purchaseDate: LocalDate? = null,
    val total: Double? = null,
    val product: String? = null
) {
    val isEmpty: Boolean get() = store == null && purchaseDate == null && total == null && product == null
}

/**
 * Heurísticas sobre el texto reconocido de un ticket español: tienda, fecha y total. Son
 * sugerencias que el usuario confirma, así que ante la duda se devuelve null en vez de
 * rellenar algo dudoso.
 */
object ReceiptParser {

    // El OCR mete a veces espacios junto a las barras ("14/03/ 2026"). El mismo separador
    // en los dos sitios: "12.99-14/03" no es una fecha.
    private val dateRegex = Regex("""(?<!\d)(\d{1,2})\s?([/.\-])\s?(\d{1,2})\s?\2\s?(\d{4}|\d{2})(?!\d)""")
    private val isoDateRegex = Regex("""(?<!\d)(\d{4})-(\d{1,2})-(\d{1,2})(?!\d)""")
    // Los millares van con punto. Con espacio, "CANT 2  599,00" se leía como 2.599,00.
    private val amountRegex = Regex("""(?<![\d.,])(\d{1,3}(?:\.\d{3})+|\d+)[.,](\d{2})(?![\d%])(?!\s?%)""")

    private val ambiguousThousands = Regex("""(?<![\d.,])\d{1,3}\s\d{3}[.,]\d{2}(?!\d)""")

    // Cabeceras con varias columnas: no llevan el importe, aunque digan TOTAL o IMPORTE.
    private val columnWords = Regex("""\b(DESCRIPCION|ARTICULO|ARTICULOS|CONCEPTO|CANT|CANTIDAD|UDS|UNID|UNIDADES|PRECIO|PVP|IMPORTE)\b""")
    private val strongTotal = Regex("""\b(TOTAL A PAGAR|IMPORTE TOTAL|TOTAL COMPRA|TOTAL EUR|TOTAL EUROS|TOTAL IVA INCLUIDO|TOTAL CON IVA)\b""")
    private val anyTotal = Regex("""\b(TOTAL|A PAGAR)\b""")
    private val notTotal = Regex(
        """\b(SUB ?TOTAL|SUB-TOTAL|BASE|CUOTA|CAMBIO|DEVOLUCION|ENTREGADO|EFECTIVO|DESCUENTOS?|DTO|AHORRO|AHORRADO|""" +
            """TOTAL (ARTICULOS|UNIDADES|UDS|LINEAS|PUNTOS|IVA|IMPUESTOS))\b"""
    )
    private val vatIncluded = Regex("""\bIVA (INCL|INCLUIDO|INC)\b""")

    private val notStore = Regex(
        """\b(TICKET|FACTURA|SIMPLIFICADA|RECIBO|FECHA|HORA|CIF|NIF|TEL|TELF|TFNO|TELEFONO|CALLE|AVDA|AVENIDA|PLAZA|PLZ|PASEO|""" +
            """POLIGONO|CTRA|CARRETERA|LOCAL|PLANTA|CAJA|CAJERO|OPERACION|BIENVENIDOS?|GRACIAS)\b|WWW|HTTP|@|\bC/|\bAV\.|C\.I\.F|N\.I\.F"""
    )
    private val postalCode = Regex("""\b\d{5}\b""")
    // "HERMOSILLA 112" o "GRAN VIA, 32": nombre seguido de un número de portal.
    private val streetNumber = Regex(""",?\s(N[ºO°]?\.?\s?)?\d{1,4}$""")
    private val companySuffix = Regex("""[,\s]+(S\.?\s?L\.?\s?U?\.?|S\.?\s?A\.?\s?U?\.?|S\.?\s?COOP\.?.*)$""", RegexOption.IGNORE_CASE)

    fun parse(lines: List<String>, today: LocalDate = LocalDate.now()): ReceiptGuess {
        val clean = lines.map { it.trim() }.filter { it.isNotEmpty() }
        return ReceiptGuess(
            store = findStore(clean),
            purchaseDate = findDate(clean, today),
            total = findTotal(clean),
            product = findProduct(clean)
        )
    }

    // Líneas con importe que no son un artículo: pago, impuestos, puntos.
    private val notProduct = Regex(
        """\b(TARJETA|VISA|MASTERCARD|MAESTRO|CONTACTLESS|PAGO|IVA|IGIC|EFECTIVO|PUNTOS|AUTORIZACION|SALDO)\b"""
    )
    private val leadingQuantity = Regex("""^\d{1,3}\s*(X|UDS?\.?|UN\.?)?\s+""", RegexOption.IGNORE_CASE)
    private val trailingQuantity = Regex("""\s+\d$""")
    private val currency = Regex("""\s*(EUR|€)\s*""", RegexOption.IGNORE_CASE)

    /**
     * El artículo más caro antes del total: con varios productos en el ticket, la garantía
     * que interesa casi siempre es la del caro (los auriculares, no la funda). Solo mira
     * líneas que traen su importe; si el OCR separa las columnas, mejor no proponer nada.
     */
    internal fun findProduct(lines: List<String>): String? {
        val end = lines.indexOfFirst { raw ->
            val line = normalize(raw)
            (anyTotal.containsMatchIn(line) || isDiscarded(line)) &&
                columnWords.findAll(line).count() < 2
        }.let { if (it < 0) lines.size else it }
        return lines.take(end).mapNotNull { raw ->
            val price = amounts(raw).maxOrNull() ?: return@mapNotNull null
            val upper = normalize(raw)
            if (notProduct.containsMatchIn(upper) || notStore.containsMatchIn(upper) || datesIn(raw).any()) {
                return@mapNotNull null
            }
            val name = amountRegex.replace(raw, " ")
                .let { currency.replace(it, " ") }
                .trim()
                .let { leadingQuantity.replace(it, "") }
                .let { trailingQuantity.replace(it, "") }
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
            val letters = name.count { it.isLetter() }
            if (letters < 4 || letters < name.count { it.isDigit() }) return@mapNotNull null
            name to price
        }.maxByOrNull { it.second }?.first?.let(::productCase)?.take(MAX_PRODUCT)
    }

    /** "AURICULARES BT NC700" -> "Auriculares BT NC700": siglas y modelos se quedan como están. */
    private fun productCase(s: String): String =
        if (s.any { it.isLowerCase() }) s
        else s.split(' ').joinToString(" ") { w ->
            if (w.all { it.isLetter() } && w.length > 3) w.lowercase().replaceFirstChar { it.titlecase() } else w
        }

    /** Primera fecha válida que no sea futura ni de hace más de 10 años. */
    internal fun findDate(lines: List<String>, today: LocalDate): LocalDate? =
        lines.asSequence()
            .flatMap { datesIn(it) }
            .firstOrNull { !it.isAfter(today) && it.isAfter(today.minusYears(10)) }

    private fun datesIn(line: String): Sequence<LocalDate> {
        val iso = isoDateRegex.findAll(line).map { m ->
            val (y, mo, d) = m.destructured
            Triple(y, mo, d)
        }
        val spanish = dateRegex.findAll(line).map { m ->
            val (d, _, mo, y) = m.destructured
            Triple(if (y.length == 2) "20$y" else y, mo, d)
        }
        return (iso + spanish).mapNotNull { (y, mo, d) ->
            runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
        }
    }

    /**
     * El importe de la línea de total. Si una línea dice TOTAL y el número está en la
     * siguiente (pasa en tickets a dos columnas), se mira también la siguiente. Una línea
     * inequívoca ("TOTAL A PAGAR") gana a un TOTAL a secas.
     */
    internal fun findTotal(lines: List<String>): Double? {
        val strong = mutableListOf<Double>()
        val weak = mutableListOf<Double>()
        lines.forEachIndexed { i, raw ->
            val line = normalize(raw)
            if (isDiscarded(line)) return@forEachIndexed
            val isStrong = strongTotal.containsMatchIn(line)
            if (!isStrong && !anyTotal.containsMatchIn(line)) return@forEachIndexed
            val own = amounts(raw)
            val isHeader = own.isEmpty() && columnWords.findAll(line).count() >= 2
            if (isHeader) return@forEachIndexed
            val found = own.ifEmpty {
                lines.getOrNull(i + 1)?.takeUnless { isDiscarded(normalize(it)) }?.let(::amounts).orEmpty()
            }
            // "TOTAL 1 299,00" puede ser 1.299 o una unidad de 299: mejor no proponer nada.
            if (own.isNotEmpty() && ambiguousThousands.containsMatchIn(line)) return@forEachIndexed
            // El mayor de la línea: el IVA desglosado detrás siempre es menor.
            found.maxOrNull()?.let { (if (isStrong) strong else weak) += it }
        }
        return (strong.maxOrNull() ?: weak.maxOrNull())?.takeIf { it > 0 && it < MAX_TOTAL }
    }

    private fun isDiscarded(line: String): Boolean =
        notTotal.containsMatchIn(vatIncluded.replace(line, " ")) && !strongTotal.containsMatchIn(line)

    /** La primera línea con pinta de nombre: letras de sobra y nada de datos fiscales. */
    internal fun findStore(lines: List<String>): String? =
        lines.take(STORE_LOOKAHEAD).firstNotNullOfOrNull { raw ->
            val line = companySuffix.replace(raw, "").trim().trimEnd(',')
            val upper = normalize(line)
            val letters = line.count { it.isLetter() }
            line.takeIf {
                letters >= 3 &&
                    letters >= line.count { it.isDigit() } * 2 &&
                    !notStore.containsMatchIn(upper) &&
                    !postalCode.containsMatchIn(upper) &&
                    !streetNumber.containsMatchIn(upper) &&
                    datesIn(line).none()
            }
        }?.let(::titleCase)?.take(MAX_STORE)

    /** Mayúsculas y sin tildes: el OCR las pone y las quita. */
    private fun normalize(s: String): String =
        Normalizer.normalize(s.uppercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun amounts(line: String): List<Double> = amountRegex.findAll(line).mapNotNull { m ->
        val (whole, cents) = m.destructured
        "${whole.replace(".", "")}.$cents".toDoubleOrNull()
    }.toList()

    /** "MEDIA MARKT VALENCIA" -> "Media Markt Valencia"; lo que ya trae minúsculas se deja. */
    private fun titleCase(s: String): String =
        if (s.any { it.isLowerCase() }) s
        else s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }

    private const val STORE_LOOKAHEAD = 5
    private const val MAX_STORE = 80
    private const val MAX_PRODUCT = 60
    private const val MAX_TOTAL = 100_000.0
}
