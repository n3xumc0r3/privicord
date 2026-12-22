package mods.crypto

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

import mods.DiscordTools
import mods.crypto.age.AgeFormat
import mods.crypto.age.AgeIdentity
import mods.dialog.Dialogs
import mods.preference.Prefs
import mods.utils.ClipboardUtil
import mods.utils.LogUtils
import mods.utils.ToastUtil
import mods.view.dp

import org.json.JSONArray
import org.json.JSONObject

/**
 * Privicord age encryption facade.
 *
 * Ties the pure crypto core ([mods.crypto.age]) to Discord: identity
 * storage, a local contact list of recipient public keys, and the
 * dialogs used from the message action sheet ("Copy Encrypted" /
 * "Decrypt").
 */
object PrivicordCrypto {

    private const val TAG = "PrivicordCrypto"
    private const val PREF_IDENTITY = "privicord.age.identity"
    private const val PREF_CONTACTS = "privicord.age.contacts"

    // ------------------------------------------------------------------
    // Identity
    // ------------------------------------------------------------------

    @JvmStatic
    fun hasIdentity(): Boolean = getIdentity() != null

    /** Returns the stored identity, or null if none was generated yet. */
    @JvmStatic
    fun getIdentity(): AgeIdentity? {
        val stored = Prefs.getString(PREF_IDENTITY, "") ?: return null
        if (stored.isEmpty()) return null
        return try {
            AgeIdentity.parse(stored)
        } catch (e: Throwable) {
            LogUtils.log(TAG, "stored identity is invalid", e)
            null
        }
    }

    @JvmStatic
    fun setIdentity(identity: AgeIdentity) {
        Prefs.setString(PREF_IDENTITY, identity.encodedSecretKey())
    }

    /** Generates a new identity and stores it, replacing the old one. */
    @JvmStatic
    fun generateIdentity(): AgeIdentity {
        return AgeIdentity.generate().also { setIdentity(it) }
    }

    /**
     * Imports an identity from pasted text.
     *
     * @throws mods.crypto.age.AgeException on invalid input
     */
    @JvmStatic
    fun importIdentity(text: String): AgeIdentity {
        return AgeIdentity.parse(text).also { setIdentity(it) }
    }

    @JvmStatic
    fun deleteIdentity() {
        Prefs.remove(PREF_IDENTITY)
    }

    // ------------------------------------------------------------------
    // Contacts
    // ------------------------------------------------------------------

    data class Contact(val name: String, val publicKey: String)

