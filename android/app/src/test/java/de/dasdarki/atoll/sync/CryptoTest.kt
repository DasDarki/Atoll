package de.dasdarki.atoll.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CryptoTest {
    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun sealingMatchesLibsodiumAndTheDesktop() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(24) { (0x40 + it).toByte() }
        val context = "atoll/1/tab/01890a5d-ac96-4b4e-8f3c-7a1b2c3d4e5f".toByteArray()
        val plaintext = """{"kind":"tab","data":{"url":"https://example.org/"}}""".toByteArray()
        val block = sealWith(key, context, plaintext, nonce)
        val expected = hex(
            "af1b6e19be845b2cad80e6dc8db047f6f3cecce6292271ef185ddf7f2b6c57e4668a38417af7fc7192c2982924b5a896b44900957fc05c541b7750781ded306338d3fd5a",
        )
        assertEquals(1, block[0].toInt())
        assertArrayEquals(nonce, block.copyOfRange(1, 25))
        assertArrayEquals(expected, block.copyOfRange(25, block.size))
        assertArrayEquals(plaintext, openWith(key, context, block))
    }

    @Test
    fun derivingMatchesLibsodiumAndTheDesktop() {
        val salt = ByteArray(16) { (0x10 + it).toByte() }
        assertArrayEquals(
            hex("04cbe78a359a6d39be1f2a1f1b9612ae465d43aaf731e8b6693fcd02b8737124"),
            derive("korrekt pferd batterie", salt, Hardness()),
        )
    }

    @Test
    fun theKeyIsNamedAndWrittenLikeOnTheDesktop() {
        val key = DataKey(ByteArray(32) { it.toByte() })
        assertEquals("7c657151f2ad0e059449542c0d44900c", key.id)
        assertEquals("AAAQ-EAYE-AUDA-OCAJ-BIFQ-YDIO-B4IB-CEQT-CQKR-MFYY-DENB-WHA5-DYPQ", key.recoveryKey())
        assertEquals(key.id, DataKey.fromRecoveryKey("aaaq eaye-auda ocaj bifq ydio b4ib ceqt cqkr mfyy denb wha5 dypq").id)
        assertThrows(WrongKeyException::class.java) { DataKey.fromRecoveryKey("AAAQ-EAYE") }
    }

    @Test
    fun aRecordOpensOnlyWhereItWasSealed() {
        val key = DataKey.generate()
        val record = Record.Workspace("Arbeit", "V")
        val sealed = key.sealRecord("id-1", record)
        assertEquals(record, key.openRecord(Kind.Workspace, "id-1", sealed))
        assertThrows(WrongKeyException::class.java) { key.openRecord(Kind.Workspace, "id-2", sealed) }
        assertThrows(WrongKeyException::class.java) { key.openRecord(Kind.Island, "id-1", sealed) }
        assertThrows(WrongKeyException::class.java) { DataKey.generate().openRecord(Kind.Workspace, "id-1", sealed) }
    }

    @Test
    fun theWrappedKeyOpensOnlyWithItsPassphrase() {
        val key = DataKey.generate()
        val envelope = KeyEnvelope.wrap(key, "geheim", Hardness(memoryKib = 64, passes = 1))
        assertEquals(key.id, envelope.unwrap("geheim").id)
        assertThrows(WrongKeyException::class.java) { envelope.unwrap("falsch") }
    }
}
