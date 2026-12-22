package mods.rn

import android.util.Base64
import com.discord.restapi.RequiredHeadersInterceptor
import com.discord.utilities.rest.RestAPI.AppHeadersProvider
import mods.privacy.PrivicordPrivacy
import mods.utils.RxUtils
import okhttp3.Headers
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone

/**
 * Impersonates RN client for future-proofing
 */
object ReactNativeSpoof {
    /**
     * WAFs like to block this first as the client requests it first.
     *
     * It doesn't matter to us, so return the hard-coded result
     */
    @JvmField
    val MIN_CLIENT_VERSION = RxUtils.observableJust(388)

    private const val CLIENT_BUILD_NUMBER = 273012

    // https://discord.com/android/273.12/manifest.json
    // metadata.build
    private const val CLIENT_BUILD_NUMBER_FULL = 27301200250920

    private const val WSS_CAPABILITIES = 351L // 16383

    @Suppress("UNUSED")
    const val OKHTTP_USER_AGENT = "okhttp/4.9.2"

    private const val USER_AGENT = "Discord-Android/$CLIENT_BUILD_NUMBER;RNA"
    private const val CLIENT_VERSION = "273.12 - rn"

    @JvmStatic
    fun userAgent(): String = USER_AGENT

    @JvmStatic
    fun modifyRequestHeaders(provider: RequiredHeadersInterceptor.HeadersProvider, headers: Headers.a) {
        with(headers) {
            changeToLowercase("accept-language", provider.acceptLanguages)
            changeToLowercase("authorization", provider.authToken)
            setHeader("User-Agent", USER_AGENT)
            changeToLowercase("x-discord-locale", provider.locale)
            changeToLowercase("x-discord-timezone", deviceTimezone)
        }
    }

    private fun Headers.a.changeToLowercase(key: String, value: String?) = apply {
        removeHeader(key)
        value?.let { setHeader(key.lowercase(), value) }
    }

    private fun Headers.a.removeHeader(key: String) = apply {
        d(key)
    }

    private fun Headers.a.setHeader(key: String, value: String) = apply {
        removeHeader(key)
        a(key, value)
    }

    @JvmStatic
    fun makeSuperProperties(): String =
        Base64.encodeToString(JSONObject(superProperties).toString().toByteArray(), Base64.NO_WRAP)

    @JvmStatic
    fun webSocketProperties(): Map<String, Any> = superProperties

    @JvmStatic
    fun webSocketCapabilities(): Long = WSS_CAPABILITIES

    @JvmStatic
    fun makeHeaderMap(authToken: String?): Map<String, String> {
        val ret = LinkedHashMap<String, String>()
        if (!authToken.isNullOrEmpty()) {
            ret["authorization"] = authToken
        }
        ret["User-Agent"] = USER_AGENT
        ret["x-discord-locale"] = systemLocale
        ret["x-discord-timezone"] = deviceTimezone

        val fingerprint = AppHeadersProvider.INSTANCE.fingerprint
        if (!fingerprint.isNullOrEmpty()) {
            ret["x-fingerprint"] = fingerprint
        }

        ret["x-super-properties"] = makeSuperProperties()
        return ret
    }

    private val systemLocale: String by lazy {
        Locale.getDefault().let { it.language + if (it.country.isEmpty()) "" else "-" + it.country }
    }

    private val deviceTimezone: String by lazy {
        TimeZone.getDefault().id
    }

    private val superProperties: Map<String, Any>
        get() {
            // Anti-fingerprinting: device fields may be spoofed, and the
            // vendor id is per-account when Privicord's per-account
            // identity is enabled.
            val device = PrivicordPrivacy.deviceProperties()

            return LinkedHashMap<String, Any>().apply {
                put("os", "Android")
                put("browser", "Discord Android")
                put("device", device.device)
                put("model", device.model)
                put("manufacturer", device.manufacturer)
                put("brand", device.brand)
                put("os_version", device.osVersion)
                put("system_locale", systemLocale)
                put("has_client_mods", false)
                put("client_version", CLIENT_VERSION)
                put("release_channel", "googleRelease")
                put("device_vendor_id", PrivicordPrivacy.deviceVendorId())
                put("design_id", 2)
                put("browser_user_agent", "")
                put("browser_version", "")
                put("client_build_number", CLIENT_BUILD_NUMBER_FULL)
                put("client_event_source", JSONObject.NULL)
            }
        }
}