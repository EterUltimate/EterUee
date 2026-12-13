package com.eterultimate.eteruee.ai.provider.providers.openai

import com.eterultimate.eteruee.ai.util.logRequestBody
import com.eterultimate.eteruee.ai.util.logResponseContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import com.eterultimate.eteruee.ai.core.InputSchema
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.core.TokenUsage
import com.eterultimate.eteruee.ai.provider.Modality
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.provider.providers.PartGroup
import com.eterultimate.eteruee.ai.provider.providers.groupPartsByToolBoundary
import com.eterultimate.eteruee.ai.registry.ModelRegistry
import com.eterultimate.eteruee.ai.ui.MessageChunk
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessageAnnotation
import com.eterultimate.eteruee.ai.ui.UIMessageChoice
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.util.KeyRoulette
import com.eterultimate.eteruee.ai.util.configureReferHeaders
import com.eterultimate.eteruee.ai.util.configureSessionHeaders
import com.eterultimate.eteruee.ai.util.encodeBase64
import com.eterultimate.eteruee.ai.util.json
import com.eterultimate.eteruee.ai.util.matchesHostOrSubdomain
import com.eterultimate.eteruee.ai.util.mergeCustomBody
import com.eterultimate.eteruee.ai.util.parseErrorDetail
import com.eterultimate.eteruee.ai.util.stringSafe
import com.eterultimate.eteruee.ai.util.toHeaders
import com.eterultimate.eteruee.common.http.await
import com.eterultimate.eteruee.common.http.jsonArrayOrNull
import com.eterultimate.eteruee.common.http.jsonObjectOrNull
import com.eterultimate.eteruee.common.http.jsonPrimitiveOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import kotlin.time.Clock

private const val TAG = "ChatCompletionsAPI"

