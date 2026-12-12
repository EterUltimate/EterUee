package com.eterultimate.eteruee.ai.provider.providers

import android.content.Context
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.provider.providers.chatgpt.ChatGPTAccount
import com.eterultimate.eteruee.ai.ui.UIMessageChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import com.eterultimate.eteruee.ai.provider.BalanceQueryMethod
import com.eterultimate.eteruee.ai.provider.EmbeddingGenerationParams
import com.eterultimate.eteruee.ai.provider.EmbeddingGenerationResult
import com.eterultimate.eteruee.ai.provider.ImageEditParams
import com.eterultimate.eteruee.ai.provider.ImageGenerationParams
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.Provider
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.provider.VideoGenerationParams
import com.eterultimate.eteruee.ai.provider.providers.openai.ChatCompletionsAPI
import com.eterultimate.eteruee.ai.provider.providers.openai.ResponseAPI
import com.eterultimate.eteruee.ai.ui.ImageAspectRatio
import com.eterultimate.eteruee.ai.ui.ImageGenerationItem
import com.eterultimate.eteruee.ai.ui.ImageGenerationResult
import com.eterultimate.eteruee.ai.ui.MessageChunk
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.VideoGenerationItem
import com.eterultimate.eteruee.ai.ui.VideoGenerationResult
import com.eterultimate.eteruee.ai.util.KeyRoulette
import com.eterultimate.eteruee.ai.util.configureReferHeaders
import com.eterultimate.eteruee.ai.util.json
import com.eterultimate.eteruee.ai.util.mergeCustomBody
import com.eterultimate.eteruee.ai.util.toHeaders
import com.eterultimate.eteruee.common.http.await
import com.eterultimate.eteruee.common.http.getByKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class OpenAIProvider(
    private val client: OkHttpClient,
    context: Context? = null
) : Provider<ProviderSetting.OpenAI> {
    private val keyRoulette = if (context != null) KeyRoulette.lru(context) else KeyRoulette.default()

    private val chatCompletionsAPI = ChatCompletionsAPI(client = client, keyRoulette = keyRoulette)
    private val account = context?.let { ChatGPTAccount(it, client) }
    private val responseAPI = ResponseAPI(client = client, keyRoulette = keyRoulette, account = account)


    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> =
        withContext(Dispatchers.IO) {
            if (providerSetting.useChatGptAccount) return@withContext requireNotNull(account).models(providerSetting)
            val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())
            val request = Request.Builder()
                .url("${providerSetting.baseUrl}/models")
                .addHeader("Authorization", "Bearer $key")
                .get()
                .build()

            val response = client.newCall(request).await()
            if (!response.isSuccessful) {
                error("Failed to get models: ${response.code} ${response.body?.string()}")
            }

            val bodyStr = response.body?.string() ?: ""
            val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
            val data = bodyJson["data"]?.jsonArray ?: return@withContext emptyList()

            data.mapNotNull { modelJson ->
                val modelObj = modelJson.jsonObject
                val id = modelObj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null

                Model(
                    modelId = id,
                    displayName = id,
                )
            }
        }

    override suspend fun getBalance(providerSetting: ProviderSetting.OpenAI): String = withContext(Dispatchers.IO) {
        val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())
        val url = if (providerSetting.balanceOption.apiPath.startsWith("http")) {
            providerSetting.balanceOption.apiPath
        } else {
            "${providerSetting.baseUrl}${providerSetting.balanceOption.apiPath}"
        }
        // 自定义余额查询支持 POST + JSON 请求体，body 里的 {{apiKey}}/{{baseUrl}} 按同一 key 渲染 (rikkahub 6328f4a8d)
        val renderTemplate: (String) -> String = { template ->
            template.replace("{{apiKey}}", key).replace("{{baseUrl}}", providerSetting.baseUrl)
        }
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $key")
            .apply {
                when (providerSetting.balanceOption.method) {
                    BalanceQueryMethod.GET -> get()
                    BalanceQueryMethod.POST -> post(
                        renderTemplate(providerSetting.balanceOption.body)
                            .toRequestBody("application/json".toMediaType())
                    )
                }
            }
            .build()
        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to get balance: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body.string()
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
        val value = bodyJson.getByKey(providerSetting.balanceOption.resultPath)
        val digitalValue = value.toDoubleOrNull()
        if(digitalValue != null) {
            "%.2f".format(java.util.Locale.ROOT, digitalValue)
        } else {
            value
        }
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): Flow<MessageChunk> = if (providerSetting.useResponseApi || providerSetting.useChatGptAccount) {
        responseAPI.streamText(
            providerSetting = providerSetting,
            messages = messages,
            params = params
        )
    } else {
        chatCompletionsAPI.streamText(
            providerSetting = providerSetting,
            messages = messages,
            params = params
        )
    }

    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): MessageChunk = if (providerSetting.useChatGptAccount) {
        var result = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList(), modelId = params.model.id)
        var last: MessageChunk? = null
        responseAPI.streamText(providerSetting, messages, params).collect { chunk ->
            result += chunk
            last = chunk
        }
        MessageChunk(
            id = last?.id.orEmpty(),
            model = params.model.modelId,
            choices = listOf(UIMessageChoice(0, null, result, last?.choices?.firstOrNull()?.finishReason)),
            usage = result.usage ?: last?.usage
        )
    } else if (providerSetting.useResponseApi) {
        responseAPI.generateText(
            providerSetting = providerSetting,
            messages = messages,
            params = params
        )
    } else {
        chatCompletionsAPI.generateText(
            providerSetting = providerSetting,
            messages = messages,
            params = params
        )
    }

    override suspend fun generateEmbedding(
        providerSetting: ProviderSetting.OpenAI,
        params: EmbeddingGenerationParams
    ): EmbeddingGenerationResult = withContext(Dispatchers.IO) {
        require(params.input.isNotEmpty()) { "Embedding input cannot be empty" }

        val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())
        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                if (params.input.size == 1) {
                    put("input", params.input.first())
                } else {
                    putJsonArray("input") {
                        params.input.forEach { add(JsonPrimitive(it)) }
                    }
                }
                params.dimensions?.let { put("dimensions", it) }
            }.mergeCustomBody(params.customBody)
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/embeddings")
            .headers(params.customHeaders.toHeaders())
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to generate embedding: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body?.string() ?: ""
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
        val data = bodyJson["data"]?.jsonArray ?: error("No data in response")
        val model = bodyJson["model"]?.jsonPrimitive?.contentOrNull ?: params.model.modelId

        val embeddings = data.map { embeddingJson ->
            val embeddingArray = embeddingJson.jsonObject["embedding"]?.jsonArray
                ?: error("No embedding in response")
            embeddingArray.map { it.jsonPrimitive.content.toFloat() }
        }

        EmbeddingGenerationResult(
            model = model,
            embeddings = embeddings
        )
    }

    override suspend fun generateImage(
        providerSetting: ProviderSetting,
        params: ImageGenerationParams
    ): ImageGenerationResult = withContext(Dispatchers.IO) {
        require(providerSetting is ProviderSetting.OpenAI) {
            "Expected OpenAI provider setting"
        }

        val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())

        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                put("prompt", params.prompt)
                put("n", params.numOfImages)
                // Grok 生图接口不支持 size 参数，传入会导致 400 (rikkahub#1602)
                // 只匹配 x.ai 本身及其子域名，避免 "xxx-max.ai" 之类的中转域名被误判 (rikkahub 4e4bfa62b)
                val host = providerSetting.baseUrl.toHttpUrlOrNull()?.host?.lowercase()
                val isGrok = host == "x.ai" || host?.endsWith(".x.ai") == true ||
                    params.model.modelId.contains("grok", ignoreCase = true)
                if (!isGrok) {
                    put(
                        "size", when (params.aspectRatio) {
                            ImageAspectRatio.SQUARE -> "1024x1024"
                            ImageAspectRatio.LANDSCAPE -> "1536x1024"
                            ImageAspectRatio.PORTRAIT -> "1024x1536"
                        }
                    )
                }
            }.mergeCustomBody(params.customBody)
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/generations")
            .headers(params.customHeaders.toHeaders())
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to generate image: ${response.code} ${response.body?.string()}")
        }

        ImageGenerationResult(items = parseImageResponse(response.body.string()))
    }

    override suspend fun editImage(
        providerSetting: ProviderSetting,
        params: ImageEditParams
    ): ImageGenerationResult = withContext(Dispatchers.IO) {
        require(providerSetting is ProviderSetting.OpenAI) {
            "Expected OpenAI provider setting"
        }
        require(params.images.isNotEmpty()) {
            "At least one image is required"
        }

        val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())

        // OpenRouter 没有 /images/edits，参考图通过图像生成接口的 input_references 传入 (rikkahub 85af5b910)
        if (providerSetting.baseUrl.toHttpUrlOrNull()?.host?.lowercase() == "openrouter.ai") {
            return@withContext ImageGenerationResult(
                items = editImageWithInputReferences(providerSetting, params, key)
            )
        }

        val bodyBuilder = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("model", params.model.modelId)
            .addFormDataPart("prompt", params.prompt)
            .addFormDataPart("n", params.numOfImages.toString())
            .addFormDataPart(
                "size", when (params.aspectRatio) {
                    ImageAspectRatio.SQUARE -> "1024x1024"
                    ImageAspectRatio.LANDSCAPE -> "1536x1024"
                    ImageAspectRatio.PORTRAIT -> "1024x1536"
                }
            )

        val imageFieldName = if (params.images.size == 1) "image" else "image[]"
        params.images.forEach { path ->
            val imageFile = File(path)
            require(imageFile.exists()) {
                "Image file does not exist: $path"
            }
            require(imageFile.extension.lowercase() in SUPPORTED_EDIT_IMAGE_EXTENSIONS) {
                "Unsupported image file type for OpenAI edit: ${imageFile.extension}"
            }
            bodyBuilder.addFormDataPart(
                imageFieldName,
                imageFile.name,
                imageFile.readBytes().toRequestBody(imageFile.imageMediaType().toMediaType())
            )
        }

        params.customBody.forEach { customBody ->
            val value = when (val element = customBody.value) {
                is JsonPrimitive -> element.contentOrNull ?: element.toString()
                else -> element.toString()
            }
            bodyBuilder.addFormDataPart(customBody.key, value)
        }

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/edits")
            .headers(params.customHeaders.toHeaders())
            .addHeader("Authorization", "Bearer $key")
            .post(bodyBuilder.build())
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to edit image: ${response.code} ${response.body?.string()}")
        }

        ImageGenerationResult(items = parseImageResponse(response.body.string()))
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun editImageWithInputReferences(
        providerSetting: ProviderSetting.OpenAI,
        params: ImageEditParams,
        key: String,
    ): List<ImageGenerationItem> = withContext(Dispatchers.IO) {
        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                put("prompt", params.prompt)
                put("n", params.numOfImages)
                put(
                    "size", when (params.aspectRatio) {
                        ImageAspectRatio.SQUARE -> "1024x1024"
                        ImageAspectRatio.LANDSCAPE -> "1536x1024"
                        ImageAspectRatio.PORTRAIT -> "1024x1536"
                    }
                )
                putJsonArray("input_references") {
                    var totalBytes = 0L
                    params.images.forEach { path ->
                        val imageFile = File(path)
                        require(imageFile.exists()) {
                            "Image file does not exist: $path"
                        }
                        require(imageFile.extension.lowercase() in SUPPORTED_EDIT_IMAGE_EXTENSIONS) {
                            "Unsupported image file type for OpenAI edit: ${imageFile.extension}"
                        }
                        val bytes = imageFile.readBytes()
                        totalBytes += bytes.size
                        // base64 前限制参考图总量，避免多份全量拷贝（原文/字节/base64/JSON）撑爆堆内存
                        require(totalBytes <= MAX_INPUT_REFERENCE_BYTES) {
                            "Total reference image size exceeds ${MAX_INPUT_REFERENCE_BYTES / (1024 * 1024)}MB"
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put(
                                    "url",
                                    "data:${imageFile.imageMediaType()};base64,${Base64.encode(bytes)}"
                                )
                            }
                        }
                    }
                }
            }
                .mergeCustomBody(params.customBody)
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/generations")
            .headers(params.customHeaders.toHeaders())
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to edit image: ${response.code} ${response.body?.string()}")
        }
        parseImageResponse(response.body.string())
    }

    override suspend fun generateVideo(
        providerSetting: ProviderSetting,
        params: VideoGenerationParams
    ): VideoGenerationResult = withContext(Dispatchers.IO) {
        require(providerSetting is ProviderSetting.OpenAI) {
            "Expected OpenAI provider setting"
        }

        val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())

        val contentArray = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", params.prompt)
            })
            params.referenceImages.forEach { ref ->
                add(buildJsonObject {
                    put("type", "image_url")
                    put("url", ref.url)
                    ref.role?.let { put("role", it) }
                })
            }
        }

        val requestBodyObj = buildJsonObject {
            put("model", params.model.modelId)
            put("content", contentArray)
        }

        val parametersObj = buildJsonObject {
            put("generateAudio", params.generateAudio)
            put("durationSeconds", params.durationSeconds)
            put("aspectRatio", params.aspectRatio)
            put("resolution", params.resolution)
            params.seed?.let { put("seed", it) }
            params.negativePrompt?.let { put("negativePrompt", it) }
        }

        val finalBody = buildJsonObject {
            requestBodyObj.forEach { (k, v) -> put(k, v) }
            put("parameters", parametersObj)
        }.mergeCustomBody(params.customBody)

        val submitBody = json.encodeToString(finalBody)

        val submitRequest = Request.Builder()
            .url("${providerSetting.baseUrl}/contents/generations/tasks")
            .headers(params.customHeaders.toHeaders())
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(submitBody.toRequestBody("application/json".toMediaType()))
            .build()

        val submitResponse = client.newCall(submitRequest).await()
        if (!submitResponse.isSuccessful) {
            error("Failed to submit video generation task: ${submitResponse.code} ${submitResponse.body?.string()}")
        }

        val submitBodyStr = submitResponse.body?.string() ?: ""
        val submitJson = json.parseToJsonElement(submitBodyStr).jsonObject
        val taskId = submitJson["id"]?.jsonPrimitive?.contentOrNull
            ?: error("No task id in submit response")

        val maxPollDurationMs = 10 * 60 * 1000L
        val pollIntervalMs = 5000L
        val startTime = System.currentTimeMillis()

        while (System.currentTimeMillis() - startTime < maxPollDurationMs) {
            val pollRequest = Request.Builder()
                .url("${providerSetting.baseUrl}/contents/generations/tasks/$taskId")
                .headers(params.customHeaders.toHeaders())
                .addHeader("Authorization", "Bearer $key")
                .get()
                .build()

            val pollResponse = client.newCall(pollRequest).await()
            if (!pollResponse.isSuccessful) {
                error("Failed to poll video task: ${pollResponse.code} ${pollResponse.body?.string()}")
            }

            val pollBodyStr = pollResponse.body?.string() ?: ""
            val pollJson = json.parseToJsonElement(pollBodyStr).jsonObject
            val status = pollJson["status"]?.jsonPrimitive?.contentOrNull ?: "unknown"

            when (status) {
                "succeeded" -> {
                    val content = pollJson["content"]?.jsonObject
                        ?: error("No content in succeeded response")
                    val videoUrl = content["video_url"]?.jsonPrimitive?.contentOrNull
                        ?: error("No video_url in succeeded response")
                    val coverUrl = content["cover_url"]?.jsonPrimitive?.contentOrNull

                    return@withContext VideoGenerationResult(
                        items = listOf(
                            VideoGenerationItem(
                                videoUrl = videoUrl,
                                coverUrl = coverUrl
                            )
                        )
                    )
                }
                "failed" -> {
                    val errorMsg = pollJson["error"]?.toString() ?: "Unknown error"
                    error("Video generation failed: $errorMsg")
                }
                "cancelled" -> error("Video generation was cancelled")
                "expired" -> error("Video generation task expired")
            }

            kotlinx.coroutines.delay(pollIntervalMs)
        }

        error("Video generation timed out after ${maxPollDurationMs / 1000} seconds")
    }

    private suspend fun parseImageResponse(bodyStr: String): List<ImageGenerationItem> {
        val body = json.parseToJsonElement(bodyStr).jsonObject
        val defaultFormat = body["output_format"]?.jsonPrimitive?.contentOrNull ?: "png"
        val data = body["data"]?.jsonArray ?: error("No data in image response")
        return data.map { element ->
            val image = element.jsonObject
            val b64Json = image["b64_json"]?.jsonPrimitive?.contentOrNull
            if (b64Json != null) {
                val outputFormat = image["output_format"]?.jsonPrimitive?.contentOrNull ?: defaultFormat
                ImageGenerationItem(
                    data = b64Json,
                    mimeType = outputFormat.toImageMimeType()
                )
            } else {
                val url = image["url"]?.jsonPrimitive?.contentOrNull
                    ?: error("No b64_json or url in image response")
                downloadImageAsBase64(url)
            }
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun downloadImageAsBase64(url: String): ImageGenerationItem {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to download generated image: ${response.code} ${response.body.string()}")
        }

        val body = response.body
        val mimeType = body.contentType()?.toString() ?: "image/png"
        val base64 = Base64.encode(body.bytes())

        return ImageGenerationItem(
            data = base64,
            mimeType = mimeType
        )
    }

    private fun File.imageMediaType(): String = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private fun String.toImageMimeType(): String = when (lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    companion object {
        private val SUPPORTED_EDIT_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
        private const val MAX_INPUT_REFERENCE_BYTES = 24L * 1024 * 1024
    }
}
