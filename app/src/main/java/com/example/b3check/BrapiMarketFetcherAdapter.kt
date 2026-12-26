package com.example.b3check

/**
 * Adapta o repositório Brapi (baseado em Retrofit) para a interface compartilhada
 * [MarketDataFetcher], permitindo injetar a consulta no ViewModel.
 */
class BrapiMarketFetcherAdapter : MarketDataFetcher {
    override suspend fun fetch(ticker: String, token: String): AssetData? {
        return BrapiAssetRepository(token).getAssetData(ticker)
    }
}
