package com.example.b3check

import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface BrapiService {
    @GET("api/quote/{ticker}")
    suspend fun getQuote(
        @Path("ticker") ticker: String,
        @Query("token") token: String,
        @Query("modules") modules: String = "financialData,defaultKeyStatistics",
        @Query("fundamental") fundamental: Boolean = true
    ): BrapiResponse
}

data class BrapiResponse(
    val results: List<AssetDto>
)

data class AssetDto(
    val symbol: String,
    val regularMarketPrice: Double?,
    val sector: String?,
    val type: String?, // "stock", "fund"
    val longName: String?,
    // Campos fundamentalistas principais
    val priceEarnings: Double?,
    val priceToBook: Double?,
    val dividendYield: Double?,
    // Módulos adicionais
    val financialData: FinancialDataDto?,
    val defaultKeyStatistics: DefaultKeyStatisticsDto?,
    // Mapa flat retornado quando fundamental=true (indicadores em percentuais/valores)
    val fundamentals: Map<String, Any?>?
)

data class FinancialDataDto(
    val returnOnEquity: Double?,
    val targetHighPrice: Double?,
    val targetLowPrice: Double?,
    val targetMeanPrice: Double?,
    val totalCash: Long?,
    val totalDebt: Long?,
    val totalRevenue: Long?,
    val debtToEquity: Double?,
    val profitMargins: Double?,
    val operatingMargins: Double?
)

data class DefaultKeyStatisticsDto(
    val returnOnEquity: Double?,
    val priceToBook: Double?,
    val dividendYield: Double?,
    val forwardEps: Double?,
    val trailingEps: Double?,
    val netIncomeToCommon: Long?,
    val bookValue: Double?,
    val trailingPE: Double?,
    val profitMargins: Double?
)

fun AssetDto.toAssetData(): AssetData {
    val isStock = type == "stock"
    val isFii = type == "fund" || (symbol.endsWith("11") && !isStock)
    val isEtf = type == "etf" || (symbol == "IVVB11" || symbol == "BOVA11" || symbol == "AUVP11")

    // Extrai um número do mapa flat (fundamental=true); null se ausente.
    fun fNum(key: String): Double? = when (val v = fundamentals?.get(key)) {
        is Number -> v.toDouble()
        is String -> v.replace(",", ".").toDoubleOrNull()
        else -> null
    }
    // Percentuais retornados como "15.5" (15,5%) são convertidos para fração (0.155).
    fun fPct(key: String): Double? = fNum(key)?.let { it / 100.0 }

    // Valores anuláveis dos módulos tradicionais
    val roe = financialData?.returnOnEquity ?: defaultKeyStatistics?.returnOnEquity
    val dy = dividendYield ?: defaultKeyStatistics?.dividendYield
    val pvp = priceToBook ?: defaultKeyStatistics?.priceToBook
    val pl = defaultKeyStatistics?.trailingPE ?: priceEarnings
    val lpa = defaultKeyStatistics?.trailingEps
    val vpa = defaultKeyStatistics?.bookValue
    val netMargin = financialData?.profitMargins ?: defaultKeyStatistics?.profitMargins
    val debtToEquity = financialData?.debtToEquity?.let { it / 100.0 }
    val totalDebt = financialData?.totalDebt

    // Campos adicionais vindos apenas do mapa fundamental=true
    val payout = fPct("payout")
    val cagrProfit = fPct("cagr_lucros_5_anos") ?: fPct("cagr_lucro_5_anos")
    val cagrRevenue = fPct("cagr_receitas_5_anos") ?: fPct("cagr_receita_5_anos")
    val debtToEbitda = fNum("divida_liquida_ebitda")?.let { it / 100.0 }
    val avgDailyVolume = fNum("liquidez_media_diaria")
    val netEquity = fNum("patrimonio_liquido")

    // Monta fieldSources somente para os campos que a API realmente devolveu (não-nulos)
    fun src(vararg pairs: Pair<String, Any?>): Map<String, FieldSource> {
        val m = mutableMapOf<String, FieldSource>()
        pairs.forEach { (k, v) -> if (v != null) m[k] = FieldSource.INTERNET }
        return m
    }

    return when {
        isEtf -> AssetData.Etf(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "ETF",
            isPassive = true
        ).apply {
            fieldSources = src("name" to longName, "currentPrice" to regularMarketPrice)
        }
        isFii -> AssetData.Fii(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "Imobiliário",
            pvp = pvp ?: fNum("p_vp") ?: 0.0,
            yield12m = dy ?: fPct("div_yield") ?: 0.0,
            aum = fNum("patrimonio_liquido") ?: 0.0
        ).apply {
            fieldSources = src(
                "name" to longName, "currentPrice" to regularMarketPrice,
                "pvp" to (pvp ?: fNum("p_vp")),
                "y12" to (dy ?: fPct("div_yield")),
                "aum" to fNum("patrimonio_liquido")
            )
        }
        else -> AssetData.Stock(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "Ações",
            lpa = lpa ?: fNum("lpa") ?: 0.0,
            vpa = vpa ?: fNum("vpa") ?: 0.0,
            dividendYield5Years = dy ?: fPct("div_yield") ?: 0.0,
            paidDividendsLast5Years = true,
            netDebt = (totalDebt ?: 0L).toDouble(),
            netMargin = netMargin ?: fPct("margem_liq") ?: 0.0,
            roe = roe ?: fPct("roe") ?: 0.0,
            pvp = pvp ?: fNum("p_vp") ?: 0.0,
            pl = pl ?: fNum("p_l") ?: 0.0,
            dividendYield = dy ?: fPct("div_yield") ?: 0.0,
            debtToEquity = debtToEquity ?: fPct("divida_liquida_patrimonio") ?: 0.0,
            debtToEbitda = debtToEbitda ?: 0.0,
            payout = payout ?: 0.0,
            cagrProfit5Years = cagrProfit ?: 0.0,
            cagrRevenue5Years = cagrRevenue ?: 0.0,
            avgDailyVolume = avgDailyVolume ?: 0.0,
            netEquity = netEquity ?: 0.0,
            valuationSource = "Brapi"
        ).apply {
            fieldSources = src(
                "name" to longName, "currentPrice" to regularMarketPrice,
                "lpa" to (lpa ?: fNum("lpa")), "vpa" to (vpa ?: fNum("vpa")),
                "dy" to (dy ?: fPct("div_yield")), "dy5" to (dy ?: fPct("div_yield")),
                "ml" to (netMargin ?: fPct("margem_liq")), "roe" to (roe ?: fPct("roe")),
                "pl" to (pl ?: fNum("p_l")), "pvp" to (pvp ?: fNum("p_vp")),
                "de" to (debtToEquity ?: fPct("divida_liquida_patrimonio")),
                "deEbitda" to debtToEbitda,
                "netDebt" to totalDebt,
                "payout" to payout, "cLuc" to cagrProfit, "cRec" to cagrRevenue,
                "vol" to avgDailyVolume, "netEquity" to netEquity
            )
        }
    }
}
