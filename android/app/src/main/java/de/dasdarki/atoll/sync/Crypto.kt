package de.dasdarki.atoll.sync

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.MessageDigest
import java.security.SecureRandom

/** The passphrase or recovery key does not fit, or a sealed block was changed. */
class WrongKeyException(message: String) : Exception(message)

private const val FORMAT: Byte = 1
private const val NONCE_LENGTH = 24
private const val SALT_LENGTH = 16
private const val KEY_LENGTH = 32
private val WrapContext = "atoll/1/key".toByteArray()
private val random = SecureRandom()

/**
 * The key all records of an account are sealed with, the same format as the desktop:
 * XChaCha20-Poly1305 as libsodium's `crypto_aead_xchacha20poly1305_ietf`, with
 * `atoll/1/<kind>/<id>` as associated data.
 */
class DataKey(private val bytes: ByteArray) {
    init {
        require(bytes.size == KEY_LENGTH) { "a data key has 32 bytes" }
    }

    fun bytes(): ByteArray = bytes.copyOf()

    /** A name for the key that gives nothing of it away, compared to notice a reset elsewhere. */
    val id: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("atoll/1/key-id/".toByteArray())
        digest.update(bytes)
        digest.digest().take(16).joinToString("") { "%02x".format(it) }
    }

    /** The key written for people: 52 letters and digits in groups of four. */
    fun recoveryKey(): String = Base32.encode(bytes).chunked(4).joinToString("-")

    fun seal(kind: Kind, id: String, plaintext: ByteArray): ByteArray =
        sealWith(bytes, recordContext(kind, id), plaintext, randomBytes(NONCE_LENGTH))

    fun open(kind: Kind, id: String, sealed: ByteArray): ByteArray = openWith(bytes, recordContext(kind, id), sealed)

    fun sealRecord(id: String, record: Record): ByteArray = seal(record.kind, id, record.toJson().toByteArray())

    /** Opens a sealed record and makes sure it is of the kind it was stored as. */
    fun openRecord(kind: Kind, id: String, sealed: ByteArray): Record {
        val record = Record.fromJson(String(open(kind, id, sealed)))
        if (record.kind != kind) throw WrongKeyException("the record is of another kind")
        return record
    }

    companion object {
        fun generate(): DataKey = DataKey(randomBytes(KEY_LENGTH))

        /** Reads a recovery key as [recoveryKey] writes it; case, spaces and dashes do not matter. */
        fun fromRecoveryKey(text: String): DataKey {
            val cleaned = text.filter { it.isLetterOrDigit() }.uppercase()
            val bytes = Base32.decode(cleaned) ?: throw WrongKeyException("the recovery key has a typo")
            if (bytes.size != KEY_LENGTH) throw WrongKeyException("the recovery key is not complete")
            return DataKey(bytes)
        }
    }
}

/** How hard turning a passphrase into a key is; the default is the one of the desktop. */
data class Hardness(val memoryKib: Int = 64 * 1024, val passes: Int = 3)

/** The data key wrapped by the sync passphrase, the only form in which it reaches the server. */
class KeyEnvelope(val keyId: String, val salt: ByteArray, val hardness: Hardness, val wrapped: ByteArray) {
    /** The data key, if [passphrase] is the one it was wrapped with. Takes a second or two. */
    fun unwrap(passphrase: String): DataKey {
        val wrapping = derive(passphrase, salt, hardness)
        val bytes = try {
            openWith(wrapping, WrapContext, wrapped)
        } catch (error: WrongKeyException) {
            throw WrongKeyException("the passphrase does not fit")
        }
        return DataKey(bytes)
    }

    companion object {
        /** Wraps [key] with [passphrase] and a fresh salt. Takes a second or two. */
        fun wrap(key: DataKey, passphrase: String, hardness: Hardness = Hardness()): KeyEnvelope {
            val salt = randomBytes(SALT_LENGTH)
            val wrapping = derive(passphrase, salt, hardness)
            return KeyEnvelope(key.id, salt, hardness, sealWith(wrapping, WrapContext, key.bytes(), randomBytes(NONCE_LENGTH)))
        }
    }
}

/** Turns a passphrase into a wrapping key, like libsodium's `crypto_pwhash` with Argon2id 1.3. */
internal fun derive(passphrase: String, salt: ByteArray, hardness: Hardness): ByteArray {
    val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
        .withVersion(Argon2Parameters.ARGON2_VERSION_13)
        .withIterations(hardness.passes)
        .withMemoryAsKB(hardness.memoryKib)
        .withParallelism(1)
        .withSalt(salt)
        .build()
    val generator = Argon2BytesGenerator()
    generator.init(parameters)
    val key = ByteArray(KEY_LENGTH)
    generator.generateBytes(passphrase.toByteArray(Charsets.UTF_8), key)
    return key
}

