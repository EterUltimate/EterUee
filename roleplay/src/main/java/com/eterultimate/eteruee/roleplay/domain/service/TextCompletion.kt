package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.sdk.AISDK
import com.eterultimate.eteruee.ai.sdk.StreamTextRequest
import com.eterultimate.eteruee.ai.sdk.TextChunk
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.util.KeyRoulette
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Only the host can resolve a configured endpoint. Presets and imported cards cannot provide one. */
interface CompletionProviderResolver {
    suspend fun completionProvider(model: Model): ProviderSetting.OpenAI
}

internal fun CompletionMode.body(request: StreamTextRequest): JsonObject {
    require(this != CompletionMode.CHAT)
    val prompt = buildString {
        for (message in request.messages) {
            append(message.role.name.lowercase()).append(": ")
            for (part in message.parts) {
                when (part) {
                    is UIMessagePart.Text -> append(part.text)
                    is UIMessagePart.Tool -> error("文本补全不支持工具调用，请切换为聊天补全")
                    else -> Unit
                }
            }
            appendLine()
        }
        append("assistant:")
    }
    return buildJsonObject {
        put("model", request.model.modelId)
        put("prompt", prompt)
        put("stream", true)
        fun JsonObjectBuilder.sampling() {
            request.temperature?.let { put("temperature", it) }
            request.topP?.let { put("top_p", it) }
            putJsonArray("stop") { add("\nuser:"); add("\nsystem:") }
        }
        when (this@body) {
            CompletionMode.OLLAMA -> {
                put("raw", true)
                putJsonObject("options") {
                    sampling()
                    request.maxTokens?.let { put("num_predict", it) }
                }
            }
            else -> {
                sampling()
                val key = if (this@body == CompletionMode.LLAMA_CPP) "n_predict" else "max_tokens"
                request.maxTokens?.let { put(key, it) }
            }
        }
    }
}

internal fun CompletionMode.endpoint(base: String, status: Boolean = false): HttpUrl {
    require(this != CompletionMode.CHAT)
    val url = base.trim().toHttpUrl()
    require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
        "请使用不含凭据和查询参数的服务器地址"
    }
    val root = url.encodedPath.trimEnd('/').removeSuffix("/v1")
    val suffix = if (status) when (this) {
        CompletionMode.OLLAMA -> "/api/tags"
        CompletionMode.TABBY -> "/v1/model/list"
        CompletionMode.HUGGINGFACE -> "/info"
        else -> "/v1/models"
    } else when (this) {
        CompletionMode.OLLAMA -> "/api/generate"
        CompletionMode.LLAMA_CPP -> "/completion"
        else -> "/v1/completions"
    }
    return url.newBuilder().encodedPath(root + suffix).build()
}

/** Read only complete SSE records or complete Ollama NDJSON lines. */
internal class CompletionDecoder(private val mode: CompletionMode) {
    private val pending = StringBuilder()
    var finished = false
        private set

    fun accept(line: String): String? {
        if (finished) return null
        if (mode == CompletionMode.OLLAMA) return line.takeIf { it.isNotBlank() }?.let(::decode)
        if (line.startsWith("data:")) {
            if (pending.isNotEmpty()) pending.append('\n')
            pending.append(line.substring(5).trimStart())
            require(pending.length <= 4 * 1024 * 1024) { "文本补全事件过大" }
        } else if (line.isEmpty() && pending.isNotEmpty()) {
            val record = pending.toString()
            pending.clear()
            return decode(record)
        }
        return null
    }

    private fun decode(record: String): String? {
        if (record.trim() == "[DONE]") {
            finished = true
            return null
        }
        val root = runCatching { Json.parseToJsonElement(record).jsonObject }.getOrNull()
            ?: error("文本补全服务返回了无效数据")
        check(root["error"] == null || root["error"] == JsonNull) { "文本补全服务返回错误" }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        finished = (root["done"] as? JsonPrimitive)?.booleanOrNull == true ||
            (root["stop"] as? JsonPrimitive)?.booleanOrNull == true ||
            (choice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull?.isNotEmpty() == true
        return ((choice?.get("text") ?: root["content"] ?: root["response"]) as? JsonPrimitive)?.contentOrNull
    }
}

object TextCompletion {
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .retryOnConnectionFailure(false)
            .build()
    }

    private suspend fun request(sdk: AISDK, model: Model, mode: CompletionMode, status: Boolean): Request.Builder {
        val resolver = sdk as? CompletionProviderResolver ?: error("此设备不支持文本补全")
        val provider = resolver.completionProvider(model)
        val builder = Request.Builder().url(mode.endpoint(provider.baseUrl, status))
        if (mode != CompletionMode.OLLAMA && provider.apiKey.isNotBlank()) {
            val key = KeyRoulette.default().next(provider.apiKey, provider.id.toString())
            builder.header("Authorization", "Bearer $key")
            if (mode == CompletionMode.TABBY || mode == CompletionMode.APHRODITE) builder.header("X-API-Key", key)
        }
        return builder
    }

    suspend fun checkConnection(sdk: AISDK, model: Model, mode: CompletionMode) = withContext(Dispatchers.IO) {
        val call = client.newCall(request(sdk, model, mode, true).get().build())
        call.timeout().timeout(15, TimeUnit.SECONDS)
        call.execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val json = response.peekBody(2L * 1024 * 1024).string()
            val result = runCatching { Json.parseToJsonElement(json) }.getOrNull()
            check(result is JsonArray || result is JsonObject && "error" !in result) { "无法读取模型信息" }
        }
    }

    fun stream(sdk: AISDK, assembled: RoleplayRequest): Flow<TextChunk> = channelFlow {
        val mode = assembled.completionMode
        val input = assembled.request
        val decoder = CompletionDecoder(mode)
        val body = mode.body(input).toString().toRequestBody("application/json".toMediaType())
        val call = client.newCall(request(sdk, input.model, mode, false).post(body).build())
        launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    check(response.isSuccessful) { "文本补全失败 · HTTP ${response.code}" }
                    val source = response.body.source()
                    while (!decoder.finished && !source.exhausted()) {
                        val line = source.readUtf8LineStrict(4L * 1024 * 1024)
                        decoder.accept(line)?.takeIf { it.isNotEmpty() }?.let { send(TextChunk.TextDelta(it)) }
                    }
                    check(decoder.finished) { "文本补全连接提前断开" }
                    send(TextChunk.Finish)
                }
                close()
            } catch (error: Exception) {
                close(error)
            }
        }
        awaitClose { call.cancel() }
    }
}
