package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.ScanTrigger
import com.eterultimate.eteruee.roleplay.data.model.WorldInfo
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** One scan per request, shared by every selected book. Never evaluate imported expressions. */
internal class WorldInfoScanner(
    history: List<String>,
    character: Character? = null,
    private val trigger: String = "normal",
) {
    private class Segment(private val original: String) {
        private val lower by lazy(LazyThreadSafetyMode.NONE) { original.lowercase() }

        fun contains(needle: String, sensitive: Boolean, whole: Boolean): Boolean {
            val source = if (sensitive) original else lower
            if (!whole) return source.contains(needle)
            fun isWord(index: Int): Boolean = source.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true
            var start = source.indexOf(needle)
            while (start >= 0) {
                if (!isWord(start - 1) && !isWord(start + needle.length)) return true
                start = source.indexOf(needle, start + 1)
            }
            return false
        }
    }

    private val segments = history.map(::Segment)
    private val description = character?.description?.let(::Segment)
    private val personality = character?.personality?.let(::Segment)
    private val scenario = character?.scenario?.let(::Segment)
    private val notes = character?.creatorNotes?.let(::Segment)

    suspend fun scan(book: WorldInfo): List<WorldInfoEntry> {
        if (book.scanTrigger == ScanTrigger.FIRST_MESSAGE && segments.size > 1) return emptyList()
        val context = currentCoroutineContext()
        return book.entries.filterIndexed { index, entry ->
            if (index % 64 == 0) context.ensureActive()
            matches(entry, book.scanDepth)
        }
    }

    fun matches(entry: WorldInfoEntry, defaultDepth: Int = segments.size): Boolean {
        if (!entry.enabled || entry.triggers.isNotEmpty() && trigger !in entry.triggers) return false
        if (entry.useProbability && (entry.probability <= 0f || Math.random() >= entry.probability)) return false
        if (entry.constant) return true
        val sensitive = (entry.caseSensitive as? JsonPrimitive)?.booleanOrNull == true
        val whole = (entry.matchWholeWords as? JsonPrimitive)?.booleanOrNull == true
        val depth = (entry.scanDepthOverride as? JsonPrimitive)?.intOrNull ?: defaultDepth
        val start = segments.size - depth.coerceIn(0, segments.size)

        fun found(keyword: String): Boolean {
            if (keyword.isBlank()) return false
            val needle = if (sensitive) keyword else keyword.lowercase()
            for (i in segments.lastIndex downTo start) {
                if (segments[i].contains(needle, sensitive, whole)) return true
            }
            return (entry.matchCharacterDescription && description?.contains(needle, sensitive, whole) == true) ||
                (entry.matchCharacterPersonality && personality?.contains(needle, sensitive, whole) == true) ||
                (entry.matchScenario && scenario?.contains(needle, sensitive, whole) == true) ||
                (entry.matchCreatorNotes && notes?.contains(needle, sensitive, whole) == true)
        }
        if (!found(entry.key) && entry.keys.none { it != entry.key && found(it) }) return false
        if (!entry.selective || entry.secondaryKeys.isEmpty()) return true
        return when (entry.selectiveLogic) {
            1 -> !entry.secondaryKeys.all(::found)
            2 -> entry.secondaryKeys.none(::found)
            3 -> entry.secondaryKeys.all(::found)
            else -> entry.secondaryKeys.any(::found)
        }
    }
}
