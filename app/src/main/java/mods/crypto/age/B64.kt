package mods.crypto.age

/**
 * Standard RFC 4648 base64 implementation, both padded and unpadded.
 *
 * The age format uses unpadded, canonical base64 inside the header, and
 * padded base64 for the ASCII armor (strict PEM). We cannot use
 * android.util.Base64 here because the crypto core must also run on a
 * plain JVM (for the test suite), so this is a self-contained
 * implementation.
 */
internal object B64 {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private val INDEX = IntArray(256) { -1 }.also { table ->
        for (i in ALPHABET.indices) {
            table[ALPHABET[i].code] = i
        }
        table['='.code] = 0
    }

    /**
     * Encodes [data] as base64. When [pad] is true the output is padded
     * with '=' characters (RFC 4648), otherwise the padding is omitted
     * (which is what the age header format requires).
     */
    fun encode(data: ByteArray, pad: Boolean): String {
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i + 2 < data.size) {
            val n = (data[i].toInt() and 0xFF) shl 16 or
                    ((data[i + 1].toInt() and 0xFF) shl 8) or
                    (data[i + 2].toInt() and 0xFF)
            appendQuadruple(sb, n, 4)
            i += 3
        }
        val remaining = data.size - i
        if (remaining == 1) {
            val n = (data[i].toInt() and 0xFF) shl 16
            appendQuadruple(sb, n, 2)
        } else if (remaining == 2) {
            val n = (data[i].toInt() and 0xFF) shl 16 or
                    ((data[i + 1].toInt() and 0xFF) shl 8)
            appendQuadruple(sb, n, 3)
        }
        if (pad) {
            while (sb.length % 4 != 0) sb.append('=')
        }
        return sb.toString()
    }

    private fun appendQuadruple(sb: StringBuilder, n: Int, chars: Int) {
        sb.append(ALPHABET[(n ushr 18) and 0x3F])
        sb.append(ALPHABET[(n ushr 12) and 0x3F])
        if (chars > 2) sb.append(ALPHABET[(n ushr 6) and 0x3F])
        if (chars > 3) sb.append(ALPHABET[n and 0x3F])
    }

    /**
     * Decodes base64. When [padded] is true, padding is required and
     * whitespace/newlines are tolerated between lines. When false, any
     * '=' is rejected, mirroring age's requirement that header base64 is
     * unpadded and canonical.
     *
     * @throws AgeException on invalid or non-canonical input
     */
    fun decode(input: String, padded: Boolean): ByteArray {
        val s = if (padded) buildString {
            for (c in input) {
                if (c == '\n' || c == '\r' || c == ' ' || c == '\t') continue
                append(c)
            }
        } else input

        if (!padded && s.isNotEmpty() && s.length % 4 == 1) {
            throw AgeException("invalid base64 length")
        }
        val padding = if (padded) {
            when {
                s.isEmpty() -> 0
                s.length % 4 == 0 && s.endsWith("==") -> 2
                s.length % 4 == 0 && s.endsWith("=") -> 1
                s.length % 4 == 0 -> 0
                else -> throw AgeException("invalid padded base64 length")
            }
        } else 0

        val byteCount = if (padded) {
            s.length / 4 * 3 - padding
        } else {
            s.length * 3 / 4
        }
        val out = ByteArray(byteCount)

        var outIndex = 0
        var buffer = 0
        var bits = 0
        for (c in s) {
            if (c == '=') break
            if (c.code > 255) throw AgeException("invalid base64 character")
            val v = INDEX[c.code]
            if (v < 0) throw AgeException("invalid base64 character: $c")
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                if (outIndex >= out.size) throw AgeException("invalid base64 length")
                out[outIndex++] = ((buffer ushr bits) and 0xFF).toByte()
            }
        }
        if (outIndex != out.size) throw AgeException("inconsistent base64 decoding")

        // Enforce canonical encoding: re-encoding must reproduce the input.
        if (encode(out, padded) != s) {
            throw AgeException("non-canonical base64 encoding")
        }
        return out
    }
}
