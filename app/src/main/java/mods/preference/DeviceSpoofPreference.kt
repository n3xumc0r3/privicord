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
import mods.constants.PreferenceKeys
import mods.privacy.PrivicordPrivacy
import mods.dialog.Dialogs
import mods.utils.LogUtils
import mods.utils.ToastUtil
import mods.view.dp

/**
 * Device spoofing fields for Privicord's anti-fingerprinting: model,
 * manufacturer, brand and Android version. Empty fields mean the
 * automatic realistic preset is used.
 */
class DeviceSpoofPreference(context: Context?, attrs: AttributeSet) :
    Preference(context, attrs), Preference.OnPreferenceClickListener {

    init {
        onPreferenceClickListener = this
        reloadSummary()
    }

    private fun reloadSummary() {
        summary = if (PrivicordPrivacy.spoofDeviceEnabled()) {
            val preset = PrivicordPrivacy.deviceProperties()
            "${preset.manufacturer} ${preset.model} (Android ${preset.osVersion})"
        } else {
            "Disabled — the real device is shown"
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onPreferenceClick(preference: Preference?): Boolean {
        val ctx = context ?: return true

        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(16.dp(), 8.dp(), 16.dp(), 0)

        fun addField(label: String, key: String): EditText {
            val tv = TextView(ctx)
            tv.text = label
            tv.setPadding(0, 12.dp(), 0, 4.dp())
            layout.addView(tv)

            val et = EditText(ctx)
            et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            et.hint = "automatic"
            et.setText(Prefs.getString(key, "") ?: "")
            layout.addView(et)
            return et
        }

        val etModel = addField("Model (e.g. Pixel 8, SM-S911B)", PreferenceKeys.PRIVACY_DEVICE_MODEL)
        val etManufacturer = addField("Manufacturer (e.g. Google, samsung)", PreferenceKeys.PRIVACY_DEVICE_MANUFACTURER)
        val etBrand = addField("Brand (e.g. google, samsung)", PreferenceKeys.PRIVACY_DEVICE_BRAND)
        val etOs = addField("Android version / API (e.g. 34)", PreferenceKeys.PRIVACY_DEVICE_OS_VERSION)

        Dialogs.newBuilder(ctx)
            .setTitle("Spoofed device")
            .setView(ScrollView(ctx).apply { addView(layout) })
            .setPositiveButton("Save") {
                Prefs.setString(PreferenceKeys.PRIVACY_DEVICE_MODEL, etModel.text.toString().trim())
                Prefs.setString(PreferenceKeys.PRIVACY_DEVICE_MANUFACTURER, etManufacturer.text.toString().trim())
                Prefs.setString(PreferenceKeys.PRIVACY_DEVICE_BRAND, etBrand.text.toString().trim())
                Prefs.setString(PreferenceKeys.PRIVACY_DEVICE_OS_VERSION, etOs.text.toString().trim())
                reloadSummary()
                ToastUtil.toast("Device properties saved")
            }
            .setNeutralButton("Randomize") {
                PrivicordPrivacy.clearManualDevice()
                PrivicordPrivacy.persistPreset(PrivicordPrivacy.randomPreset())
                reloadSummary()
                ToastUtil.toast("Randomized: ${PrivicordPrivacy.deviceProperties().model}")
            }
            .setNegativeButton("Reset to automatic") {
                PrivicordPrivacy.clearManualDevice()
                Prefs.removeValues(PreferenceKeys.PRIVACY_DEVICE_AUTO)
                reloadSummary()
                ToastUtil.toast("Reset to automatic preset")
            }
            .showSafely()
        return true
    }

    companion object {
        private const val TAG = "DeviceSpoofPreference"
    }
}
