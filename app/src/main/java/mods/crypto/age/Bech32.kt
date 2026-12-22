package mods.crypto.age

/**
 * Bech32 as specified by BIP-173 (without the length restrictions), which
 * is what the age key format uses for identities and recipients.
 */
internal object Bech32 {

    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    private const val FROM_BITS = 8
    private const val TO_BITS = 5

    /** Encodes [data] (8-bit) as bech32 with the given HRP, returning lowercase. */
    fun encode(hrp: String, data: ByteArray): String {
        val converted = convertBits(data)
        return encode5bit(hrp.lowercase(), converted)
    }

    private fun encode5bit(hrp: String, data: IntArray): String {
        val checksum = computeChecksum(hrp, data)
        val sb = StringBuilder(hrp.length + 1 + data.size + 6)
        sb.append(hrp.lowercase()).append('1')
        for (v in data + checksum) {
            if (v < 0 || v > 31) throw AgeException("invalid bech32 value: $v")
            sb.append(CHARSET[v])
        }
        return sb.toString()
    }

    /**
     * Decodes a bech32 string, verifying the checksum. The HRP comparison
     * is case insensitive; the string itself must be all lower or all
     * upper case (BIP-173).
     *
     * @return the data part converted back to 8-bit bytes
     * @throws AgeException on malformed input or checksum failure
     */
    fun decode(input: String, expectedHrp: String): ByteArray {
        if (input.length < 8) throw AgeException("bech32 string too short")

        var hasLower = false
        var hasUpper = false
        for (c in input) {
            if (c.code < 33 || c.code > 126) throw AgeException("invalid bech32 character: $c")
            if (c.isLowerCase()) hasLower = true
            if (c.isUpperCase()) hasUpper = true
        }
        if (hasLower && hasUpper) throw AgeException("mixed case bech32 string")

        val s = input.lowercase()
        val one = s.lastIndexOf('1')
        if (one < 1 || one + 7 > s.length) throw AgeException("invalid bech32 separator position")

        val hrp = s.substring(0, one)
        if (hrp != expectedHrp.lowercase()) {
            throw AgeException("unexpected bech32 HRP: expected '$expectedHrp', got '$hrp'")
        }

        val data = IntArray(s.length - one - 1)
        for (i in data.indices) {
            val v = CHARSET.indexOf(s[one + 1 + i])
            if (v < 0) throw AgeException("invalid bech32 character: ${s[one + 1 + i]}")
            data[i] = v
        }

        val checksum = computeChecksum(hrp, data.copyOfRange(0, data.size - 6))
        for (i in 0 until 6) {
            if (checksum[i] != data[data.size - 6 + i]) {
                throw AgeException("invalid bech32 checksum")
            }
        }

        return unconvertBits(data.copyOfRange(0, data.size - 6))
    }

    private fun computeChecksum(hrp: String, data: IntArray): IntArray {
        val values = hrpExpand(hrp) + data + IntArray(6)
        val polymod = polymod(values) xor 1
        return IntArray(6) { i -> (polymod ushr (5 * (5 - i))) and 31 }
    }

    private fun polymod(values: IntArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in GENERATOR.indices) {
                if (((top ushr i) and 1) == 1) {
                    chk = chk xor GENERATOR[i]
                }
            }
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray {
        val result = IntArray(hrp.length * 2 + 1)
        for (i in hrp.indices) {
            result[i] = hrp[i].code ushr 5
            result[hrp.length + 1 + i] = hrp[i].code and 31
        }
        result[hrp.length] = 0
        return result
    }

    /** Regroups 8-bit data into 5-bit values, padding the final group with zeros. */
    private fun convertBits(data: ByteArray): IntArray {
        var acc = 0
        var bits = 0
        val out = IntArray((data.size * FROM_BITS + TO_BITS - 1) / TO_BITS)
        var outIndex = 0

        for (b in data) {
            acc = (acc shl FROM_BITS) or (b.toInt() and 0xFF)
            bits += FROM_BITS
            while (bits >= TO_BITS) {
                bits -= TO_BITS
                out[outIndex++] = (acc ushr bits) and 31
            }
        }
        if (bits > 0) {
            out[outIndex++] = (acc shl (TO_BITS - bits)) and 31
        }
        return out.copyOf(outIndex)
    }

    /** Regroups 5-bit values back into 8-bit bytes, rejecting non-zero padding. */
    private fun unconvertBits(data: IntArray): ByteArray {
        var acc = 0
        var bits = 0
        val maxOut = data.size * TO_BITS / FROM_BITS
        val out = ByteArray(maxOut)
        var outIndex = 0

        for (v in data) {
            acc = (acc shl TO_BITS) or v
            bits += TO_BITS
            while (bits >= FROM_BITS) {
                bits -= FROM_BITS
                out[outIndex++] = ((acc ushr bits) and 0xFF).toByte()
            }
        }
        if (bits >= TO_BITS || (acc and ((1 shl bits) - 1)) != 0) {
            throw AgeException("invalid padding in bech32 data")
        }
        return out.copyOf(outIndex)
    }
}
