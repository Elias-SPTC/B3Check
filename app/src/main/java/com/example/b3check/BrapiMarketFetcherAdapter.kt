package com.example.b3check

/**
 * Adapta o repositório Brapi (baseado em Retrofit) para a interface compartilhada
 * [MarketDataFetcher], permitindo injetar a consulta no ViewModel.
 */
class BrapiMarketFetcherAdapter : MarketDataFetcher {
    override suspend fun fetch(ticker: String, brapiToken: String, bolsaiKey: String): AssetData? {
        return BrapiAssetRepository(brapiToken).getAssetData(ticker)
    }
}

/**
 * Adapta o repositório Bolsai (baseado em Retrofit) para a interface compartilhada
 * [MarketDataFetcher].
 */
class BolsaiMarketFetcherAdapter : MarketDataFetcher {
    override suspend fun fetch(ticker: String, brapiToken: String, bolsaiKey: String): AssetData? {
        return BolsaiAssetRepository(bolsaiKey).getAssetData(ticker)
    }
}

/**
 * Consulta primeiro a fonte principal (Brapi) e, em caso de falha, tenta a
 * alternativa (Bolsai) — ambas usando suas respectivas chaves.
 */
class FallbackMarketFetcher(
    private val primary: MarketDataFetcher,
    private val fallback: MarketDataFetcher
) : MarketDataFetcher {
    override suspend fun fetch(ticker: String, brapiToken: String, bolsaiKey: String): AssetData? {
        val result = if (brapiToken.isNotBlank()) primary.fetch(ticker, brapiToken, bolsaiKey) else null
        if (result != null) return result
        if (bolsaiKey.isBlank()) return null
        return fallback.fetch(ticker, brapiToken, bolsaiKey)
    }
}
