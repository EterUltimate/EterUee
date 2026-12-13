package com.eterultimate.eteruee.roleplay.data.tavern

import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.serialization.RoleplayJson
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class TavernSyncTest {
    @Test fun preservesBlankGreetingsAndCardKeyOrderIncludingUnknownData() {
        val json = """{
            "vendor":{"v":1}, "data":{
                "notes_x":true, "alternate_greetings":["","  hi, there ",null,4,true,{}],
                "name":"Before", "group_only_greetings":["","next"],
                "extensions":{"legacy":null}
            }, "spec":"chara_card_v3", "alternate_greetings":["stale"]
        }"""
        val original = TavernCharacterCodec.decode(json)
        val saved = RoleplayJson.decodeFromString<Character>(RoleplayJson.encodeToString(original))
        assertEquals(listOf("", "  hi, there ", "4", "true"), saved.alternateGreetings)
        assertEquals(listOf("", "next"), saved.groupOnlyGreetings)
        val output = TavernCharacterCodec.toJsonElement(saved.copy(name = "Edited"), TavernCharacterCardFormat.V3)
        assertEquals(listOf("vendor", "data", "spec", "alternate_greetings"), output.keys.take(4))
        val data = output.getValue("data").jsonObject
        assertEquals(listOf("notes_x", "alternate_greetings", "name", "group_only_greetings"), data.keys.take(4))
        assertEquals(JsonPrimitive("Edited"), data["name"])
        assertEquals(JsonPrimitive(true), data["notes_x"])
        assertEquals(JsonNull, data.getValue("extensions").jsonObject["legacy"])
        assertEquals(data["alternate_greetings"], output["alternate_greetings"])
    }

    @Test fun keepsLegacySingleGreetingAndDoesNotUseStaleRoot() {
        fun greetings(text: String) = TavernCharacterCodec.decode(text).alternateGreetings
        assertEquals(listOf("a, b"), greetings("""{"alternate_greetings":"a, b"}"""))
        assertTrue(greetings("""{"alternate_greetings":""}""").isEmpty())
        assertTrue(greetings("""{"alternate_greetings":["stale"],"data":{"alternate_greetings":[]}}""").isEmpty())
    }

    @Test fun chatHeaderPreservesOrderedCustomKeysAndTypedVariables() {
        val header = """{"custom":"x","chat_metadata":{"v":1,"variables":{"n":7,"m":[1]},"extensions":{"z":null}},"user_name":"Me"}"""
        val decoded = TavernChatCodec.decodeJsonl(sequenceOf(header), Uuid.random())
        val result = TavernChatCodec.encodeJsonl(decoded.metadata, decoded.messages)
        val output = Json.parseToJsonElement(result).jsonObject
        assertEquals(listOf("custom", "chat_metadata", "user_name"), output.keys.take(3))
        assertEquals(Json.parseToJsonElement(header).jsonObject["chat_metadata"], output["chat_metadata"])
    }

    @Test fun legacyGroupIdsUseTheSameNativeKeyAndAmbiguousCardsAreRejected() {
        val card = Character(name = "Alice")
        fun parse(id: String, cards: List<Character> = listOf(card)) = TavernGroupCodec.decode(
            """{"id":$id,"members":["Alice.png"],"disabled_members":["Alice.png"]}""", cards
        )
        val group = parse("1701046282175")
        assertEquals(group.id, parse("\"1701046282175\"").id)
        assertEquals(card.id, group.members.single().characterId)
        assertTrue(group.activeMembers.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { parse("1.5") }
        assertThrows(IllegalArgumentException::class.java) { parse("1", listOf(card, Character(name = "Alice"))) }
    }

    @Test fun resolvesRecognizedSitesAndConfirmsExactOrigins() {
        fun target(raw: String) = TavernExternalImport.resolve(raw).url.toString()
        val uuid = "a7ca95a1-0c88-4e23-91b3-149db1e78ab9"
        assertEquals("https://api.chub.ai/api/characters/user/name", target("user/name"))
        assertEquals("https://api.chub.ai/api/lorebooks/a/b", target("https://chub.ai/Lorebooks/a/b"))
        assertEquals("https://server.pygmalion.chat/api/export/character/$uuid/v2", target(uuid.uppercase()))
        assertEquals("https://botbooru.com/download/png/123", target("https://botbooru.com/character/123"))
        assertEquals("https://aicharactercards.com/wp-json/pngapi/v1/image/645/204", target("AICC/645/204"))
        assertEquals("https://realm.risuai.net/api/v1/download/png-v3/$uuid?non_commercial=true",
            target("https://realm.risuai.net/character/$uuid"))
        val other = "https://chub.ai.example/characters/a/b?hidden=value".toHttpUrl()
        val failure = assertThrows(TavernExternalImport.ApprovalRequired::class.java) {
            TavernExternalImport.checkOrigin(other, emptySet())
        }
        assertEquals("https://chub.ai.example", failure.origin)
        TavernExternalImport.checkOrigin(other, setOf(failure.origin))
        assertThrows(TavernExternalImport.ApprovalRequired::class.java) {
            TavernExternalImport.checkOrigin("https://github.com:444/test".toHttpUrl(), emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) { target("http://example.org/x") }
        assertThrows(IllegalArgumentException::class.java) { target("https://user:pass@chub.ai/characters/project/card") }
        assertThrows(IllegalArgumentException::class.java) { target("https://user:password@example.org/x") }
        assertThrows(IllegalArgumentException::class.java) { ByteArray(8).inputStream().readLimited(7) }
    }
}
