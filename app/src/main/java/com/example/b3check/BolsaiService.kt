package com.example.b3check

import android.util.Log
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path

interface BolsaiService {
    @GET("fundamentals/{ticker}")
    suspend fun fundamentals(@Path("ticker") ticker: String): BolsaiFundamentalsDto
}

/**
 * Snapshot fundamentalista da Bolsai (https://usebolsai.com/docs).
 * Percentuais vêm em pontos percentuais (26.6 = 26,6%); valores absolutos em R$ mil.
 */
data class BolsaiFundamentalsDto(
    val pl: Double? = null,
    val pvp: Double? = null,
    @SerializedName("ev_ebitda") val evEbitda: Double? = null,
    @SerializedName("ev_ebit") val evEbit: Double? = null,
    @SerializedName("earnings_yield") val earningsYield: Double? = null,
    @SerializedName("p_sr") val pSr: Double? = null,
    val lpa: Double? = null,
    val vpa: Double? = null,
    val roe: Double? = null,
    val roa: Double? = null,
    val roic: Double? = null,
    @SerializedName("net_margin") val netMargin: Double? = null,
    @SerializedName("gross_margin") val grossMargin: Double? = null,
    @SerializedName("ebit_margin") val ebitMargin: Double? = null,
    @SerializedName("ebitda_margin") val ebitdaMargin: Double? = null,
    @SerializedName("debt_equity") val debtEquity: Double? = null,
    @SerializedName("net_debt_equity") val netDebtEquity: Double? = null,
    @SerializedName("net_debt_ebitda") val netDebtEbitda: Double? = null,
    @SerializedName("current_ratio") val currentRatio: Double? = null,
    @SerializedName("dividend_payout") val dividendPayout: Double? = null,
    @SerializedName("cagr_revenue_5y") val cagrRevenue5y: Double? = null,
    @SerializedName("cagr_earnings_5y") val cagrEarnings5y: Double? = null,
    @SerializedName("market_cap") val marketCap: Double? = null,
    @SerializedName("close_price") val closePrice: Double? = null,
    @SerializedName("reference_date") val referenceDate: String? = null,
    @SerializedName("net_income") val netIncome: Double? = null,
    val equity: Double? = null,
    @SerializedName("net_revenue") val netRevenue: Double? = null,
    val ebit: Double? = null,
    val ebitda: Double? = null,
    @SerializedName("net_debt") val netDebt: Double? = null,
    val cash: Double? = null,
    @SerializedName("free_cash_flow") val freeCashFlow: Double? = null
)

fun BolsaiFundamentalsDto.toAssetData(ticker: String): AssetData.Stock {
    val stock = AssetData.Stock(
        ticker = ticker,
        name = ticker,
        currentPrice = closePrice ?: 0.0,
        lpa = lpa ?: 0.0,
        vpa = vpa ?: 0.0,
        pl = pl ?: 0.0,
        pvp = pvp ?: 0.0,
        roe = (roe ?: 0.0) / 100.0,
        roic = (roic ?: 0.0) / 100.0,
        evEbitda = evEbitda ?: 0.0,
        netMargin = (netMargin ?: 0.0) / 100.0,
        debtToEquity = netDebtEquity ?: 0.0,
        debtToEbitda = netDebtEbitda ?: 0.0,
        currentRatio = currentRatio ?: 0.0,
        payout = (dividendPayout ?: 0.0) / 100.0,
        cagrProfit5Years = (cagrEarnings5y ?: 0.0) / 100.0,
        cagrRevenue5Years = (cagrRevenue5y ?: 0.0) / 100.0,
        netEquity = (equity ?: 0.0) * 1000.0,
        netDebt = (netDebt ?: 0.0) * 1000.0,
        valuationSource = "Bolsai"
    )

    val sources = mutableMapOf<String, FieldSource>()
    fun mark(key: String, v: Any?) { if (v != null) sources[key] = FieldSource.BOLSAI }
    mark("currentPrice", closePrice)
    mark("lpa", lpa); mark("vpa", vpa); mark("pl", pl); mark("pvp", pvp)
    mark("roe", roe); mark("roic", roic); mark("evEbitda", evEbitda)
    mark("ml", netMargin); mark("de", netDebtEquity); mark("deEbitda", netDebtEbitda)
    mark("currentRatio", currentRatio); mark("payout", dividendPayout)
    mark("cLuc", cagrEarnings5y); mark("cRec", cagrRevenue5y)
    mark("netEquity", equity); mark("netDebt", netDebt)
    stock.fieldSources = sources
    return stock
}

class BolsaiAssetRepository(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request().newBuilder().addHeader("X-API-Key", apiKey).build()
            chain.proceed(req)
        }
        .build()

    private val retrofit = Retrofit.Builder()
        .baseUrl("https://api.usebolsai.com/api/v1/")
        .client(client)
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    private val service = retrofit.create(BolsaiService::class.java)

    suspend fun getAssetData(ticker: String): AssetData? {
        return try {
            service.fundamentals(ticker).toAssetData(ticker)
        } catch (e: Exception) {
            Log.e("BolsaiRepo", "Error fetching ticker $ticker", e)
            null
        }
    }
}
