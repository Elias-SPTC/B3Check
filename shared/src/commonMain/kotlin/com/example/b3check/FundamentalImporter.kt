package com.example.b3check

import java.text.Normalizer

data class FundamentalRow(
    val ticker: String,
    val name: String,
    val values: Map<String, Double>,
    val sharesCount: Double = 0.0,
    val currentPrice: Double = 0.0,
    val averageCost: Double = 0.0,
    val sector: String = "",
    val subSector: String = ""
)

/**
 * Interpreta planilhas de fundamentos (Investidor10, StatusInvest etc.) e as converte
 * em um mapa de indicadores por ticker, usando as mesmas chaves internas do app
 * ("pl", "pvp", "roe", "dy", "vac", "walt", "prop", ...).
 */
object FundamentalImporter {

    // Chaves cujo valor vem em percentual (ex.: 15.5 = 15,5%) e devem virar fração (0.155).
    private val percentageKeys = setOf(
        "roe", "roic", "dy", "dy5", "y12", "y5", "ml", "payout", "cLuc", "cRec",
        "vac", "mFee", "capRate", "basel", "def", "nim", "de", "deEbitda"
    )

    private fun normalize(s: String): String {
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        return nfd.replace(Regex("\\p{M}+"), "").lowercase().trim()
    }

    private fun num(text: String): Double? {
        val cleaned = text.replace("%", "").replace(" ", "").replace("R$", "").trim()
        if (cleaned.isBlank() || cleaned == "-" || cleaned == "--") return null
        return try {
            val n = cleaned.replace(".", "").replace(",", ".")
            val parsed = n.toDoubleOrNull() ?: cleaned.replace(",", ".").toDoubleOrNull()
            parsed
        } catch (_: Exception) { null }
    }

    // Mapeia um cabeçalho normalizado para uma lista de chaves de campo candidatas.
    private fun keysFor(header: String): List<String> {
        val h = normalize(header)
        val keys = mutableListOf<String>()
        when {
            h.contains("p/vp") || h.contains("p/v.p") || h.contains("pvp") || h.contains("preco/valor patrimonial") || h.contains("preço/valor patrimonial") -> keys.add("pvp")
            h.contains("p/l") || h.contains("preco/lucro") || h.contains("preço/lucro") -> keys.add("pl")
        }
        when {
            h.contains("roe") -> keys.add("roe")
            h.contains("roic") -> keys.add("roic")
            h.contains("roa") -> keys.add("roa")
        }
        when {
            h.contains("dy 5") || h.contains("dy medio") || h.contains("yield medio") || h.contains("yield 5") -> { keys.add("dy5"); keys.add("y5") }
            h.contains("dy 12") || h.contains("yield 12") -> { keys.add("y12"); keys.add("dy") }
            h.contains("dy") || h.contains("dividend yield") || h.contains("dividendo") || h.contains("dividendos") -> { keys.add("dy"); keys.add("y12") }
        }
        when {
            h.contains("margem liquida") || h.contains("margem liq") -> keys.add("ml")
            h.contains("margem bruta") -> keys.add("mb")
            h.contains("margem ebitda") || h.contains("margem ebit") -> keys.add("mEbitda")
        }
        when {
            h.contains("divida liquida/ebitda") || h.contains("divida/ebitda") || h.contains("dl/ebitda") -> keys.add("deEbitda")
            h.contains("ev/ebitda") || h.contains("ev ebitda") -> keys.add("evEbitda")
            h.contains("divida liquida/patrimonio") || h.contains("divida/patrimonio") || h.contains("dl/pl") || h.contains("divida liquida patrimonio") -> keys.add("de")
            h.contains("divida bruta") -> keys.add("grossDebt")
        }
        when {
            h.contains("payout") -> keys.add("payout")
            h.contains("lpa") || h.contains("lucro por acao") -> keys.add("lpa")
            h.contains("vpa") || h.contains("valor patrimonial por acao") -> keys.add("vpa")
        }
        when {
            h.contains("cagr lucro") || h.contains("crescimento lucro") || h.contains("cresc. lucro") -> keys.add("cLuc")
            h.contains("cagr receita") || h.contains("crescimento receita") || h.contains("cresc. receita") -> keys.add("cRec")
        }
        when {
            h.contains("vacancia") -> keys.add("vac")
            h.contains("walt") -> keys.add("walt")
            h.contains("cap rate") || h.contains("caprate") -> keys.add("capRate")
            h.contains("numero de imoveis") || h.contains("qtd imoveis") || h.contains("imoveis") || h.contains("imóveis") -> keys.add("prop")
        }
        when {
            h.contains("taxa de administracao") || h.contains("taxa adm") || h.contains("taxa de gestao") || h.contains("taxa de administração") -> { keys.add("mFee"); keys.add("aFee") }
        }
        when {
            h.contains("basileia") || h.contains("basileia de capital") -> keys.add("basel")
            h.contains("inadimplencia") -> keys.add("def")
            h.contains("nim") || h.contains("margem financeira") -> keys.add("nim")
        }
        when {
            h.contains("graham") || h.contains("preço justo") || h.contains("preco justo") -> keys.add("graham")
            h.contains("bazin") || h.contains("preço teto") || h.contains("preco teto") -> keys.add("bazin")
        }
        when {
            h.contains("liquidez corrente") || h.contains("liquidez seca") -> keys.add("currentRatio")
            (h.contains("liquidez") && !h.contains("corrente") && !h.contains("seca")) || h.contains("volume") || h.contains("liquidez media") || h.contains("volume financeiro") -> keys.add("vol")
            h.contains("patrimonio liquido") || h.contains("patrimônio") -> { keys.add("netEquity"); keys.add("aum") }
            h.contains("patrimonio") -> keys.add("aum")
            h.contains("valor de mercado") || h.contains("market cap") -> keys.add("marketCap")
        }
        when {
            h.contains("setor") -> keys.add("sector")
            h.contains("segmento") -> keys.add("subSector")
        }
        return keys
    }

