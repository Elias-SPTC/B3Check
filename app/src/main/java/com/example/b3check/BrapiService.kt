package com.example.b3check

import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface BrapiService {
    @GET("api/quote/{ticker}")
    suspend fun getQuote(
        @Path("ticker") ticker: String,
        @Query("token") token: String,
        @Query("modules") modules: String = "financialData,defaultKeyStatistics"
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
    val defaultKeyStatistics: DefaultKeyStatisticsDto?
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

    // O ROE e DY podem vir de módulos diferentes
    val roeReal = financialData?.returnOnEquity ?: defaultKeyStatistics?.returnOnEquity ?: 0.0
    val dyReal = dividendYield ?: defaultKeyStatistics?.dividendYield ?: 0.0

    return when {
        isEtf -> AssetData.Etf(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "ETF",
            isPassive = true
        )
        isFii -> AssetData.Fii(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "Imobiliário",
            pvp = priceToBook ?: defaultKeyStatistics?.priceToBook ?: 0.0,
            yield12m = dyReal
        )
        else -> AssetData.Stock(
            ticker = symbol,
            name = longName ?: symbol,
            currentPrice = regularMarketPrice ?: 0.0,
            sector = sector ?: "Ações",
            lpa = defaultKeyStatistics?.trailingEps ?: 0.0,
            vpa = defaultKeyStatistics?.bookValue ?: 0.0,
            dividendYield5Years = dyReal,
            paidDividendsLast5Years = true,
            netDebt = (financialData?.totalDebt ?: 0L).toDouble(),
            netMargin = financialData?.profitMargins ?: defaultKeyStatistics?.profitMargins ?: 0.0,
            roe = roeReal,
            pvp = priceToBook ?: defaultKeyStatistics?.priceToBook ?: 0.0,
            pl = defaultKeyStatistics?.trailingPE ?: priceEarnings ?: 0.0,
            dividendYield = dyReal,
            debtToEquity = (financialData?.debtToEquity ?: 0.0) / 100.0,
            valuationSource = "Brapi"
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
}
