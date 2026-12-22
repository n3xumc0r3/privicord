@file:Suppress("DEPRECATION")

package mods.preference

import android.content.Context
import android.preference.Preference
import android.text.InputType
import android.util.AttributeSet
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import mods.crypto.PrivicordCrypto
import mods.dialog.Dialogs
import mods.utils.ClipboardUtil
import mods.utils.LogUtils
import mods.utils.ToastUtil
import mods.view.dp

/**
 * A plain text <-> age armor tool inside the Privicord settings, for
 * encrypting/decrypting arbitrary text without going through a message.
 */
class AgeToolPreference(context: Context?, attrs: AttributeSet) :
    Preference(context, attrs), Preference.OnPreferenceClickListener {

    init {
        onPreferenceClickListener = this
    }

    @Deprecated("Deprecated in Java")
    override fun onPreferenceClick(preference: Preference?): Boolean {
        val ctx = context ?: return true

        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(16.dp(), 8.dp(), 16.dp(), 0)

        val hint = TextView(ctx)
        hint.text = "Paste the text to encrypt or an armored (-----BEGIN AGE ENCRYPTED FILE-----) block to decrypt."
        hint.setPadding(0, 0, 0, 8.dp())
        layout.addView(hint)

        val input = EditText(ctx)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.minLines = 3
        layout.addView(input)

        val contacts = PrivicordCrypto.getContacts()
        val names = contacts.map { it.name }.toTypedArray()

        Dialogs.newBuilder(ctx)
            .setTitle("Age text tool")
            .setView(ScrollView(ctx).apply { addView(layout) })
            .setPositiveButton("Encrypt") {
                when {
                    input.text.isNullOrBlank() -> ToastUtil.toast("Nothing to encrypt")
                    names.isEmpty() -> ToastUtil.toast("Add a contact in \"Contacts (Recipients)\" first")
                    else -> showContactPicker(ctx, names, contacts, input.text.toString())
                }
            }
            .setNeutralButton("Decrypt") {
                try {
                    val plain = PrivicordCrypto.decryptText(input.text.toString())
                    showResult(ctx, plain, "Decrypted text")
                } catch (e: Throwable) {
                    LogUtils.log(TAG, "decrypt failed", e)
                    Dialogs.basicAlert(ctx, "Decryption failed", e.message ?: "unknown error")
                }
            }
            .setNegativeButton("Cancel")
            .showSafely()
        return true
    }

    private fun showContactPicker(
        ctx: Context,
        names: Array<String>,
        contacts: List<PrivicordCrypto.Contact>,
        text: String
    ) {
        Dialogs.newBuilder(ctx)
            .setTitle("Encrypt for")
            .setItems(names) { _, which ->
                try {
                    val armored = PrivicordCrypto.encryptTo(text, listOf(contacts[which].publicKey))
                    showResult(ctx, armored, "Encrypted text")
                } catch (e: Throwable) {
                    LogUtils.log(TAG, "encrypt failed", e)
                    Dialogs.basicAlert(ctx, "Encryption failed", e.message ?: "unknown error")
                }
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun showResult(ctx: Context, result: String, title: String) {
        Dialogs.newBuilder(ctx)
            .setTitle(title)
            .setMessage(result)
            .setPositiveButton("Copy") {
                ClipboardUtil.copy(result, "Copied to clipboard")
            }
            .setNegativeButton("Close")
            .showSafely()
    }

    companion object {
        private const val TAG = "AgeToolPreference"
    }
}
