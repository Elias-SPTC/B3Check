package com.example.b3check

import java.util.Locale

private val BR_LOCALE = Locale.forLanguageTag("pt-BR")

// Utilitários de formatação brasileiros
fun formatBR(v: Double, emptyIfZero: Boolean = false): String {
    if (v.isNaN() || v.isInfinite()) return if (emptyIfZero) "" else "0,00"
    if (emptyIfZero && v == 0.0) return ""
    return try {
        String.format(BR_LOCALE, "%,.2f", v)
    } catch (e: Exception) {
        if (emptyIfZero) "" else "0,00"
    }
}

/**
 * Formata números grandes de forma legível (M, B, T) ou mantém precisão se houver quebrados.
 */
fun formatSmart(v: Double, emptyIfZero: Boolean = false): String {
    if (emptyIfZero && v == 0.0) return ""
    val absV = kotlin.math.abs(v)
    val epsilon = 0.0001
    
    // Verifica se o número pode ser simplificado sem perda de precisão significativa
    fun canSimplify(value: Double, divisor: Double): Boolean {
        val simplified = value / divisor
        val roundedSimplified = kotlin.math.round(simplified * 100.0) / 100.0
        // Condição: O número deve ser inteiro e o resultado da simplificação deve ter no máximo 2 casas decimais
        return kotlin.math.abs(simplified - roundedSimplified) < epsilon && 
               kotlin.math.abs(value - kotlin.math.round(value)) < epsilon
    }

    return when {
        absV >= 1_000_000_000_000.0 && canSimplify(absV, 1_000_000_000_000.0) -> String.format(BR_LOCALE, "%.2f T", v / 1_000_000_000_000.0)
        absV >= 1_000_000_000.0 && canSimplify(absV, 1_000_000_000.0) -> String.format(BR_LOCALE, "%.2f B", v / 1_000_000_000.0)
        absV >= 1_000_000.0 && canSimplify(absV, 1_000_000.0) -> String.format(BR_LOCALE, "%.2f M", v / 1_000_000.0)
        absV >= 1_000.0 && canSimplify(absV, 1_000.0) -> String.format(BR_LOCALE, "%.2f K", v / 1_000.0)
        else -> formatBR(v)
    }
}

/**
 * Converte string formatada (ex: 1.234,56 ou 10M) para Double.
 */
fun parseBR(v: String, unitScale: Double = 1.0): Double {
    if (v.isBlank()) return 0.0
    val cleaned = v.uppercase().trim().replace(" ", "")
    
    val multiplier = when {
        cleaned.endsWith("K") -> 1_000.0
        cleaned.endsWith("M") -> 1_000_000.0
        cleaned.endsWith("B") -> 1_000_000_000.0
        cleaned.endsWith("T") -> 1_000_000_000_000.0
        else -> 1.0
    }
    
    val numericPart = if (multiplier != 1.0) cleaned.dropLast(1) else cleaned
    
    return try {
        val num = numericPart.replace(".", "").replace(",", ".").toDoubleOrNull() ?: 0.0
        num * multiplier
    } catch (e: Exception) { 0.0 }
}

/** Retorna o lucro/prejuízo (R$ e %) ou vazio quando não há custo médio/quantidade. */
fun formatPnL(asset: AssetData): String {
    if (asset.averageCost <= 0.0 || asset.sharesCount <= 0.0) return ""
    val pnl = (asset.currentPrice - asset.averageCost) * asset.sharesCount
    val pct = if (asset.averageCost > 0.0) (asset.currentPrice / asset.averageCost - 1.0) * 100.0 else 0.0
    val sign = if (pnl >= 0) "+" else "-"
    return "$sign R$ ${formatBR(kotlin.math.abs(pnl))} ($sign${formatBR(kotlin.math.abs(pct))}%)"
}

