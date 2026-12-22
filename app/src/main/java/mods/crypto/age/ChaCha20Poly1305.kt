package mods.crypto.age

import java.math.BigInteger

/**
 * ChaCha20-Poly1305 AEAD as specified in RFC 8439.
 *
 * Self-contained implementation (no android.* / javax.crypto AEAD) so the
 * code runs identically on the JVM and on Android.
 */
internal object ChaCha20Poly1305 {

    /**
     * Encrypts [plaintext] (may be empty) and returns ciphertext || tag.
     *
     * @param key 32-byte key
     * @param nonce 12-byte nonce
     * @param aad additional authenticated data (may be null or empty)
     * @throws AgeException if [encrypt] preconditions fail
     */
    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray?): ByteArray {
        require(key.size == 32) { "key must be 32 bytes" }
        require(nonce.size == 12) { "nonce must be 12 bytes" }

        val polyKey = chacha20Block(key, 0, nonce).copyOfRange(0, 32)
        val ciphertext = chacha20Xor(key, 1, nonce, plaintext)
        val tag = poly1305(polyKey, macData(aad, ciphertext))
        return ciphertext + tag
    }

    /**
     * Decrypts [data] (ciphertext || tag) and returns the plaintext,
     * or null if authentication fails.
     */
    fun open(key: ByteArray, nonce: ByteArray, data: ByteArray, aad: ByteArray?): ByteArray? {
        require(key.size == 32) { "key must be 32 bytes" }
        require(nonce.size == 12) { "nonce must be 12 bytes" }
        if (data.size < 16) return null

        val ciphertext = data.copyOfRange(0, data.size - 16)
        val tag = data.copyOfRange(data.size - 16, data.size)

        val polyKey = chacha20Block(key, 0, nonce).copyOfRange(0, 32)
        val expected = poly1305(polyKey, macData(aad, ciphertext))
        if (!constantTimeEquals(expected, tag)) return null

        return chacha20Xor(key, 1, nonce, ciphertext)
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }

    /** AAD || pad16 || ciphertext || pad16 || len(AAD) || len(ciphertext), all lengths little endian 64 bit. */
    private fun macData(aad: ByteArray?, ciphertext: ByteArray): ByteArray {
        val ad = aad ?: ByteArray(0)
        val out = ByteArrayOutputStream()
        out.write(ad)
        pad16(out, ad.size)
        out.write(ciphertext)
        pad16(out, ciphertext.size)
        writeLe64(out, ad.size.toLong())
        writeLe64(out, ciphertext.size.toLong())
        return out.toByteArray()
    }

    private fun pad16(out: ByteArrayOutputStream, length: Int) {
        val rem = length % 16
        if (rem != 0) {
            out.write(ByteArray(16 - rem))
        }
    }

    private fun writeLe64(out: ByteArrayOutputStream, value: Long) {
        for (i in 0 until 8) {
            out.write(((value ushr (8 * i)) and 0xFF).toInt())
        }
    }

    /** Poly1305 MAC ([key] is the 32-byte one-time key, [data] the message). */
    private fun poly1305(key: ByteArray, data: ByteArray): ByteArray {
        // r is clamped per RFC 8439 section 2.5
        var r = BigInteger.ZERO
        for (i in 15 downTo 0) {
            r = r.shiftLeft(8).or(BigInteger.valueOf(key[i].toLong() and 0xFF))
        }
        r = r.and(BigInteger("0ffffffc0ffffffc0ffffffc0fffffff", 16))

        val p = BigInteger.TWO.pow(130).subtract(BigInteger.valueOf(5))
        var acc = BigInteger.ZERO

        var i = 0
        while (i < data.size) {
            val blockLen = minOf(16, data.size - i)
            var n = BigInteger.ONE.shiftLeft(8 * blockLen)
            for (j in blockLen - 1 downTo 0) {
                n = n.or(BigInteger.valueOf(data[i + j].toLong() and 0xFF).shiftLeft(8 * j))
            }
            acc = acc.add(n).multiply(r).mod(p)
            i += 16
        }

        var tag = acc.add(BigInteger.valueOf(key[16].toLong() and 0xFF))
        for (j in 17 until 32) {
            tag = tag.add(BigInteger.valueOf(key[j].toLong() and 0xFF).shiftLeft(8 * (j - 16)))
        }
        tag = tag.and(BigInteger.TWO.pow(128).subtract(BigInteger.ONE))

        val out = ByteArray(16)
        for (j in 0 until 16) {
            out[j] = tag.and(BigInteger.valueOf(0xFF)).toInt().toByte()
            tag = tag.shiftRight(8)
        }
        return out
    }

    /** XORs [data] with the ChaCha20 keystream starting at block [counter]. */
    private fun chacha20Xor(key: ByteArray, counter: Int, nonce: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var blockCounter = counter
        var offset = 0
        while (offset < data.size) {
            val ks = chacha20Block(key, blockCounter, nonce)
            val n = minOf(64, data.size - offset)
            for (i in 0 until n) {
                out[offset + i] = (data[offset + i].toInt() xor ks[i].toInt()).toByte()
            }
            offset += n
            blockCounter++
        }
        return out
    }

    /** Returns the raw 64-byte ChaCha20 block. */
    private fun chacha20Block(key: ByteArray, counter: Int, nonce: ByteArray): ByteArray {
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        for (i in 0 until 8) {
            state[4 + i] = le32(key, i * 4)
        }
        state[12] = counter
        state[13] = le32(nonce, 0)
        state[14] = le32(nonce, 4)
        state[15] = le32(nonce, 8)

        val working = state.copyOf()
        for (round in 0 until 10) {
            quarterRound(working, 0, 4, 8, 12)
            quarterRound(working, 1, 5, 9, 13)
            quarterRound(working, 2, 6, 10, 14)
            quarterRound(working, 3, 7, 11, 15)
            quarterRound(working, 0, 5, 10, 15)
            quarterRound(working, 1, 6, 11, 12)
            quarterRound(working, 2, 7, 8, 13)
            quarterRound(working, 3, 4, 9, 14)
        }

        val out = ByteArray(64)
        for (i in 0 until 16) {
            writeLe32(out, i * 4, working[i] + state[i])
        }
        return out
    }

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = s[d] xor s[a]; s[d] = s[d] rotateLeft 16
        s[c] += s[d]; s[b] = s[b] xor s[c]; s[b] = s[b] rotateLeft 12
        s[a] += s[b]; s[d] = s[d] xor s[a]; s[d] = s[d] rotateLeft 8
        s[c] += s[d]; s[b] = s[b] xor s[c]; s[b] = s[b] rotateLeft 7
    }

    private infix fun Int.rotateLeft(bits: Int): Int =
        (this shl bits) or (this ushr (32 - bits))

    private fun le32(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
                ((data[offset + 1].toInt() and 0xFF) shl 8) or
                ((data[offset + 2].toInt() and 0xFF) shl 16) or
                ((data[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun writeLe32(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private class ByteArrayOutputStream {
        private val buffer = java.io.ByteArrayOutputStream()

        fun write(bytes: ByteArray) {
            buffer.write(bytes)
        }

        fun write(b: Int) {
            buffer.write(b)
        }

        fun toByteArray(): ByteArray = buffer.toByteArray()
    }
}
