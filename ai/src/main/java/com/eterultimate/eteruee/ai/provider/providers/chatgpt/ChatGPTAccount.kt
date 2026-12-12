package com.eterultimate.eteruee.ai.provider.providers.chatgpt

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.eterultimate.eteruee.ai.provider.Modality
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.util.json
import com.eterultimate.eteruee.common.http.await
import com.eterultimate.eteruee.common.http.jsonPrimitiveOrNull
import com.eterultimate.eteruee.oauth.CustomTabsOAuthAuthorizationLauncher
import com.eterultimate.eteruee.oauth.OAuthHttpClient
import com.eterultimate.eteruee.oauth.OAuthLoopbackCallbackServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

@Serializable
internal data class OAuthCredential(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAt: Long,
    val accountId: String?,
    val email: String?,
    val plan: String?
) {
    override fun toString(): String = "OAuthCredential([redacted])"
}

internal const val CODEX_BASE_URL = "https://chatgpt.com/backend-api/codex"
private const val CODEX_CLIENT_VERSION = "0.174.0"
private const val KEY_ALIAS = "eteruee.chatgpt.v1"

/** Only the account-mode switch is persisted in provider settings and backups. */
class ChatGPTAccount(context: Context, httpClient: OkHttpClient) {
    private val app = context.applicationContext
    private val storage = app.getSharedPreferences("chatgpt_sessions", Context.MODE_PRIVATE)
    private val client = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val oauthClient = OAuthHttpClient(client)

    companion object {
        private val lock = Mutex()
        private val chatGPTCallbackServer = OAuthLoopbackCallbackServer(
            port = ChatGPTAuth.CALLBACK_PORT,
            callbackPath = ChatGPTAuth.CALLBACK_PATH,
            redirectHost = ChatGPTAuth.CALLBACK_HOST,
        )
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private fun store(id: Uuid, credential: OAuthCredential) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(id.toString().toByteArray())
        val bytes = cipher.iv + cipher.doFinal(json.encodeToString(credential).toByteArray())
        check(storage.edit().putString(id.toString(), Base64.getEncoder().encodeToString(bytes)).commit())
    }

    private fun load(id: Uuid): OAuthCredential? {
        val value = storage.getString(id.toString(), null) ?: return null
        val bytes = Base64.getDecoder().decode(value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(id.toString().toByteArray())
        return json.decodeFromString(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }

    suspend fun isSignedIn(id: Uuid): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val session = runCatching { load(id) }.getOrNull() ?: return@withLock false
            session.accessToken.isNotBlank() && (session.expiresAt <= 0 ||
                session.expiresAt > System.currentTimeMillis() || !session.refreshToken.isNullOrBlank())
        }
    }

    suspend fun logout(id: Uuid) = withContext(Dispatchers.IO) {
        lock.withLock { check(storage.edit().remove(id.toString()).commit()) }
    }

    suspend fun login(id: Uuid) = withContext(Dispatchers.IO) {
        val pkce = oauthClient.generatePkce()
        val state = oauthClient.generateState()
        val session = chatGPTCallbackServer.openSession(app, state)
        try {
            val url = oauthClient.buildAuthorizationUrl(ChatGPTAuth.authorizationRequest(pkce, state, session.redirectUri))
            withContext(Dispatchers.Main) { CustomTabsOAuthAuthorizationLauncher.launch(app, url) }
            val callback = session.awaitCallback(5.minutes) ?: error("Authorization timed out")
            check(callback.error == null && callback.state == state) { "Authorization denied" }
            val token = oauthClient.exchangeAuthorizationCode(
                OAuthHttpClient.AuthorizationCodeTokenRequest(
                    tokenEndpoint = ChatGPTAuth.TOKEN_ENDPOINT,
                    clientId = ChatGPTAuth.CLIENT_ID,
                    code = requireNotNull(callback.code),
                    codeVerifier = pkce.verifier,
                    redirectUri = session.redirectUri,
                )
            )
            lock.withLock { store(id, ChatGPTAuth.toCredential(token, previous = null)) }
        } finally {
            withContext(NonCancellable) { session.close() }
        }
    }

    internal suspend fun authorize(id: Uuid, request: Request): Request = withContext(Dispatchers.IO) {
        check(request.url.isHttps && request.url.host == "chatgpt.com" && request.url.port == 443)
        check(request.url.encodedPath in setOf("/backend-api/codex/models", "/backend-api/codex/responses"))
        val credential = lock.withLock {
            val stored = load(id) ?: error("Please sign in to ChatGPT")
            if (stored.expiresAt > 0 && stored.expiresAt < System.currentTimeMillis() + 60_000) {
                val refresh = stored.refreshToken ?: error("Please sign in again")
                val token = oauthClient.refreshToken(ChatGPTAuth.refreshRequest(refresh))
                ChatGPTAuth.toCredential(token, stored).also { store(id, it) }
            } else stored
        }
        request.newBuilder()
            .header("Authorization", "Bearer ${credential.accessToken}")
            .header("originator", "codex_cli_rs")
            .apply { credential.accountId?.let { header("ChatGPT-Account-ID", it) } }
            .build()
    }

    internal suspend fun models(setting: ProviderSetting.OpenAI): List<Model> {
        val request = Request.Builder().url("$CODEX_BASE_URL/models?client_version=$CODEX_CLIENT_VERSION").build()
        return client.newCall(authorize(setting.id, request)).await().use { response ->
            check(response.isSuccessful) { "Failed to load ChatGPT models (HTTP ${response.code})" }
            parseCodexModels(response.body.string())
        }
    }
}

internal fun parseCodexModels(body: String): List<Model> {
    val models = json.parseToJsonElement(body).jsonObject["models"]?.jsonArray.orEmpty()
        .map { it.jsonObject }
    val visible = models.filter { it.claimString("visibility") == "list" }.ifEmpty { models }
    return visible.mapNotNull { model ->
        val slug = model.claimString("slug") ?: return@mapNotNull null
        val inputModalities = model["input_modalities"]?.jsonArray
            ?.mapNotNull { modality ->
                when (modality.jsonPrimitiveOrNull?.contentOrNull) {
                    "text" -> Modality.TEXT
                    "image" -> Modality.IMAGE
                    else -> null
                }
            }
            ?.ifEmpty { null }
            ?: listOf(Modality.TEXT, Modality.IMAGE)
        val reasoning = model["supported_reasoning_levels"]?.jsonArray?.isNotEmpty() == true
        Model(
            modelId = slug,
            displayName = model.claimString("display_name") ?: slug,
            inputModalities = inputModalities,
            abilities = if (reasoning) listOf(ModelAbility.TOOL, ModelAbility.REASONING) else listOf(ModelAbility.TOOL),
        )
    }
}
