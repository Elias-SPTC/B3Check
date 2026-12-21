package com.example.b3check

interface AiService {
    suspend fun ask(ticker: String, question: String, geminiKey: String, deepseekKey: String): String
}

expect fun getAiService(): AiService
