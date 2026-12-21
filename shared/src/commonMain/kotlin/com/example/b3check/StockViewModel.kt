package com.example.b3check

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.math.abs

class StockViewModel(private val db: AssetDataSource) : ViewModel() {

    private val _uiState = MutableStateFlow<StockUiState>(StockUiState.Idle)
    val uiState: StateFlow<StockUiState> = _uiState.asStateFlow()

    private val _allAssets = MutableStateFlow<List<AssetData>>(emptyList())
    val allAssets: StateFlow<List<AssetData>> = _allAssets.asStateFlow()

    private val _recommendations = MutableStateFlow<List<AssetData>>(emptyList())
    val recommendations: StateFlow<List<AssetData>> = _recommendations.asStateFlow()

    private val _portfolioAllocation = MutableStateFlow<List<Pair<AssetData, Double>>>(emptyList())
    val portfolioAllocation: StateFlow<List<Pair<AssetData, Double>>> = _portfolioAllocation.asStateFlow()

    private val _globalAiResponse = MutableStateFlow<String?>(null)
    val globalAiResponse: StateFlow<String?> = _globalAiResponse.asStateFlow()

    init { loadAllAssets() }

    fun loadAllAssets() {
        viewModelScope.launch {
            val list = db.getAllAssets()
            _allAssets.value = list
            updateRecommendations(list)
            updatePortfolioAllocation(list)
        }
    }

    fun lookupTicker(ticker: String) {
        val t = ticker.trim().uppercase()
        if (t.isBlank()) return
        viewModelScope.launch {
            val data = db.getAsset(t)
            if (data != null) {
                _uiState.value = StockUiState.Success(data, calculateScoreForAsset(data))
            } else {
                _uiState.value = StockUiState.Error("Ativo não encontrado.")
            }
        }
    }

    fun resetAnalysis() {
        _uiState.value = StockUiState.Idle
    }

    private val ai = getAiService()

    private var cachedGeminiKey: String = db.getSettings("gemini_key")

    var geminiApiKey: String
        get() = cachedGeminiKey
        set(value) {
            cachedGeminiKey = value.filter { !it.isWhitespace() }
            db.saveSettings("gemini_key", cachedGeminiKey)
        }

    private var cachedDeepseekKey: String = db.getSettings("deepseek_key")

    var deepseekApiKey: String
        get() = cachedDeepseekKey
        set(value) {
            cachedDeepseekKey = value.filter { !it.isWhitespace() }
            db.saveSettings("deepseek_key", cachedDeepseekKey)
        }

    private val hasAnyAiKey: Boolean
        get() = geminiApiKey.isNotBlank() || deepseekApiKey.isNotBlank()

    private val _aiStatus = MutableStateFlow("Pronto")
    val aiStatus: StateFlow<String> = _aiStatus.asStateFlow()

    fun askAi(ticker: String, question: String) {
        if (!hasAnyAiKey) {
            _aiStatus.value = "Chave Ausente"
            return
        }
        _aiStatus.value = "Consultando..."
        viewModelScope.launch {
            try {
                val asset = db.getAsset(ticker) ?: return@launch
                val response = ai.ask(ticker, question, geminiApiKey, deepseekApiKey)
                
                if (!response.startsWith("Erro:")) {
                    val sources = asset.fieldSources?.toMutableMap() ?: mutableMapOf()
                    val updated = when(asset) {
                        is AssetData.Stock -> asset.copy()
                        is AssetData.Fii -> asset.copy()
                        is AssetData.Etf -> {
                            val data = parseAiResponse(response)
                            var current = asset
                            if (data.containsKey("aFee")) { current = current.copy(adminFee = data["aFee"]!!); sources["aFee"] = FieldSource.AI }
                            if (data.containsKey("te")) { current = current.copy(trackingError = data["te"]!!); sources["te"] = FieldSource.AI }
                            if (data.containsKey("vol")) { current = current.copy(avgDailyVolume = data["vol"]!!); sources["vol"] = FieldSource.AI }
                            if (data.containsKey("aum")) { current = current.copy(aum = data["aum"]!!); sources["aum"] = FieldSource.AI }
                            if (data.containsKey("hold")) { current = current.copy(numberOfHoldings = data["hold"]!!.toInt()); sources["hold"] = FieldSource.AI }
                            current
                        }
                        is AssetData.Bdr -> asset.copy()
                    }
                    
                    updated.qualitativeInsights = asset.qualitativeInsights + (question to response)
                    updated.fieldSources = sources
                    updated.pros = asset.pros
                    updated.cons = asset.cons
                    updated.neutros = asset.neutros
                    
                    saveManualAsset(updated)
                    _aiStatus.value = "Concluído"
                } else {
                    _uiState.value = StockUiState.Success(asset.apply { 
                        qualitativeInsights = asset.qualitativeInsights + (question to response)
                    }, calculateScoreForAsset(asset))
                    _aiStatus.value = "Erro na IA"
                }
            } catch (_: Exception) {
                _aiStatus.value = "Erro na IA"
            }
        }
    }

