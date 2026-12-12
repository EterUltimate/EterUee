package com.eterultimate.eteruee.ai.provider.providers.google

import com.eterultimate.eteruee.ai.ui.MessageChunk
import com.eterultimate.eteruee.ai.ui.UIMessageChoice
import com.eterultimate.eteruee.ai.util.toHeaders
import kotlinx.serialization.json.contentOrNull
import okhttp3.sse.EventSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.core.TokenUsage
import com.eterultimate.eteruee.ai.provider.BuiltInTools
import com.eterultimate.eteruee.ai.provider.Modality
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.provider.providers.PartGroup
import com.eterultimate.eteruee.ai.provider.providers.groupPartsByToolBoundary
import com.eterultimate.eteruee.ai.registry.ModelRegistry
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessageAnnotation
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.util.configureReferHeaders
import com.eterultimate.eteruee.ai.util.configureSessionHeaders
import com.eterultimate.eteruee.ai.util.encodeBase64
import com.eterultimate.eteruee.ai.util.json
import com.eterultimate.eteruee.ai.util.logRequestBody
import com.eterultimate.eteruee.ai.util.logResponseContent
import com.eterultimate.eteruee.ai.util.mergeCustomBody
import com.eterultimate.eteruee.ai.util.parseErrorDetail
import com.eterultimate.eteruee.ai.util.stringSafe
import com.eterultimate.eteruee.common.http.await
import com.eterultimate.eteruee.common.http.jsonArrayOrNull
import com.eterultimate.eteruee.common.http.jsonObjectOrNull
import com.eterultimate.eteruee.common.http.jsonPrimitiveOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import kotlin.time.Clock

private fun JsonObject.stringOrNull(key: String) = this[key]?.jsonPrimitiveOrNull?.contentOrNull

private const val TAG = "InteractionsAPI"

// Vertex 上的 Interactions API 只开放 global 和 us/eu 多区域，不支持 us-central1 这类单区域
internal val VERTEX_INTERACTIONS_LOCATIONS = setOf("global", "us", "eu")

/**
 * Gemini API 走 `{baseUrl}/interactions`；
 * Vertex 走 `/v1/projects/{project}/locations/{location}/interactions`，us/eu 多区域使用各自的 rep 域名。
 */
internal fun ProviderSetting.Google.interactionsUrl(): String {
    if (!vertexAI) return "$baseUrl/interactions"
    val host = if (location == "global") "aiplatform.googleapis.com" else "aiplatform.$location.rep.googleapis.com"
    return "https://$host/v1/projects/$projectId/locations/$location/interactions"
}

/**
 * Gemini Interactions API (`POST /v1beta/interactions`)，也用于 Vertex AI 服务账号。
 *
 * 对话历史由客户端管理（分支、编辑、重新生成），因此始终使用无状态模式：`store=false`，
 * 每次请求在 `input` 中回传完整的 step 列表，而不是依赖 `previous_interaction_id`。
 *
 * 鉴权（API key 或服务账号 access token）由 [authorize] 注入。
 */
