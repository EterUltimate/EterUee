package com.eterultimate.eteruee.roleplay.data.tavern

import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.Group
import com.eterultimate.eteruee.roleplay.data.model.GroupMember
import com.eterultimate.eteruee.roleplay.data.serialization.RoleplayJson
import kotlinx.serialization.json.*
import java.util.UUID
import kotlin.uuid.Uuid

/** Older Tavern group manifests store Date.now() as a number; native storage uses UUIDs. */
object TavernGroupCodec {
    fun decode(json: String, characters: List<Character>): Group {
        val root = RoleplayJson.parseToJsonElement(json).jsonObject
        val value = root.getValue("id").jsonPrimitive
        require(value.isString || value.longOrNull != null || value.content.toULongOrNull() != null) {
            "群组 ID 必须是字符串或整数"
        }
        val id = value.content.also { require(it.isNotBlank()) { "群组 ID 不能为空" } }
        val groupId = Uuid.parse(UUID.nameUUIDFromBytes("tavern:group:$id".encodeToByteArray()).toString())
        val disabled = (root["disabled_members"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()
        val active = mutableSetOf<Uuid>()
        val members = (root["members"] as? JsonArray).orEmpty().map { item ->
            val key = item.jsonPrimitive.content
            val match = characters.singleOrNull { it.id.toString() == key }
                ?: characters.singleOrNull { (it.tavernLayout?.get("avatar") as? JsonPrimitive)?.content == key }
                ?: characters.singleOrNull { it.name == key.removeSuffix(".png") }
            requireNotNull(match) { "未找到唯一匹配的角色卡 · $key" }
            if (key !in disabled) active += match.id
            GroupMember(characterId = match.id, name = match.name)
        }
        return Group(
            id = groupId,
            name = root["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: id,
            description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            members = members.distinctBy { it.characterId },
            activeMembers = active
        )
    }
}
