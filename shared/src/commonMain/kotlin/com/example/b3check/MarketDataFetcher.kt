package com.example.b3check

/**
 * Fonte de dados de mercado (ex.: Brapi). Preenche dados fundamentalistas e
 * cotações de um ticker a partir de uma API externa.
 */
interface MarketDataFetcher {
    suspend fun fetch(ticker: String, token: String): AssetData?
}
