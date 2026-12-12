package com.eterultimate.eteruee.ui.pages.imggen

import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelType
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.ui.ImageAspectRatio
import com.eterultimate.eteruee.common.http.await
import com.eterultimate.eteruee.mediagen.model.MediaGenerationInput
import com.eterultimate.eteruee.mediagen.model.MediaGenerationModel
import com.eterultimate.eteruee.mediagen.model.MediaGenerationOutput
import com.eterultimate.eteruee.mediagen.model.MediaGenerationRequest
import com.eterultimate.eteruee.mediagen.model.MediaGenerationStatus
import com.eterultimate.eteruee.mediagen.model.MediaKind
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationManager
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationParameter
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationProviderSetting
import com.eterultimate.eteruee.mediagen.provider.capabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.uuid.Uuid

// Expose only names and stable model IDs to the existing picker. The credentials remain in the media provider.
internal fun MediaGenerationProviderSetting.pickerEntry() = ProviderSetting.OpenAI(
    id = id,
    name = name,
    models = models.filter { it.modelId.isNotBlank() }.map { model ->
        Model(
            id = model.id,
            modelId = model.modelId,
            displayName = model.displayName.ifBlank { model.modelId },
            type = if (model.kind == MediaKind.VIDEO) ModelType.VIDEO else ModelType.IMAGE
        )
    }
)

internal class MediaGeneration(private val client: OkHttpClient) {
    private val manager = MediaGenerationManager(client)
    private val downloader = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun generate(
        setting: MediaGenerationProviderSetting,
        model: MediaGenerationModel,
        prompt: String,
        references: List<String>,
        count: Int,
        ratio: ImageAspectRatio,
        videoRatio: String,
        resolution: String,
        duration: Int,
        audio: Boolean,
    ): List<MediaGenerationOutput> {
        val features = requireNotNull(setting.capabilities(model.kind))
        val video = model.kind == MediaKind.VIDEO
        val imageRatio = when (ratio) {
            ImageAspectRatio.SQUARE -> "1:1"
            ImageAspectRatio.PORTRAIT -> "2:3"
            ImageAspectRatio.LANDSCAPE -> "3:2"
        }
        val imageSize = when (ratio) {
            ImageAspectRatio.SQUARE -> "1024x1024"
            ImageAspectRatio.PORTRAIT -> "1024x1536"
            ImageAspectRatio.LANDSCAPE -> "1536x1024"
        }
        val parameters = features.parameters
        val request = MediaGenerationRequest(
            prompt = prompt,
            inputs = references.map { MediaGenerationInput.Image(it) },
            count = count.takeIf { MediaGenerationParameter.COUNT in parameters },
            resolution = when {
                video && MediaGenerationParameter.RESOLUTION in parameters -> resolution
                setting is MediaGenerationProviderSetting.OpenAI -> imageSize
                else -> null
            },
            aspectRatio = (if (video) videoRatio else imageRatio)
                .takeIf { MediaGenerationParameter.ASPECT_RATIO in parameters },
            durationSeconds = duration.takeIf { MediaGenerationParameter.DURATION in parameters },
            generateAudio = audio.takeIf { MediaGenerationParameter.GENERATE_AUDIO in parameters }
        )
        val task = manager.generate(setting, model, request).last()
        check(task.status == MediaGenerationStatus.SUCCEEDED && task.outputs.isNotEmpty()) {
            task.error?.message ?: "Generation failed (${task.status})"
        }
        return task.outputs
    }

    suspend fun download(
        provider: MediaGenerationProviderSetting,
        output: MediaGenerationOutput,
        folder: File,
    ): File = withContext(Dispatchers.IO) {
        val extension = when (output.mimeType.substringBefore(';')) {
            "video/mp4" -> "mp4"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> if (output.mimeType.startsWith("video/")) "mp4" else "png"
        }
        val file = File(folder, "${Uuid.random()}.$extension")
        try {
            val bytes = output.data
            if (bytes != null) {
                file.writeBytes(bytes)
            } else {
                var url = requireNotNull(output.url)
                // Recalculate headers after every redirect so a signed CDN URL never receives the API key.
                var redirects = 0
                while (true) {
                    val request = Request.Builder().url(url).apply {
                        provider.downloadHeaders(url).forEach { (name, value) -> header(name, value) }
                    }.build()
                    val next = downloader.newCall(request).await().use { response ->
                        if (response.isRedirect) {
                            check(++redirects <= 5) { "Too many redirects" }
                            val location = requireNotNull(response.header("Location"))
                            requireNotNull(request.url.resolve(location)).toString()
                        } else {
                            check(response.isSuccessful) { "Download failed (HTTP ${response.code})" }
                            response.body.byteStream().use { input ->
                                file.outputStream().use { out ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val size = input.read(buffer)
                                        if (size < 0) break
                                        out.write(buffer, 0, size)
                                    }
                                }
                            }
                            null
                        }
                    }
                    url = next ?: break
                }
            }
            check(file.length() > 0) { "Empty generation output" }
            file
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }
}
