package dev.agente.phone

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** POST JSON com 4 tentativas em caso de 429/5xx. Sem dependências externas. */
private fun postJson(url: String, headers: Map<String, String>, body: ByteArray): JSONObject {
    var lastError = ""
    repeat(4) { attempt ->
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) return JSONObject(text)

            lastError = "API $code: ${text.take(300)}"
            // 429 / 5xx: tenta outra vez; os outros erros são definitivos
            if (code != 429 && code < 500) throw RuntimeException(lastError)
        } finally {
            conn.disconnect()
        }
        val rateLimited = lastError.startsWith("API 429")
        if (rateLimited) AgentService.log("Aviso: limite da API atingido, a esperar um pouco...")
        Thread.sleep(if (rateLimited) 12_000L * (attempt + 1) else 2000L * (attempt + 1))
    }
    throw RuntimeException(lastError)
}

/** Messages API da Anthropic (chaves sk-ant-...). */
object Claude {
    fun call(
        apiKey: String,
        model: String,
        system: String,
        tools: JSONArray,
        messages: JSONArray
    ): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1500)
            .put("system", system)
            .put("tools", tools)
            .put("messages", messages)
            .put("tool_choice", JSONObject().put("type", "auto"))
            .toString()
            .toByteArray(Charsets.UTF_8)
        return postJson(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"),
            body
        )
    }
}

/** APIs no formato chat/completions da OpenAI: xAI/Grok (xai-...), Groq (gsk_...) e NVIDIA (nvapi-...). */
object Grok {
    fun call(
        url: String,
        apiKey: String,
        model: String,
        tools: JSONArray,
        messages: JSONArray,
        parallel: Boolean,
        maxTokens: Int,
        extra: JSONObject?
    ): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("tools", tools)
            .put("tool_choice", "auto")
            .put("parallel_tool_calls", parallel)
            .put("max_tokens", maxTokens)
        if (extra != null) {
            for (k in extra.keys()) body.put(k, extra.get(k))
        }
        return postJson(
            url,
            mapOf("authorization" to "Bearer $apiKey"),
            body.toString().toByteArray(Charsets.UTF_8)
        )
    }
}
