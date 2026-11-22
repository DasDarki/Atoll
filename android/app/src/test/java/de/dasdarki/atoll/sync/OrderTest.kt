package de.dasdarki.atoll.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderTest {
    @Test
    fun keysMatchTheDesktop() {
        assertEquals("V", Order.between(null, null))
        assertEquals(listOf("F", "V", "k"), Order.spread(3))
        assertEquals("VV", Order.between("V", "W"))
    }

    @Test
    fun insertingAnywhereKeepsEveryKeyInOrder() {
        val keys = Order.spread(5).toMutableList()
        var seed = 7L
        repeat(500) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val at = ((seed ushr 33) % (keys.size + 1)).toInt()
            keys.add(at, Order.between(keys.getOrNull(at - 1), keys.getOrNull(at)))
        }
        assertTrue(keys.zipWithNext().all { (a, b) -> a < b })
        assertTrue(keys.all { it.isNotEmpty() && !it.endsWith('0') })
    }

    @Test
    fun onlyRecordsOutOfOrderGetNewKeys() {
        val fixed = Order.orderKeys(listOf("B", null, "A", "C"))
        assertEquals("B", fixed[0])
        assertEquals("C", fixed[3])
        assertTrue(fixed.zipWithNext().all { (a, b) -> a < b })
    }
}
