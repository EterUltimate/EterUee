package com.eterultimate.eteruee.data.ai.tools

import com.jcraft.jsch.ChannelExec
import com.eterultimate.eteruee.workspace.SshConnection
import com.eterultimate.eteruee.workspace.SshEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.eterultimate.eteruee.ai.core.InputSchema
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.ui.UIMessagePart

object SshTools {

    fun createSshExecuteTool(): Tool = Tool(
        name = "ssh_execute",
        description = """
            Execute a command on a remote server via SSH.
            Provide connection details (host, username) and the command to run.
            Supports password or private key authentication, optionally through a jump host with both verified SHA256 fingerprints.
            Returns the command's stdout, stderr, and exit code.
            Use this to run shell commands, check server status, manage files, etc.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("host", buildJsonObject {
                        put("type", "string")
                        put("description", "Hostname or IP address of the SSH server")
                    })
                    put("port", buildJsonObject {
                        put("type", "integer")
                        put("description", "SSH port number (default: 22)")
                        put("default", 22)
                    })
                    put("username", buildJsonObject {
                        put("type", "string")
                        put("description", "SSH login username")
                    })
                    put("password", buildJsonObject {
                        put("type", "string")
                        put("description", "SSH password (use password OR privateKey, not both)")
                    })
                    put("privateKey", buildJsonObject {
                        put("type", "string")
                        put("description", "SSH private key in PEM format (use password OR privateKey, not both). Supports RSA, ECDSA, Ed25519.")
                    })
                    put("passphrase", buildJsonObject {
                        put("type", "string")
                        put("description", "Passphrase for the private key (if encrypted)")
                    })
                    mapOf(
                        "hostFingerprint" to "Target host SHA256 fingerprint (required with jumpHost)",
                        "jumpHost" to "Optional SSH jump host",
                        "jumpUsername" to "Jump host login",
                        "jumpPassword" to "Jump host password (or use jumpPrivateKey)",
                        "jumpPrivateKey" to "Jump host PEM key",
                        "jumpPassphrase" to "Jump key passphrase",
                        "jumpFingerprint" to "Verified jump host SHA256 fingerprint",
                    ).forEach { (name, description) ->
                        put(name, buildJsonObject {
                            put("type", "string")
                            put("description", description)
                        })
                    }
                    put("jumpPort", buildJsonObject {
                        put("type", "integer")
                        put("default", 22)
                    })
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "The shell command to execute on the remote server")
                    })
                    put("timeout", buildJsonObject {
                        put("type", "integer")
                        put("description", "Command execution timeout in seconds (default: 30)")
                        put("default", 30)
                    })
                },
                required = listOf("host", "username", "command")
            )
        },
        needsApproval = true,
        execute = { params ->
            val jsonObject = params.jsonObject
            val host = jsonObject["host"]?.jsonPrimitive?.contentOrNull
                ?: error("host is required")
            val port = jsonObject["port"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 22
            val username = jsonObject["username"]?.jsonPrimitive?.contentOrNull
                ?: error("username is required")
            val password = jsonObject["password"]?.jsonPrimitive?.contentOrNull
            val privateKey = jsonObject["privateKey"]?.jsonPrimitive?.contentOrNull
            val passphrase = jsonObject["passphrase"]?.jsonPrimitive?.contentOrNull
            val command = jsonObject["command"]?.jsonPrimitive?.contentOrNull
                ?: error("command is required")
            val timeout = jsonObject["timeout"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 30

            if (password.isNullOrBlank() && privateKey.isNullOrBlank()) {
                error("Either password or privateKey must be provided")
            }

            fun field(name: String) = jsonObject[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val target = SshEndpoint(host, port, username, password, privateKey, passphrase, field("hostFingerprint"))
            val jump = field("jumpHost")?.let {
                require(target.fingerprint != null && field("jumpFingerprint") != null) {
                    "Verified SHA256 fingerprints for both hosts are required when using a jump host."
                }
                SshEndpoint(
                    it, field("jumpPort")?.toInt() ?: 22, field("jumpUsername") ?: error("Missing jumpUsername"),
                    field("jumpPassword"), field("jumpPrivateKey"), field("jumpPassphrase"), field("jumpFingerprint"),
                )
            }
            val result = runInterruptible(Dispatchers.IO) {
                executeSshCommand(target, jump, command, timeout.coerceIn(1, 600))
            }

            val payload = buildJsonObject {
                put("stdout", result.stdout)
                put("stderr", result.stderr)
                put("exitCode", result.exitCode)
                put("host", host)
                put("command", command)
            }
            listOf(UIMessagePart.Text(payload.toString()))
        }
    )

    private data class SshResult(
        val stdout: String,
        val stderr: String,
        val exitCode: Int,
    )

    private class CommandOutput : ByteArrayOutputStream() {
        @Synchronized
        override fun write(b: ByteArray, off: Int, len: Int) {
            super.write(b, off, minOf(len, 256 * 1024 - count))
        }

        @Synchronized
        override fun write(b: Int) {
            if (count < 256 * 1024) super.write(b)
        }
    }

    private fun executeSshCommand(
        target: SshEndpoint,
        jump: SshEndpoint?,
        command: String,
        timeoutSeconds: Int,
    ): SshResult {
        try {
            SshConnection.open(target, jump, timeoutSeconds).use { connection ->
                val channel = connection.session.openChannel("exec") as ChannelExec
                try {
                    val stdout = CommandOutput()
                    val stderr = CommandOutput()
                    channel.setCommand(command)
                    channel.setPty(false)
                    channel.setOutputStream(stdout)
                    channel.setErrStream(stderr)
                    channel.connect(timeoutSeconds * 1000)
                    val deadline = System.nanoTime() + timeoutSeconds * 1_000_000_000L
                    while (!channel.isClosed && System.nanoTime() < deadline) Thread.sleep(100)
                    val done = channel.isClosed
                    return SshResult(
                        stdout = stdout.toString("UTF-8"),
                        stderr = stderr.toString("UTF-8") + if (done) "" else "\n[TIMEOUT] Command timed out",
                        exitCode = if (done) channel.exitStatus else -1,
                    )
                } finally {
                    channel.disconnect()
                }
            }
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (e: Exception) {
            return SshResult("", e.message ?: e.javaClass.simpleName, -1)
        }
    }
}
