package com.example.b3check

/**
 * Classificação centralizada dos tipos de ativo, usada tanto pela pontuação
 * (algoritmo) quanto pelas telas de edição/exibição, para garantir que apenas
 * métricas adequadas a cada segmento/setor sejam aplicadas e exibidas.
 */

enum class FiiSegment {
    TIJOLO,   // Fundos de tijolo: imóveis físicos (lajes, logística, shopping, hotéis, etc.)
    PAPEL,    // Fundos de papel: recebíveis imobiliários (CRIs)
    FOF,      // Fundos de fundos: investem em outros FIIs
    HIBRIDO,  // Fundos híbridos: mix de tijolo e papel
    FIAGRO    // Fundos do agronegócio (terras ou CRAs)
}

enum class StockKind {
    BANK,       // Bancos
    FINANCIAL,  // Seguradoras, holdings, serviços financeiros (não bancos)
    UTILITY,    // Utilidade pública (elétricas, saneamento, gás)
    COMMODITY,  // Commodities/cíclicos (mineração, siderurgia, papel, químicos, petróleo)
    GENERIC     // Demais setores
}

/**
 * Determina o segmento de um FII a partir do setor e subsetor.
 * O setor pode vir do editor ("Tijolo", "Papel", "Híbridos") ou de scrapers
 * genéricos ("FII", "Imobiliário"); o subsetor traz o detalhe ("Recebíveis
 * Imobiliários", "Fundos de Fundos (FOFs)", "Fiagros", etc.).
 */
fun classifyFii(sector: String, subSector: String): FiiSegment {
    val sec = sector.lowercase().trim()
    val sub = subSector.lowercase().trim()
    return when {
        sub.contains("fof") || sub.contains("fundo de fundo") -> FiiSegment.FOF
        sub.contains("fiagro") || sub.contains("agro") -> FiiSegment.FIAGRO
        sec.contains("hibrid") || sub.contains("hibrid") || sub.contains("geral") -> FiiSegment.HIBRIDO
        sec.contains("papel") || sub.contains("receb") || sub.contains("cri") ||
            sub.contains("papel") || sub.contains("titulo") || sub.contains("título") -> FiiSegment.PAPEL
        else -> FiiSegment.TIJOLO
    }
}

/**
 * Métricas patrimoniais (vacância, WALT, quantidade de imóveis, cap rate,
 * qualidade dos inquilinos) só fazem sentido para fundos de tijolo.
 */
fun fiiHasPropertyMetrics(segment: FiiSegment): Boolean = segment == FiiSegment.TIJOLO

/**
 * Determina o tipo de ação a partir do setor e subsetor.
 */
fun classifyStock(sector: String, subSector: String): StockKind {
    val sec = sector.lowercase().trim()
    val sub = subSector.lowercase().trim()

    // Bancos
    if (sub.contains("banco")) return StockKind.BANK

    // Instituições financeiras não bancárias (seguradoras, holdings, serviços financeiros)
    if (sub.contains("segurador") || sub.contains("holding") ||
        sub.contains("financeir") || sub.contains("corretora") ||
        (sec.contains("financeir") && !sub.contains("imovel") && !sub.contains("imóvel"))
    ) return StockKind.FINANCIAL

    // Utilidade pública
    if (sec.contains("utilidade") || sec.contains("pública") || sec.contains("publica") ||
        sub.contains("elétric") || sub.contains("eletric") || sub.contains("energia") ||
        sub.contains("saneamento") || sub.contains("gás") || sub.contains("gas")
    ) return StockKind.UTILITY

    // Commodities / cíclicos de materiais
    if (sec.contains("material") || sec.contains("básic") || sec.contains("basico") ||
        sec.contains("petroleo") || sec.contains("petróleo") || sec.contains("oleo") || sec.contains("óleo") ||
        sub.contains("minera") || sub.contains("siderurg") || sub.contains("metalurg") ||
        sub.contains("papel") || sub.contains("celulose") || sub.contains("químic") || sub.contains("quimic") ||
        sub.contains("biocombust")
    ) return StockKind.COMMODITY

    return StockKind.GENERIC
}

/** Se o setor de ação é uma instituição financeira (banco, seguradora, holding, serviços financeiros). */
fun isFinancialStock(kind: StockKind): Boolean = kind == StockKind.BANK || kind == StockKind.FINANCIAL