internal fun sealWith(key: ByteArray, context: ByteArray, plaintext: ByteArray, nonce: ByteArray): ByteArray {
    val cipher = chacha(key, nonce, context, encrypt = true)
    val output = ByteArray(cipher.getOutputSize(plaintext.size))
    val written = cipher.processBytes(plaintext, 0, plaintext.size, output, 0)
    cipher.doFinal(output, written)
    return byteArrayOf(FORMAT) + nonce + output
}

internal fun openWith(key: ByteArray, context: ByteArray, block: ByteArray): ByteArray {
    if (block.isEmpty() || block[0] != FORMAT || block.size < 1 + NONCE_LENGTH + 16) {
        throw WrongKeyException("the block is not in a known format")
    }
    val nonce = block.copyOfRange(1, 1 + NONCE_LENGTH)
    val sealed = block.copyOfRange(1 + NONCE_LENGTH, block.size)
    val cipher = chacha(key, nonce, context, encrypt = false)
    val output = ByteArray(cipher.getOutputSize(sealed.size))
    return try {
        val written = cipher.processBytes(sealed, 0, sealed.size, output, 0)
        val total = written + cipher.doFinal(output, written)
        output.copyOf(total)
    } catch (error: InvalidCipherTextException) {
        throw WrongKeyException("the block does not open with this key")
    }
}

/** XChaCha20-Poly1305: HChaCha20 turns the first 16 nonce bytes into a subkey for the IETF cipher. */
private fun chacha(key: ByteArray, nonce: ByteArray, context: ByteArray, encrypt: Boolean): ChaCha20Poly1305 {
    val subkey = hChaCha20(key, nonce.copyOfRange(0, 16))
    val shortNonce = ByteArray(4) + nonce.copyOfRange(16, 24)
    return ChaCha20Poly1305().apply {
        init(encrypt, AEADParameters(KeyParameter(subkey), 128, shortNonce, context))
    }
}

internal fun hChaCha20(key: ByteArray, nonce: ByteArray): ByteArray {
    val state = IntArray(16)
    state[0] = 0x61707865
    state[1] = 0x3320646e
    state[2] = 0x79622d32
    state[3] = 0x6b206574
    for (index in 0 until 8) state[4 + index] = littleEndian(key, index * 4)
    for (index in 0 until 4) state[12 + index] = littleEndian(nonce, index * 4)
    repeat(10) {
        quarter(state, 0, 4, 8, 12)
        quarter(state, 1, 5, 9, 13)
        quarter(state, 2, 6, 10, 14)
        quarter(state, 3, 7, 11, 15)
        quarter(state, 0, 5, 10, 15)
        quarter(state, 1, 6, 11, 12)
        quarter(state, 2, 7, 8, 13)
        quarter(state, 3, 4, 9, 14)
    }
    val out = ByteArray(32)
    intArrayOf(0, 1, 2, 3, 12, 13, 14, 15).forEachIndexed { slot, word ->
        for (shift in 0 until 4) out[slot * 4 + shift] = (state[word] ushr (8 * shift)).toByte()
    }
    return out
}

private fun quarter(state: IntArray, a: Int, b: Int, c: Int, d: Int) {
    state[a] += state[b]; state[d] = (state[d] xor state[a]).rotateLeft(16)
    state[c] += state[d]; state[b] = (state[b] xor state[c]).rotateLeft(12)
    state[a] += state[b]; state[d] = (state[d] xor state[a]).rotateLeft(8)
    state[c] += state[d]; state[b] = (state[b] xor state[c]).rotateLeft(7)
}

private fun littleEndian(bytes: ByteArray, at: Int): Int =
    (bytes[at].toInt() and 0xff) or
        ((bytes[at + 1].toInt() and 0xff) shl 8) or
        ((bytes[at + 2].toInt() and 0xff) shl 16) or
        ((bytes[at + 3].toInt() and 0xff) shl 24)

private fun recordContext(kind: Kind, id: String): ByteArray = "atoll/1/${kind.wire}/$id".toByteArray()

private fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

/** RFC 4648 base32 without padding, as the recovery key is written. */
internal object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun encode(bytes: ByteArray): String = buildString {
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                append(ALPHABET[(buffer ushr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) append(ALPHABET[(buffer shl (5 - bits)) and 31])
    }

    fun decode(text: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (character in text) {
            val value = ALPHABET.indexOf(character)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                out.write((buffer ushr (bits - 8)) and 0xff)
                bits -= 8
            }
        }
        if (bits >= 5 || buffer and ((1 shl bits) - 1) != 0) return null
        return out.toByteArray()
    }
}
