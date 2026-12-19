package com.example.b3check

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fundamentus é um scraper leve e estável.
 */
class FundamentusScraperRepository : AssetRepository {

    override suspend fun getAssetData(ticker: String): AssetData? = withContext(Dispatchers.IO) {
        val t = ticker.uppercase().trim()
        if (t.isBlank()) return@withContext null
        val urlString = "https://www.fundamentus.com.br/detalhes.php?papel=$t"
        
        var connection: HttpURLConnection? = null
        try {
            Log.d("Scraper", "Conectando ao Fundamentus: $urlString")
            val url = URL(urlString)
            connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 6000
            connection.readTimeout = 6000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8")
            connection.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")

            if (connection.responseCode != 200) {
                Log.e("Scraper", "Fundamentus retornou erro ${connection.responseCode}")
                return@withContext null
            }

            // O Fundamentus utiliza codificação ISO-8859-1 para acentuação em português
            val html = connection.inputStream.bufferedReader(Charsets.ISO_8859_1).use { it.readText() }
            val doc = Jsoup.parse(html)

            val name = doc.select("td:contains(Empresa) + td").first()?.text()?.trim() ?: t

            val price = parseDouble(findValueByLabel(doc, "Cotação"))
            if (price <= 0.0) {
                return@withContext null
            }

            val pl = parseDouble(findValueByLabel(doc, "P/L"))
            val pvp = parseDouble(findValueByLabel(doc, "P/VP"))
            val dy = parsePercentage(findValueByLabel(doc, "Div. Yield"))
            val roe = parsePercentage(findValueByLabel(doc, "ROE"))
            val netMargin = parsePercentage(findValueByLabel(doc, "Marg. Líquida"))
            val debtToEquity = parseDouble(findValueByLabel(doc, "Div. Liq. / Patrim."))
            val netWorth = parseLargeNumber(findValueByLabel(doc, "Patrim. Líq"))

            val tipo = findValueByLabel(doc, "Tipo") ?: ""
            val isFii = tipo.contains("FII", ignoreCase = true) || 
                       html.contains("Fundo Imobiliário", ignoreCase = true) || 
                       (t.endsWith("11") && html.contains("Vacância", ignoreCase = true))

            if (isFii) {
                val vacancy = parsePercentage(findValueByLabel(doc, "Vacância"))
                val totalAssets = parseLargeNumber(findValueByLabel(doc, "Ativo Total"))
                val cash = parseLargeNumber(findValueByLabel(doc, "Disponividades"))
                
                val calculatedLeverage = if (totalAssets > 0 && (totalAssets - cash) > 0) {
                    (totalAssets - netWorth - cash) / (totalAssets - cash)
                } else 0.0

                AssetData.Fii(
                    ticker = t, name = name, currentPrice = price, sector = "FII",
                    pvp = pvp, vacancy = vacancy, yield12m = dy, ffoMargin = 0.8,
                    multiProperty = true, multiTenant = true, capRate = 0.08,
                    weightedLeaseTerm = 5.0, managementFee = 0.01, propertyCount = 5, 
                    leverageValue = calculatedLeverage.coerceAtLeast(0.0),
                    aum = netWorth
                ).apply { 
                    fieldSources = mapOf(
                        "name" to FieldSource.INTERNET, "currentPrice" to FieldSource.INTERNET,
                        "pvp" to FieldSource.INTERNET, "y12" to FieldSource.INTERNET,
                        "vac" to FieldSource.INTERNET, "aum" to FieldSource.INTERNET
                    )
                }
            } else {
                AssetData.Stock(
                    ticker = t, name = name, currentPrice = price, sector = "Ação",
                    lpa = if (pl > 0) price / pl else 1.0,
                    vpa = if (pvp > 0) price / pvp else 1.0,
                    dividendYield5Years = dy,
                    paidDividendsLast5Years = true,
                    netDebt = 0.0, ebitda = 1.0, netMargin = netMargin,
                    cagrProfit5Years = 0.08, cagrRevenue5Years = 0.08,
                    payout = 0.5, roe = roe, pvp = pvp, pl = pl, dividendYield = dy,
                    debtToEquity = debtToEquity,
                    valuationSource = "Fundamentus"
                ).apply {
                    fieldSources = mapOf(
                        "name" to FieldSource.INTERNET, "currentPrice" to FieldSource.INTERNET,
                        "lpa" to FieldSource.INTERNET, "vpa" to FieldSource.INTERNET,
                        "dy" to FieldSource.INTERNET, "dy5" to FieldSource.INTERNET,
                        "ml" to FieldSource.INTERNET, "roe" to FieldSource.INTERNET,
                        "pl" to FieldSource.INTERNET, "pvp" to FieldSource.INTERNET,
                        "de" to FieldSource.INTERNET, "payout" to FieldSource.INTERNET
                    )
                }
            }
        } catch (e: Exception) {
            Log.e("Scraper", "Erro Fundamentus: ${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun findValueByLabel(doc: org.jsoup.nodes.Document, label: String): String? {
        return doc.select("td:contains($label) + td").first()?.text()
    }

    private fun parseDouble(text: String?): Double {
        if (text.isNullOrBlank() || text == "-") return 0.0
        val clean = text.replace("R$", "").replace(" ", "").trim()
        return try {
            if (clean.contains(",") && clean.contains(".")) {
                clean.replace(".", "").replace(",", ".").replace(Regex("[^0-9.-]"), "").toDoubleOrNull() ?: 0.0
            } else if (clean.contains(",")) {
                clean.replace(",", ".").replace(Regex("[^0-9.-]"), "").toDoubleOrNull() ?: 0.0
            } else if (clean.matches(Regex("^\\d{1,3}(\\.\\d{3})+$"))) {
                clean.replace(".", "").toDoubleOrNull() ?: 0.0
            } else {
                clean.replace(Regex("[^0-9.-]"), "").toDoubleOrNull() ?: 0.0
            }
        } catch (_: Exception) { 0.0 }
    }

    private fun parsePercentage(text: String?): Double {
        if (text.isNullOrBlank() || text == "-") return 0.0
        return try {
            val value = parseDouble(text.replace("%", ""))
            value / 100.0
        } catch (e: Exception) { 0.0 }
    }

    private fun parseLargeNumber(text: String?): Double {
        if (text.isNullOrBlank() || text == "-") return 0.0
        return parseDouble(text)
    }
}
