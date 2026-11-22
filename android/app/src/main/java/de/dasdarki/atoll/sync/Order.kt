package de.dasdarki.atoll.sync

private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

/**
 * Order keys, the same as `atoll_sync::order` on the desktop: strings that sort by byte, where a
 * key between any two others can always be made, so moving one record never touches the others.
 */
object Order {
    /** A key sorting after [lower] and before [upper]; `null` means the start or the end. */
    fun between(lower: String?, upper: String?): String {
        val low = lower.orEmpty()
        if (upper != null) require(low < upper) { "$low does not sort before $upper" }
        val key = midpoint(digits(low), upper?.let(::digits))
        return key.joinToString("") { DIGITS[it].toString() }
    }

    /** [count] keys spread evenly, for giving keys to records that never had one. */
    fun spread(count: Int): List<String> {
        val slots = count.toBigInteger() + java.math.BigInteger.ONE
        var width = 1
        while (62.toBigInteger().pow(width) < slots) width++
        val range = 62.toBigInteger().pow(width)
        return (1..count).map { index ->
            var value = index.toBigInteger() * range / slots
            val digits = IntArray(width)
            for (at in width - 1 downTo 0) {
                digits[at] = (value % 62.toBigInteger()).toInt()
                value /= 62.toBigInteger()
            }
            digits.toList().dropLastWhile { it == 0 }.joinToString("") { DIGITS[it].toString() }
        }
    }

    /**
     * Keys for records in this order: the longest run of keys already ascending is kept, every
     * other record gets a new key between its neighbours, so as few records as possible change.
     */
    fun orderKeys(keys: List<String?>): List<String> {
        val keep = longestAscending(keys)
        val result = ArrayList<String>(keys.size)
        for (index in keys.indices) {
            if (index in keep) {
                result.add(keys[index].orEmpty())
                continue
            }
            val lower = result.lastOrNull()
            val upper = (index + 1 until keys.size).firstOrNull { it in keep }?.let { keys[it] }
            result.add(between(lower, upper))
        }
        return result
    }

    private fun longestAscending(keys: List<String?>): Set<Int> {
        val present = keys.withIndex().filter { !it.value.isNullOrEmpty() }.map { it.index to it.value!! }
        if (present.isEmpty()) return emptySet()
        val length = IntArray(present.size) { 1 }
        val previous = IntArray(present.size) { -1 }
        for (current in present.indices) {
            for (earlier in 0 until current) {
                if (present[earlier].second < present[current].second && length[earlier] + 1 > length[current]) {
                    length[current] = length[earlier] + 1
                    previous[current] = earlier
                }
            }
        }
        var at = present.indices.maxWith(compareBy<Int> { length[it] }.thenByDescending { it })
        val kept = HashSet<Int>()
        while (true) {
            kept.add(present[at].first)
            if (previous[at] < 0) break
            at = previous[at]
        }
        return kept
    }

    private fun digits(key: String): IntArray = IntArray(key.length) { index ->
        DIGITS.indexOf(key[index]).also { require(it >= 0) { "${key[index]} is no digit of an order key" } }
    }

    private fun midpoint(lower: IntArray, upper: IntArray?): List<Int> {
        if (upper != null) {
            var common = 0
            while (common < upper.size && (lower.getOrElse(common) { 0 }) == upper[common]) common++
            if (common > 0) {
                val rest = if (common < lower.size) lower.copyOfRange(common, lower.size) else IntArray(0)
                return upper.take(common) + midpoint(rest, upper.copyOfRange(common, upper.size))
            }
        }
        val low = lower.firstOrNull() ?: 0
        val high = upper?.firstOrNull() ?: 62
        if (high - low > 1) return listOf((low + high) / 2)
        return if (upper != null && upper.size > 1) {
            listOf(upper[0])
        } else {
            val rest = if (lower.size > 1) lower.copyOfRange(1, lower.size) else IntArray(0)
            listOf(low) + midpoint(rest, null)
        }
    }
}
