package com.eterultimate.eteruee.roleplay.data.tavern

import com.eterultimate.eteruee.roleplay.data.serialization.RoleplayJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.uuid.Uuid

internal fun InputStream.readLimited(maxBytes: Int): ByteArray {
    val buffer = ByteArray(8192)
    val output = ByteArrayOutputStream()
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        require(count <= maxBytes - output.size()) { "文件过大，最多允许 ${maxBytes / 1048576} MiB" }
        output.write(buffer, 0, count)
    }
}

/** Resolve the same site references as TauriTavern's tt-adapter-external-import. */
internal object TavernExternalImport {
    private const val MB = 1024 * 1024
    private val trusted = setOf(
        "cdn.discordapp.com", "files.catbox.moe", "raw.githubusercontent.com", "github.com",
        "gitlab.com", "gitee.com", "codeberg.org", "botbooru.com", "api.chub.ai", "avatars.charhub.io",
        "realm.risuai.net", "server.pygmalion.chat", "assets.pygmalion.chat", "aicharactercards.com"
    )
    private val chub = setOf("chub.ai", "www.chub.ai", "characterhub.org", "www.characterhub.org")
    private val pygmalion = setOf("pygmalion.chat", "www.pygmalion.chat")
    private val number = Regex("[0-9]+")
    private val risuId = Regex("[a-fA-F0-9-]+")
    private const val AICC = "https://aicharactercards.com/wp-json/pngapi/v1/image"

    enum class Kind { CARD, CHUB, LOREBOOK, PYGMALION }
    data class Target(val url: HttpUrl, val kind: Kind = Kind.CARD, val name: String = "")
    data class Download(val bytes: ByteArray, val book: String? = null, val cardJson: String? = null)
    class ApprovalRequired(val origin: String) : Exception("需要确认来源 $origin")

    fun resolve(input: String): Target {
        val value = input.trim()
        val url = value.toHttpUrlOrNull()?.let(::validate)
        require(url != null || ':' !in value) { "请输入 HTTPS 链接或有效 ID" }
        val parts = (url?.pathSegments ?: value.split('/')).filter(String::isNotEmpty)
        require(parts.none { it == "." || it == ".." }) { "无效项目路径" }
        val section = parts.firstOrNull()?.lowercase()
        val id = parts.lastOrNull().orEmpty()
        if (url == null || url.host in pygmalion) {
            if ((url == null && parts.size == 1 || section == "character" && parts.size == 2) && id.length == 36) {
                val uuid = runCatching { Uuid.parse(id) }.getOrNull()
                if (uuid != null) {
                    return Target("https://server.pygmalion.chat/api/export/character/$uuid/v2".toHttpUrl(), Kind.PYGMALION)
                }
            }
        }
        if (url == null && section == "aicc" && parts.size == 3 && parts.drop(1).all(number::matches)) {
            return Target("$AICC/${parts[1]}/$id".toHttpUrl())
        }
        if (url == null || url.host in chub) {
            val named = section == "characters" || section == "lorebooks"
            if ((named && parts.size >= 3) || (!named && parts.size == 2)) {
                val kind = if (section == "lorebooks") Kind.LOREBOOK else Kind.CHUB
                val project = parts.drop(if (named) 1 else 0).take(2)
                val base = "https://api.chub.ai/api".toHttpUrl().newBuilder()
                    .addPathSegment(if (kind == Kind.LOREBOOK) "lorebooks" else "characters")
                project.forEach { base.addPathSegment(it) }
                return Target(base.build(), kind, project.last())
            }
        }
        requireNotNull(url) { "请输入有效角色卡链接或 ID" }
        if (parts.size == 2) {
            when (url.host) {
                "realm.risuai.net" -> if (section == "character" && risuId.matches(id)) {
                    return Target("https://realm.risuai.net/api/v1/download/png-v3/$id?non_commercial=true".toHttpUrl())
                }
                "botbooru.com" -> if (section == "character" && number.matches(id)) {
                    return Target("https://botbooru.com/download/png/$id".toHttpUrl())
                }
                "aicharactercards.com" -> if (section == "cards" && number.matches(id)) {
                    return Target("$AICC/cards/$id".toHttpUrl())
                }
            }
        }
        return Target(validate(url))
    }

    private fun validate(url: HttpUrl): HttpUrl {
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty()) {
            "只支持无登录信息的 HTTPS 链接"
        }
        return url
    }

    private fun InetAddress.publicAddress(): Boolean {
        if (isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isAnyLocalAddress || isMulticastAddress) {
            return false
        }
        val a = address[0].toInt() and 255
        val b = address[1].toInt() and 255
        if (address.size == 16) return a in 32..63
        return a in 1..223 && !(a == 100 && b in 64..127) && !(a == 198 && b in 18..19)
    }

    // Resolve at connection time, including literal addresses, and re-check every redirect.
    private val client by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).filter { it.publicAddress() }
                        .ifEmpty { throw UnknownHostException("禁止导入本地网络地址") }
            })
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    internal fun checkOrigin(url: HttpUrl, approved: Set<String>) {
        validate(url)
        if (url.port == 443 && url.host in trusted) return
        val origin = url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/")
        if (origin !in approved) throw ApprovalRequired(origin)
    }

    private suspend fun fetch(initial: HttpUrl, limit: Int, approved: Set<String>): ByteArray {
        var url = initial
        repeat(6) {
            coroutineContext.ensureActive()
            checkOrigin(url, approved)
            // OkHttp bypasses custom DNS for literal IP addresses.
            if (':' in url.host || url.host.all { it.isDigit() || it == '.' }) {
                require(InetAddress.getByName(url.host).publicAddress()) { "禁止导入本地网络地址" }
            }
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.isRedirect) {
                    url = response.header("Location")?.let { url.resolve(it) } ?: error("无效下载跳转")
                } else {
                    check(response.isSuccessful) { "下载失败，HTTP ${response.code}" }
                    val body = checkNotNull(response.body)
                    require(body.contentLength() <= limit) { "导入文件过大" }
                    return body.byteStream().readLimited(limit)
                }
            }
        }
        throw ProtocolException("下载跳转过多")
    }

    suspend fun download(input: String, approved: Set<String>): Download = withContext(Dispatchers.IO) {
        val target = resolve(input)
        val limit = when (target.kind) {
            Kind.CHUB, Kind.LOREBOOK -> MB
            Kind.PYGMALION -> 16 * MB
            Kind.CARD -> 32 * MB
        }
        val content = fetch(target.url, limit, approved)
        if (target.kind == Kind.CARD) return@withContext Download(content)
        val root = RoleplayJson.parseToJsonElement(content.decodeToString()).jsonObject
        if (target.kind == Kind.PYGMALION) {
            val card = root.getValue("character").jsonObject
            val avatar = card.getValue("data").jsonObject.link("avatar")
            return@withContext Download(fetch(avatar, 32 * MB, approved), cardJson = card.toString())
        }
        val node = root.getValue("node").jsonObject
        if (target.kind == Kind.CHUB) {
            return@withContext Download(fetch(node.link("max_res_url"), 32 * MB, approved))
        }
        val id = node.getValue("id").jsonPrimitive.content.toULong()
        val url = "https://api.chub.ai/api/v4/projects/$id/repository/files/raw%252Fsillytavern_raw.json/raw"
        Download(fetch(url.toHttpUrl(), 16 * MB, approved), book = target.name)
    }

    private fun JsonObject.link(key: String) = getValue(key).jsonPrimitive.content.toHttpUrl()
}