    fun askAiGlobal(question: String) {
        if (!hasAnyAiKey) {
            _aiStatus.value = "Chave Ausente"
            return
        }
        _aiStatus.value = "Analisando Carteira..."
        viewModelScope.launch {
            try {
                val context = generatePortfolioContext()
                val prompt = "Você é um analista expert em investimentos. Abaixo está o snapshot da minha carteira com tickers, setores, contribuições para a nota técnica e volumes de liquidez. Baseado nesses dados locais e no seu conhecimento de mercado, responda: $question\n\nCONTEXTO DA CARTEIRA:\n$context"
                val response = ai.ask("GLOBAL", prompt, geminiApiKey, deepseekApiKey)
                _globalAiResponse.value = response
                _aiStatus.value = "Pronto"
            } catch (e: Exception) {
                _globalAiResponse.value = "Erro ao processar análise global: ${e.message}"
                _aiStatus.value = "Erro na IA"
            }
        }
    }

    private fun generatePortfolioContext(): String {
        return allAssets.value.joinToString("\n") { asset ->
            val scoreMotor = calculateScoreForAsset(asset)
            val type = when(asset) {
                is AssetData.Stock -> "Ação"
                is AssetData.Fii -> "FII"
                is AssetData.Etf -> "ETF"
                is AssetData.Bdr -> "BDR"
            }
            val status = mutableListOf<String>().apply {
                if (asset.isInPortfolio) add("Na Carteira") else add("Em Estudo")
                if (asset.isInert) add("Inerte")
            }.joinToString(", ")

            val totalValue = asset.sharesCount * asset.currentPrice
            val baseInfo = "Vlr Total: R$ ${formatBR(totalValue)}, Preço: ${formatBR(asset.currentPrice)}, Score Motor: ${formatBR(scoreMotor)}, Nota Manual: ${formatBR(asset.userScore)} (Prioridade: ${if(asset.userScorePriority) "Sim" else "Não"}, Média: ${if(asset.userScoreAverage) "Sim" else "Não"})"

            val details = when(asset) {
                is AssetData.Stock -> {
                    val kind = classifyStock(asset.sector, asset.subSector)
                    val base = "Setor: ${asset.sector}/${asset.subSector}, ROE: ${formatBR(asset.roe*100)}%, P/L: ${formatBR(asset.pl)}, P/VP: ${formatBR(asset.pvp)}, DY: ${formatBR(asset.dividendYield*100)}%, DY5a: ${formatBR(asset.dividendYield5Years*100)}%, Payout: ${formatBR(asset.payout*100)}%, CAGR Lucro: ${formatBR(asset.cagrProfit5Years*100)}%, Vol: ${formatSmart(asset.avgDailyVolume)}, Patr: ${formatSmart(asset.netEquity)}, Bazin: ${formatBR(asset.bazinPrice)}, Graham: ${formatBR(asset.grahamPrice)}"
                    when (kind) {
                        StockKind.BANK -> "$base, Basileia: ${formatBR(asset.baselIndex*100)}%, Inadimplência: ${formatBR(asset.defaultRate*100)}%, NIM: ${formatBR(asset.netInterestMargin*100)}%"
                        StockKind.FINANCIAL -> base
                        else -> "$base, Dív. Líq./Ebitda: ${formatBR(asset.debtToEbitda)}"
                    }
                }
                is AssetData.Fii -> {
                    val seg = classifyFii(asset.sector, asset.subSector)
                    val base = "Setor: ${asset.sector}, P/VP: ${formatBR(asset.pvp)}, DY12m: ${formatBR(asset.yield12m*100)}%, DY5a: ${formatBR(asset.avgYield5Years*100)}%, Gestão: ${asset.managementType}, Nota Alavancagem: ${asset.leverageScore}/5, Taxa Adm: ${formatBR(asset.managementFee*100)}%, Vol: ${formatSmart(asset.avgDailyVolume)}, PL: ${formatSmart(asset.aum)}"
                    if (fiiHasPropertyMetrics(seg)) {
                        "$base, Vacância: ${formatBR(asset.vacancy*100)}%, Imóveis: ${asset.propertyCount}, Nota Inquilino: ${asset.tenantScore}/5, WALT: ${asset.weightedLeaseTerm} anos, Cap Rate: ${formatBR(asset.capRate*100)}%"
                    } else {
                        base
                    }
                }
                is AssetData.Etf -> "Taxa: ${formatBR(asset.adminFee*100)}%, Tracking Error: ${formatBR(asset.trackingError*100)}%, Holdings: ${asset.numberOfHoldings}, PL: ${formatSmart(asset.aum)}, Vol: ${formatSmart(asset.avgDailyVolume)}"
                is AssetData.Bdr -> "DY: ${formatBR(asset.dividendYield*100)}%, Paridade: ${asset.parity}, Preço: ${formatBR(asset.currentPrice)}"
            }
            
            val audit = "Auditoria Motor -> Prós: ${asset.pros.joinToString("; ")}; Contras: ${asset.cons.joinToString("; ")}; Neutros: ${asset.neutros.joinToString("; ")}"
            
            "- [$type] ${asset.ticker} (${asset.name}): $status | $baseInfo | $details | $audit"
        }
    }

