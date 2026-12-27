package com.example.b3check

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI

class AndroidAiService : AiService {
    private val gson = Gson()

    override suspend fun ask(ticker: String, question: String, geminiKey: String, deepseekKey: String): String =
        withContext(Dispatchers.IO) {
            val prompt = buildPrompt(ticker, question)

            // 1. Tenta o Gemini (principal)
            val primary = askGemini(prompt, geminiKey)
            if (!isError(primary)) return@withContext primary

            // 2. Em caso de falha/sobrecarga, tenta a DeepSeek (fallback)
            if (deepseekKey.isBlank()) return@withContext primary
            val fallback = askDeepSeek(prompt, deepseekKey)
            if (isError(fallback)) primary else fallback
        }

    private fun buildPrompt(ticker: String, question: String): String =
        if (ticker == "GLOBAL") question else "Ativo: $ticker. Pergunta: $question. Responda de forma curta e objetiva."

    private fun isError(result: String): Boolean =
        result.isBlank() || result == "Sem resposta" || result.startsWith("Erro:")

    private fun askGemini(prompt: String, apiKey: String): String {
        return try {
            // Modelo Gemini 2.5 Flash
            val url = URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey").toURL()
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true

            val body = mapOf(
                "contents" to listOf(
                    mapOf("parts" to listOf(mapOf("text" to prompt)))
                )
            )
            connection.outputStream.use { it.write(gson.toJson(body).toByteArray()) }

            if (connection.responseCode == 200) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val jsonResponse = gson.fromJson(response, Map::class.java)
                val candidates = jsonResponse["candidates"] as? List<*>
                val firstCandidate = candidates?.firstOrNull() as? Map<*, *>
                val content = firstCandidate?.get("content") as? Map<*, *>
                val parts = content?.get("parts") as? List<*>
                val firstPart = parts?.firstOrNull() as? Map<*, *>
                firstPart?.get("text") as? String ?: "Sem resposta"
            } else {
                val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }
                "Erro: ${connection.responseCode}. Detalhes: $errorBody"
            }
        } catch (e: Exception) {
            "Erro: ${e.localizedMessage}"
        }
    }

    private fun askDeepSeek(prompt: String, apiKey: String): String {
        return try {
            val url = URI.create("https://api.deepseek.com/chat/completions").toURL()
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.doOutput = true

            val body = mapOf(
                "model" to "deepseek-chat",
                "messages" to listOf(
                    mapOf("role" to "user", "content" to prompt)
                ),
                "stream" to false
            )
            connection.outputStream.use { it.write(gson.toJson(body).toByteArray()) }

            if (connection.responseCode == 200) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val jsonResponse = gson.fromJson(response, Map::class.java)
                val choices = jsonResponse["choices"] as? List<*>
                val firstChoice = choices?.firstOrNull() as? Map<*, *>
                val message = firstChoice?.get("message") as? Map<*, *>
                message?.get("content") as? String ?: "Sem resposta"
            } else {
                val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }
                "Erro: ${connection.responseCode}. Detalhes: $errorBody"
            }
        } catch (e: Exception) {
            "Erro: ${e.localizedMessage}"
        }
    }
}

actual fun getAiService(): AiService = AndroidAiService()
