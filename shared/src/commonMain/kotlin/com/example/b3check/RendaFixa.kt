package com.example.b3check

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow

data class RendaFixa(
    val produto: String = "",
    val emissor: String = "",
    val codigo: String = "",
    val indexador: String = "DI",
    val dataEmissao: String = "",
    val vencimento: String = "",
    val quantidade: Double = 0.0,
    val valorAtual: Double = 0.0,
    val percentualIndexador: Double = 100.0,
    val spread: Double = 0.0
)

data class ReferenceRates(
    val cdiAnualPct: Double = 0.0,
    val ipca12mPct: Double = 0.0,
    val data: String = ""
)

object RendaFixaCalc {

    private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.US)

    private fun parseDate(s: String): Long? = try {
        dateFormat.parse(s.trim())?.time
    } catch (_: Exception) { null }

    private fun anosAte(dataInicio: String, dataFim: String): Double {
        val ini = parseDate(dataInicio) ?: return 0.0
        val fim = parseDate(dataFim) ?: return 0.0
        return ((fim - ini) / (365.0 * 24 * 60 * 60 * 1000)).coerceAtLeast(0.0)
    }

    private fun diasDesde(dataInicio: String): Long {
        val ini = parseDate(dataInicio) ?: return 0L
        val agora = System.currentTimeMillis()
        return ((agora - ini) / (24 * 60 * 60 * 1000)).coerceAtLeast(0L)
    }

    /** Taxa efetiva anual (fração), a partir do indexador + % do indexador + spread. */
    fun taxaEfetivaAnual(item: RendaFixa, rates: ReferenceRates): Double {
        return when (item.indexador.lowercase()) {
            "pre", "pré", "prefixado", "prefixada" -> item.spread / 100.0
            "ipca" -> rates.ipca12mPct / 100.0 + item.spread / 100.0
            else -> (item.percentualIndexador / 100.0) * (rates.cdiAnualPct / 100.0) + item.spread / 100.0
        }
    }

    /** Valor previsto no vencimento (juros compostos). */
    fun valorPrevisto(item: RendaFixa, rates: ReferenceRates): Double {
        if (item.quantidade <= 0.0) return 0.0
        val anos = anosAte(item.dataEmissao, item.vencimento)
        val r = taxaEfetivaAnual(item, rates)
        return item.quantidade * (1.0 + r).pow(anos)
    }

    /** Rentabilidade até a data atual: Triple(acumulado, a.m., a.a.). */
    fun rentabilidade(item: RendaFixa): Triple<Double, Double, Double> {
        if (item.quantidade <= 0.0 || item.valorAtual <= 0.0) return Triple(0.0, 0.0, 0.0)
        val dias = diasDesde(item.dataEmissao)
        if (dias <= 0) return Triple(0.0, 0.0, 0.0)
        val razao = item.valorAtual / item.quantidade
        val acum = razao - 1.0
        val am = razao.pow(30.0 / dias) - 1.0
        val aa = razao.pow(365.0 / dias) - 1.0
        return Triple(acum, am, aa)
    }

    fun taxaContratadaLabel(item: RendaFixa): String {
        return when (item.indexador.lowercase()) {
            "pre", "pré", "prefixado", "prefixada" -> "${formatBR(item.spread)}% pré"
            "ipca" -> "IPCA + ${formatBR(item.spread)}%"
            else -> {
                val pctIdx = if (item.percentualIndexador == 100.0) "" else "${formatBR(item.percentualIndexador)}% do CDI"
                val sp = if (item.spread != 0.0) " + ${formatBR(item.spread)}%" else ""
                if (pctIdx.isEmpty() && sp.isEmpty()) "100% do CDI" else "$pctIdx$sp"
            }
        }
    }
}
