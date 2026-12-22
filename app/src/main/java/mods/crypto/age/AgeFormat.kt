package mods.crypto.age

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Implementation of the age file format (https://age-encryption.org/v1),
 * limited to the X25519 recipient type, plus the strict PEM ASCII armor.
 *
 * Everything is kept in memory; chat messages are small, so no streaming
 * is needed.
 */
object AgeFormat {

    private const val VERSION_LINE = "age-encryption.org/v1"
    private const val X25519_INFO = "age-encryption.org/v1/X25519"
    private const val HEADER_INFO = "header"
    private const val PAYLOAD_INFO = "payload"

    private const val CHUNK_SIZE = 64 * 1024
    private const val FILE_KEY_SIZE = 16
    private const val PAYLOAD_NONCE_SIZE = 16

    private val RANDOM = SecureRandom()

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Encrypts [plaintext] to one or more raw X25519 recipient public keys
     * and returns the raw age file bytes.
     *
     * @throws AgeException if a recipient key is invalid (e.g. low order)
     */
    fun encrypt(plaintext: ByteArray, recipientPublicKeys: List<ByteArray>): ByteArray {
        if (recipientPublicKeys.isEmpty()) {
            throw AgeException("no recipients provided")
        }

        val fileKey = ByteArray(FILE_KEY_SIZE)
        RANDOM.nextBytes(fileKey)

        val header = StringBuilder(VERSION_LINE).append('\n')
        for (publicKey in recipientPublicKeys) {
            header.append(buildX25519Stanza(fileKey, publicKey))
        }

        val macKey = Hkdf.derive(fileKey, ByteArray(0), HEADER_INFO.toByteArray(), 32)
        val headerPrefix = header.toString() + "---"
        val mac = hmacSha256(macKey, headerPrefix.toByteArray())
        header.append("--- ").append(B64.encode(mac, pad = false)).append('\n')

        val payloadNonce = ByteArray(PAYLOAD_NONCE_SIZE)
        RANDOM.nextBytes(payloadNonce)

        return header.toString().toByteArray(Charsets.UTF_8) +
                payloadNonce +
                encryptPayload(payloadNonce, fileKey, plaintext)
    }

    /**
     * Decrypts a raw age file with [identity].
     *
     * @throws AgeException with a user presentable message if the file is
     * malformed or was not encrypted to this identity
     */
    fun decrypt(file: ByteArray, identity: AgeIdentity): ByteArray {
        val parsed = parseHeader(file)

        val fileKey = unwrapFileKey(parsed.stanzas, identity)
            ?: throw AgeException("no stanza matches your age identity (message was encrypted for someone else)")

        // Verify the header MAC before touching the payload.
        val macKey = Hkdf.derive(fileKey, ByteArray(0), HEADER_INFO.toByteArray(), 32)
        val expectedMac = hmacSha256(macKey, parsed.headerPrefix.toByteArray())
        if (!expectedMac.contentEquals(parsed.mac)) {
            throw AgeException("header MAC verification failed")
        }

        if (parsed.payload.size < PAYLOAD_NONCE_SIZE) {
            throw AgeException("payload too short")
        }
        val payloadNonce = parsed.payload.copyOfRange(0, PAYLOAD_NONCE_SIZE)
        val body = parsed.payload.copyOfRange(PAYLOAD_NONCE_SIZE, parsed.payload.size)

        return decryptPayload(payloadNonce, fileKey, body)
    }

    /** Encodes a raw age file as strict PEM ASCII armor. */
    fun armorEncode(file: ByteArray): String {
        val b64 = B64.encode(file, pad = true)
        val sb = StringBuilder(b64.length + 80)
        sb.append("-----BEGIN AGE ENCRYPTED FILE-----\n")
        var i = 0
        while (i < b64.length) {
            val end = minOf(i + 64, b64.length)
            sb.append(b64, i, end).append('\n')
            i = end
        }
        sb.append("-----END AGE ENCRYPTED FILE-----")
        return sb.toString()
    }

    /**
     * Extracts and decodes the first ASCII armor block found in [text],
     * returning the raw age file bytes, or null if the text contains no
     * armor block.
     *
     * @throws AgeException if the block content is not valid armor
     */
    fun armorDecodeFromText(text: String): ByteArray? {
        val block = extractArmorBlock(text) ?: return null
        val begin = "-----BEGIN AGE ENCRYPTED FILE-----"
        val end = "-----END AGE ENCRYPTED FILE-----"
        val inner = block.removePrefix(begin).removeSuffix(end)
        return B64.decode(inner, padded = true)
    }

    /** Returns the first armored age block in [text], or null. */
    fun extractArmorBlock(text: String): String? {
        val begin = "-----BEGIN AGE ENCRYPTED FILE-----"
        val end = "-----END AGE ENCRYPTED FILE-----"
        val start = text.indexOf(begin)
        if (start < 0) return null
        val stop = text.indexOf(end, start + begin.length)
        if (stop < 0) return null
        return text.substring(start, stop + end.length)
    }

    /** True if [text] contains an armored age payload. */
    fun containsArmoredPayload(text: String): Boolean {
        return text.contains("-----BEGIN AGE ENCRYPTED FILE-----")
    }

    // ------------------------------------------------------------------
    // Header / stanza handling
    // ------------------------------------------------------------------

    private class ParsedHeader(
        val headerPrefix: String,
        val stanzas: List<Stanza>,
        val mac: ByteArray,
        val payload: ByteArray
    )

    private class Stanza(val args: List<String>, val body: ByteArray)

    private fun parseHeader(file: ByteArray): ParsedHeader {
        val text = String(file, Charsets.UTF_8)
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0] != VERSION_LINE) {
            throw AgeException("not an age file (missing version line)")
        }

        var index = 1
        val stanzas = ArrayList<Stanza>()
        var headerPrefix: String? = null
        var mac: ByteArray? = null

        while (index < lines.size) {
            val line = lines[index]

            if (line.startsWith("---")) {
                if (!line.startsWith("--- ")) throw AgeException("invalid header MAC line")
                mac = B64.decode(line.substring(4), padded = false)
                if (mac.size != 32) throw AgeException("invalid header MAC length")
                // The MAC input is everything up to and including "---".
                headerPrefix = lines.subList(0, index).joinToString("\n") + "\n---"
                break
            }

            if (!line.startsWith("-> ")) throw AgeException("unexpected line in age header")
            val args = line.substring(3).split(' ').filter { it.isNotEmpty() }

            // The stanza body is wrapped at 64 columns and ends at the
            // first line shorter than 64 characters (which may be empty).
            index++
            val body = StringBuilder()
            while (index < lines.size) {
                val bodyLine = lines[index]
                body.append(bodyLine)
                index++
                if (bodyLine.length < 64) break
            }
            stanzas.add(Stanza(args, B64.decode(body.toString(), padded = false)))
        }

        if (mac == null || headerPrefix == null) {
            throw AgeException("age header has no MAC line")
        }

        // Everything after the MAC line (including its trailing LF) is payload.
        val headerText = headerPrefix + " " + B64.encode(mac, pad = false) + "\n"
        val payloadStart = headerText.toByteArray(Charsets.UTF_8).size
        if (payloadStart > file.size) {
            throw AgeException("age payload is missing")
        }
        val payload = file.copyOfRange(payloadStart, file.size)

        return ParsedHeader(headerPrefix, stanzas, mac, payload)
    }

    private fun buildX25519Stanza(fileKey: ByteArray, recipientPublicKey: ByteArray): String {
        val ephemeralSecret = ByteArray(32)
        RANDOM.nextBytes(ephemeralSecret)

        val ephemeralShare = X25519.scalarMult(ephemeralSecret, X25519.BASE_POINT)
        val sharedSecret = X25519.scalarMult(ephemeralSecret, recipientPublicKey)
        if (X25519.isAllZero(sharedSecret)) {
            throw AgeException("invalid recipient key (low order point)")
        }

        val salt = ephemeralShare + recipientPublicKey
        val wrapKey = Hkdf.derive(sharedSecret, salt, X25519_INFO.toByteArray(), 32)
        val wrapped = ChaCha20Poly1305.seal(wrapKey, ByteArray(12), fileKey, aad = null)

        return "-> X25519 " + B64.encode(ephemeralShare, pad = false) + "\n" +
                B64.encode(wrapped, pad = false) + "\n"
    }

    private fun unwrapFileKey(stanzas: List<Stanza>, identity: AgeIdentity): ByteArray? {
        for (stanza in stanzas) {
            if (stanza.args.size != 2 || stanza.args[0] != "X25519") continue
            if (stanza.body.size != 32) continue

            val ephemeralShare = try {
                B64.decode(stanza.args[1], padded = false)
            } catch (e: AgeException) {
                continue
            }
            if (ephemeralShare.size != 32) continue

            val sharedSecret = try {
                X25519.scalarMult(identity.secretKey, ephemeralShare)
            } catch (e: Exception) {
                continue
            }
            if (X25519.isAllZero(sharedSecret)) continue

            val salt = ephemeralShare + identity.publicKey()
            val wrapKey = Hkdf.derive(sharedSecret, salt, X25519_INFO.toByteArray(), 32)

            val fileKey = ChaCha20Poly1305.open(wrapKey, ByteArray(12), stanza.body, aad = null)
                ?: continue

            return fileKey
        }
        return null
    }

    // ------------------------------------------------------------------
    // Payload chunking
    // ------------------------------------------------------------------

    private fun encryptPayload(payloadNonce: ByteArray, fileKey: ByteArray, plaintext: ByteArray): ByteArray {
        val payloadKey = Hkdf.derive(fileKey, payloadNonce, PAYLOAD_INFO.toByteArray(), 32)
        val out = ByteArrayOutputStream(plaintext.size + plaintext.size / CHUNK_SIZE * 16 + 32)

        if (plaintext.isEmpty()) {
            // The whole payload is empty: one empty final chunk.
            out.write(ChaCha20Poly1305.seal(payloadKey, chunkNonce(0, last = true), ByteArray(0), aad = null))
        } else {
            var offset = 0
            var counter: Long = 0
            while (offset < plaintext.size) {
                val size = minOf(CHUNK_SIZE, plaintext.size - offset)
                val chunk = plaintext.copyOfRange(offset, offset + size)
                offset += size
                val isLast = offset == plaintext.size
                out.write(ChaCha20Poly1305.seal(payloadKey, chunkNonce(counter, isLast), chunk, aad = null))
                counter++
            }
        }
        return out.toByteArray()
    }

    private fun decryptPayload(payloadNonce: ByteArray, fileKey: ByteArray, body: ByteArray): ByteArray {
        val payloadKey = Hkdf.derive(fileKey, payloadNonce, PAYLOAD_INFO.toByteArray(), 32)
        val out = ByteArrayOutputStream(body.size)

        var offset = 0
        var counter: Long = 0
        while (offset < body.size) {
            val size = minOf(CHUNK_SIZE + 16, body.size - offset)
            val isLast = offset + size >= body.size
            val chunk = body.copyOfRange(offset, offset + size)

            val plain = ChaCha20Poly1305.open(payloadKey, chunkNonce(counter, isLast), chunk, aad = null)
                ?: throw AgeException("payload authentication failed (wrong key or corrupted data)")

            if (isLast && plain.isEmpty() && counter > 0) {
                throw AgeException("empty final chunk")
            }
            out.write(plain)
            offset += size
            counter++
        }
        return out.toByteArray()
    }

    /**
     * Builds the 12-byte ChaCha20 nonce for a payload chunk: the first
     * 11 bytes are the big endian chunk counter, the last byte is 0x01
     * for the final chunk and 0x00 otherwise.
     */
    private fun chunkNonce(counter: Long, last: Boolean): ByteArray {
        val nonce = ByteArray(12)
        var c = counter
        for (i in 10 downTo 0) {
            nonce[i] = (c and 0xFF).toByte()
            c = c ushr 8
        }
        nonce[11] = if (last) 0x01 else 0x00
        return nonce
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
