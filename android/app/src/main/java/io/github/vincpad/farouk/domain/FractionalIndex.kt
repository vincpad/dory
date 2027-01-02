package io.github.vincpad.farouk.domain

/**
 * Fractional indexing for manual ordering: a key strictly between two keys, so
 * moving an item rewrites only its own `position`.
 *
 * Kotlin port of the npm package `fractional-indexing` 4.0.0 (CC0 1.0, public
 * domain), default alphabet only: base-62 digits, A-Z/a-z integer heads. Must
 * produce the same keys as the web app: checked against
 * shared/fixtures/fractional_index.json. Keys compare by UTF-16 code unit,
 * which is what Kotlin's String.compareTo does.
 */
object FractionalIndex {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val INT_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val ZERO = '0'
    private val SMALLEST_INTEGER = INT_DIGITS[0] + ZERO.toString().repeat(INT_DIGITS.length / 2)

    class InvalidKeyException(
        message: String,
    ) : IllegalArgumentException(message)

    /** A key strictly between [a] and [b] (null = open end); either order. */
    fun keyBetween(
        a: String?,
        b: String?,
    ): String {
        var lo = a
        var hi = b
        lo?.let { validateOrderKey(it) }
        hi?.let { validateOrderKey(it) }
        if (lo != null && hi != null && lo > hi) {
            val tmp = lo
            lo = hi
            hi = tmp
        }
        if (lo == null) {
            if (hi == null) return INT_DIGITS[INT_DIGITS.length / 2].toString() + ZERO
            val ib = integerPart(hi)
            val fb = hi.substring(ib.length)
            if (ib == SMALLEST_INTEGER) return ib + midpoint("", fb)
            if (ib < hi) return ib
            return decrementInteger(ib) ?: throw InvalidKeyException("cannot decrement any more")
        }
        if (hi == null) {
            val ia = integerPart(lo)
            val fa = lo.substring(ia.length)
            return incrementInteger(ia) ?: (ia + midpoint(fa, null))
        }
        val ia = integerPart(lo)
        val fa = lo.substring(ia.length)
        val ib = integerPart(hi)
        val fb = hi.substring(ib.length)
        if (ia == ib) return ia + midpoint(fa, fb)
        val i = incrementInteger(ia) ?: throw InvalidKeyException("cannot increment any more")
        if (i < hi) return i
        return ia + midpoint(fa, null)
    }

    /** [n] keys between [a] and [b], in order. */
    fun keysBetween(
        a: String?,
        b: String?,
        n: Int,
    ): List<String> {
        if (n == 0) return emptyList()
        if (n == 1) return listOf(keyBetween(a, b))
        if (b == null) {
            var c = keyBetween(a, null)
            val result = mutableListOf(c)
            repeat(n - 1) {
                c = keyBetween(c, null)
                result += c
            }
            return result
        }
        if (a == null) {
            var c = keyBetween(null, b)
            val result = mutableListOf(c)
            repeat(n - 1) {
                c = keyBetween(null, c)
                result += c
            }
            return result.reversed()
        }
        val mid = n / 2
        val c = keyBetween(a, b)
        return keysBetween(a, c, mid) + c + keysBetween(c, b, n - mid - 1)
    }

    /** Key after the greatest of [positions] (empty positions ignored). */
    fun keyAfterLast(positions: List<String>): String = keyBetween(positions.filter { it.isNotEmpty() }.maxOrNull(), null)

    private fun digit(c: Char): Int = DIGITS.indexOf(c)

    private fun midpoint(
        a: String,
        b: String?,
    ): String {
        if (b != null && a >= b) throw InvalidKeyException("$a >= $b")
        if (a.lastOrNull() == ZERO || b?.lastOrNull() == ZERO) throw InvalidKeyException("trailing zero")
        if (!b.isNullOrEmpty()) {
            var n = 0
            while (n < b.length && (a.getOrNull(n) ?: ZERO) == b[n]) n++
            if (n > 0) return b.substring(0, n) + midpoint(a.substring(minOf(n, a.length)), b.substring(n))
        }
        val digitA = if (a.isNotEmpty()) digit(a[0]) else 0
        val digitB =
            if (b != null && b.isNotEmpty()) {
                digit(b[0])
            } else if (b != null) {
                0
            } else {
                DIGITS.length
            }
        if (digitB - digitA > 1) {
            // JavaScript Math.round(0.5 * x) for non-negative x.
            val mid = Math.floorDiv(digitA + digitB + 1, 2)
            return DIGITS[mid].toString()
        }
        return if (b != null && b.length > 1) {
            b.substring(0, 1)
        } else {
            DIGITS[digitA] + midpoint(if (a.isEmpty()) "" else a.substring(1), null)
        }
    }

    private fun integerLength(head: Char): Int {
        val i = INT_DIGITS.indexOf(head)
        if (i < 0) throw InvalidKeyException("invalid order key head: $head")
        val half = INT_DIGITS.length / 2
        return if (i < half) half - i + 1 else i - half + 2
    }

    private fun integerPart(key: String): String {
        val len = integerLength(key[0])
        if (len > key.length) throw InvalidKeyException("invalid order key: $key")
        return key.substring(0, len)
    }

    private fun validateOrderKey(key: String) {
        if (key.isEmpty()) throw InvalidKeyException("empty order key")
        if (key == SMALLEST_INTEGER) throw InvalidKeyException("invalid order key: $key")
        val i = integerPart(key)
        val f = key.substring(i.length)
        if (f.lastOrNull() == ZERO) throw InvalidKeyException("invalid order key: $key")
    }

    private fun validateInteger(x: String) {
        if (x.length != integerLength(x[0])) throw InvalidKeyException("invalid integer part of order key: $x")
    }

    private fun incrementInteger(x: String): String? {
        validateInteger(x)
        val head = x[0]
        var trailing = ""
        for (i in x.length - 1 downTo 1) {
            val d = digit(x[i]) + 1
            if (d == DIGITS.length) {
                trailing = ZERO + trailing
            } else {
                return head + x.substring(1, i) + DIGITS[d] + trailing
            }
        }
        val headIndex = INT_DIGITS.indexOf(head)
        if (headIndex == INT_DIGITS.length - 1) return null
        val h = INT_DIGITS[headIndex + 1]
        val delta = integerLength(h) - integerLength(head)
        return h +
            when {
                delta > 0 -> trailing + ZERO
                delta < 0 -> trailing.drop(1)
                else -> trailing
            }
    }

    private fun decrementInteger(x: String): String? {
        validateInteger(x)
        val head = x[0]
        val last = DIGITS.last()
        var trailing = ""
        for (i in x.length - 1 downTo 1) {
            val d = digit(x[i]) - 1
            if (d == -1) {
                trailing = last + trailing
            } else {
                return head + x.substring(1, i) + DIGITS[d] + trailing
            }
        }
        val headIndex = INT_DIGITS.indexOf(head)
        if (headIndex == 0) return null
        val h = INT_DIGITS[headIndex - 1]
        val delta = integerLength(h) - integerLength(head)
        return h +
            when {
                delta > 0 -> trailing + last
                delta < 0 -> trailing.drop(1)
                else -> trailing
            }
    }
}
