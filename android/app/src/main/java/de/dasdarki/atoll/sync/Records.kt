package de.dasdarki.atoll.sync

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The kinds of records kept in step, in the order parents come before their children. */
enum class Kind(val wire: String, val table: String) {
    Workspace("workspace", "workspace"),
    Island("island", "island"),
    Tab("tab", "tab"),
    ArchivedWorkspace("archived_workspace", "archived_workspace"),
    ArchivedIsland("archived_island", "archived_island"),
    ArchivedTab("archived_tab", "archived_tab"),
    ;

    companion object {
        fun parse(name: String): Kind? = entries.firstOrNull { it.wire == name }
    }
}

object KindSerializer : KSerializer<Kind> {
    override val descriptor = PrimitiveSerialDescriptor("Kind", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Kind) = encoder.encodeString(value.wire)

    override fun deserialize(decoder: Decoder): Kind {
        val name = decoder.decodeString()
        return Kind.parse(name) ?: throw IllegalArgumentException("unknown kind $name")
    }
}

/** One record as the protocol crate of the desktop writes it: `{"kind":..,"data":{..}}`. */
sealed interface Record {
    val kind: Kind

    data class Workspace(val name: String, val order: String) : Record {
        override val kind get() = Kind.Workspace
    }

    data class Island(
        val workspace: String,
        val name: String,
        val color: Long,
        val collapsed: Boolean,
        val order: String,
        val lastUsedAt: Long?,
    ) : Record {
        override val kind get() = Kind.Island
    }

    data class Tab(
        val island: String,
        val url: String,
        val title: String?,
        val pinned: Boolean,
        val order: String,
        val lastUsedAt: Long?,
        val createdAt: Long,
    ) : Record {
        override val kind get() = Kind.Tab
    }

    data class ArchivedWorkspace(val workspace: String?, val name: String, val position: Long) : Record {
        override val kind get() = Kind.ArchivedWorkspace
    }

    data class ArchivedIsland(
        val archivedWorkspace: String,
        val island: String?,
        val name: String,
        val color: Long,
        val position: Long,
    ) : Record {
        override val kind get() = Kind.ArchivedIsland
    }

    data class ArchivedTab(
        val archivedIsland: String,
        val url: String,
        val title: String?,
        val pinned: Boolean,
        val position: Long,
        val lastUsedAt: Long?,
        val createdAt: Long,
        val archivedAt: Long,
        val unused: Boolean,
    ) : Record {
        override val kind get() = Kind.ArchivedTab
    }

    fun toJson(): String {
        val data = buildJsonObject {
            when (val record = this@Record) {
                is Workspace -> {
                    put("name", record.name)
                    put("order", record.order)
                }
                is Island -> {
                    put("workspace", record.workspace)
                    put("name", record.name)
                    put("color", record.color)
                    put("collapsed", record.collapsed)
                    put("order", record.order)
                    put("last_used_at", record.lastUsedAt)
                }
                is Tab -> {
                    put("island", record.island)
                    put("url", record.url)
                    put("title", record.title)
                    put("pinned", record.pinned)
                    put("order", record.order)
                    put("last_used_at", record.lastUsedAt)
                    put("created_at", record.createdAt)
                }
                is ArchivedWorkspace -> {
                    put("workspace", record.workspace)
                    put("name", record.name)
                    put("position", record.position)
                }
                is ArchivedIsland -> {
                    put("archived_workspace", record.archivedWorkspace)
                    put("island", record.island)
                    put("name", record.name)
                    put("color", record.color)
                    put("position", record.position)
                }
                is ArchivedTab -> {
                    put("archived_island", record.archivedIsland)
                    put("url", record.url)
                    put("title", record.title)
                    put("pinned", record.pinned)
                    put("position", record.position)
                    put("last_used_at", record.lastUsedAt)
                    put("created_at", record.createdAt)
                    put("archived_at", record.archivedAt)
                    put("unused", record.unused)
                }
            }
        }
        return JsonObject(mapOf("kind" to JsonPrimitive(kind.wire), "data" to data)).toString()
    }

    companion object {
        fun fromJson(text: String): Record {
            val root = Json.parseToJsonElement(text).jsonObject
            val kind = Kind.parse(root.getValue("kind").jsonPrimitive.content)
                ?: throw IllegalArgumentException("unknown kind")
            val data = root.getValue("data").jsonObject
            fun text(name: String) = data.getValue(name).jsonPrimitive.content
            fun textOrNull(name: String) = data[name]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            fun number(name: String) = data.getValue(name).jsonPrimitive.long
            fun numberOrNull(name: String) = data[name]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
            fun flag(name: String) = data.getValue(name).jsonPrimitive.boolean
            return when (kind) {
                Kind.Workspace -> Workspace(text("name"), text("order"))
                Kind.Island -> Island(
                    text("workspace"), text("name"), number("color"), flag("collapsed"), text("order"),
                    numberOrNull("last_used_at"),
                )
                Kind.Tab -> Tab(
                    text("island"), text("url"), textOrNull("title"), flag("pinned"), text("order"),
                    numberOrNull("last_used_at"), number("created_at"),
                )
                Kind.ArchivedWorkspace -> ArchivedWorkspace(textOrNull("workspace"), text("name"), number("position"))
                Kind.ArchivedIsland -> ArchivedIsland(
                    text("archived_workspace"), textOrNull("island"), text("name"), number("color"), number("position"),
                )
                Kind.ArchivedTab -> ArchivedTab(
                    text("archived_island"), text("url"), textOrNull("title"), flag("pinned"), number("position"),
                    numberOrNull("last_used_at"), number("created_at"), number("archived_at"), flag("unused"),
                )
            }
        }
    }
}

