package mods.crypto

import android.widget.EditText
import android.widget.Toast

import androidx.appcompat.widget.AppCompatImageButton

import com.discord.stores.StoreStream

import com.lytefast.flexinput.fragment.FlexInputFragment

import mods.dialog.Dialogs
import mods.preference.Prefs
import mods.utils.LogUtils
import mods.utils.SpoofUtils
import mods.utils.ToastUtil

import org.json.JSONArray
import org.json.JSONObject

/**
 * Privicord encrypted send: a dedicated lock button in the chat input bar.
 *
 * Takes the text typed in the input, encrypts it with age for the
 * bound contact(s) of the current channel and sends it directly.
 *
 * Bindings are remembered per channel id: the first time you encrypt in a
 * chat you pick the contact(s) once, after that they are filled in
 * automatically (DM = one partner, group DM = several).
 */
object EncryptSend {

    private const val TAG = "EncryptSend"
    private const val PREF_BINDINGS = "privicord.age.bindings"

    @JvmStatic
    fun setup(fragment: FlexInputFragment) {
        try {
            val root = fragment.j().root
            val btn = root.findViewById<AppCompatImageButton>(com.bluecord.R.id.blue_encrypt_btn)
            val input = root.findViewById<EditText>(com.bluecord.R.id.text_input)

            if (btn == null || input == null) {
                LogUtils.log(TAG, "encrypt button/input not found in this layout")
                return
            }

            btn.setOnClickListener { onEncryptClicked(fragment, input) }
        } catch (t: Throwable) {
            LogUtils.log(TAG, "setup failed", t)
        }
    }

    // ------------------------------------------------------------------
    // bindings: channelId -> list of contact names
    // ------------------------------------------------------------------

    private fun getBindings(): MutableMap<Long, MutableList<String>> {
        val out = LinkedHashMap<Long, MutableList<String>>()
        val raw = Prefs.getString(PREF_BINDINGS, "") ?: ""
        if (raw.isNotEmpty()) {
            try {
                val obj = JSONObject(raw)
                for (key in obj.keys()) {
                    val arr = obj.optJSONArray(key) ?: continue
                    val list = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getString(i))
                    }
                    out[key.toLong()] = list
                }
            } catch (e: Throwable) {
                LogUtils.log(TAG, "bindings parse failed", e)
            }
        }
        return out
    }

    private fun saveBindings(bindings: Map<Long, List<String>>) {
        val obj = JSONObject()
        for ((k, v) in bindings) {
            val arr = JSONArray()
            for (name in v) {
                arr.put(name)
            }
            obj.put(k.toString(), arr)
        }
        Prefs.setString(PREF_BINDINGS, obj.toString())
    }

    // ------------------------------------------------------------------
    // main flow
    // ------------------------------------------------------------------

    private fun onEncryptClicked(fragment: FlexInputFragment, input: EditText) {
        val text = input.text?.toString() ?: ""
        if (text.isBlank()) {
            ToastUtil.toast("Nothing to encrypt")
            return
        }

        val ctx = fragment.requireContext()
        val contacts = PrivicordCrypto.getContacts()
        if (contacts.isEmpty()) {
            ToastUtil.toast("Add contacts first: Settings > Privicord Encryption > Contacts")
            return
        }

        val channelId = StoreStream.getChannelsSelected().id
        val bindings = getBindings()
        val boundNames = bindings[channelId] ?: ArrayList()

        // resolve bound names -> contacts (skip stale names)
        val selected = ArrayList<PrivicordCrypto.Contact>()
        for (name in boundNames) {
            contacts.find { it.name == name }?.let { selected.add(it) }
        }

        val names = contacts.map { c ->
            (if (selected.any { it.name == c.name }) "✓ " else "") + c.name
        }

        Dialogs.newBuilder(ctx)
            .setTitle("Encrypt for (tap to add)")
            .setItems(names.toTypedArray()) { _, which ->
                val contact = contacts[which]
                if (selected.none { it.name == contact.name }) {
                    selected.add(contact)
                    val updated = bindings[channelId] ?: ArrayList()
                    if (updated.none { it == contact.name }) updated.add(contact.name)
                    bindings[channelId] = updated
                    saveBindings(bindings)
                    ToastUtil.toast("Added: ${contact.name}")
                }
            }
            .setPositiveButton("Encrypt & Send") {
                if (selected.isEmpty()) {
                    ToastUtil.toast("Tap a contact first")
                } else {
                    sendEncrypted(fragment, input, text, selected)
                }
            }
            .setNegativeButton("Cancel")
            .showSafely()
    }

    private fun sendEncrypted(
        fragment: FlexInputFragment,
        input: EditText,
        text: String,
        contacts: List<PrivicordCrypto.Contact>
    ) {
        try {
            val armored = PrivicordCrypto.encryptTo(text, contacts.map { it.publicKey })

            // clear the input BEFORE sending so the plaintext never sits in the box
            input.setText("")
            input.clearFocus()

            SpoofUtils.sendTextMessage(armored)
            ToastUtil.toast("Encrypted for: ${contacts.joinToString { it.name }}")
        } catch (t: Throwable) {
            LogUtils.log(TAG, "encryption failed", t)
            Dialogs.basicAlert(fragment.requireContext(), "Encryption failed", t.message ?: "unknown error")
        }
    }
}