    fun clearGlobalAi() {
        _globalAiResponse.value = null
        _aiStatus.value = "Pronto"
    }

    private fun parseAiResponse(response: String): Map<String, Double> {
        val map = mutableMapOf<String, Double>()
        val keys = listOf("aFee", "te", "vol", "aum", "hold")
        keys.forEach { key ->
            val pattern = "\"$key\"\\s*:\\s*([0-9.]+)"
            val regex = Regex(pattern)
            val match = regex.find(response)
            match?.groupValues?.get(1)?.toDoubleOrNull()?.let { map[key] = it }
        }
        return map
    }

    fun addManualAsset(ticker: String, type: String) {
        val asset = createSkeleton(ticker, type)
        saveManualAsset(asset)
        lookupTicker(ticker)
    }

    private fun createSkeleton(ticker: String, type: String): AssetData {
        return when(type) {
            "FII" -> AssetData.Fii(ticker, ticker, 0.0)
            "ETF" -> AssetData.Etf(ticker, ticker, 0.0)
            "BDR" -> AssetData.Bdr(ticker, ticker, 0.0)
            else -> AssetData.Stock(ticker, ticker, 0.0)
        }
    }

    fun saveManualAsset(data: AssetData) {
        viewModelScope.launch {
            val existing = db.getAsset(data.ticker)
            val sanitized = sanitizeAsset(data)
            
            // Preserva metadados se já existirem no banco
            existing?.let { sanitized.updateMetadataFrom(it) }
            
            sanitized.lastUpdated = System.currentTimeMillis()
            val score = calculateScoreForAsset(sanitized)
            
            db.saveAsset(sanitized)
            loadAllAssets()
            if ((_uiState.value as? StockUiState.Success)?.data?.ticker == sanitized.ticker) {
                _uiState.value = StockUiState.Success(sanitized, score)
            }
        }
    }

    private fun sanitizeAsset(data: AssetData): AssetData {
        val sources = data.fieldSources?.toMutableMap() ?: mutableMapOf()
        val sanitized = when (data) {
            is AssetData.Stock -> {
                val kind = classifyStock(data.sector, data.subSector)
                val isBank = kind == StockKind.BANK
                val isFinancial = isFinancialStock(kind)

                var current = data
                // Basileia, inadimplência e NIM (margem financeira) são métricas exclusivas de bancos
                if (!isBank) {
                    if (current.baselIndex != 0.0) { current = current.copy(baselIndex = 0.0); sources.remove("basel") }
                    if (current.defaultRate != 0.0) { current = current.copy(defaultRate = 0.0); sources.remove("def") }
                    if (current.netInterestMargin != 0.0) { current = current.copy(netInterestMargin = 0.0); sources.remove("nim") }
                }
                // Instituições financeiras não usam métricas de dívida tradicionais nem margem líquida
                if (isFinancial) {
                    if (current.debtToEbitda != 0.0) { current = current.copy(debtToEbitda = 0.0); sources.remove("deEbitda") }
                    if (current.debtToEquity != 0.0) { current = current.copy(debtToEquity = 0.0); sources.remove("de") }
                    if (current.cagrRevenue5Years != 0.0) { current = current.copy(cagrRevenue5Years = 0.0); sources.remove("cRec") }
                    if (current.netMargin != 0.0) { current = current.copy(netMargin = 0.0); sources.remove("ml") }
                }
                current
            }
            is AssetData.Fii -> {
                val segment = classifyFii(data.sector, data.subSector)
                if (fiiHasPropertyMetrics(segment)) {
                    sources.remove("mLev")
                    data.copy(leverageValue = 0.0)
                } else {
                    // Papel/FOF/Híbrido/Fiagro não possuem métricas patrimoniais de imóveis
                    sources.remove("vac"); sources.remove("prop")
                    sources.remove("walt"); sources.remove("tScore")
                    sources.remove("mLev")
                    data.copy(vacancy = 0.0, propertyCount = 0, weightedLeaseTerm = 0.0, tenantScore = 0, capRate = 0.0, leverageValue = 0.0)
                }
            }
            else -> data
        }
        sanitized.fieldSources = sources
        sanitized.pros = data.pros; sanitized.cons = data.cons; sanitized.neutros = data.neutros
        sanitized.lastUpdated = data.lastUpdated; sanitized.qualitativeInsights = data.qualitativeInsights
        
        // Blindagem total contra notas de erro ou lixo histórico
        if (sanitized.marketScore > 10.0 || sanitized.marketScore < 0.0) {
            val reset = when(sanitized) {
                is AssetData.Stock -> sanitized.copy(marketScore = 0.0)
                is AssetData.Fii -> sanitized.copy(marketScore = 0.0)
                is AssetData.Etf -> sanitized.copy(marketScore = 0.0)
                is AssetData.Bdr -> sanitized.copy(marketScore = 0.0)
            }
            reset.pros = sanitized.pros; reset.cons = sanitized.cons; reset.neutros = sanitized.neutros
            reset.lastUpdated = sanitized.lastUpdated; reset.fieldSources = sanitized.fieldSources
            return reset
        }
        
        return sanitized
    }