    private fun isTickerHeader(h: String): Boolean {
        val n = normalize(h)
        return n == "ticker" || n == "codigo" || n == "código" || n == "papel" || n == "ativo" || n == "symbol" ||
                n.contains("ticker") || n.contains("codigo de negociacao") || n.contains("produto")
    }

    private fun isNameHeader(h: String): Boolean {
        val n = normalize(h)
        return n.contains("nome") || n.contains("empresa") || n.contains("companhia") || n.contains("razao social")
    }

    private fun isPriceHeader(h: String): Boolean {
        val n = normalize(h)
        return n.contains("cotacao") || n.contains("preco atual") || n.contains("ultimo preco") || n.contains("último preço")
    }

    private fun isCostHeader(h: String): Boolean {
        val n = normalize(h)
        return n.contains("preco medio") || n.contains("preço médio") || n.contains("custo medio") || n.contains("preço de custo") || n.contains("preco de custo")
    }

    private fun isQtyHeader(h: String): Boolean {
        val n = normalize(h)
        return n == "qtd" || n.contains("quantidade") || n.contains("quant.")
    }

    private fun isSegmentHeader(h: String): Boolean {
        val n = normalize(h)
        return n == "segmento" || n == "setor" || n.contains("segmento")
    }

    /** Mapeia o segmento do Investidor10 para a classificação interna (sector, subSector). */
    private fun mapSegment(segment: String): Pair<String, String>? {
        val s = normalize(segment)
        return when {
            s.contains("logist") -> "Tijolo" to "Logística / Industrial"
            s.contains("shopping") || s.contains("mall") -> "Tijolo" to "Shopping Centers"
            s.contains("lajes") || s.contains("corpora") || s.contains("escritor") -> "Tijolo" to "Lajes Corporativas"
            s.contains("hotel") -> "Tijolo" to "Hotéis"
            s.contains("hospital") || s.contains("saude") -> "Tijolo" to "Hospitais"
            s.contains("agencia") || s.contains("banc") -> "Tijolo" to "Agências bancárias"
            s.contains("educa") -> "Tijolo" to "Educacional"
            s.contains("residenc") -> "Tijolo" to "Residencial"
            s.contains("agro") || s.contains("fiagro") -> "Tijolo" to "Fiagros"
            s.contains("titulo") || s.contains("recebiv") || s.contains("cri") || s.contains("papel") -> "Papel" to "Recebíveis Imobiliários"
            s.contains("hibrid") || s.contains("geral") -> "Híbridos" to "Geral"
            else -> null
        }
    }

