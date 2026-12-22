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
 * Contact list for age encryption: named entries holding recipient
 * public keys (age1...). Used by the "Copy Encrypted" message action.
 */
class AgeContactsPreference(context: Context?, attrs: AttributeSet) :
    Preference(context, attrs), Preference.OnPreferenceClickListener {

    init {
        onPreferenceClickListener = this
        reloadSummary()
    }

    private fun reloadSummary() {
        val count = PrivicordCrypto.getContacts().size
        summary = if (count == 0) {
            "No contacts yet. Tap to add recipient public keys (age1...)."
        } else {
            "$count contact(s) stored"
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPreferenceClick(preference: Preference?): Boolean {
        val ctx = context ?: return true
        val contacts = PrivicordCrypto.getContacts()

        val items = ArrayList<String>()
        items.add("Add contact")
        for (c in contacts) {
            items.add(c.name)
        }

        Dialogs.newBuilder(ctx)
            .setTitle("Age contacts")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 0) {
                    showAddDialog(ctx)
                } else {
                    showContactDialog(ctx, contacts[which - 1])
                }
            }
            .setNegativeButton("Close")
            .showSafely()
        return true
    }

    private fun showAddDialog(ctx: Context) {
        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(16.dp(), 8.dp(), 16.dp(), 0)

        val tvName = TextView(ctx)
        tvName.text = "Contact name"
        layout.addView(tvName)

        val etName = EditText(ctx)
        etName.inputType = InputType.TYPE_CLASS_TEXT
        layout.addView(etName)

        val tvKey = TextView(ctx)
        tvKey.text = "Public key"
        tvKey.setPadding(0, 12.dp(), 0, 4.dp())
        layout.addView(tvKey)

        val etKey = EditText(ctx)
        etKey.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        etKey.hint = "age1..."
        layout.addView(etKey)

        Dialogs.newBuilder(ctx)
            .setTitle("Add age contact")
            .setView(ScrollView(ctx).apply { addView(layout) })
            .setPositiveButton("Save") {
                try {
                    PrivicordCrypto.addContact(etName.text.toString(), etKey.text.toString())
                    reloadSummary()
                    ToastUtil.toast("Contact saved")
                } catch (e: Throwable) {
                    LogUtils.log(TAG, "add contact failed", e)
                    Dialogs.basicAlert(ctx, "Invalid key", e.message ?: "could not parse the recipient key")
                }
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun showContactDialog(ctx: Context, contact: PrivicordCrypto.Contact) {
        Dialogs.newBuilder(ctx)
            .setTitle(contact.name)
            .setMessage(contact.publicKey)
            .setItems(arrayOf("Copy key", "Delete contact")) { _, which ->
                when (which) {
                    0 -> ClipboardUtil.copy(contact.publicKey, "Public key copied")
                    1 -> {
                        PrivicordCrypto.removeContact(contact.name)
                        reloadSummary()
                        ToastUtil.toast("Contact deleted")
                    }
                }
            }
            .setNegativeButton("Close")
            .showSafely()
    }

    companion object {
        private const val TAG = "AgeContactsPreference"
    }
}