internal class InteractionsAPI(
    private val client: OkHttpClient,
    private val authorize: suspend (ProviderSetting.Google, Request) -> Request = { _, request -> request },
) {
    suspend fun generateText(
        providerSetting: ProviderSetting.Google,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): MessageChunk = withContext(Dispatchers.IO) {
        val requestBody = buildRequestBody(messages, params, stream = false)
        val request = buildRequest(providerSetting, params, requestBody)

        // await() waits for the response headers; reading the body can still block.
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Failed to get response: ${response.code} ${response.body.string()}")
            }
            val bodyJson = json.parseToJsonElement(response.body.string()).jsonObject
            parseInteraction(bodyJson, fallbackModel = params.model.modelId)
        }
    }

    fun streamText(
        providerSetting: ProviderSetting.Google,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<MessageChunk> = callbackFlow {
        val requestBody = buildRequestBody(messages, params, stream = true)
        val request = buildRequest(providerSetting, params, requestBody)

        logRequestBody(TAG, "streamText") { json.encodeToString(requestBody) }

        val steps = mutableMapOf<Int, JsonObject>()
        val arguments = mutableMapOf<Int, StringBuilder>()
        var responseId = ""

        fun emitStep(step: JsonObject, index: Int) {
            val chunk = parseInteraction(buildJsonObject {
                put("id", responseId)
                putJsonArray("steps") {
                    if (step.stringOrNull("type") == "function_call" && step["id"] == null) {
                        add(buildJsonObject {
                            step.forEach { (k, v) -> put(k, v) }
                            put("id", "$responseId:tool-$index")
                        })
                    } else add(step)
                }
            }, params.model.modelId)
            val message = chunk.choices.first().message ?: return
            if (message.parts.isNotEmpty() || message.annotations.isNotEmpty()) {
                trySend(chunk.copy(choices = listOf(UIMessageChoice(0, message, null, null))))
            }
        }

        fun finishStep(index: Int) {
            val step = steps.remove(index) ?: return
            val args = arguments.remove(index)?.toString()
            if (step.stringOrNull("type") == "function_call" && !args.isNullOrEmpty()) {
                emitStep(JsonObject(step + ("arguments" to json.parseToJsonElement(args))), index)
            } else if (step.stringOrNull("type") != "model_output") {
                emitStep(step, index)
            }
        }

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                logResponseContent(TAG) { "onEvent: $id/$type $data" }
                try {
                    if (data == "[DONE]") {
                        steps.keys.toList().forEach(::finishStep)
                        close()
                        return
                    }
                    val payload = json.parseToJsonElement(data).jsonObject
                    val interaction = payload["interaction"]?.jsonObjectOrNull
                    interaction?.stringOrNull("id")?.let { responseId = it }
                    val index = payload["index"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
                    when (payload.stringOrNull("event_type") ?: type ?: payload.stringOrNull("type")) {
                        "step.start" -> {
                            val step = payload["step"]?.jsonObjectOrNull ?: return
                            steps[index] = step
                            if (step.stringOrNull("type") == "model_output") emitStep(step, index)
                        }
                        "step.delta" -> {
                            val delta = payload["delta"]?.jsonObjectOrNull ?: return
                            when (delta.stringOrNull("type")) {
                                "text", "image" -> emitStep(buildJsonObject {
                                    put("type", "model_output")
                                    putJsonArray("content") { add(delta) }
                                }, index)
                                "text_annotation_delta" -> {
                                    val message = UIMessage(
                                        role = MessageRole.ASSISTANT,
                                        parts = emptyList(),
                                        annotations = delta["annotations"].toInteractionsAnnotations()
                                    )
                                    trySend(MessageChunk(responseId, params.model.modelId,
                                        listOf(UIMessageChoice(0, message, null, null))))
                                }
                                "thought_summary" -> {
                                    val content = delta["content"]?.jsonObjectOrNull ?: return
                                    val previous = steps[index]
                                    steps[index] = buildJsonObject {
                                        previous?.forEach { (k, v) -> put(k, v) }
                                        put("type", "thought")
                                        put("summary", JsonArray(previous?.get("summary")?.jsonArrayOrNull.orEmpty() + content))
                                    }
                                }
                                "thought_signature" -> {
                                    val step = steps[index] ?: buildJsonObject { put("type", "thought") }
                                    val signature = delta["signature"] ?: return
                                    steps[index] = JsonObject(step + ("signature" to signature))
                                }
                                "arguments_delta" -> arguments.getOrPut(index) { StringBuilder() }
                                    .append(delta.stringOrNull("arguments").orEmpty())
                                else -> steps[index] = JsonObject(steps[index].orEmpty() + delta)
                            }
                        }
                        "step.stop" -> finishStep(index)
                        "interaction.completed" -> {
                            steps.keys.toList().forEach(::finishStep)
                            trySend(MessageChunk(responseId, params.model.modelId, emptyList(),
                                parseInteractionsUsage(interaction?.get("usage")?.jsonObjectOrNull)))
                            close()
                        }
                        "error" -> throw payload.parseErrorDetail()
                    }
                } catch (e: Throwable) {
                    close(e)
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                var exception = t

                val bodyRaw = response?.body?.stringSafe()
                try {
                    if (!bodyRaw.isNullOrBlank()) {
                        exception = json.parseToJsonElement(bodyRaw).parseErrorDetail()
                    } else if (t == null && response != null) {
                        exception = Exception("Unknown error: ${response.code}")
                    }
                } catch (e: Throwable) {
                    logResponseContent(TAG) { "onFailure: failed to parse from $bodyRaw" }
                } finally {
                    close(exception ?: Exception("Stream failed"))
                }
            }

            override fun onClosed(eventSource: EventSource) {
                runCatching { steps.keys.toList().forEach(::finishStep) }.onFailure { close(it) }
                close()
            }
        }

        val eventSource = EventSources.createFactory(client).newEventSource(request, listener)

        awaitClose {
            eventSource.cancel()
        }
        // trySend 在缓冲满时会静默丢弃 delta，导致回复中间缺字 (#1295)，因此缓冲必须无界
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private suspend fun buildRequest(
        providerSetting: ProviderSetting.Google,
        params: TextGenerationParams,
        requestBody: JsonObject,
    ): Request {
        val url = providerSetting.interactionsUrl()
        val request = Request.Builder()
            .url(url)
            .headers(params.customHeaders.toHeaders())
            .configureSessionHeaders(url, params.sessionId)
            .post(json.encodeToString(requestBody).toRequestBody("application/json".toMediaType()))
            .configureReferHeaders(providerSetting.baseUrl)
            .build()
        return authorize(providerSetting, request)
    }

    internal fun buildRequestBody(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        stream: Boolean,
    ): JsonObject = buildJsonObject {
        put("model", params.model.modelId)
        put("stream", stream)
        put("store", false)

        val outputsImage = params.model.outputModalities.contains(Modality.IMAGE)

        val systemMessage = messages.firstOrNull { it.role == MessageRole.SYSTEM }
        if (systemMessage != null && !outputsImage) {
            put(
                "system_instruction",
                systemMessage.parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
            )
        }

        put("input", buildInput(messages))

        val generationConfig = buildJsonObject {
            if (params.temperature != null) put("temperature", params.temperature)
            if (params.topP != null) put("top_p", params.topP)
            if (params.maxTokens != null) put("max_output_tokens", params.maxTokens)
            if (params.model.abilities.contains(ModelAbility.REASONING)) {
                put("thinking_summaries", "auto")
                thinkingLevel(params)?.let { put("thinking_level", it) }
            }
        }
        if (generationConfig.isNotEmpty()) put("generation_config", generationConfig)

        if (outputsImage) {
            putJsonArray("response_format") {
                add(buildJsonObject { put("type", "text") })
                add(buildJsonObject { put("type", "image") })
            }
        }

        // Interactions API 的 tools 是扁平数组，函数工具和内置工具写在同一个 key 下
        val useFunctionTools =
            params.tools.isNotEmpty() && params.model.abilities.contains(ModelAbility.TOOL)
        val builtInTools = params.model.tools.mapNotNull { builtInTool ->
            when (builtInTool) {
                BuiltInTools.Search -> "google_search"
                BuiltInTools.UrlContext -> "url_context"
                else -> null
            }
        }
        if (useFunctionTools || builtInTools.isNotEmpty()) {
            putJsonArray("tools") {
                if (useFunctionTools) {
                    params.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", json.encodeToJsonElement(tool.parameters()))
                        })
                    }
                }
                builtInTools.forEach { type ->
                    add(buildJsonObject { put("type", type) })
                }
            }
        }

        // safety_settings 只在 Vertex 上可用，Gemini API 的 Interactions 会直接拒绝该参数
    }.mergeCustomBody(params.customBody)

    // Interactions API 只接受 thinking_level，没有 thinkingBudget
    private fun thinkingLevel(params: TextGenerationParams): String? = when (params.reasoningLevel) {
        ReasoningLevel.AUTO -> null
        ReasoningLevel.OFF -> {
            val supportsMinimal = ModelRegistry.GEMINI_3_SERIES.match(modelId = params.model.modelId) ||
                ModelRegistry.GEMINI_4.match(modelId = params.model.modelId)
            if (supportsMinimal) "minimal" else "low"
        }
        ReasoningLevel.LOW -> "low"
        ReasoningLevel.MEDIUM -> "medium"
        ReasoningLevel.HIGH -> "high"
        ReasoningLevel.XHIGH, ReasoningLevel.MAX -> "xhigh"
    }

    internal fun buildInput(messages: List<UIMessage>): JsonArray = buildJsonArray {
        messages
            .filter { it.role != MessageRole.SYSTEM && it.isValidToUpload() }
            .forEach { message ->
                if (message.role == MessageRole.ASSISTANT) {
                    addModelSteps(message)
                } else {
                    addUserStep(message)
                }
            }
    }

    private fun JsonArrayBuilder.addUserStep(message: UIMessage) {
        val content = message.parts.mapNotNull { it.toInteractionsContent() }
        if (content.isEmpty()) return
        add(buildJsonObject {
            put("type", "user_input")
            putJsonArray("content") { content.forEach { add(it) } }
        })
    }

    private fun JsonArrayBuilder.addModelSteps(message: UIMessage) {
        val contentBuffer = mutableListOf<JsonObject>()

        fun flushContent() {
            if (contentBuffer.isEmpty()) return
            val content = contentBuffer.toList()
            contentBuffer.clear()
            add(buildJsonObject {
                put("type", "model_output")
                putJsonArray("content") { content.forEach { add(it) } }
            })
        }

        for (group in groupPartsByToolBoundary(message.parts)) {
            when (group) {
                is PartGroup.Content -> group.parts.forEach { part ->
                    when (part) {
                        is UIMessagePart.Reasoning -> {
                            // 没有 Interactions 签名的思考来自其他协议，无法作为 thought step 回传
                            val signature = part.metadata?.stringOrNull("interactionsSignature")
                                ?: return@forEach
                            flushContent()
                            add(buildJsonObject {
                                put("type", "thought")
                                put("signature", signature)
                                if (part.reasoning.isNotEmpty()) {
                                    putJsonArray("summary") {
                                        add(buildJsonObject {
                                            put("type", "text")
                                            put("text", part.reasoning)
                                        })
                                    }
                                }
                            })
                        }

                        is UIMessagePart.Text -> {
                            val raw = part.metadata?.get("interactionsStep")?.jsonObjectOrNull
                            if (raw != null) {
                                flushContent()
                                add(raw)
                            } else part.toInteractionsContent()?.let { contentBuffer.add(it) }
                        }

                        is UIMessagePart.Image ->
                            part.toInteractionsContent()?.let { contentBuffer.add(it) }

                        else -> {}
                    }
                }

                is PartGroup.Tools -> {
                    flushContent()
                    // 同一批并发工具调用需先输出全部 function_call，再输出对应结果
                    group.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function_call")
                            put("id", tool.toolCallId)
                            put("name", tool.toolName)
                            put("arguments", tool.inputAsJson())
                            tool.metadata?.stringOrNull("interactionsSignature")?.let {
                                put("signature", it)
                            }
                        })
                    }
                    group.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function_result")
                            put("call_id", tool.toolCallId)
                            put("name", tool.toolName)
                            putJsonArray("result") {
                                val content = tool.output
                                    .filter { it is UIMessagePart.Text || it is UIMessagePart.Image }
                                    .mapNotNull { it.toInteractionsContent() }
                                if (content.isEmpty()) {
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", " ")
                                    })
                                } else {
                                    content.forEach { add(it) }
                                }
                            }
                        })
                    }
                }
            }
        }

        flushContent()
    }

    private fun UIMessagePart.toInteractionsContent(): JsonObject? = when (this) {
        is UIMessagePart.Text -> if (text.isEmpty()) {
            null
        } else {
            buildJsonObject {
                put("type", "text")
                put("text", text)
            }
        }

        is UIMessagePart.Image -> encodeBase64(false).getOrNull()?.let { encoded ->
            buildJsonObject {
                put("type", "image")
                if (encoded.base64.startsWith("http")) {
                    put("uri", encoded.base64)
                } else {
                    put("mime_type", encoded.mimeType)
                    // data URL 会原样返回，这里只取 base64 数据部分
                    put("data", encoded.base64.substringAfter(";base64,"))
                }
            }
        }

        is UIMessagePart.Video -> encodeBase64(false).getOrNull()?.let { base64Data ->
            buildJsonObject {
                put("type", "video")
                put("mime_type", "video/mp4")
                put("data", base64Data)
            }
        }

        is UIMessagePart.Audio -> encodeBase64(false).getOrNull()?.let { base64Data ->
            buildJsonObject {
                put("type", "audio")
                put("mime_type", "audio/mp3")
                put("data", base64Data)
            }
        }

        else -> null
    }

    internal fun parseInteraction(interaction: JsonObject, fallbackModel: String? = null): MessageChunk {
        val parts = mutableListOf<UIMessagePart>()
        val annotations = mutableListOf<UIMessageAnnotation>()

        interaction["steps"]?.jsonArrayOrNull.orEmpty().forEachIndexed { index, element ->
            val step = element.jsonObjectOrNull ?: return@forEachIndexed
            val type = step.stringOrNull("type") ?: return@forEachIndexed
            when {
                type == "thought" -> {
                    val now = Clock.System.now()
                    parts.add(
                        UIMessagePart.Reasoning(
                            reasoning = step["summary"]?.jsonArrayOrNull.orEmpty()
                                .mapNotNull { it.jsonObjectOrNull?.stringOrNull("text") }
                                .joinToString(""),
                            createdAt = now,
                            finishedAt = now,
                            metadata = interactionsSignatureMetadata(step.stringOrNull("signature")),
                        )
                    )
                }

                type == "model_output" -> step["content"]?.jsonArrayOrNull.orEmpty().forEach { item ->
                    val content = item.jsonObjectOrNull ?: return@forEach
                    when (content.stringOrNull("type")) {
                        "text" -> {
                            parts.add(UIMessagePart.Text(content.stringOrNull("text") ?: ""))
                            annotations.addAll(content["annotations"].toInteractionsAnnotations())
                        }

                        "image" -> content.stringOrNull("data")?.let { data ->
                            val mimeType = content.stringOrNull("mime_type") ?: "image/png"
                            parts.add(UIMessagePart.Image(url = "data:$mimeType;base64,$data"))
                        }
                    }
                }

                type == "function_call" -> parts.add(
                    UIMessagePart.Tool(
                        toolCallId = step.stringOrNull("id") ?: "${interaction.stringOrNull("id")}:tool-$index",
                        toolName = step.stringOrNull("name") ?: "",
                        input = step["arguments"]?.let(json::encodeToString) ?: "",
                        output = emptyList(),
                        metadata = interactionsSignatureMetadata(step.stringOrNull("signature")),
                    )
                )

                type.endsWith("_call") || type.endsWith("_result") -> {
                    // EterUee stores provider-only steps as opaque replay metadata.
                    parts.add(UIMessagePart.Text("", metadata = buildJsonObject { put("interactionsStep", step) }))
                }
            }
        }

        return MessageChunk(
            id = interaction.stringOrNull("id") ?: "",
            model = interaction.stringOrNull("model") ?: fallbackModel ?: "",
            choices = listOf(UIMessageChoice(0, null, UIMessage(
                role = MessageRole.ASSISTANT,
                parts = parts,
                annotations = annotations.distinct(),
            ), interaction.stringOrNull("status"))),
            usage = parseInteractionsUsage(interaction["usage"]?.jsonObjectOrNull),
        )
    }
}

internal fun interactionsSignatureMetadata(signature: String?): JsonObject? =
    signature?.takeIf { it.isNotEmpty() }?.let { buildJsonObject { put("interactionsSignature", it) } }

internal fun JsonElement?.toInteractionsAnnotations(): List<UIMessageAnnotation> =
    this?.jsonArrayOrNull.orEmpty().mapNotNull { element ->
        val annotation = element.jsonObjectOrNull ?: return@mapNotNull null
        if (annotation.stringOrNull("type") != "url_citation") return@mapNotNull null
        val url = annotation.stringOrNull("url") ?: return@mapNotNull null
        UIMessageAnnotation.UrlCitation(title = annotation.stringOrNull("title") ?: url, url = url)
    }

internal fun parseInteractionsUsage(usage: JsonObject?): TokenUsage? {
    if (usage == null) return null
    fun count(key: String) = usage[key]?.jsonPrimitiveOrNull?.intOrNull ?: 0
    return TokenUsage(
        promptTokens = count("total_input_tokens"),
        // total_output_tokens 不包含思考 token
        completionTokens = count("total_output_tokens") + count("total_thought_tokens"),
        totalTokens = count("total_tokens"),
        cachedTokens = count("total_cached_tokens"),
    )
}