    fun deleteAsset(ticker: String) {
        viewModelScope.launch {
            db.deleteAsset(ticker)
            loadAllAssets()
            if ((_uiState.value as? StockUiState.Success)?.data?.ticker == ticker) {
                _uiState.value = StockUiState.Idle
            }
        }
    }

    private fun updateRecommendations(list: List<AssetData>) {
        _recommendations.value = list.filter { !it.isInPortfolio }
            .map { it to calculateScoreForAsset(it) }
            .sortedWith(compareByDescending<Pair<AssetData, Double>> { it.second }.thenBy { it.first.ticker })
            .map { it.first }
    }

    private fun updatePortfolioAllocation(list: List<AssetData>) {
        val portfolio = list.filter { it.isInPortfolio }
        val activePortfolio = portfolio.filter { !it.isInert }

        val scoredActive = activePortfolio.map { it to calculateScoreForAsset(it) }
        val totalActiveScore = scoredActive.sumOf { it.second }

        _portfolioAllocation.value = portfolio.map { asset ->
            val idealPerc = if (asset.isInert) {
                0.0 
            } else if (totalActiveScore > 0) {
                val score = scoredActive.find { it.first.ticker == asset.ticker }?.second ?: 0.0
                (score / totalActiveScore) * 100.0
            } else 0.0
            asset to idealPerc
        }.sortedWith(compareByDescending<Pair<AssetData, Double>> { it.second }.thenBy { it.first.ticker })
    }

    fun researchMarketScore(ticker: String) {
        if (!hasAnyAiKey) {
            _aiStatus.value = "Chave Ausente"
            return
        }
        _aiStatus.value = "Pesquisando $ticker..."
        viewModelScope.launch {
            try {
                val asset = db.getAsset(ticker) ?: return@launch
                
                // 1. LIMPEZA OBRIGATÓRIA: Apaga a anterior no banco e na tela
                val reset = when(asset) {
                    is AssetData.Stock -> asset.copy(marketScore = 0.0)
                    is AssetData.Fii -> asset.copy(marketScore = 0.0)
                    is AssetData.Etf -> asset.copy(marketScore = 0.0)
                    is AssetData.Bdr -> asset.copy(marketScore = 0.0)
                }
                db.saveAsset(reset)
                loadAllAssets()

                // Prompt de Sucesso Comprovado pelo Usuário
                val prompt = "Pode fazer uma avaliação com notas de 0 a 10, na avaliação do mercado financeiro para o ativo ${asset.ticker} (${asset.name}), responder na forma de uma tabela, somente com as colunas 'Ticker' e 'Nota' e sem nenhum outro comentário?"
                
                val response = ai.ask("GLOBAL", prompt, geminiApiKey, deepseekApiKey)
                
                if (response.startsWith("Erro:")) {
                    _aiStatus.value = "Erro na IA (Cota)"
                    return@launch
                }

                // 2. EXTRAÇÃO TÉCNICA: Identifica o ticker na tabela e captura apenas a nota decimal
                val regex = Regex("\\b${asset.ticker}\\b.*?(\\d+([.,]\\d+)?)")
                val match = regex.find(response)
                val score = match?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull() ?: 0.0
                
                if (score in 0.1..10.0) {
                    val updated = when(asset) {
                        is AssetData.Stock -> asset.copy(marketScore = score)
                        is AssetData.Fii -> asset.copy(marketScore = score)
                        is AssetData.Etf -> asset.copy(marketScore = score)
                        is AssetData.Bdr -> asset.copy(marketScore = score)
                    }
                    updated.updateMetadataFrom(asset)
                    updated.lastUpdated = System.currentTimeMillis()
                    db.saveAsset(updated)
                    loadAllAssets()
                    _aiStatus.value = "Pronto"
                } else {
                    _aiStatus.value = "Nota Recusada pela IA"
                }
            } catch (e: Exception) {
                _aiStatus.value = "Erro na Pesquisa"
            }
        }
    }

