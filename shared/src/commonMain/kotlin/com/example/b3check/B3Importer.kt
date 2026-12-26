package com.example.b3check

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class B3ImportedItem(
    val ticker: String,
    val sharesCount: Double,
    val averagePrice: Double = 0.0,
    val assetType: String = "STOCK", // STOCK, FII, ETF, BDR
    val rawName: String = ""
)

data class B3ParseResult(
    val items: List<B3ImportedItem>,
    val declaredTotal: Double? = null,
    val calculatedTotal: Double = 0.0,
    val warnings: List<String> = emptyList()
)

data class ImportFile(
    val bytes: ByteArray,
    val name: String
)

data class SpreadsheetImportSummary(
    val filesProcessed: Int,
    val updatedAssets: List<String>,
    val newAssets: List<String>,
    val orphanAssets: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

object B3Importer {

    private val KNOWN_ETFS = setOf(
        "BOVA11", "IVVB11", "SMAL11", "HASH11", "FIXA11", "GOLD11",
        "DIVO11", "GOVE11", "PIBB11", "BRAX11", "ECOO11", "FIND11",
        "MATB11", "XINA11", "ASIA11", "EURP11", "BITH11", "ETHE11",
        "AUVP11", "WRLD11", "XFIX11", "ACWI11", "B5P211", "BOVX11", "BOVV11"
    )

    fun parseB3File(bytes: ByteArray): List<B3ImportedItem> {
        return parseB3FileResult(bytes).items
    }

    fun parseB3FileResult(bytes: ByteArray): B3ParseResult {
        if (bytes.isEmpty()) return B3ParseResult(emptyList())
        return processRows(parseRows(bytes))
    }

    /** Extrai as linhas de um arquivo (XLSX, ODS, HTML ou CSV), reutilizado pelos importadores. */
    fun parseRows(bytes: ByteArray): List<List<String>> {
        if (bytes.isEmpty()) return emptyList()

        val sampleText = try {
            String(bytes.take(300).toByteArray(), Charsets.UTF_8).lowercase()
        } catch (_: Exception) {
            ""
        }

        return when {
            isOds(bytes) -> parseOds(bytes)
            isZipFile(bytes) -> parseXlsx(bytes)
            sampleText.contains("<html") || sampleText.contains("<table") || sampleText.contains("<tr") || sampleText.contains("<!doctype") -> parseHtmlTable(bytes)
            else -> parseCsv(bytes)
        }
    }

    private fun isOds(bytes: ByteArray): Boolean {
        if (!isZipFile(bytes)) return false
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "content.xml") return true
                    entry = zis.nextEntry
                }
                false
            }
        } catch (_: Exception) { false }
    }

    private fun parseOds(bytes: ByteArray): List<List<String>> {
        try {
            val xml = ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                var content = ""
                while (entry != null) {
                    if (entry.name == "content.xml") {
                        content = zis.bufferedReader(Charsets.UTF_8).readText()
                        break
                    }
                    entry = zis.nextEntry
                }
                content
            }
            if (xml.isBlank()) return emptyList()

            val rows = mutableListOf<List<String>>()
            val tableRegex = Regex("<table:table[^>]*>(.*?)</table:table>", RegexOption.DOT_MATCHES_ALL)
            val rowRegex = Regex("<table:table-row[^>]*>(.*?)</table:table-row>", RegexOption.DOT_MATCHES_ALL)
            val cellRegex = Regex("<table:table-cell[^>]*>(.*?)</table:table-cell>", RegexOption.DOT_MATCHES_ALL)

            var firstTable = true
            for (tableMatch in tableRegex.findAll(xml)) {
                if (!firstTable) rows.add(listOf("--- NOVA ABA B3 ---"))
                firstTable = false
                for (rowMatch in rowRegex.findAll(tableMatch.groupValues[1])) {
                    val cells = mutableListOf<String>()
                    for (cellMatch in cellRegex.findAll(rowMatch.groupValues[1])) {
                        cells.add(extractOdsCellText(cellMatch.groupValues[1]))
                    }
                    if (cells.isNotEmpty()) rows.add(cells)
                }
            }
            return rows
        } catch (_: Exception) {
            return emptyList()
        }
    }

    private fun extractOdsCellText(cellXml: String): String {
        val withBreaks = cellXml
            .replace(Regex("<text:p[^>]*>"), "")
            .replace("</text:p>", " ")
            .replace(Regex("<text:s[^>]*/>"), " ")
        val tagRegex = Regex("<[^>]*>")
        return unescapeXml(withBreaks.replace(tagRegex, "")).trim()
    }

    private fun isZipFile(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() && // 'P'
                bytes[1] == 0x4B.toByte() && // 'K'
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()
    }

    private fun parseHtmlTable(bytes: ByteArray): List<List<String>> {
        val text = try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            String(bytes, Charsets.ISO_8859_1)
        }

        val rows = mutableListOf<List<String>>()
        val trRegex = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tdRegex = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tagRegex = Regex("<[^>]*>")

        for (trMatch in trRegex.findAll(text)) {
            val trContent = trMatch.groupValues[1]
            val cells = mutableListOf<String>()
            for (tdMatch in tdRegex.findAll(trContent)) {
                val tdInner = tdMatch.groupValues[1]
                val cleanCell = tdInner.replace(tagRegex, "")
                    .replace("&nbsp;", " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .replace("&apos;", "'")
                    .trim()
                cells.add(cleanCell)
            }
            if (cells.isNotEmpty()) {
                rows.add(cells)
            }
        }

        if (rows.isNotEmpty()) return rows
        return parseCsv(bytes)
    }

    private fun parseCsv(bytes: ByteArray): List<List<String>> {
        var text = try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            String(bytes, Charsets.ISO_8859_1)
        }

        if (text.contains("ï»¿")) { // BOM UTF-8
            text = text.replace("ï»¿", "")
        }

        val lines = text.split(Regex("\r?\n")).filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        val sampleLine = lines.firstOrNull { it.contains(";") || it.contains(",") || it.contains("\t") } ?: lines.first()
        val delimiter = when {
            sampleLine.count { it == ';' } > sampleLine.count { it == ',' } -> ";"
            sampleLine.contains("\t") -> "\t"
            else -> ","
        }

        return lines.map { line ->
            line.split(delimiter).map { cell ->
                cell.trim().removeSurrounding("\"").removeSurrounding("'").trim()
            }
        }
    }

    private fun parseXlsx(bytes: ByteArray): List<List<String>> {
        val sharedStrings = mutableListOf<String>()
        val allSheetRows = mutableListOf<List<String>>()

        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name.equals("xl/sharedStrings.xml", ignoreCase = true)) {
                        parseSharedStrings(zis, sharedStrings)
                        break
                    }
                    entry = zis.nextEntry
                }
            }

            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name.startsWith("xl/worksheets/sheet", ignoreCase = true) && entry.name.endsWith(".xml", ignoreCase = true)) {
                        val singleSheetRows = mutableListOf<List<String>>()
                        parseWorksheet(zis, sharedStrings, singleSheetRows)
                        if (singleSheetRows.isNotEmpty()) {
                            allSheetRows.addAll(singleSheetRows)
                            allSheetRows.add(listOf("--- NOVA ABA B3 ---"))
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return allSheetRows
    }

    private fun parseSharedStrings(inputStream: InputStream, resultList: MutableList<String>) {
        try {
            val text = inputStream.bufferedReader(Charsets.UTF_8).readText()
            val regex = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
            for (match in regex.findAll(text)) {
                val str = unescapeXml(match.groupValues[1])
                resultList.add(str)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun parseWorksheet(inputStream: InputStream, sharedStrings: List<String>, outRows: MutableList<List<String>>) {
        try {
            val text = inputStream.bufferedReader(Charsets.UTF_8).readText()
            val rowRegex = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
            val cellRegex = Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL)
            val valueRegex = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)

            for (rowMatch in rowRegex.findAll(text)) {
                val rowContent = rowMatch.groupValues[1]
                val currentRow = mutableMapOf<Int, String>()
                var currentCellColIndex = 0

                for (cellMatch in cellRegex.findAll(rowContent)) {
                    val cellAttrs = cellMatch.groupValues[1]
                    val cellInner = cellMatch.groupValues[2]

                    val refMatch = Regex("r=\"([A-Z0-9]+)\"").find(cellAttrs)
                    val typeMatch = Regex("t=\"([a-z]+)\"").find(cellAttrs)

                    val cellRef = refMatch?.groupValues?.get(1) ?: ""
                    val cellType = typeMatch?.groupValues?.get(1) ?: ""

                    currentCellColIndex = getColumnIndexFromRef(cellRef, currentCellColIndex)

                    val valMatch = valueRegex.find(cellInner)
                    var rawVal = valMatch?.groupValues?.get(1)?.trim() ?: ""

                    if (rawVal.isEmpty() && cellInner.contains("<t>")) {
                        val tMatch = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(cellInner)
                        rawVal = tMatch?.groupValues?.get(1)?.trim() ?: ""
                    }

                    val finalValue = if (cellType == "s") {
                        val idx = rawVal.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else unescapeXml(rawVal)
                    } else {
                        unescapeXml(rawVal)
                    }

                    currentRow[currentCellColIndex] = finalValue
                    currentCellColIndex++
                }

                if (currentRow.isNotEmpty()) {
                    val maxCol = (currentRow.keys.maxOrNull() ?: 0).coerceAtMost(500)
                    val rowList = List(maxCol + 1) { currentRow[it] ?: "" }
                    outRows.add(rowList)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun unescapeXml(text: String): String {
        return text.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    private fun getColumnIndexFromRef(ref: String, defaultIndex: Int): Int {
        val colLetters = ref.takeWhile { it.isLetter() }.uppercase()
        if (colLetters.isEmpty() || colLetters.length > 3) return defaultIndex

        var col = 0
        for (ch in colLetters) {
            col = col * 26 + (ch - 'A' + 1)
        }
        return (col - 1).coerceIn(0, 500)
    }

    private fun processRows(rows: List<List<String>>): B3ParseResult {
        if (rows.isEmpty()) return B3ParseResult(emptyList())

        var tickerCol = -1
        var qtyCol = -1
        var priceCol = -1
        var typeCol = -1
        var movTypeCol = -1
        var dateCol = -1

        val mapByTicker = mutableMapOf<String, MutableB3Item>()
        var declaredTotal: Double? = null

        for (row in rows) {
            if (row.isEmpty()) continue

            if (row.size == 1 && row[0] == "--- NOVA ABA B3 ---") {
                tickerCol = -1; qtyCol = -1; priceCol = -1; typeCol = -1; movTypeCol = -1; dateCol = -1
                continue
            }

            val rowStrLower = row.joinToString(" ").lowercase()

            val hasTickerHeader = row.any { val c = it.lowercase(); c.contains("código") || c.contains("codigo") || c.contains("produto") || c.contains("ativo") || c.contains("ticker") }
            val hasQtyHeader = row.any { val c = it.lowercase(); c.contains("quant") || c.contains("qtd") }

            if (hasTickerHeader && hasQtyHeader) {
                tickerCol = -1; qtyCol = -1; priceCol = -1; typeCol = -1; movTypeCol = -1; dateCol = -1
                for ((cIdx, cell) in row.withIndex()) {
                    val cLower = cell.trim().lowercase()
                    if (tickerCol == -1 && !cLower.contains("tipo de") && (cLower.contains("código de negociação") || cLower.contains("código") || cLower.contains("codigo") || cLower.contains("produto") || cLower.contains("ativo") || cLower.contains("ticker"))) {
                        tickerCol = cIdx
                    }
                    if (movTypeCol == -1 && (cLower.contains("tipo de movimentação") || cLower.contains("movimentação") || cLower.contains("movimentacao") || cLower.contains("operacao") || cLower.contains("operação"))) {
                        movTypeCol = cIdx
                    }
                    if (dateCol == -1 && (cLower.contains("data") || cLower.contains("date"))) {
                        dateCol = cIdx
                    }
                    if (qtyCol == -1 && (cLower.contains("quant") || cLower.contains("qtd")) && !cLower.contains("indisponível") && !cLower.contains("indisponivel") && !cLower.contains("bloqueada") && !cLower.contains("valor")) {
                        qtyCol = cIdx
                    }
                    if (priceCol == -1 && (cLower.contains("preço médio") || cLower.contains("preco medio") || cLower.contains("preço unitário") || cLower.contains("preco unitario") || cLower.contains("preço fechamento") || cLower.contains("preco fechamento") || cLower.contains("preço") || cLower.contains("preco"))) {
                        priceCol = cIdx
                    }
                    if (typeCol == -1 && (cLower.contains("tipo de produto") || cLower.contains("tipo de ativo") || cLower.contains("categoria") || cLower.contains("mercado"))) {
                        typeCol = cIdx
                    }
                }
                // Prefere a cotação atual ("Preço Atual") sobre custo/fechamento, quando existir
                for ((cIdx, cell) in row.withIndex()) {
                    val cLower = cell.trim().lowercase()
                    if (cLower.contains("preço atual") || cLower.contains("preco atual") || cLower.contains("último preço") || cLower.contains("ultimo preco") || cLower.contains("última cotação") || cLower.contains("ultima cotacao")) {
                        priceCol = cIdx
                    }
                }
                continue
            }

            if (rowStrLower.contains("total geral") || rowStrLower.contains("total da carteira") ||
                rowStrLower.contains("total em custódia") || rowStrLower.contains("total em custodia") ||
                rowStrLower.contains("total da posição") || rowStrLower.contains("total posicao")) {
                for (cell in row) {
                    val v = parseDoubleBR(cell)
                    if (v > (declaredTotal ?: 0.0)) {
                        declaredTotal = v
                    }
                }
                continue
            }

            // Ignora apenas metadados de rodapé e fonte (removidas restrições agressivas de palavras como rendimento/proventos)
            if (rowStrLower.contains("fonte:") || rowStrLower.contains("relatório de") ||
                rowStrLower.contains("relatorio de") || rowStrLower.contains("legenda:")) {
                continue
            }

            var movType = ""
            if (movTypeCol != -1 && movTypeCol < row.size) {
                movType = row[movTypeCol].lowercase()
            }

            if (movType.contains("rendimento") || movType.contains("juros sobre") || movType.contains("jcp") || movType.contains("dividendo") || movType.contains("amortização")) {
                continue
            }

            var rawTicker = ""
            var shares = 0.0
            var price = 0.0
            var typeStr = ""
            var dateStr = ""

            if (tickerCol != -1 && tickerCol < row.size) {
                rawTicker = row[tickerCol]
            }
            if (dateCol != -1 && dateCol < row.size) {
                dateStr = row[dateCol]
            }
            if (qtyCol != -1 && qtyCol < row.size) {
                shares = parseDoubleBR(row[qtyCol])
            }
            if (priceCol != -1 && priceCol < row.size) {
                price = parseDoubleBR(row[priceCol])
            }
            if (typeCol != -1 && typeCol < row.size) {
                typeStr = row[typeCol]
            }

            if (rawTicker.isBlank() || extractTicker(rawTicker) == null) {
                for (cell in row) {
                    val extracted = extractTicker(cell)
                    if (extracted != null) {
                        rawTicker = extracted
                        break
                    }
                }
            }

            val cleanTicker = extractTicker(rawTicker) ?: continue

            if (shares <= 0.0 && qtyCol == -1) {
                for ((cIdx, cell) in row.withIndex()) {
                    if (cIdx != tickerCol) {
                        val num = parseDoubleBR(cell)
                        if (num > 0) {
                            shares = num
                            break
                        }
                    }
                }
            }

            if (price <= 0.0 && priceCol == -1) {
                var foundQtyCol = false
                for ((cIdx, cell) in row.withIndex()) {
                    if (cIdx != tickerCol) {
                        val num = parseDoubleBR(cell)
                        if (num > 0) {
                            if (!foundQtyCol) {
                                foundQtyCol = true
                            } else {
                                price = num
                                break
                            }
                        }
                    }
                }
            }

            if (shares <= 0.0) continue

            val isDebit = movType.contains("venda") || movType.contains("débito") || movType.contains("debito") || movType.contains("saida") || movType.contains("saída")
            val signedShares = if (isDebit) -shares else shares
            val assetType = classifyAsset(cleanTicker, typeStr)

            val existing = mapByTicker[cleanTicker]
            if (existing == null) {
                mapByTicker[cleanTicker] = MutableB3Item(cleanTicker, signedShares, price, assetType, rawName = rawTicker, latestDateStr = dateStr)
            } else {
                val totalShares = (existing.sharesCount + signedShares).coerceAtLeast(0.0)
                val weightedPrice = if (totalShares > 0 && (existing.price > 0 || price > 0)) {
                    val p1 = if (existing.price > 0) existing.price else price
                    val p2 = if (price > 0) price else existing.price
                    ((existing.sharesCount * p1) + (signedShares * p2)) / totalShares
                } else if (existing.price > 0) {
                    existing.price
                } else {
                    price
                }

                mapByTicker[cleanTicker] = MutableB3Item(cleanTicker, totalShares, weightedPrice, assetType, rawName = rawTicker, latestDateStr = dateStr)
            }
        }

        val items = mapByTicker.values.map { (ticker, sharesCount, price, assetType, rawName) ->
            B3ImportedItem(
                ticker = ticker,
                sharesCount = sharesCount,
                averagePrice = price,
                assetType = assetType,
                rawName = rawName
            )
        }

        val calculatedTotal = items.sumOf { it.sharesCount * it.averagePrice }

        return B3ParseResult(
            items = items,
            declaredTotal = declaredTotal,
            calculatedTotal = calculatedTotal
        )
    }

    private data class MutableB3Item(
        val ticker: String,
        var sharesCount: Double,
        var price: Double,
        val assetType: String,
        val rawName: String,
        var latestDateStr: String
    )

    fun extractTicker(text: String): String? {
        val cleaned = text.trim().uppercase()
        if (cleaned.isBlank()) return null

        val forbiddenWords = setOf("TOTAL", "SUBTOTAL", "RESUMO", "LEGENDA", "FONTE", "RELATORIO", "RELATÓRIO", "PÁGINA", "PAGINA", "SALDO")
        if (forbiddenWords.contains(cleaned)) return null

        val regex = Regex("\\b([A-Z]{4}[0-9]{1,2})F?\\b")
        val match = regex.find(cleaned)
        if (match != null) {
            val found = match.groupValues[1]
            val numStr = found.drop(4)
            val num = numStr.toIntOrNull() ?: 0
            if (num in 1..99) {
                return found
            }
        }

        return null
    }

    fun classifyAsset(ticker: String, rawType: String = ""): String {
        val tLower = rawType.lowercase()
        if (tLower.contains("fii") || tLower.contains("imobiliário") || tLower.contains("imobiliario")) return "FII"
        if (tLower.contains("bdr")) return "BDR"
        if (tLower.contains("etf")) return "ETF"
        if (tLower.contains("ação") || tLower.contains("acao")) return "STOCK"

        if (KNOWN_ETFS.contains(ticker)) return "ETF"

        if (ticker.endsWith("34") || ticker.endsWith("35") || ticker.endsWith("39") || ticker.endsWith("41")) {
            return "BDR"
        }

        if (ticker.endsWith("11") && !KNOWN_ETFS.contains(ticker)) {
            val stockUnits = setOf("SANB11", "TAEE11", "KLBN11", "ALUP11", "SAPR11", "BPAC11", "SOMA11", "SULA11")
            if (stockUnits.contains(ticker)) return "STOCK"
            return "FII"
        }

        return "STOCK"
    }

    private fun parseDoubleBR(text: String): Double {
        if (text.isBlank()) return 0.0
        val clean = text.trim()
            .replace("R$", "")
            .replace(Regex("[\\s\\u00A0]"), "")
            .removeSurrounding("(", ")")
            .trim()

        if (clean.isBlank()) return 0.0

        return try {
            if (clean.contains(",") && clean.contains(".")) {
                val normalized = clean.replace(".", "").replace(",", ".")
                normalized.toDoubleOrNull() ?: 0.0
            } else if (clean.contains(",")) {
                val normalized = clean.replace(",", ".")
                normalized.toDoubleOrNull() ?: 0.0
            } else if (clean.matches(Regex("^\\d{1,3}(\\.\\d{3})+$"))) {
                val normalized = clean.replace(".", "")
                normalized.toDoubleOrNull() ?: 0.0
            } else {
                clean.toDoubleOrNull() ?: 0.0
            }
        } catch (e: Exception) {
            0.0
        }
    }

    /** Extrai os títulos de renda fixa da aba "Renda Fixa" da planilha da B3. */
    fun parseRendaFixa(bytes: ByteArray): List<RendaFixa> {
        val rows = parseRows(bytes)
        if (rows.isEmpty()) return emptyList()

        val blocks = mutableListOf<MutableList<List<String>>>()
        var current = mutableListOf<List<String>>()
        for (row in rows) {
            if (row.size == 1 && row[0].startsWith("--- NOVA ABA")) {
                if (current.isNotEmpty()) blocks.add(current)
                current = mutableListOf()
            } else current.add(row)
        }
        if (current.isNotEmpty()) blocks.add(current)

        val result = mutableListOf<RendaFixa>()
        for (block in blocks) {
            var headerIdx = -1
            for ((i, row) in block.withIndex()) {
                val joined = row.joinToString(" ").lowercase()
                if (joined.contains("vencimento") && joined.contains("indexador")) { headerIdx = i; break }
            }
            if (headerIdx == -1) continue
            val header = block[headerIdx]

            var produtoCol = -1; var emissorCol = -1; var codigoCol = -1; var indexadorCol = -1
            var emissaoCol = -1; var vencimentoCol = -1; var quantidadeCol = -1; var valorCol = -1

            for ((c, cell) in header.withIndex()) {
                val h = cell.lowercase().trim()
                if (produtoCol == -1 && h.contains("produto")) produtoCol = c
                if (emissorCol == -1 && h.contains("emissor")) emissorCol = c
                if (codigoCol == -1 && (h.contains("código") || h.contains("codigo"))) codigoCol = c
                if (indexadorCol == -1 && h.contains("indexador")) indexadorCol = c
                if (emissaoCol == -1 && (h.contains("emissão") || h.contains("emissao"))) emissaoCol = c
                if (vencimentoCol == -1 && h.contains("vencimento")) vencimentoCol = c
                if (quantidadeCol == -1 && h == "quantidade") quantidadeCol = c
                if (h.contains("valor atualizado") && h.contains("curva")) valorCol = c
            }
            // Prefere "Valor Atualizado CURVA"; senão usa o primeiro "Valor Atualizado".
            if (valorCol == -1) {
                for ((c, cell) in header.withIndex()) {
                    if (cell.lowercase().contains("valor atualizado")) { valorCol = c; break }
                }
            }
            if (quantidadeCol == -1) {
                for ((c, cell) in header.withIndex()) {
                    if (cell.lowercase().contains("quantidade")) { quantidadeCol = c; break }
                }
            }
            if (produtoCol == -1 || quantidadeCol == -1) continue

            for (i in (headerIdx + 1) until block.size) {
                val row = block[i]
                if (row.all { it.isBlank() }) continue
                if (row.any { it.lowercase().contains("total") && it.trim().isNotBlank() && !it.contains(".") }) continue
                val produto = if (produtoCol in 0 until row.size) row[produtoCol].trim() else ""
                if (produto.isBlank()) continue
                // A B3 informa a "Quantidade" em centavos (valor nominal unitário de R$ 0,01),
                // por isso divide por 100 para obter o valor investido em reais.
                val qtd = if (quantidadeCol in 0 until row.size) parseDoubleBR(row[quantidadeCol]) / 100.0 else 0.0
                if (qtd <= 0.0) continue
                val emissor = if (emissorCol in 0 until row.size) row[emissorCol].trim() else ""
                val codigo = if (codigoCol in 0 until row.size) row[codigoCol].trim() else ""
                val rawIndexador = if (indexadorCol in 0 until row.size) row[indexadorCol].trim() else "DI"
                val indexador = when (rawIndexador.lowercase()) {
                    "di", "cdi" -> "CDI"
                    "ipca" -> "IPCA"
                    "pre", "pré", "prefixado", "prefixada" -> "Pré"
                    else -> rawIndexador
                }
                val emissao = if (emissaoCol in 0 until row.size) row[emissaoCol].trim() else ""
                val vencimento = if (vencimentoCol in 0 until row.size) row[vencimentoCol].trim() else ""
                val valorAtual = if (valorCol in 0 until row.size) parseDoubleBR(row[valorCol]) else 0.0
                result.add(RendaFixa(produto, emissor, codigo, indexador, emissao, vencimento, qtd, valorAtual))
            }
        }
        return result
    }
}
