package com.example.b3check

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow

/**
 * Busca taxas de referência (CDI/Selic e IPCA) na API pública do Banco Central,
 * gratuita e sem chave.
 */
object ReferenceRatesService {
    private val gson = Gson()

    private data class SerieValor(val data: String = "", val valor: String = "")

    suspend fun fetch(): ReferenceRates = withContext(Dispatchers.IO) {
        val ipca = fetchSeries("13522") // IPCA acumulado 12 meses (em %)
        val cdi = fetchSeries("11")     // Selic diária (em %)
        val cdiAnual = annualize(cdi)
        ReferenceRates(cdiAnualPct = cdiAnual, ipca12mPct = ipca, data = currentDate())
    }

    private fun fetchSeries(codigo: String): Double {
        return try {
            val url = URI.create("https://api.bcb.gov.br/dados/serie/bcdata.sgs.$codigo/dados/ultimos/1?formato=json").toURL()
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val list = gson.fromJson<List<SerieValor>>(body, object : TypeToken<List<SerieValor>>() {}.type)
                list?.firstOrNull()?.valor?.replace(",", ".")?.toDoubleOrNull() ?: 0.0
            } else 0.0
        } catch (_: Exception) { 0.0 }
    }

    /** Converte a taxa diária (em %) para a equivalente anual, usando 252 dias úteis. */
    private fun annualize(dailyPct: Double): Double {
        if (dailyPct <= 0.0) return 0.0
        val daily = dailyPct / 100.0
        return ((1.0 + daily).pow(252.0) - 1.0) * 100.0
    }

    private fun currentDate(): String =
        SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date())
}
