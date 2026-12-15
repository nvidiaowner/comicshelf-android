package com.comicshelf.app.reader

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal data class LlmEndpoints(val chat: URI, val models: URI?) {
    companion object {
        fun parse(address: String): LlmEndpoints {
            val raw = address.trim()
            require(raw.isNotEmpty()) { "请填写 LLM 地址" }
            val uri = runCatching { URI(if ("://" in raw) raw else "http://$raw") }.getOrNull()
            require(
                uri != null && uri.scheme.lowercase() in setOf("http", "https") &&
                    uri.host != null && uri.userInfo == null && uri.fragment == null &&
                    (uri.port == -1 || uri.port in 1..65535)
            ) { "地址格式不正确，例如 http://电脑的局域网IP:4000/v1" }
            val path = uri.rawPath.trimEnd('/')
            val root = "${uri.scheme.lowercase()}://${uri.rawAuthority}"
            val base = when {
                path.isEmpty() -> "/v1"
                path.endsWith("/chat/completions") -> path.removeSuffix("/chat/completions")
                path.endsWith("/v1/models") -> path.removeSuffix("/models")
                path.endsWith("/v1") -> path
                // 允许旧配置的自定义聊天地址继续使用，不猜测模型列表路径。
                else -> return LlmEndpoints(uri, null)
            }
            val chat = if (path.endsWith("/chat/completions")) uri
                       else URI.create("$root$base/chat/completions")
            return LlmEndpoints(chat, URI.create("$root$base/models"))
        }
    }
}

internal object LlmGateway {
    fun models(address: String, key: String): List<String> {
        val endpoint = LlmEndpoints.parse(address).models
            ?: throw IllegalArgumentException("请填写网关根地址、/v1 或完整的聊天接口地址")
        val response = request(endpoint, key)
        val data = JSONObject(response).optJSONArray("data") ?: throw IOException("服务没有返回模型列表")
        return buildList {
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id").orEmpty()
                if (id.isNotBlank()) add(id)
            }
        }.distinct().sorted()
    }

    fun translate(address: String, key: String, model: String, prompt: String,
                  sources: List<String>, glossary: String): List<String> {
        val system = buildString {
            append(prompt.ifBlank {
                "You are a professional manga/comic translator. Translate each numbered " +
                    "Japanese text line into natural Simplified Chinese, keeping the line numbers. " +
                    "Keep onomatopoeia short. Answer with ONLY the numbered translated lines."
            })
            val terms = runCatching { JSONArray(glossary) }.getOrNull()
            if (terms != null && terms.length() > 0) {
                append("\nGlossary (apply when matching terms appear):")
                for (i in 0 until terms.length()) {
                    val term = terms.optJSONObject(i) ?: continue
                    append("\n").append(term.optString("src")).append(" => ").append(term.optString("dst"))
                }
            }
        }
        val body = JSONObject()
            .put("model", model.ifBlank { "gpt-4o-mini" })
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content",
                    sources.mapIndexed { i, source -> "${i + 1}. $source" }.joinToString("\n"))))
            .put("temperature", 0.1)
            .put("max_tokens", 2048)
        val raw = request(LlmEndpoints.parse(address).chat, key, body.toString())
        val content = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty()
        if (content.isBlank()) throw IOException("LLM 没有返回译文")
        val lines = MutableList(sources.size) { "?" }
        for (line in content.lineSequence()) {
            val sep = line.indexOf('.')
            if (sep !in 1..4) continue
            val number = line.substring(0, sep).trim().toIntOrNull() ?: continue
            if (number in 1..lines.size) lines[number - 1] = line.substring(sep + 1).trimStart().ifEmpty { "?" }
        }
        return lines
    }

    internal fun request(endpoint: URI, key: String, body: String? = null): String {
        val conn = endpoint.toURL().openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8000
            conn.readTimeout = if (body == null) 12000 else 60000
            conn.setRequestProperty("Accept", "application/json")
            if (key.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${key.trim()}")
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException(when (code) {
                401, 403 -> "网关拒绝访问，请检查 API Key 或模型权限（HTTP $code）"
                404 -> "找不到接口，请检查网关地址（HTTP 404）"
                429 -> "网关限流或额度不足（HTTP 429）"
                in 300..399 -> "网关返回跳转，请填写跳转后的 API 地址（HTTP $code）"
                else -> "网关返回 HTTP $code"
            })
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