    fun researchAllMarketScores(onComplete: ((updatedCount: Int, totalCount: Int, errorMsg: String?) -> Unit)? = null) {
        if (!hasAnyAiKey) {
            _aiStatus.value = "Chave Ausente"
            onComplete?.invoke(0, 0, "Nenhuma chave de IA configurada. Configure a chave do Gemini ou da DeepSeek nas configurações (aba IA Global) para realizar a pesquisa de mercado com IA.")
            return
        }
        _aiStatus.value = "Iniciando Varredura..."
        viewModelScope.launch {
            try {
                val fullList = db.getAllAssets()
                if (fullList.isEmpty()) {
                    _aiStatus.value = "Pronto"
                    onComplete?.invoke(0, 0, "Nenhum ativo encontrado na carteira.")
                    return@launch
                }
                
                // Limpeza Global Inicial Obrigatória
                fullList.forEach { a ->
                    val r = when(a) {
                        is AssetData.Stock -> a.copy(marketScore = 0.0)
                        is AssetData.Fii -> a.copy(marketScore = 0.0)
                        is AssetData.Etf -> a.copy(marketScore = 0.0)
                        is AssetData.Bdr -> a.copy(marketScore = 0.0)
                    }
                    db.saveAsset(r)
                }
                loadAllAssets()

                var successCount = 0
                val chunks = fullList.chunked(5)
                chunks.forEachIndexed { idx, chunk ->
                    _aiStatus.value = "Pesquisando lote ${idx + 1}/${chunks.size}..."
                    
                    val tickers = chunk.joinToString(", ") { it.ticker }
                    val prompt = "Pode fazer uma avaliação com notas de 0 a 10, na avaliação do mercado financeiro para os ativos $tickers, responder na forma de uma tabela, somente com as colunas 'Ticker' e 'Nota' e sem nenhum outro comentário?"

                    val response = ai.ask("GLOBAL", prompt, geminiApiKey, deepseekApiKey)
                    
                    if (!response.startsWith("Erro:")) {
                        chunk.forEach { a ->
                            val p = "\\b${a.ticker}\\b.*?(\\d+([.,]\\d+)?)"
                            val regex = Regex(p, RegexOption.IGNORE_CASE)
                            val m = regex.find(response)
                            val s = m?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull() ?: 0.0
                            
                            if (s in 0.1..10.0) {
                                successCount++
                                val up = when(a) {
                                    is AssetData.Stock -> a.copy(marketScore = s)
                                    is AssetData.Fii -> a.copy(marketScore = s)
                                    is AssetData.Etf -> a.copy(marketScore = s)
                                    is AssetData.Bdr -> a.copy(marketScore = s)
                                }
                                up.updateMetadataFrom(a)
                                up.lastUpdated = System.currentTimeMillis()
                                db.saveAsset(up)
                            }
                        }
                        loadAllAssets()
                    }
                    kotlinx.coroutines.delay(1000)
                }
                _aiStatus.value = "Pronto"
                onComplete?.invoke(successCount, fullList.size, null)
            } catch (e: Exception) {
                _aiStatus.value = "Erro na Varredura"
                onComplete?.invoke(0, 0, "Erro ao conectar com a IA: ${e.localizedMessage}")
            }
        }
    }

