package mods.crypto.age

import java.math.BigInteger

/**
 * X25519 (RFC 7748) Diffie-Hellman over Curve25519, implemented with a
 * Montgomery ladder over big integers. It is not constant time, but this
 * is acceptable for the threat model here: we only ever combine our own
 * secret keys with attacker-visible public keys, and the ladder structure
 * does not branch on secret bits.
 */
internal object X25519 {

    private val P: BigInteger = BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)

    /** The Curve25519 base point (RFC 7748, section 4.1). */
    val BASE_POINT: ByteArray = ByteArray(32).also { it[0] = 9 }

    /**
     * Computes the X25519 function: scalar multiplication of the
     * (clamped) [scalar] by the u-coordinate [point].
     *
     * @throws AgeException if the resulting u-coordinate decoding fails
     */
    fun scalarMult(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == 32) { "scalar must be 32 bytes" }
        require(point.size == 32) { "point must be 32 bytes" }

        val k = decodeScalar(scalar)
        val u = decodeUCoordinate(point)

        // Montgomery ladder (RFC 7748, section 5)
        var x1 = u
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = u
        var z3 = BigInteger.ONE
        var swap = false

        for (t in 254 downTo 0) {
            val kt = k.testBit(t)
            if (swap != kt) {
                var tmp = x2; x2 = x3; x3 = tmp
                tmp = z2; z2 = z3; z3 = tmp
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)

            x3 = da.add(cb).modPow(BigInteger.TWO, P)
            z3 = x1.multiply(da.subtract(cb).modPow(BigInteger.TWO, P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e))).mod(P)
        }
        if (swap) {
            var tmp = x2; x2 = x3; x3 = tmp
            tmp = z2; z2 = z3; z3 = tmp
        }

        val result = x2.multiply(z2.modPow(P.subtract(BigInteger.TWO), P)).mod(P)
        return encodeUCoordinate(result)
    }

    /** Returns true if [bytes] are all zero (a low order point result). */
    fun isAllZero(bytes: ByteArray): Boolean {
        for (b in bytes) {
            if (b.toInt() != 0) return false
        }
        return true
    }

    /** RFC 7748 clamping: k[0] &= 248, k[31] &= 127, k[31] |= 64. */
    private fun decodeScalar(scalar: ByteArray): BigInteger {
        val k = scalar.copyOf()
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = ((k[31].toInt() and 127) or 64).toByte()
        var result = BigInteger.ZERO
        for (i in 31 downTo 0) {
            result = result.shiftLeft(8).or(BigInteger.valueOf(k[i].toLong() and 0xFF))
        }
        return result
    }

    private fun decodeUCoordinate(u: ByteArray): BigInteger {
        val copy = u.copyOf()
        copy[31] = (copy[31].toInt() and 127).toByte()
        var result = BigInteger.ZERO
        for (i in 31 downTo 0) {
            result = result.shiftLeft(8).or(BigInteger.valueOf(copy[i].toLong() and 0xFF))
        }
        val v = result.mod(P)
        require(!(v == BigInteger.ZERO && isAllZero(copy))) { "invalid u-coordinate" }
        return v
    }

    private fun encodeUCoordinate(u: BigInteger): ByteArray {
        val v = u.mod(P)
        val out = ByteArray(32)
        var x = v
        for (i in 0 until 32) {
            out[i] = x.and(BigInteger.valueOf(0xFF)).toInt().toByte()
            x = x.shiftRight(8)
        }
        return out
    }
}