    @JvmStatic
    fun getContacts(): List<Contact> {
        val raw = Prefs.getString(PREF_CONTACTS, "") ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val name = obj.optString("name", "")
                val key = obj.optString("key", "")
                if (name.isEmpty() || key.isEmpty()) null else Contact(name, key)
            }
        } catch (e: Throwable) {
            LogUtils.log(TAG, "failed to parse contacts", e)
            emptyList()
        }
    }

    @JvmStatic
    fun saveContacts(contacts: List<Contact>) {
        val array = JSONArray()
        for (c in contacts) {
            array.put(JSONObject().put("name", c.name).put("key", c.publicKey))
        }
        Prefs.setString(PREF_CONTACTS, array.toString())
    }

    /**
     * Adds a contact after validating the recipient key.
     *
     * @throws mods.crypto.age.AgeException on invalid key
     */
    @JvmStatic
    fun addContact(name: String, keyText: String): Contact {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) throw mods.crypto.age.AgeException("contact name is empty")
        // Normalize to canonical form so we never store junk.
        val canonical = AgeIdentity.formatRecipient(AgeIdentity.parseRecipient(keyText))
        val contacts = getContacts().filter { it.name != cleanName }
        val contact = Contact(cleanName, canonical)
        saveContacts(contacts + contact)
        return contact
    }

    @JvmStatic
    fun removeContact(name: String) {
        saveContacts(getContacts().filter { it.name != name })
    }

    // ------------------------------------------------------------------
    // Core operations
    // ------------------------------------------------------------------

    /**
     * Encrypts [text] to the given recipient key strings, returning the
     * ASCII armored ciphertext.
     *
     * @throws mods.crypto.age.AgeException on invalid recipient or input
     */
    @JvmStatic
    fun encryptTo(text: String, recipientKeys: List<String>): String {
        if (text.isEmpty()) throw mods.crypto.age.AgeException("nothing to encrypt")
        if (recipientKeys.isEmpty()) throw mods.crypto.age.AgeException("no recipients selected")
        val recipients = recipientKeys.map { AgeIdentity.parseRecipient(it) }
        val file = AgeFormat.encrypt(text.toByteArray(Charsets.UTF_8), recipients)
        return AgeFormat.armorEncode(file)
    }

    /**
     * Finds the first age armor block in [text] and decrypts it with the
     * stored identity, returning the plaintext.
     *
     * @throws mods.crypto.age.AgeException with a user friendly message
     */
    @JvmStatic
    fun decryptText(text: String): String {
        val identity = getIdentity()
            ?: throw mods.crypto.age.AgeException("you have no age identity yet — generate one in Privicord settings first")
        val file = AgeFormat.armorDecodeFromText(text)
            ?: throw mods.crypto.age.AgeException("this message does not contain an age encrypted block")
        val plain = AgeFormat.decrypt(file, identity)
        return String(plain, Charsets.UTF_8)
    }

    /** True if [text] contains an armored age payload (see [AgeFormat]). */
    @JvmStatic
    fun containsAgePayload(text: String): Boolean = AgeFormat.containsArmoredPayload(text)

    // ------------------------------------------------------------------
    // UI entry points (used by SheetConfig and the settings screen)
    // ------------------------------------------------------------------

    /**
     * Shows the "encrypt" flow for [text]: pick a contact (or paste a
     * raw age1... key), then copies the armored result to the clipboard.
     */
    @JvmStatic
    fun showEncryptDialog(activity: Activity, text: String) {
        val contacts = getContacts()
        if (contacts.isEmpty()) {
            promptRecipientKey(activity, text)
            return
        }

        val names = contacts.map { it.name }.toTypedArray()
        Dialogs.newBuilder(activity)
            .setTitle("Encrypt with age")
            .setItems(names) { _, which ->
                encryptAndCopy(activity, text, listOf(contacts[which].publicKey))
            }
            .setNeutralButton("Paste key instead") {
                promptRecipientKey(activity, text)
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun promptRecipientKey(activity: Activity, text: String) {
        val layout = LinearLayout(activity)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(16.dp(), 8.dp(), 16.dp(), 0)

        val hint = TextView(activity)
        hint.text = "Recipient public key (age1...). Generate one with `age-keygen` or in Privicord on the other device."
        hint.setPadding(0, 0, 0, 8.dp())
        layout.addView(hint)

        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.hint = "age1..."
        layout.addView(input)

        Dialogs.newBuilder(activity)
            .setTitle("Encrypt to public key")
            .setView(ScrollView(activity).apply { addView(layout) })
            .setPositiveButton("Encrypt") {
                encryptAndCopy(activity, text, listOf(input.text.toString()))
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun encryptAndCopy(activity: Activity, text: String, recipientKeys: List<String>) {
        try {
            val armored = encryptTo(text, recipientKeys)
            ClipboardUtil.copy(armored, "Encrypted message copied to clipboard")
        } catch (e: Throwable) {
            LogUtils.log(TAG, "encryption failed", e)
            ToastUtil.toast("Encryption failed: ${e.message}")
        }
    }

    /**
     * Shows the "decrypt" flow for [text]: extracts the age block, decrypts
     * with the local identity and shows the plaintext (with copy button).
     */
    @JvmStatic
    fun showDecryptDialog(activity: Activity, text: String) {
        try {
            val plain = decryptText(text)
            Dialogs.newBuilder(activity)
                .setTitle("Decrypted message")
                .setMessage(plain)
                .setPositiveButton("Copy") {
                    ClipboardUtil.copy(plain, "Decrypted text copied")
                }
                .setNegativeButton("Close")
                .showSafely()
        } catch (e: Throwable) {
            LogUtils.log(TAG, "decryption failed", e)
            Dialogs.basicAlert(activity, "Decryption failed", e.message ?: "unknown error")
        }
    }

    /** Convenience for settings entries. */
    @JvmStatic
    fun context(): Context = DiscordTools.context
}
