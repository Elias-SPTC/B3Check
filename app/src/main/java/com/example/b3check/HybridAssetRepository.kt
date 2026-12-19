package com.example.b3check

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

class HybridAssetRepository(
    private val apiRepo: AssetRepository,
    private val scraperRepo: AssetRepository
) : AssetRepository {

    // Cache em memória com validade de 15 minutos (900.000 ms)
    private val cache = ConcurrentHashMap<String, Pair<AssetData, Long>>()
    private val cacheTtlMs = 15 * 60 * 1000L

    override suspend fun getAssetData(ticker: String): AssetData? = coroutineScope {
        val t = ticker.uppercase().trim()
        if (t.isBlank()) return@coroutineScope null

        // 1. Tenta obter do cache em memória válido
        val cached = cache[t]
        val now = System.currentTimeMillis()
        if (cached != null && (now - cached.second) < cacheTtlMs) {
            return@coroutineScope cached.first
        }

        // 2. Dispara as duas buscas em paralelo (Scraper + API)
        val scraperDeferred = async { 
            try { scraperRepo.getAssetData(t) } catch (e: Exception) { null }
        }
        val apiDeferred = async { 
            try { apiRepo.getAssetData(t) } catch (e: Exception) { null }
        }

        val scraperData = scraperDeferred.await()
        val apiData = apiDeferred.await()

        val finalResult = when {
            scraperData != null && apiData != null && apiData.currentPrice > 0 -> {
                // Mescla o scraping (dados fundamentalistas completos) com o preço de mercado da API
                when (scraperData) {
                    is AssetData.Stock -> scraperData.copy(currentPrice = apiData.currentPrice)
                    is AssetData.Fii -> scraperData.copy(currentPrice = apiData.currentPrice)
                    is AssetData.Etf -> scraperData.copy(currentPrice = apiData.currentPrice)
                    is AssetData.Bdr -> scraperData.copy(currentPrice = apiData.currentPrice)
                }
            }
            scraperData != null -> scraperData
            apiData != null -> apiData
            else -> null
        }

        if (finalResult != null) {
            cache[t] = Pair(finalResult, now)
        }

        finalResult
    }
}