    fun calculateScoreForAsset(data: AssetData): Double {
        val indicatorResults = mutableListOf<Triple<String, Double, Double>>() // Label, Weight, Multiplier (1.0, 0.0, -1.0)
        val sources = data.fieldSources ?: emptyMap()
        fun isFilled(key: String, value: Double): Boolean = sources.containsKey(key) || value != 0.0

        when (data) {
            is AssetData.Stock -> {
                val kind = classifyStock(data.sector, data.subSector)
                val isBank = kind == StockKind.BANK
                val isFinancial = isFinancialStock(kind)
                val isUtility = kind == StockKind.UTILITY
                val isCommodity = kind == StockKind.COMMODITY

                if (isFilled("roe", data.roe)) {
                    val w = if (isCommodity) 1.5 else if (isFinancial) 3.0 else 2.5
                    val meta = if (isFinancial) 0.15 else if (isUtility) 0.10 else if (isCommodity) 0.12 else 0.14
                    val m = if (data.roe >= meta) 1.0 else if (data.roe < meta * 0.6) -1.0 else 0.0
                    indicatorResults.add(Triple("ROE: ${formatBR(data.roe*100)}%", w, m))
                }
                if (isBank) {
                    if (isFilled("basel", data.baselIndex)) {
                        val m = if (data.baselIndex >= 0.14) 1.0 else if (data.baselIndex < 0.11) -1.0 else 0.0
                        indicatorResults.add(Triple("Basileia", 2.0, m))
                    }
                    if (isFilled("def", data.defaultRate)) {
                        val m = if (data.defaultRate <= 0.03) 1.0 else if (data.defaultRate > 0.06) -1.0 else 0.0
                        indicatorResults.add(Triple("Inadimplência", 2.0, m))
                    }
                    if (isFilled("nim", data.netInterestMargin)) {
                        val m = if (data.netInterestMargin >= 0.12) 1.0 else if (data.netInterestMargin < 0.06) -1.0 else 0.0
                        indicatorResults.add(Triple("NIM (Margem Financeira)", 1.5, m))
                    }
                } else if (!isFinancial) {
                    val limit = if (isUtility) 4.5 else 3.0
                    if (isFilled("deEbitda", data.debtToEbitda)) {
                        val m = if (data.debtToEbitda < limit) 1.0 else if (data.debtToEbitda > limit * 1.5) -1.0 else 0.0
                        indicatorResults.add(Triple("Dív. Líq. / EBITDA", 1.0, m))
                    }
                    if (isFilled("de", data.debtToEquity)) {
                        val m = if (data.debtToEquity < 1.0) 1.0 else if (data.debtToEquity > 2.0) -1.0 else 0.0
                        indicatorResults.add(Triple("Dív. Líq. / Patrimônio", 1.0, m))
                    }
                }
                // Margem líquida não é adequada para instituições financeiras alavancadas
                if (!isFinancial && isFilled("ml", data.netMargin)) {
                    val m = if (data.netMargin > 0.12) 1.0 else if (data.netMargin < 0.05) -1.0 else 0.0
                    indicatorResults.add(Triple("Margem Líquida", 1.0, m))
                }
                if (isFilled("cLuc", data.cagrProfit5Years)) {
                    val m = if (data.cagrProfit5Years >= 0.08) 1.0 else if (data.cagrProfit5Years < 0) -1.0 else 0.0
                    indicatorResults.add(Triple("CAGR Lucro (5a)", 1.0, m))
                }
                if (isFilled("payout", data.payout)) {
                    val m = if (data.payout in 0.3..0.9) 1.0 else if (data.payout < 0.1 || data.payout > 1.0) -1.0 else 0.0
                    indicatorResults.add(Triple("Payout", 1.0, m))
                }
                if (isFilled("pvp", data.pvp)) {
                    val pvpLimit = if (isFinancial) 1.8 else if (isCommodity) 1.5 else 2.2
                    val w = if (isCommodity) 1.5 else 1.0
                    val m = if (data.pvp in 0.1..pvpLimit) 1.0 else if (data.pvp > pvpLimit + 1.0) -1.0 else 0.0
                    indicatorResults.add(Triple("Valuation (P/VP)", w, m))
                }
                if (isFilled("dy", data.dividendYield)) {
                    val m = if (data.dividendYield >= 0.05) 1.0 else if (data.dividendYield < 0.02) -1.0 else 0.0
                    indicatorResults.add(Triple("Dividend Yield", 1.0, m))
                }
                if (isFilled("vol", data.avgDailyVolume)) {
                    val m = if (data.avgDailyVolume >= 1_000_000) 1.0 else if (data.avgDailyVolume < 100_000) -1.0 else 0.0
                    indicatorResults.add(Triple("Liquidez", 1.0, m))
                }
            }
            is AssetData.Fii -> {
                val segment = classifyFii(data.sector, data.subSector)
                val hasProperty = fiiHasPropertyMetrics(segment)
                val isPapel = segment == FiiSegment.PAPEL
                if (isFilled("pvp", data.pvp)) {
                    val limit = if (isPapel) 1.03 else 1.08
                    val m = if (data.pvp <= limit) 1.0 else if (data.pvp > limit + 0.15) -1.0 else 0.0
                    indicatorResults.add(Triple("P/VP", 2.5, m))
                }
                if (isFilled("y12", data.yield12m)) {
                    val m = if (data.yield12m >= 0.09) 1.0 else if (data.yield12m < 0.06) -1.0 else 0.0
                    indicatorResults.add(Triple("Yield 12m", 2.5, m))
                }
                if (isFilled("y5", data.avgYield5Years)) {
                    val m = if (data.avgYield5Years >= 0.08) 1.0 else if (data.avgYield5Years < 0.05) -1.0 else 0.0
                    indicatorResults.add(Triple("Yield Médio 5a", 1.0, m))
                }
                if (hasProperty && (sources.containsKey("tScore") || data.tenantScore > 0)) {
                    val m = if (data.tenantScore >= 4) 1.0 else if (data.tenantScore <= 1) -1.0 else 0.0
                    indicatorResults.add(Triple("Inquilinos", 1.5, m))
                }
                if (sources.containsKey("lScore") || data.leverageScore > 0) {
                    val m = if (data.leverageScore >= 4) 1.0 else if (data.leverageScore <= 1) -1.0 else 0.0
                    indicatorResults.add(Triple("Alavancagem", 1.5, m))
                }
                if (hasProperty) {
                    if (isFilled("vac", data.vacancy)) { val m = if (data.vacancy < 0.10) 1.0 else if (data.vacancy > 0.15) -1.0 else 0.0; indicatorResults.add(Triple("Vacância", 1.0, m)) }
                    if (isFilled("walt", data.weightedLeaseTerm)) { val m = if (data.weightedLeaseTerm >= 4.0) 1.0 else if (data.weightedLeaseTerm < 2.0) -1.0 else 0.0; indicatorResults.add(Triple("WALT", 1.0, m)) }
                    if (isFilled("capRate", data.capRate)) { val m = if (data.capRate >= 0.07) 1.0 else if (data.capRate < 0.05) -1.0 else 0.0; indicatorResults.add(Triple("Cap Rate", 1.0, m)) }
                }
                if (isFilled("vol", data.avgDailyVolume)) {
                    val m = if (data.avgDailyVolume >= 1_000_000) 1.0 else if (data.avgDailyVolume < 100_000) -1.0 else 0.0
                    indicatorResults.add(Triple("Liquidez", 1.0, m))
                }
            }
            is AssetData.Etf -> {
                if (isFilled("aFee", data.adminFee)) { val m = if (data.adminFee <= 0.005) 1.0 else if (data.adminFee > 0.01) -1.0 else 0.0; indicatorResults.add(Triple("Taxa Adm", 6.0, m)) }
                if (isFilled("hold", data.numberOfHoldings.toDouble())) { val m = if (data.numberOfHoldings > 50) 1.0 else if (data.numberOfHoldings < 20) -1.0 else 0.0; indicatorResults.add(Triple("Diversificação", 4.0, m)) }
                if (isFilled("te", data.trackingError)) { val m = if (data.trackingError <= 0.005) 1.0 else if (data.trackingError > 0.02) -1.0 else 0.0; indicatorResults.add(Triple("Tracking Error", 1.5, m)) }
                if (isFilled("aum", data.aum)) { val m = if (data.aum >= 1_000_000_000) 1.0 else if (data.aum < 100_000_000) -1.0 else 0.0; indicatorResults.add(Triple("Patrimônio", 1.0, m)) }
                if (isFilled("vol", data.avgDailyVolume)) { val m = if (data.avgDailyVolume >= 1_000_000) 1.0 else if (data.avgDailyVolume < 100_000) -1.0 else 0.0; indicatorResults.add(Triple("Liquidez", 1.0, m)) }
            }
            is AssetData.Bdr -> {
                if (isFilled("dy", data.dividendYield)) { val m = if (data.dividendYield > 0.02) 1.0 else -1.0; indicatorResults.add(Triple("Dividendos", 5.0, m)) }
                val p = if (data.parity == "1:1") 1.0 else 0.0; indicatorResults.add(Triple("Paridade", 5.0, p))
                if (isFilled("vol", data.avgDailyVolume)) { val m = if (data.avgDailyVolume >= 1_000_000) 1.0 else if (data.avgDailyVolume < 100_000) -1.0 else 0.0; indicatorResults.add(Triple("Liquidez", 1.0, m)) }
            }
        }

        val totalWeight = indicatorResults.sumOf { it.second }
        val scoreMultiplier = if (totalWeight > 0) 5.0 / totalWeight else 0.0

        val prosList = mutableListOf<String>(); val consList = mutableListOf<String>(); val neutrosList = mutableListOf<String>()
        var netImpactAccumulator = 0.0

        indicatorResults.forEach { (label, weight, multiplier) ->
            val impact = weight * multiplier * scoreMultiplier
            netImpactAccumulator += impact
            val formatted = "${if(impact > 0) "+" else if(impact < 0) "" else "+"}${formatBR(impact)}: $label"
            when {
                multiplier > 0 -> prosList.add(formatted)
                multiplier < 0 -> consList.add(formatted)
                else -> neutrosList.add(formatted)
            }
        }

        val rawScore = (5.0 + netImpactAccumulator).coerceIn(0.0, 10.0)
        data.pros = prosList; data.cons = consList; data.neutros = neutrosList
        
        if (data.userScorePriority && data.userScore > 0) {
            return data.userScore
        }
        
        if (data.userScoreAverage && data.userScore > 0) {
            val scores = mutableListOf<Double>()
            scores.add(rawScore)
            if (data.userScore > 0) scores.add(data.userScore)
            if (data.marketScore > 0) scores.add(data.marketScore)
            return scores.average().coerceIn(0.0, 10.0)
        }

        return rawScore.coerceIn(0.0, 10.0)
    }

