package com.eterultimate.eteruee.shell

import android.content.Context
import android.util.Log
import com.eterultimate.eteruee.workspace.WorkspaceSandboxManager
import java.io.File
import kotlinx.coroutines.CancellationException

private const val TAG = "LocalShellRunner"

object LocalShellRunner {
    const val SHELL_PATH = "/system/bin/sh"
    const val EXECUTOR_NAME = "eteruee-termux-local"

    data class ShellResult(
        val stdout: String,
        val stderr: String,
        val exitCode: Int,
        val executor: String,
        val shell: String,
        val workingDir: String,
    )

    fun defaultWorkingDir(context: Context): File {
        return WorkspaceSandboxManager(context).defaultWorkspace().filesDir
    }

    fun defaultEnvironment(context: Context): Map<String, String> {
        val home = context.filesDir.absolutePath
        return mapOf(
            "HOME" to home,
            "TMPDIR" to WorkspaceSandboxManager(context).defaultWorkspace().tempDir.absolutePath,
            "PATH" to "/system/bin:/system/xbin",
            "SHELL" to SHELL_PATH,
            "TERM" to "xterm-256color",
            "LANG" to "en_US.UTF-8",
        )
    }

    fun environmentArray(context: Context): Array<String> {
        return defaultEnvironment(context)
            .map { (key, value) -> "$key=$value" }
            .sorted()
            .toTypedArray()
    }

    suspend fun execute(
        context: Context,
        command: String,
        workingDir: String? = null,
        stdin: String? = null,
        timeoutSeconds: Int = 30,
        onOutput: ((String) -> Unit)? = null,
    ): ShellResult {
        val cwd = workingDir
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: defaultWorkingDir(context)

        return try {
            if (!cwd.exists()) cwd.mkdirs()
            val builder = ProcessBuilder(SHELL_PATH, "-c", command)
                .directory(cwd)
                .apply {
                    environment().putAll(defaultEnvironment(context))
                }

            val result = ShellProcess.run(builder, stdin, timeoutSeconds.coerceAtLeast(1).toLong(), onOutput)
            ShellResult(
                stdout = result.stdout,
                stderr = result.stderr,
                exitCode = result.exitCode,
                executor = EXECUTOR_NAME,
                shell = SHELL_PATH,
                workingDir = cwd.absolutePath,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Shell execution failed", e)
            ShellResult(
                stdout = "",
                stderr = e.message ?: e.javaClass.simpleName,
                exitCode = -1,
                executor = EXECUTOR_NAME,
                shell = SHELL_PATH,
                workingDir = cwd.absolutePath,
            )
        }
    }
}
