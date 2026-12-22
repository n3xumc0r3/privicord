@file:Suppress("DEPRECATION")

package mods.preference

import android.content.Context
import android.preference.Preference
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
 * "My Age Identity" entry in the Privicord settings: generates, imports,
 * displays and deletes the local age keypair.
 */
class AgeKeyPreference(context: Context?, attrs: AttributeSet) :
    Preference(context, attrs), Preference.OnPreferenceClickListener {

    init {
        onPreferenceClickListener = this
        reloadSummary()
    }

    private fun reloadSummary() {
        summary = if (PrivicordCrypto.hasIdentity()) {
            PrivicordCrypto.getIdentity()?.encodedPublicKey()
        } else {
            "No key yet. Tap to generate your age keypair."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPreferenceClick(preference: Preference?): Boolean {
        val ctx = context ?: return true
        val identity = PrivicordCrypto.getIdentity()

        if (identity == null) {
            Dialogs.newBuilder(ctx)
                .setTitle("Generate age identity?")
                .setMessage(
                    "A new X25519 keypair will be generated and stored on this device.\n\n" +
                            "The public key (age1...) is what you share with others so they can " +
                            "encrypt messages for you."
                )
                .setPositiveButton("Generate") {
                    PrivicordCrypto.generateIdentity()
                    reloadSummary()
                    showPublicKeyDialog(ctx, quiet = false)
                }
                .setNegativeButton("Cancel")
                .showSafely()
            return true
        }

        Dialogs.newBuilder(ctx)
            .setTitle("My Age Identity")
            .setItems(arrayOf("Show public key", "Show / copy secret key", "Import existing key", "Regenerate key", "Delete key")) { _, which ->
                when (which) {
                    0 -> showPublicKeyDialog(ctx)
                    1 -> showSecretKeyDialog(ctx)
                    2 -> showImportDialog(ctx)
                    3 -> confirmRegenerate(ctx)
                    4 -> confirmDelete(ctx)
                }
            }
            .setNegativeButton("Close")
            .showSafely()
        return true
    }

    private fun showPublicKeyDialog(ctx: Context, quiet: Boolean = true) {
        val identity = PrivicordCrypto.getIdentity() ?: return
        val key = identity.encodedPublicKey()
        if (quiet) ToastUtil.toast("Public key: copied value shown below")

        Dialogs.newBuilder(ctx)
            .setTitle("Your public key (share this)")
            .setMessage(key)
            .setPositiveButton("Copy") {
                ClipboardUtil.copy(key, "Public key copied")
            }
            .setNegativeButton("Close")
            .showSafely()
    }

    private fun showSecretKeyDialog(ctx: Context) {
        val identity = PrivicordCrypto.getIdentity() ?: return
        val key = identity.encodedSecretKey()
        Dialogs.newBuilder(ctx)
            .setTitle("Your SECRET key")
            .setMessage(
                "Anyone with this key can read your encrypted messages and impersonate you " +
                        "in age conversations. Never share it.\n\n$key"
            )
            .setPositiveButton("Copy") {
                ClipboardUtil.copy(key, "Secret key copied")
            }
            .setNegativeButton("Close")
            .showSafely()
    }

    private fun showImportDialog(ctx: Context) {
        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(16.dp(), 8.dp(), 16.dp(), 0)

        val hint = TextView(ctx)
        hint.text = "Paste an existing AGE-SECRET-KEY-1... (the current key will be replaced)"
        hint.setPadding(0, 0, 0, 8.dp())
        layout.addView(hint)

        val input = EditText(ctx)
        input.hint = "AGE-SECRET-KEY-1..."
        layout.addView(input)

        Dialogs.newBuilder(ctx)
            .setTitle("Import age identity")
            .setView(ScrollView(ctx).apply { addView(layout) })
            .setPositiveButton("Import") {
                try {
                    PrivicordCrypto.importIdentity(input.text.toString())
                    reloadSummary()
                    ToastUtil.toast("Identity imported")
                } catch (e: Throwable) {
                    LogUtils.log(TAG, "import failed", e)
                    Dialogs.basicAlert(ctx, "Import failed", e.message ?: "invalid key")
                }
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun confirmRegenerate(ctx: Context) {
        Dialogs.newBuilder(ctx)
            .setTitle("Regenerate identity?")
            .setMessage(
                "Your current keypair will be replaced. Messages that were encrypted for " +
                        "the OLD public key can no longer be decrypted.\n\nContinue?"
            )
            .setPositiveButton("Regenerate") {
                PrivicordCrypto.generateIdentity()
                reloadSummary()
                showPublicKeyDialog(ctx)
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun confirmDelete(ctx: Context) {
        Dialogs.newBuilder(ctx)
            .setTitle("Delete identity?")
            .setMessage("The keypair is removed from this device. Encrypted messages will no longer be decryptable.")
            .setPositiveButton("Delete") {
                PrivicordCrypto.deleteIdentity()
                reloadSummary()
                ToastUtil.toast("Identity deleted")
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    companion object {
        private const val TAG = "AgeKeyPreference"
    }
}
