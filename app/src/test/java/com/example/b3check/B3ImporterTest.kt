package com.example.b3check

import org.junit.Assert.*
import org.junit.Test

class B3ImporterTest {

    @Test
    fun testParseCsvPosicaoCustodia() {
        val csvContent = """
            Produto;Tipo de Produto;Instituição;Quantidade;Preço Fechamento;Valor Atualizado
            PETR4 - PETROLEO BRASILEIRO S.A.;Ação;XP INVESTIMENTOS;100;35,50;3550,00
            VALE3 - VALE S.A.;Ação;XP INVESTIMENTOS;200;62,10;12420,00
            HGLG11 - CSHG LOGISTICA;FII;XP INVESTIMENTOS;50;160,00;8000,00
            BOVA11 - iShares IBOVESPA;ETF;XP INVESTIMENTOS;10;120,00;1200,00
            AAPL34 - Apple Inc;BDR;XP INVESTIMENTOS;30;45,00;1350,00
        """.trimIndent()

        val items = B3Importer.parseB3File(csvContent.toByteArray(Charsets.UTF_8))

        assertEquals(5, items.size)

        val petr4 = items.find { it.ticker == "PETR4" }
        assertNotNull(petr4)
        assertEquals(100.0, petr4!!.sharesCount, 0.001)
        assertEquals(35.50, petr4.averagePrice, 0.001)
        assertEquals("STOCK", petr4.assetType)

        val hglg11 = items.find { it.ticker == "HGLG11" }
        assertNotNull(hglg11)
        assertEquals(50.0, hglg11!!.sharesCount, 0.001)
        assertEquals("FII", hglg11.assetType)

        val bova11 = items.find { it.ticker == "BOVA11" }
        assertNotNull(bova11)
        assertEquals(10.0, bova11!!.sharesCount, 0.001)
        assertEquals("ETF", bova11.assetType)

        val aapl34 = items.find { it.ticker == "AAPL34" }
        assertNotNull(aapl34)
        assertEquals(30.0, aapl34!!.sharesCount, 0.001)
        assertEquals("BDR", aapl34.assetType)
    }

    @Test
    fun testAggregateDuplicateTickersAcrossBrokers() {
        val csvContent = """
            Código de Negociação;Quantidade;Preço Unitário
            PETR4;100;30,00
            PETR4;100;40,00
        """.trimIndent()

        val items = B3Importer.parseB3File(csvContent.toByteArray(Charsets.UTF_8))

        assertEquals(1, items.size)
        val petr = items[0]
        assertEquals("PETR4", petr.ticker)
        assertEquals(200.0, petr.sharesCount, 0.001)
        assertEquals(35.0, petr.averagePrice, 0.001)
    }

    @Test
    fun testExtractTickerAndClassify() {
        assertEquals("PETR4", B3Importer.extractTicker("PETR4F"))
        assertEquals("VALE3", B3Importer.extractTicker("VALE3"))
        assertEquals("MXRF11", B3Importer.extractTicker("MXRF11"))

        assertEquals("STOCK", B3Importer.classifyAsset("PETR4"))
        assertEquals("FII", B3Importer.classifyAsset("HGLG11"))
        assertEquals("ETF", B3Importer.classifyAsset("BOVA11"))
        assertEquals("BDR", B3Importer.classifyAsset("AAPL34"))
    }
}
