package com.eterultimate.eteruee.workspace

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

/** Intentionally not a data class: do not include secrets in logs or exceptions. */
internal class SshEndpoint(
    val host: String,
    val port: Int,
    val username: String,
    val password: String?,
    val privateKey: String?,
    val passphrase: String?,
    val fingerprint: String? = null,
) {
    init {
        require(host.isNotBlank() && username.isNotBlank() && port in 1..65535) { "Invalid SSH endpoint" }
        require(!password.isNullOrBlank() || !privateKey.isNullOrBlank()) { "Missing SSH credentials" }
    }
}

internal class SshHostKeyException(
    val host: String,
    val actual: String,
    val jumpHost: Boolean,
    val changed: Boolean,
) : Exception("SSH host key ${if (changed) "changed" else "unverified"} for $host: $actual")

internal class PinnedHostKeyRepository(private val expected: String?) : HostKeyRepository {
    var observed: String? = null
        private set

    override fun check(host: String, key: ByteArray): Int {
        val sha256 = MessageDigest.getInstance("SHA-256").digest(key)
        val fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(sha256)
        observed = fingerprint
        return when (expected?.trim()?.trimEnd('=')) {
            null, "" -> HostKeyRepository.NOT_INCLUDED
            fingerprint -> HostKeyRepository.OK
            else -> HostKeyRepository.CHANGED
        }
    }

    override fun getKnownHostsRepositoryID() = "pinned"
    override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
}

/** Route the destination session through a direct-tcpip channel without opening a local listening socket. */
private class JumpProxy(private val jump: Session) : Proxy {
    private lateinit var channel: ChannelDirectTCPIP
    private lateinit var input: InputStream
    private lateinit var output: OutputStream

    override fun connect(factory: SocketFactory?, host: String, port: Int, timeout: Int) {
        channel = jump.openChannel("direct-tcpip") as ChannelDirectTCPIP
        channel.setHost(host)
        channel.setPort(port)
        channel.setOrgIPAddress("127.0.0.1")
        channel.setOrgPort(0)
        input = channel.inputStream
        output = channel.outputStream
        channel.connect(timeout)
    }

    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = output
    override fun getSocket(): Socket? = null
    override fun close() {
        if (::channel.isInitialized) channel.disconnect()
    }
}

internal class SshConnection private constructor(val session: Session, private val jump: Session?) : Closeable {
    override fun close() {
        try {
            session.disconnect()
        } finally {
            jump?.disconnect()
        }
    }

    companion object {
        fun open(target: SshEndpoint, jump: SshEndpoint?, timeoutSeconds: Int): SshConnection {
            val timeout = timeoutSeconds.coerceIn(1, 600) * 1000
            val first = jump?.let { connect(it, timeout, jumpHost = true) }
            try {
                return SshConnection(connect(target, timeout, via = first), first)
            } catch (e: Exception) {
                first?.disconnect()
                throw e
            }
        }

        private fun connect(
            endpoint: SshEndpoint,
            timeout: Int,
            via: Session? = null,
            jumpHost: Boolean = false,
        ): Session {
            val jsch = JSch()
            if (!endpoint.privateKey.isNullOrBlank()) {
                jsch.addIdentity("ssh_key", endpoint.privateKey.toByteArray(), null, endpoint.passphrase?.toByteArray())
            }
            val session = jsch.getSession(endpoint.username.trim(), endpoint.host.trim(), endpoint.port)
            val pin = PinnedHostKeyRepository(endpoint.fingerprint)
            try {
                if (endpoint.privateKey.isNullOrBlank()) session.setPassword(endpoint.password)
                if (via != null) session.setProxy(JumpProxy(via))
                if (via != null || jumpHost || !endpoint.fingerprint.isNullOrBlank()) {
                    session.setHostKeyRepository(pin)
                    session.setConfig("StrictHostKeyChecking", "yes")
                } else {
                    // Preserve the existing direct connection policy for unpinned, non-jump profiles.
                    session.setConfig("StrictHostKeyChecking", "no")
                }
                session.setConfig("PreferredAuthentications", "publickey,password")
                session.timeout = timeout
                session.connect(timeout)
                return session
            } catch (e: Exception) {
                session.disconnect()
                val observed = pin.observed
                if (observed != null && endpoint.fingerprint?.trim()?.trimEnd('=') != observed) {
                    throw SshHostKeyException(endpoint.host, observed, jumpHost, !endpoint.fingerprint.isNullOrBlank())
                }
                throw e
            }
        }
    }
}
