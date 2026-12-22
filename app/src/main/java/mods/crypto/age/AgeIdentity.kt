package mods.crypto.age

import java.security.SecureRandom

/** Base exception for all age crypto errors, with user presentable messages. */
class AgeException(message: String) : Exception(message) {

    companion object {
        private const val serialVersionUID = 1L
    }
}

/**
 * An X25519 age identity (private key). The string representation is a
 * bech32 string with the HRP "AGE-SECRET-KEY-", conventionally displayed
 * in upper case. The matching recipient string uses the HRP "age".
 */
class AgeIdentity(val secretKey: ByteArray) {

    private val publicKeyBytes: ByteArray by lazy {
        X25519.scalarMult(secretKey, X25519.BASE_POINT)
    }

    /** The 32-byte public key (u-coordinate of the secret scalar). */
    fun publicKey(): ByteArray = publicKeyBytes.copyOf()

    /** "AGE-SECRET-KEY-1..." (upper case, as displayed by the age CLI). */
    fun encodedSecretKey(): String =
        Bech32.encode(HRP_SECRET, secretKey).uppercase()

    /** "age1..." (lower case). Safe to share. */
    fun encodedPublicKey(): String =
        Bech32.encode(HRP_RECIPIENT, publicKeyBytes)

    override fun toString(): String = encodedPublicKey()

    companion object {

        const val HRP_SECRET = "AGE-SECRET-KEY-"
        const val HRP_RECIPIENT = "age"
        private val RANDOM = SecureRandom()

        /** Generates a fresh random identity. */
        fun generate(): AgeIdentity {
            val key = ByteArray(32)
            RANDOM.nextBytes(key)
            return AgeIdentity(key)
        }

        /**
         * Parses an "AGE-SECRET-KEY-1..." string (case insensitive).
         * Tolerates surrounding text (e.g. the comment lines that
         * `age-keygen` writes) by using the last whitespace-delimited
         * token.
         *
         * @throws AgeException if the string is not a valid identity
         */
        fun parse(text: String): AgeIdentity {
            val trimmed = lastToken(text)
            if (trimmed.isEmpty()) throw AgeException("empty age identity")
            val bytes = Bech32.decode(trimmed, HRP_SECRET)
            if (bytes.size != 32) {
                throw AgeException("invalid age identity length (${bytes.size} bytes, expected 32)")
            }
            return AgeIdentity(bytes)
        }

        /**
         * Parses an "age1..." recipient string into the raw 32-byte
         * public key. Tolerates surrounding text, like [parse].
         *
         * @throws AgeException if the string is not a valid recipient
         */
        fun parseRecipient(text: String): ByteArray {
            val trimmed = lastToken(text)
            if (trimmed.isEmpty()) throw AgeException("empty age recipient")
            val bytes = Bech32.decode(trimmed, HRP_RECIPIENT)
            if (bytes.size != 32) {
                throw AgeException("invalid age recipient length (${bytes.size} bytes, expected 32)")
            }
            return bytes
        }

        private fun lastToken(text: String): String {
            return text.trim().split(Regex("\\s+")).lastOrNull { it.isNotEmpty() } ?: ""
        }

        /** Formats a raw 32-byte public key as an "age1..." recipient string. */
        fun formatRecipient(publicKey: ByteArray): String =
            Bech32.encode(HRP_RECIPIENT, publicKey)
    }
}