    fun getIntegrityWarnings(asset: AssetData): List<String> {
        val warnings = mutableListOf<String>()
        if (asset.currentPrice <= 0) warnings.add("Preço zero ou negativo")
        if (asset is AssetData.Stock) {
            if (asset.pvp <= 0) warnings.add("P/VP inválido")
            if (asset.roe <= 0) warnings.add("ROE zero ou negativo")
        }
        return warnings
    }

    fun recalculateAllScores(onComplete: (Int) -> Unit = {}) {
        _aiStatus.value = "Recalculando..."
        viewModelScope.launch {
            val list = db.getAllAssets()
            list.forEach { asset ->
                val sanitized = sanitizeAsset(asset)
                calculateScoreForAsset(sanitized)
                sanitized.lastUpdated = System.currentTimeMillis()
                db.saveAsset(sanitized) 
            }
            loadAllAssets()
            _aiStatus.value = "Pronto"
            onComplete(list.size)
        }
    }

    fun exportBackup(): String {
        val json = db.exportBackup()
        return json.ifBlank { "{}" }
    }
    fun importBackup(j: String, force: Boolean = false) { 
        viewModelScope.launch { 
            if (db.importBackup(j, force)) loadAllAssets() 
        } 
    }

    fun importB3File(bytes: ByteArray, onComplete: (B3ImportSummary) -> Unit) {
        viewModelScope.launch {
            val parseResult = B3Importer.parseB3FileResult(bytes)
            val items = parseResult.items
            if (items.isEmpty()) {
                onComplete(B3ImportSummary(0, emptyList(), emptyList(), emptyList(), items = emptyList(), errors = listOf("Nenhum ativo ou cota válida encontrada no arquivo da B3.")))
                return@launch
            }

            val updatedTickers = mutableListOf<String>()
            val newTickers = mutableListOf<String>()

            for (item in items) {
                val existing = db.getAsset(item.ticker)
                val updated = if (existing != null) {
                    updatedTickers.add(item.ticker)
                    val price = if (item.averagePrice > 0) item.averagePrice else existing.currentPrice
                    when (existing) {
                        is AssetData.Stock -> existing.copy(sharesCount = item.sharesCount, currentPrice = price, isInPortfolio = true)
                        is AssetData.Fii -> existing.copy(sharesCount = item.sharesCount, currentPrice = price, isInPortfolio = true)
                        is AssetData.Etf -> existing.copy(sharesCount = item.sharesCount, currentPrice = price, isInPortfolio = true)
                        is AssetData.Bdr -> existing.copy(sharesCount = item.sharesCount, currentPrice = price, isInPortfolio = true)
                    }
                } else {
                    newTickers.add(item.ticker)
                    when (item.assetType) {
                        "FII" -> AssetData.Fii(item.ticker, item.rawName.ifBlank { item.ticker }, item.averagePrice, sharesCount = item.sharesCount, isInPortfolio = true)
                        "ETF" -> AssetData.Etf(item.ticker, item.rawName.ifBlank { item.ticker }, item.averagePrice, sharesCount = item.sharesCount, isInPortfolio = true)
                        "BDR" -> AssetData.Bdr(item.ticker, item.rawName.ifBlank { item.ticker }, item.averagePrice, sharesCount = item.sharesCount, isInPortfolio = true)
                        else -> AssetData.Stock(item.ticker, item.rawName.ifBlank { item.ticker }, item.averagePrice, sharesCount = item.sharesCount, isInPortfolio = true)
                    }
                }
                db.saveAsset(updated)
                if (updated.currentPrice <= 0.0) {
                    lookupTicker(updated.ticker)
                }
            }

            loadAllAssets()

            val allExisting = db.getAllAssets()
            val importedTickerSet = items.map { it.ticker }.toSet()
            val orphanAssets = allExisting.filter { it.ticker !in importedTickerSet && it.isInPortfolio }.map { it.ticker }

            val errors = mutableListOf<String>()
            errors.addAll(parseResult.warnings)

            val calculatedSum = items.sumOf { it.sharesCount * it.averagePrice }
            val declared = parseResult.declaredTotal

            if (declared != null && declared > 0.0) {
                val diff = abs(calculatedSum - declared)
                if (diff > 2.0) {
                    errors.add("Divergência de montante detectada: A soma calculada dos ativos (R$ ${formatBR(calculatedSum)}) não coincide com o valor total informado na planilha da B3 (R$ ${formatBR(declared)}).")
                }
            }

            onComplete(
                B3ImportSummary(
                    totalProcessed = items.size,
                    updatedAssets = updatedTickers,
                    newAssets = newTickers,
                    orphanAssets = orphanAssets,
                    items = items,
                    declaredTotal = declared,
                    calculatedTotal = calculatedSum,
                    errors = errors
                )
            )
        }
    }

    fun deleteAssets(tickers: List<String>) {
        viewModelScope.launch {
            tickers.forEach { db.deleteAsset(it) }
            loadAllAssets()
        }
    }

    fun getTopOpportunities(): List<AssetData> {
        val all = _allAssets.value.filter { !it.isInert }
        return all.sortedByDescending { asset ->
            val score = calculateScoreForAsset(asset)
            val dy = when (asset) {
                is AssetData.Stock -> asset.dividendYield
                is AssetData.Fii -> asset.yield12m
                is AssetData.Etf -> 0.05
                is AssetData.Bdr -> asset.dividendYield
            }
            score * 0.7 + (dy * 10.0) * 0.3
        }.take(10)
    }

    fun getCurrentDate(): String {
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
    }
}
