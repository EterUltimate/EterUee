package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.sdk.StreamTextRequest
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class TextCompletionTest {
    @Test fun xhighIsCappedOnlyOnModelsThatStopAtHigh() {
        assertEquals(ReasoningLevel.XHIGH, effectiveReasoningLevel("gemini-4-hydrogen", ReasoningLevel.XHIGH))
        assertEquals(ReasoningLevel.HIGH, effectiveReasoningLevel("google/gemini-4-carbon", ReasoningLevel.XHIGH))
        assertEquals(ReasoningLevel.HIGH, effectiveReasoningLevel("gemini-4-argon-preview", ReasoningLevel.MAX))
        assertEquals(ReasoningLevel.AUTO, effectiveReasoningLevel("gemini-4-carbon", ReasoningLevel.AUTO))
    }

    @Test fun derivesOnlyKnownPathsAndPreservesUserConfiguredPrefix() {
        val root = "https://example.org/local/v1/"
        assertEquals("/local/v1/completions", CompletionMode.GENERIC.endpoint(root).encodedPath)
        assertEquals("/local/completion", CompletionMode.LLAMA_CPP.endpoint(root).encodedPath)
        assertEquals("/local/api/generate", CompletionMode.OLLAMA.endpoint(root).encodedPath)
        assertEquals("/local/api/tags", CompletionMode.OLLAMA.endpoint(root, true).encodedPath)
        assertEquals("/local/v1/model/list", CompletionMode.TABBY.endpoint(root, true).encodedPath)
        assertThrows(IllegalArgumentException::class.java) { CompletionMode.GENERIC.endpoint("https://example.org/?key=x") }
    }

    @Test fun rebuildsOllamaOptionsAndKeepsProviderCredentialsOutOfPreview() {
        val request = StreamTextRequest(Model("example"), listOf(UIMessage.system("hello")), maxTokens = 42)
        val params = CompletionMode.OLLAMA.body(request)
        assertEquals("system: hello\nassistant:", params.getValue("prompt").jsonPrimitive.content)
        assertEquals("42", params.getValue("options").jsonObject.getValue("num_predict").toString())
        assertFalse(params.containsKey("max_tokens"))
        assertEquals("42", CompletionMode.LLAMA_CPP.body(request).getValue("n_predict").toString())
        assertEquals("42", CompletionMode.GENERIC.body(request).getValue("max_tokens").toString())
    }

    @Test fun doesNotDispatchTruncatedEventsAndUnderstandsAllThreeFormats() {
        val sse = CompletionDecoder(CompletionMode.GENERIC)
        assertNull(sse.accept("""data: {"choices":[{"text":"hello"}]}"""))
        assertFalse(sse.finished)
        assertEquals("hello", sse.accept(""))
        assertNull(sse.accept("data: [DONE]"))
        assertNull(sse.accept(""))
        assertTrue(sse.finished)
        val ollama = CompletionDecoder(CompletionMode.OLLAMA)
        assertEquals("test", ollama.accept("""{"response":"test","done":true}"""))
        assertTrue(ollama.finished)
        val llama = CompletionDecoder(CompletionMode.LLAMA_CPP)
        llama.accept("""data: {"content":"text","stop":true}""")
        assertEquals("text", llama.accept(""))
        assertTrue(llama.finished)
    }
}