class ChatCompletionsAPI(
    private val client: OkHttpClient,
    private val keyRoulette: KeyRoulette
) : OpenAIImpl {
    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): MessageChunk = withContext(Dispatchers.IO) {
        val requestBody =
            buildChatCompletionRequest(
                messages = messages,
                params = params,
                providerSetting = providerSetting
            )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}${providerSetting.chatCompletionsPath}")
            .headers(params.customHeaders.toHeaders())
            .post(json.encodeToString(requestBody).toRequestBody("application/json".toMediaType()))
            .addHeader("Authorization", "Bearer ${keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())}")
            .configureReferHeaders(providerSetting.baseUrl)
            .configureSessionHeaders(providerSetting.baseUrl, params.sessionId)
            .build()

        logRequestBody(TAG, "generateText") { json.encodeToString(requestBody) }

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            throw Exception("Failed to get response: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body?.string() ?: ""
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject

        // 从 JsonObject 中提取必要的信息
        val id = bodyJson["id"]?.jsonPrimitive?.contentOrNull ?: ""
        val model = bodyJson["model"]?.jsonPrimitive?.contentOrNull ?: ""
        val choice = bodyJson["choices"]?.jsonArray?.get(0)?.jsonObject ?: error("choices is null")

        val message = choice["message"]?.jsonObject ?: throw Exception("message is null")
        val finishReason = choice["finish_reason"]
            ?.jsonPrimitive
            ?.content
            ?: "unknown"
        val usage = parseTokenUsage(bodyJson["usage"] as? JsonObject)

        MessageChunk(
            id = id,
            model = model,
            choices = listOf(
                UIMessageChoice(
                    index = 0,
                    delta = null,
                    message = parseMessage(message, wrapImagesAsDataUri = true),
                    finishReason = finishReason
                )
            ),
            usage = usage
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<MessageChunk> = callbackFlow {
        val requestBody = buildChatCompletionRequest(
            messages = messages,
            params = params,
            providerSetting = providerSetting,
            stream = true,
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}${providerSetting.chatCompletionsPath}")
            .headers(params.customHeaders.toHeaders())
            .post(json.encodeToString(requestBody).toRequestBody("application/json".toMediaType()))
            .addHeader("Authorization", "Bearer ${keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())}")
            .addHeader("Content-Type", "application/json")
            .configureReferHeaders(providerSetting.baseUrl)
            .configureSessionHeaders(providerSetting.baseUrl, params.sessionId)
            .build()

        logRequestBody(TAG, "streamText") { json.encodeToString(requestBody) }


        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                if (data == "[DONE]") {
                    logResponseContent(TAG) { "[onEvent] (done) 结束流: $data" }
                    close()
                    return
                }
                logResponseContent(TAG) { "onEvent: $data" }
                data
                    .trim()
                    .split("\n")
                    .filter { it.isNotBlank() }
                    // 部分中转会在流中夹杂 `data: null` 之类的非对象行，直接跳过（rikkahub 240deb5fe, #2137）
                    .mapNotNull { json.parseToJsonElement(it).jsonObjectOrNull }
                    .forEach {
                        if (it["error"] != null) {
                            val error = it["error"]!!.parseErrorDetail()
                            throw error
                        }
                        val id = it["id"]?.jsonPrimitive?.contentOrNull ?: ""
                        val model = it["model"]?.jsonPrimitive?.contentOrNull ?: ""

                        val choices = it["choices"]?.jsonArray ?: JsonArray(emptyList())
                        val choiceList = buildList {
                            if (choices.isNotEmpty()) {
                                val choice = choices[0].jsonObject
                                val message =
                                    choice["delta"]?.jsonObject ?: choice["message"]?.jsonObject
                                    ?: throw Exception("delta/message is null")
                                val finishReason =
                                    choice["finish_reason"]?.jsonPrimitive?.contentOrNull
                                add(
                                    UIMessageChoice(
                                        index = 0,
                                        delta = parseMessage(message),
                                        message = null,
                                        finishReason = finishReason,
                                    )
                                )
                            }
                        }
                        val usage = parseTokenUsage(it["usage"] as? JsonObject)

                        val messageChunk = MessageChunk(
                            id = id,
                            model = model,
                            choices = choiceList,
                            usage = usage
                        )
                        trySend(messageChunk)
                    }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                var exception = t

                logResponseContent(TAG) { "[onFailure] 发生错误: ${t?.javaClass?.name} ${t?.message} / $response" }

                val bodyRaw = response?.body?.stringSafe()
                try {
                    if (!bodyRaw.isNullOrBlank()) {
                        val bodyElement = Json.parseToJsonElement(bodyRaw)
                        logResponseContent(TAG) { bodyElement.toString() }
                        exception = bodyElement.parseErrorDetail()
                        logResponseContent(TAG) { "onFailure: $exception" }
                    }
                } catch (e: Throwable) {
                    logResponseContent(TAG) { "onFailure: failed to parse from $bodyRaw" }
                    exception = e
                } finally {
                    close(exception)
                }
            }

            override fun onClosed(eventSource: EventSource) {
                close()
            }
        }

        val eventSource = EventSources.createFactory(client).newEventSource(request, listener)

        awaitClose {
            eventSource.cancel()
        }
        // trySend 在缓冲满时会静默丢弃 delta，导致回复中间缺字 (#1295)，因此缓冲必须无界
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    // GLM 5.3+ always reasons. A proxy may prefix the backend model with its organization.
    private val glmVersion = Regex("""^glm-(\d+)\.(\d+)(?:[-_].*)?$""", RegexOption.IGNORE_CASE)

    private fun lowHighMaxEffort(level: ReasoningLevel): String? = when (level) {
        ReasoningLevel.OFF, ReasoningLevel.AUTO -> null
        ReasoningLevel.LOW -> "low"
        ReasoningLevel.MAX -> "max"
        else -> "high"
    }

    private fun hasFixedGlmReasoning(modelId: String): Boolean {
        val match = glmVersion.matchEntire(modelId.substringAfterLast('/')) ?: return false
        val major = match.groupValues[1].toIntOrNull() ?: return false
        val minor = match.groupValues[2].toIntOrNull() ?: return false
        return major > 5 || major == 5 && minor >= 3
    }

    private fun buildChatCompletionRequest(
        messages: List<UIMessage>,
        params: TextGenerationParams,
        providerSetting: ProviderSetting.OpenAI,
        stream: Boolean = false,
    ): JsonObject {
        val host = providerSetting.baseUrl.toHttpUrl().host
        val moonshot = host.matchesHostOrSubdomain("api.moonshot.cn") || host.matchesHostOrSubdomain("api.moonshot.ai")
        // Mistral 的 Chat Completions 不接受 assistant 消息上的 reasoning_content 字段（422 extra_forbidden，
        // rikkahub#2271），官方 API 场景下不回传思考内容
        val allowReasoningField = !host.matchesHostOrSubdomain("mistral.ai")
        return buildJsonObject {
            put("model", params.model.modelId)
            val encoded = buildMessages(messages, allowReasoningField = allowReasoningField)
            put("messages", if (moonshot) encoded.withMoonshotPrefill(messages) else encoded)

            if (isModelAllowTemperature(params.model)) {
                if (params.temperature != null) put("temperature", params.temperature)
                if (params.topP != null) put("top_p", params.topP)
            }
            if (params.maxTokens != null) put("max_tokens", params.maxTokens)

            put("stream", stream)
            if (stream) {
                if (!host.matchesHostOrSubdomain("api.mistral.ai")) { // mistral 不支持 stream_options
                    put("stream_options", buildJsonObject {
                        put("include_usage", true)
                    })
                }
            }

            // OpenRouter 适配: 会话 ID 头 + 多模态参数
            val isOpenRouter = host.matchesHostOrSubdomain("openrouter.ai")
            if (isOpenRouter) {
                params.sessionId?.let { put("session_id", it) }
                if(params.model.outputModalities.contains(Modality.IMAGE)) {
                    put("modalities", buildJsonArray {
                        add("image")
                        add("text")
                    })
                } else if (host.matchesHostOrSubdomain("aihubmix.com")) {
                    put("modalities", buildJsonArray {
                        add("text")
                        add("image")
                    })
                }
            }

            if (params.model.abilities.contains(ModelAbility.REASONING)) {
                val level = params.reasoningLevel
                when {
                    host.matchesHostOrSubdomain("openrouter.ai") -> {
                        // https://openrouter.ai/docs/use-cases/reasoning-tokens
                        put("reasoning", buildJsonObject {
                            when (level) {
                                ReasoningLevel.OFF -> put("effort", "none")
                                ReasoningLevel.AUTO -> put("enabled", true)
                                else -> put("effort", level.effort)
                            }
                        })
                    }

                    host.matchesDashScopeHost() -> {
                        // 阿里云百炼
                        // https://help.aliyun.com/zh/model-studio/qwen-api-via-openai-chat-completions
                        if (level != ReasoningLevel.AUTO) {
                            put("reasoning_effort", level.effort)
                        }
                    }

                    host.matchesHostOrSubdomain("ark.cn-beijing.volces.com") -> {
                        // 豆包 (火山)
                        put("thinking", buildJsonObject {
                            put("type", if (!level.isEnabled) "disabled" else "enabled")
                        })
                    }

                    host.matchesHostOrSubdomain("api.mistral.ai") -> {
                        // Mistral 不支持
                    }

                    host.matchesHostOrSubdomain("chat.intern-ai.org.cn") -> {
                        // 书生
                        // https://internlm.intern-ai.org.cn/api/document?lang=zh
                        put("thinking_mode", level.isEnabled)
                    }

                    host.matchesHostOrSubdomain("api.siliconflow.cn") -> {
                        // https://docs.siliconflow.cn/cn/userguide/capabilities/reasoning#3-1-api-%E5%8F%82%E6%95%B0
                        val modelId = params.model.modelId
                        val siliconflowThinkingModels = setOf(
                            "Pro/moonshotai/Kimi-K2.5",
                            "Pro/zai-org/GLM-5",
                            "Pro/zai-org/GLM-5.1",
                            "Pro/zai-org/GLM-4.7",
                            "deepseek-ai/DeepSeek-V3.2",
                            "Pro/deepseek-ai/DeepSeek-V3.2",
                            "Qwen/Qwen3.5-397B-A17B",
                            "Qwen/Qwen3.5-122B-A10B",
                            "Qwen/Qwen3.5-35B-A3B",
                            "Qwen/Qwen3.5-27B",
                            "Qwen/Qwen3.5-9B",
                            "Qwen/Qwen3.5-4B",
                            "zai-org/GLM-4.6",
                            "Qwen/Qwen3-8B",
                            "Qwen/Qwen3-14B",
                            "Qwen/Qwen3-32B",
                            "Qwen/Qwen3-30B-A3B",
                            "tencent/Hunyuan-A13B-Instruct",
                            "zai-org/GLM-4.5V",
                            "deepseek-ai/DeepSeek-V3.1-Terminus",
                            "Pro/deepseek-ai/DeepSeek-V3.1-Terminus",
                        )
                        if (modelId in siliconflowThinkingModels) {
                            put("enable_thinking", level.isEnabled)
                        }
                    }

                    host.matchesHostOrSubdomain("aiping.cn") -> {
                        put("enable_thinking", level.isEnabled)
                    }

                    (host.matchesHostOrSubdomain("open.bigmodel.cn") || host.matchesHostOrSubdomain("api.z.ai")) &&
                        hasFixedGlmReasoning(params.model.modelId) -> {
                        lowHighMaxEffort(level)?.let { put("reasoning_effort", it) }
                    }

                    host.matchesHostOrSubdomain("open.bigmodel.cn") -> {
                        put("thinking", buildJsonObject {
                            put("type", if (!level.isEnabled) "disabled" else "enabled")
                        })
                    }

                    host.matchesHostOrSubdomain("api.xiaomimimo.com") || host.matchesHostOrSubdomain("token-plan-cn.xiaomimimo.com") -> {
                        // 小米 MiMo
                        // https://mimo.mi.com/docs/zh-CN/api/chat/openai-api
                        put("thinking", buildJsonObject {
                            put("type", if (!level.isEnabled) "disabled" else "enabled")
                        })
                    }

                    moonshot && (ModelRegistry.KIMI_K3.match(params.model.modelId) ||
                        ModelRegistry.KIMI_K3_ALIAS.match(params.model.modelId)) -> {
                        // K3 always reasons, and uses the same low/high/max effort values as GLM 5.3+.
                        lowHighMaxEffort(level)?.let { put("reasoning_effort", it) }
                    }

                    moonshot -> {
                        put("thinking", buildJsonObject {
                            put("type", if (!level.isEnabled) "disabled" else "enabled")
                            // K2.6 的 thinking.keep 默认为 null（忽略历史思考），思考开启时
                            // 需显式传 "all" 才是保留式思考；文档推荐与 enabled 搭配（#1586）
                            if (level.isEnabled && ModelRegistry.KIMI_K2_6.match(params.model.modelId)) {
                                put("keep", "all")
                            }
                        })
                    }

                    host.matchesHostOrSubdomain("api.deepseek.com") -> {
                        put("thinking", buildJsonObject {
                            put("type", if (!level.isEnabled) "disabled" else "enabled")
                        })
                        if (level.isEnabled && level != ReasoningLevel.AUTO) {
                            val effort = when (level) {
                                ReasoningLevel.MEDIUM, ReasoningLevel.HIGH -> "high"
                                ReasoningLevel.MAX -> "max"
                                else -> level.effort
                            }
                            put("reasoning_effort", effort)
                        }
                    }

                    host.matchesHostOrSubdomain("integrate.api.nvidia.com") -> {
                        if ("deepseek-v4" in params.model.modelId.lowercase()) {
                            if (level != ReasoningLevel.AUTO) {
                                val effort = when (level) {
                                    ReasoningLevel.XHIGH, ReasoningLevel.MAX -> "max"
                                    ReasoningLevel.OFF -> "none"
                                    else -> "high"
                                }
                                put("reasoning_effort", effort)
                            }
                        } else {
                            if (level != ReasoningLevel.AUTO) {
                                put("reasoning_effort", if (level.effort == "none") "low" else level.effort)
                            }
                        }
                    }

                    host.matchesHostOrSubdomain("opencode.ai") -> {
                        if (level != ReasoningLevel.AUTO) {
                            put("reasoning_effort", level.effort)
                        }
                    }

                    hasFixedGlmReasoning(params.model.modelId) -> {
                        lowHighMaxEffort(level)?.let { put("reasoning_effort", it) }
                    }

                    else -> {
                        if (level != ReasoningLevel.AUTO) {
                            put("reasoning_effort", level.effort)
                        }
                    }
                }
            }

            if (params.model.abilities.contains(ModelAbility.TOOL) && params.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    params.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put(
                                    "parameters",
                                    json.encodeToJsonElement(
                                        tool.parameters()
                                            ?: InputSchema.Obj(properties = JsonObject(emptyMap()))
                                    )
                                )
                            })
                        })
                    }
                }
            }
        }.mergeCustomBody(params.customBody)
    }

    /** Moonshot continues hidden reasoning only from reasoning_content, never from visible <think> text. */
    private fun JsonArray.withMoonshotPrefill(messages: List<UIMessage>): JsonArray {
        val last = lastOrNull() as? JsonObject ?: return this
        if (last["role"] != JsonPrimitive("assistant")) return this
        val source = messages.lastOrNull { it.isValidToUpload() } ?: return this
        if (source.role != MessageRole.ASSISTANT || source.isSynthetic) return this

        val prefill = last.toMutableMap()
        prefill["partial"] = JsonPrimitive(true)
        val text = (source.parts.singleOrNull() as? UIMessagePart.Text)?.text
        if (source.hiddenPrefill && text != null && last["content"] == JsonPrimitive(text)) {
            val prefix = "<think>"
            val suffix = "</think>"
            val trimmed = text.trimStart()
            if (trimmed.startsWith(prefix)) {
                val body = trimmed.substring(prefix.length)
                val end = body.indexOf(suffix)
                // Unclosed reasoning is continued verbatim, including any final spaces or newlines.
                val reasoning = if (end < 0) body.trimStart() else body.substring(0, end).trim()
                val content = if (end < 0) "" else body.substring(end + suffix.length).trimStart()
                if (reasoning.isEmpty() && content.isEmpty()) return JsonArray(dropLast(1))
                if (reasoning.isNotEmpty()) prefill["reasoning_content"] = JsonPrimitive(reasoning)
                prefill["content"] = JsonPrimitive(content)
            }
        }
        return JsonArray(dropLast(1) + JsonObject(prefill))
    }

    private fun isModelAllowTemperature(model: Model): Boolean {
        val isMoonshotRestricted = ModelRegistry.KIMI_K2_5.match(model.modelId) ||
                ModelRegistry.KIMI_K2_6.match(model.modelId) ||
                ModelRegistry.KIMI_K3.match(model.modelId) ||
                ModelRegistry.KIMI_K3_ALIAS.match(model.modelId)
        return !ModelRegistry.OPENAI_O_MODELS.match(model.modelId) &&
               !ModelRegistry.GPT_5.match(model.modelId) &&
               !isMoonshotRestricted
    }

    private fun buildMessages(messages: List<UIMessage>, allowReasoningField: Boolean = true) = buildJsonArray {
        val filteredMessages = messages.filter { it.isValidToUpload() }

        // Find the index of the last user message
        val lastUserIndex = filteredMessages.indexOfLast { it.role == MessageRole.USER }

        filteredMessages.forEachIndexed { index, message ->
            if (message.role == MessageRole.ASSISTANT) {
                val includeReasoning = index > lastUserIndex && allowReasoningField
                addAssistantMessages(message, includeReasoning = includeReasoning)
            } else {
                addNonAssistantMessage(message)
            }
        }
    }

    private fun JsonArrayBuilder.addAssistantMessages(message: UIMessage, includeReasoning: Boolean) {
        val groups = groupPartsByToolBoundary(message.parts)
        val contentBuffer = mutableListOf<UIMessagePart>()
        var reasoningPart: UIMessagePart.Reasoning? = null

        for (group in groups) {
            when (group) {
                is PartGroup.Content -> {
                    // 从当前 group 中提取 reasoning（保持顺序）
                    if (includeReasoning) {
                        group.parts.filterIsInstance<UIMessagePart.Reasoning>().firstOrNull()?.let {
                            reasoningPart = it
                        }
                    }
                    group.parts
                        .filter { it is UIMessagePart.Text || it is UIMessagePart.Image }
                        .forEach { contentBuffer.add(it) }
                }

                is PartGroup.Tools -> {
                    // 输出 assistant 消息（包含累积的内容 + tool_calls）
                    buildAssistantMessageJson(
                        contentParts = contentBuffer,
                        tools = group.tools,
                        reasoningPart = reasoningPart
                    )?.let { assistantMessage ->
                        add(assistantMessage)
                    }
                    contentBuffer.clear()
                    reasoningPart = null // 清空，下一个 group 可能有新的 reasoning

                    // 紧跟 tool 结果消息
                    group.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", tool.toolCallId)
                            put("content", tool.toToolResultContent())
                        })
                    }
                }
            }
        }

        // 输出剩余内容
        if (contentBuffer.isNotEmpty() || reasoningPart != null) {
            buildAssistantMessageJson(
                contentParts = contentBuffer,
                tools = emptyList(),
                reasoningPart = reasoningPart
            )?.let { assistantMessage ->
                add(assistantMessage)
            }
        }
    }

    private fun buildAssistantMessageJson(
        contentParts: List<UIMessagePart>,
        tools: List<UIMessagePart.Tool>,
        reasoningPart: UIMessagePart.Reasoning?
    ): JsonObject? {
        val hasUsableContent = contentParts.any { part ->
            when (part) {
                is UIMessagePart.Text -> part.text.isNotBlank()
                is UIMessagePart.Image -> part.url.isNotBlank()
                else -> false
            }
        }
        val hasReasoning = !reasoningPart?.reasoning.isNullOrBlank()
        if (!hasUsableContent && !hasReasoning && tools.isEmpty()) {
            return null
        }

        return buildJsonObject {
            put("role", "assistant")

            // reasoning_content
            if (hasReasoning) {
                put("reasoning_content", reasoningPart.reasoning)
            }

            // content
            if (contentParts.isEmpty()) {
                put("content", "")
            } else if (contentParts.size == 1 && contentParts[0] is UIMessagePart.Text) {
                put("content", (contentParts[0] as UIMessagePart.Text).text)
            } else {
                putJsonArray("content") {
                    contentParts.forEach { part ->
                        when (part) {
                            is UIMessagePart.Text -> {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", part.text)
                                })
                            }

                            is UIMessagePart.Image -> {
                                add(buildJsonObject {
                                    part.encodeBase64().onSuccess { encodedImage ->
                                        put("type", "image_url")
                                        put("image_url", buildJsonObject {
                                            put("url", encodedImage.base64)
                                        })
                                    }.onFailure {
                                        logResponseContent(TAG) { it.message.orEmpty() }
                                        put("type", "text")
                                        put("text", "")
                                    }
                                })
                            }

                            else -> {}
                        }
                    }
                }
            }

            // tool_calls
            if (tools.isNotEmpty()) {
                put("tool_calls", buildJsonArray {
                    tools.forEach { tool ->
                        add(buildJsonObject {
                            put("id", tool.toolCallId)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool.toolName)
                                // 使用 inputAsJson() 归一化，避免流式中断导致的残缺 JSON 被发送
                                put("arguments", tool.inputAsJson().toString())
                            })
                        })
                    }
                })
            }
        }
    }

    private fun JsonArrayBuilder.addNonAssistantMessage(message: UIMessage) {
        add(buildJsonObject {
            put("role", JsonPrimitive(message.role.name.lowercase()))

            if (message.parts.isOnlyTextPart()) {
                put("content", message.parts.filterIsInstance<UIMessagePart.Text>().first().text)
            } else {
                putJsonArray("content") {
                    message.parts.forEach { part ->
                        when (part) {
                            is UIMessagePart.Text -> {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", part.text)
                                })
                            }

                            is UIMessagePart.Image -> {
                                add(buildJsonObject {
                                    part.encodeBase64().onSuccess { encodedImage ->
                                        put("type", "image_url")
                                        put("image_url", buildJsonObject {
                                            put("url", encodedImage.base64)
                                        })
                                    }.onFailure {
                                        logResponseContent(TAG) { it.message.orEmpty() }
                                        put("type", "text")
                                        put("text", "")
                                    }
                                })
                            }

                            else -> {}
                        }
                    }
                }
            }
        })
    }

    private fun UIMessagePart.Tool.toToolResultContent(): JsonElement =
        if (output.none { it is UIMessagePart.Image || it is UIMessagePart.Video || it is UIMessagePart.Audio }) {
            JsonPrimitive(output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text })
        } else {
            buildJsonArray {
                output.forEach { part ->
                    when (part) {
                        is UIMessagePart.Text -> {
                            if (part.text.isNotBlank()) {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", part.text)
                                })
                            }
                        }

                        is UIMessagePart.Image -> {
                            add(buildJsonObject {
                                part.encodeBase64().onSuccess { encodedImage ->
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject {
                                        put("url", encodedImage.base64)
                                    })
                                }.onFailure {
                                    logResponseContent(TAG) { "encode tool result image failed: $it" }
                                    put("type", "text")
                                    put("text", "Error: Failed to encode image to base64")
                                }
                            })
                        }

                        is UIMessagePart.Video -> {
                            add(buildJsonObject {
                                part.encodeBase64().onSuccess { encodedVideo ->
                                    put("type", "video_url")
                                    put("video_url", buildJsonObject {
                                        put("url", encodedVideo)
                                    })
                                }.onFailure {
                                    logResponseContent(TAG) { "encode tool result video failed: $it" }
                                    put("type", "text")
                                    put("text", "Error: Failed to encode video to base64")
                                }
                            })
                        }

                        is UIMessagePart.Audio -> {
                            add(buildJsonObject {
                                part.encodeBase64().onSuccess { encodedAudio ->
                                    put("type", "audio_url")
                                    put("audio_url", buildJsonObject {
                                        put("url", encodedAudio)
                                    })
                                }.onFailure {
                                    logResponseContent(TAG) { "encode tool result audio failed: $it" }
                                    put("type", "text")
                                    put("text", "Error: Failed to encode audio to base64")
                                }
                            })
                        }

                        else -> {}
                    }
                }
            }
        }

    private fun parseMessage(jsonObject: JsonObject): UIMessage = parseMessage(
        jsonObject = jsonObject,
        wrapImagesAsDataUri = false
    )

    private fun parseMessage(jsonObject: JsonObject, wrapImagesAsDataUri: Boolean): UIMessage {
        val role = MessageRole.fromValueOrNull(jsonObject["role"]?.jsonPrimitiveOrNull?.contentOrNull)
            ?: MessageRole.ASSISTANT

        val parsedContent = parseChatCompletionsContent(jsonObject["content"])
        val content = parsedContent.text
        val reasoning = jsonObject["reasoning_content"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: jsonObject["reasoning"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: parsedContent.reasoning
        val toolCalls = jsonObject["tool_calls"] as? JsonArray ?: JsonArray(emptyList())
        val images = jsonObject["images"] as? JsonArray ?: JsonArray(emptyList())
        val multiModContent = jsonObject["multi_mod_content"] as? JsonArray ?: JsonArray(emptyList())

        return UIMessage(
            role = role,
            parts = buildList {
                if (!reasoning.isNullOrEmpty()) {
                    add(
                        UIMessagePart.Reasoning(
                            reasoning = reasoning,
                            createdAt = Clock.System.now(),
                            finishedAt = null
                        )
                    )
                }
                toolCalls.forEach { toolCalls ->
                    // 某些供应商会在流式响应中返回 null tool_calls 元素，跳过避免解码崩溃 (rikkahub 2.4.9)
                    val toolCallObject = toolCalls.jsonObjectOrNull ?: return@forEach
                    val type = toolCallObject["type"]?.jsonPrimitive?.contentOrNull
                    if (!type.isNullOrEmpty() && type != "function") error("tool call type not supported: $type")
                    val toolCallId = toolCallObject["id"]?.jsonPrimitive?.contentOrNull
                    val toolName =
                        toolCallObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                    val arguments =
                        toolCallObject["function"]?.jsonObject?.get("arguments")?.jsonPrimitive?.contentOrNull
                    add(
                        UIMessagePart.Tool(
                            toolCallId = toolCallId ?: "",
                            toolName = toolName ?: "",
                            input = arguments ?: "",
                            output = emptyList()
                        )
                    )
                }
                if (content.isNotEmpty()) add(UIMessagePart.Text(content))
                images.forEach { image ->
                    val imageObject = image.jsonObjectOrNull ?: return@forEach
                    val type = imageObject["type"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    if (type != "image_url") return@forEach
                    val url = imageObject["image_url"]?.jsonObjectOrNull?.get("url")?.jsonPrimitiveOrNull?.contentOrNull
                        ?: return@forEach
                    val parsedImage = parseImageContent(url, allowRawBase64 = false)
                    add(
                        UIMessagePart.Image(
                            url = parsedImage.toImageUrl(wrapImagesAsDataUri),
                            metadata = buildJsonObject {
                                put("mimeType", parsedImage.mimeType)
                            }
                        )
                    )
                }
                multiModContent.forEach { item ->
                    val obj = item.jsonObjectOrNull ?: return@forEach
                    val text = obj["text"]?.jsonPrimitiveOrNull?.contentOrNull
                    if (content.isEmpty() && !text.isNullOrEmpty()) {
                        add(UIMessagePart.Text(text))
                    }

                    val inlineData = (obj["inlineData"] ?: obj["inline_data"])?.jsonObjectOrNull
                    val data = inlineData?.get("data")?.jsonPrimitiveOrNull?.contentOrNull
                    val rawMime = (inlineData?.get("mimeType") ?: inlineData?.get("mime_type"))
                        ?.jsonPrimitiveOrNull?.contentOrNull
                    if (!data.isNullOrEmpty()) {
                        val parsedImage = parseImageContent(data, rawMime)
                        add(
                            UIMessagePart.Image(
                                url = parsedImage.toImageUrl(wrapImagesAsDataUri),
                                metadata = buildJsonObject {
                                    put("mimeType", parsedImage.mimeType)
                                }
                            )
                        )
                    }
                }
            },
            annotations = parseAnnotations(
                jsonArray = jsonObject["annotations"]?.jsonArrayOrNull ?: JsonArray(
                    emptyList()
                )
            ),
        )
    }

    private data class ParsedImageContent(
        val base64: String,
        val mimeType: String,
    ) {
        fun toImageUrl(wrapAsDataUri: Boolean): String {
            return if (wrapAsDataUri) "data:$mimeType;base64,$base64" else base64
        }
    }

    private fun parseImageContent(
        data: String,
        mime: String? = null,
        allowRawBase64: Boolean = true
    ): ParsedImageContent {
        if (data.startsWith("data:", ignoreCase = true)) {
            require(data.startsWith("data:image", ignoreCase = true)) {
                "Only data uri is supported"
            }
            val base64Marker = "base64,"
            val base64Index = data.indexOf(base64Marker, ignoreCase = true)
            require(base64Index >= 0) {
                "Only base64 data uri is supported"
            }
            val mimeType = data.substring("data:".length, base64Index).substringBefore(";")
            return ParsedImageContent(
                base64 = data.substring(base64Index + base64Marker.length),
                mimeType = normalizeImageMime(mimeType)
            )
        }
        require(allowRawBase64) {
            "Only data uri is supported"
        }
        return ParsedImageContent(
            base64 = data,
            mimeType = normalizeImageMime(mime)
        )
    }

    private fun normalizeImageMime(mime: String?): String {
        return when (val cleaned = mime?.trim()?.lowercase()) {
            null, "" -> "image/png"
            "jpg", "jpeg", "image/jpg", "image/jpeg" -> "image/jpeg"
            "png", "image/png" -> "image/png"
            "webp", "image/webp" -> "image/webp"
            "gif", "image/gif" -> "image/gif"
            "avif", "image/avif" -> "image/avif"
            "heic", "image/heic" -> "image/heic"
            "svg", "svg+xml", "image/svg", "image/svg+xml" -> "image/svg+xml"
            else -> if (cleaned.startsWith("image/")) cleaned else "image/png"
        }
    }

    private fun String.matchesDashScopeHost(): Boolean {
        return matchesHostOrSubdomain("dashscope.aliyuncs.com") ||
            matchesHostOrSubdomain("dashscope-intl.aliyuncs.com")
    }

    private fun parseAnnotations(jsonArray: JsonArray): List<UIMessageAnnotation> {
        return jsonArray.map { element ->
            val type =
                element.jsonObject["type"]?.jsonPrimitive?.contentOrNull ?: error("type is null")
            when (type) {
                "url_citation" -> {
                    UIMessageAnnotation.UrlCitation(
                        title = element.jsonObject["url_citation"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull
                            ?: "",
                        url = element.jsonObject["url_citation"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                            ?: "",
                    )
                }

                else -> error("unknown annotation type: $type")
            }
        }
    }

    private fun parseTokenUsage(jsonObject: JsonObject?): TokenUsage? {
        if (jsonObject == null) return null
        return TokenUsage(
            promptTokens = jsonObject["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            completionTokens = jsonObject["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            totalTokens = jsonObject["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            // 各 provider 汇报缓存命中的字段形状不统一，按方言兜底解析（#1576）：
            // OpenAI 嵌套 -> Moonshot 顶层 cached_tokens -> DeepSeek prompt_cache_hit_tokens
            cachedTokens = jsonObject["prompt_tokens_details"]?.jsonObjectOrNull?.get("cached_tokens")?.jsonPrimitive?.intOrNull
                ?: jsonObject["cached_tokens"]?.jsonPrimitive?.intOrNull
                ?: jsonObject["prompt_cache_hit_tokens"]?.jsonPrimitive?.intOrNull
                ?: 0
        )
    }

    private fun List<UIMessagePart>.isOnlyTextPart(): Boolean {
        val gonnaSend = filter { it is UIMessagePart.Text || it is UIMessagePart.Image }.size
        val texts = filter { it is UIMessagePart.Text }.size
        return gonnaSend == texts && texts == 1
    }
}
