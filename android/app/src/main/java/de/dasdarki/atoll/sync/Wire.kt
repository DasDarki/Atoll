package de.dasdarki.atoll.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64

/** The messages of the sync server, as `atoll_sync::wire` defines them. Binary data is base64. */
@Serializable
data class Change(
    @Serializable(with = KindSerializer::class) val kind: Kind,
    val id: String,
    val data: String? = null,
)

@Serializable
data class Push(val changes: List<Change>, @SerialName("key_id") val keyId: String)

@Serializable
data class Pushed(val revision: Long)

@Serializable
data class Stored(
    val revision: Long,
    @Serializable(with = KindSerializer::class) val kind: Kind,
    val id: String,
    val data: String? = null,
    val device: String,
)

@Serializable
data class Changes(val changes: List<Stored>, val cursor: Long, val more: Boolean)

@Serializable
data class Snapshot(val records: List<Stored>, val cursor: Long)

/** The wrapped data key as the server keeps it. */
@Serializable
data class StoredKey(
    @SerialName("key_id") val keyId: String = "",
    val salt: String,
    @SerialName("memory_kib") val memoryKib: Int,
    val passes: Int,
    val wrapped: String,
    val version: Long,
) {
    fun envelope() = KeyEnvelope(keyId, decode(salt), Hardness(memoryKib, passes), decode(wrapped))
}

@Serializable
data class PutKey(
    @SerialName("key_id") val keyId: String,
    val salt: String,
    @SerialName("memory_kib") val memoryKib: Int,
    val passes: Int,
    val wrapped: String,
    val replaces: Long? = null,
) {
    companion object {
        fun of(envelope: KeyEnvelope, replaces: Long?) = PutKey(
            envelope.keyId, encode(envelope.salt), envelope.hardness.memoryKib, envelope.hardness.passes,
            encode(envelope.wrapped), replaces,
        )
    }
}

@Serializable
data class DeviceName(val name: String, val platform: String = "android")

@Serializable
data class Device(
    val id: String,
    val name: String,
    val platform: String? = null,
    @SerialName("last_seen_at") val lastSeenAt: Long,
    val current: Boolean,
)

@Serializable
data class ErrorBody(val error: String, val message: String = "")

@Serializable
data class Event(val revision: Long)

fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