    /** Detecta se a planilha é de fundamentos (alguma aba possui indicadores como P/L, P/VP, ROE, etc.). */
    fun looksLikeFundamentals(bytes: ByteArray): Boolean {
        val rows = B3Importer.parseRows(bytes)
        for (row in rows) {
            val hasTicker = row.any { isTickerHeader(it) }
            if (!hasTicker) continue
            if (row.any { keysFor(it).isNotEmpty() }) return true
        }
        return false
    }

    fun parse(bytes: ByteArray): List<FundamentalRow> {
        val rows = B3Importer.parseRows(bytes)
        if (rows.isEmpty()) return emptyList()

        val result = mutableListOf<FundamentalRow>()

        // Divide em blocos por aba (cada aba tem seu próprio cabeçalho de colunas).
        val blocks = mutableListOf<MutableList<List<String>>>()
        var current = mutableListOf<List<String>>()
        for (row in rows) {
            if (row.size == 1 && row[0].startsWith("--- NOVA ABA")) {
                if (current.isNotEmpty()) blocks.add(current)
                current = mutableListOf()
            } else {
                current.add(row)
            }
        }
        if (current.isNotEmpty()) blocks.add(current)

        for (block in blocks) {
            var headerIdx = -1
            var tickerCol = -1
            var nameCol = -1
            var priceCol = -1
            var qtyCol = -1
            var costCol = -1
            var segmentCol = -1
            val colKeys = mutableMapOf<Int, List<String>>()

            for ((i, row) in block.withIndex()) {
                if (row.any { isTickerHeader(it) }) {
                    headerIdx = i
                    for ((c, cell) in row.withIndex()) {
                        if (tickerCol == -1 && isTickerHeader(cell)) tickerCol = c
                        if (nameCol == -1 && isNameHeader(cell)) nameCol = c
                        if (priceCol == -1 && isPriceHeader(cell)) priceCol = c
                        if (qtyCol == -1 && isQtyHeader(cell)) qtyCol = c
                        if (costCol == -1 && isCostHeader(cell)) costCol = c
                        if (segmentCol == -1 && isSegmentHeader(cell)) segmentCol = c
                        val ks = keysFor(cell)
                        if (ks.isNotEmpty()) colKeys[c] = ks
                    }
                    break
                }
            }
            if (headerIdx == -1 || tickerCol == -1) continue

            for (i in (headerIdx + 1) until block.size) {
                val row = block[i]
                if (tickerCol >= row.size) continue
                val rawTicker = row[tickerCol].trim()
                val ticker = B3Importer.extractTicker(rawTicker) ?: rawTicker.uppercase()
                if (ticker.isBlank()) continue
                val name = if (nameCol in 0 until row.size) row[nameCol].trim() else ""

                val values = mutableMapOf<String, Double>()
                for ((c, keys) in colKeys) {
                    if (c >= row.size) continue
                    val raw = row[c]
                    val v = num(raw) ?: continue
                    for (k in keys) {
                        values[k] = if (k in percentageKeys) v / 100.0 else v
                    }
                }
                val sharesCount = if (qtyCol in 0 until row.size) num(row[qtyCol]) ?: 0.0 else 0.0
                val currentPrice = if (priceCol in 0 until row.size) num(row[priceCol]) ?: 0.0 else 0.0
                val averageCost = if (costCol in 0 until row.size) num(row[costCol]) ?: 0.0 else 0.0

                val seg = if (segmentCol in 0 until row.size) row[segmentCol].trim() else ""
                val mapped = if (seg.isNotBlank()) mapSegment(seg) else null
                val sector = mapped?.first ?: ""
                val subSector = mapped?.second ?: ""

                if (values.isNotEmpty() || sharesCount > 0 || currentPrice > 0 || averageCost > 0 || sector.isNotBlank()) {
                    result.add(FundamentalRow(ticker, name, values, sharesCount, currentPrice, averageCost, sector, subSector))
                }
            }
        }
        return result
    }
}
