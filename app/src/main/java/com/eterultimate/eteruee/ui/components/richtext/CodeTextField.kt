package com.eterultimate.eteruee.ui.components.richtext

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import com.eterultimate.eteruee.highlight.LocalHighlighter
import com.eterultimate.eteruee.highlight.buildHighlightText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.flow.drop
import com.eterultimate.eteruee.ui.theme.AtomOneDarkPalette
import com.eterultimate.eteruee.ui.theme.AtomOneLightPalette
import com.eterultimate.eteruee.ui.theme.JetbrainsMono
import com.eterultimate.eteruee.ui.theme.LocalDarkMode

private const val MAX_HIGHLIGHTED_LENGTH = 10_000

// Highlight on the worker used by EterUee's suspend Highlighter, never block text layout.
private class CodeStyles(val source: AnnotatedString) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        if (source.length != length || source.text != asCharSequence().toString()) return
        source.spanStyles.forEach { addStyle(it.item, it.start, it.end) }
    }
}

/**
 * An outlined text field that edits [value] as code in [language], highlighted and in a monospace
 * font.
 *
 * [onValueChange] must update [value] right away (such as by setting a state): a [value] that
 * differs from the last text sent through it is treated as a change from outside, and replaces
 * the text in the field.
 */
@Composable
fun CodeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    language: String,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.MultiLine(),
    textStyle: TextStyle = LocalTextStyle.current,
) {
    // Not rememberTextFieldState: it writes the whole text and its undo history to the saved
    // state, and a long script then throws TransactionTooLargeException when the app goes to the
    // background. The text is already saved through onValueChange.
    val state = remember { TextFieldState(value) }
    val lastSent = remember { arrayOf(value) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (value != lastSent[0]) {
            lastSent[0] = value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .drop(1)
            .collect {
                if (it != lastSent[0]) {
                    lastSent[0] = it
                    currentOnValueChange(it)
                }
            }
    }

    val highlighter = LocalHighlighter.current
    val darkMode = LocalDarkMode.current
    var outputTransformation by remember { mutableStateOf<CodeStyles?>(null) }
    LaunchedEffect(state, highlighter, language, darkMode) {
        val palette = if (darkMode) AtomOneDarkPalette else AtomOneLightPalette
        snapshotFlow { state.text.toString() }.collectLatest { text ->
            outputTransformation = null
            if (text.isEmpty() || text.length > MAX_HIGHLIGHTED_LENGTH) return@collectLatest
            try {
                val tokens = highlighter.highlight(text, language)
                outputTransformation = CodeStyles(buildAnnotatedString {
                    tokens.forEach { buildHighlightText(it, palette) }
                })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Invalid or incomplete source remains editable as plain text.
            }
        }
    }

    OutlinedTextField(
        state = state,
        modifier = modifier,
        label = label?.let { { it() } },
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        outputTransformation = outputTransformation,
        lineLimits = lineLimits,
        textStyle = textStyle.merge(fontFamily = JetbrainsMono),
    )
}
