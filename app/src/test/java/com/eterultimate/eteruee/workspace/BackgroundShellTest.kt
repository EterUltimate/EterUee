package com.eterultimate.eteruee.workspace

import com.eterultimate.eteruee.service.ShellOutputBuffer
import com.jcraft.jsch.HostKeyRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundShellTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun outputCursorIsIndependentOfLogPreview() {
        val buffer = ShellOutputBuffer()
        buffer.append("first")
        assertEquals("first", buffer.preview())
        assertEquals("first" to 0L, buffer.read())
        assertEquals("" to 0L, buffer.read())
        buffer.append("second")
        assertEquals("firstsecond", buffer.preview())
        assertEquals("second" to 0L, buffer.read())
        buffer.append("x".repeat(65536))
        assertEquals(32768, buffer.preview().length)
        assertEquals("x".repeat(16384) to 49152L, buffer.read())
    }

    @Test
    fun sshVerificationRejectsMissingAndChangedKeys() {
        val key = "public-key-example".toByteArray()
        val candidate = PinnedHostKeyRepository(null)
        assertEquals(HostKeyRepository.NOT_INCLUDED, candidate.check("test", key))
        val trusted = PinnedHostKeyRepository(candidate.observed)
        assertEquals(HostKeyRepository.OK, trusted.check("test", key))
        assertEquals(HostKeyRepository.CHANGED, trusted.check("test", "other-key".toByteArray()))
        assertFalse(SshEndpoint("test", 22, "user", "private-test-value", null, null).toString().contains("private-test-value"))
    }

    @Test
    fun workspaceRejectsDotRootsAndTraversal() {
        val manager = WorkspaceSandboxManager(tmp.root)
        for (name in listOf(".", "..", "../other")) {
            assertThrows(IllegalArgumentException::class.java) { manager.ensureWorkspace(name) }
        }
        assertThrows(IllegalArgumentException::class.java) { manager.resolveFilesPath("../linux") }
    }
}
