package com.eterultimate.eteruee.shell

import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object ShellProcess {
    data class Result(val stdout: String, val stderr: String, val exitCode: Int)

    // Drain both pipes even if a command writes more than the tool can display.
    private val readers = Executors.newCachedThreadPool()

    suspend fun run(
        builder: ProcessBuilder,
        stdin: String?,
        timeout: Long,
        onOutput: ((String) -> Unit)?,
    ): Result = withContext(Dispatchers.IO) {
        val process = builder.start()
        try {
            val stdout = readers.submit(Callable { readPipe(process.inputStream, onOutput) })
            val stderr = readers.submit(Callable { readPipe(process.errorStream, onOutput) })
            readers.submit {
                runCatching {
                    process.outputStream.bufferedWriter().use { if (stdin != null) it.write(stdin) }
                }
            }
            val completed = runInterruptible {
                if (onOutput == null) process.waitFor(timeout, TimeUnit.SECONDS)
                else {
                    process.waitFor()
                    true
                }
            }
            if (!completed) terminate(process)
            val out = runCatching { stdout.get(1, TimeUnit.SECONDS) }.getOrDefault("")
            val err = runCatching { stderr.get(1, TimeUnit.SECONDS) }.getOrDefault("")
            if (completed) Result(out, err, process.exitValue())
            else Result(out, "$err\n[TIMEOUT] Command timed out after ${timeout}s", -1)
        } finally {
            if (process.isAlive) terminate(process)
            runCatching { process.outputStream.close() }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }

    private fun readPipe(stream: InputStream, onOutput: ((String) -> Unit)?): String {
        val tail = StringBuilder()
        val buffer = CharArray(4096)
        var truncated = false
        stream.bufferedReader().use { reader ->
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                if (onOutput != null) onOutput(String(buffer, 0, n))
                else {
                    tail.append(buffer, 0, n)
                    if (tail.length > 256 * 1024) {
                        truncated = true
                        tail.delete(0, tail.length - 256 * 1024)
                    }
                }
            }
        }
        return if (truncated) "[...truncated...]\n$tail" else tail.toString()
    }

    // PRoot tracees can outlive the launcher when only the launcher is killed.
    // Resolve the pid from the Process itself, never from a guest-writable pid file.
    private fun terminate(process: Process) {
        val pid = runCatching {
            (Process::class.java.getMethod("pid").invoke(process) as Number).toInt()
        }.getOrNull() ?: Regex("""\bpid=(\d+)""").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()
        try {
            if (pid == null || pid <= 1 || !process.isAlive) return
            repeat(10) { round ->
                val children = descendants(pid)
                if (!process.isAlive || children.isEmpty()) return
                val signal = if (round == 0) OsConstants.SIGTERM else OsConstants.SIGKILL
                for (child in children.asReversed()) {
                    if (!process.isAlive) return
                    runCatching { Os.kill(child, signal) }
                }
                if (process.waitFor(200, TimeUnit.MILLISECONDS)) return
            }
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            }
        }
    }

    private fun descendants(pid: Int): List<Int> {
        val children = mutableMapOf<Int, MutableList<Int>>()
        for (dir in File("/proc").listFiles().orEmpty()) {
            val candidate = dir.name.toIntOrNull() ?: continue
            if (candidate <= 1 || candidate == pid || candidate == android.os.Process.myPid()) continue
            runCatching {
                File(dir, "status").useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith("PPid:") || line.startsWith("TracerPid:")) {
                            val parent = line.substringAfter(':').trim().toIntOrNull() ?: continue
                            if (parent > 1) children.getOrPut(parent) { mutableListOf() }.add(candidate)
                        }
                        if (line.startsWith("TracerPid:")) break
                    }
                }
            }
        }
        val found = linkedSetOf<Int>()
        val pending = ArrayDeque<Int>()
        pending.add(pid)
        while (pending.isNotEmpty()) {
            for (child in children[pending.removeFirst()].orEmpty()) {
                if (found.add(child)) pending.add(child)
            }
        }
        return found.toList()
    }
}
