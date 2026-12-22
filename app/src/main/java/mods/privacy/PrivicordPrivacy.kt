package mods.privacy

import android.os.Build
import mods.constants.PreferenceKeys
import mods.preference.Prefs
import mods.utils.LogUtils
import mods.utils.StoreUtils
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Privicord privacy engine: analytics kill switch, device property
 * spoofing and per-account anti-detect identities.
 *
 * Per-account identity: the device fingerprint material (device_vendor_id,
 * device model selection) is derived from a hash of the current auth
 * token, so every account gets its own stable fingerprint and multiple
 * accounts can never be linked by identical device properties.
 */
object PrivicordPrivacy {

    private const val TAG = "PrivicordPrivacy"

    // ------------------------------------------------------------------
    // Toggles
    // ------------------------------------------------------------------

    /** Master kill switch for Discord science/tracking events and Adjust. */
    @JvmStatic
    fun analyticsDisabled(): Boolean =
        Prefs.getBoolean(PreferenceKeys.PRIVACY_DISABLE_ANALYTICS, true)

    /** Master switch for device property spoofing in super properties. */
    @JvmStatic
    fun spoofDeviceEnabled(): Boolean =
        Prefs.getBoolean(PreferenceKeys.PRIVACY_SPOOF_DEVICE, true)

    /**
     * When enabled, fingerprint material is derived per auth token, so
     * different accounts look like different devices.
     */
    @JvmStatic
    fun perAccountIdentity(): Boolean =
        Prefs.getBoolean(PreferenceKeys.PRIVACY_PER_ACCOUNT_IDENTITY, true)

    // ------------------------------------------------------------------
    // Device identity
    // ------------------------------------------------------------------

    data class DevicePreset(
        val model: String,
        val manufacturer: String,
        val brand: String,
        val device: String,
        val osVersion: String
    )

    /** Realistic, commonly seen device presets. */
    private val PRESETS = listOf(
        DevicePreset("Pixel 8 Pro", "Google", "google", "husky", "34"),
        DevicePreset("Pixel 8", "Google", "google", "shiba", "34"),
        DevicePreset("Pixel 7", "Google", "google", "panther", "34"),
        DevicePreset("Pixel 6a", "Google", "google", "bluejay", "34"),
        DevicePreset("SM-S911B", "samsung", "samsung", "dm3q", "34"),
        DevicePreset("SM-S906B", "samsung", "samsung", "t2s", "33"),
        DevicePreset("SM-G991B", "samsung", "samsung", "o1s", "33"),
        DevicePreset("2211133G", "Xiaomi", "xiaomi", "sun", "34"),
        DevicePreset("23021RAAEG", "Xiaomi", "redmi", "fire", "33"),
        DevicePreset("CPH2451", "OnePlus", "OnePlus", "OP516FL1", "34"),
        DevicePreset("VOI-PAD-8Pro", "HMD Global", "HMD", "VOIP8", "33"),
        DevicePreset("M2101K6G", "Xiaomi", "redmi", "aliothin", "33")
    )

    /** The device identity that is currently presented to Discord. */
    @JvmStatic
    fun deviceProperties(): DevicePreset {
        if (!spoofDeviceEnabled()) {
            return DevicePreset(
                model = Build.MODEL ?: "Android",
                manufacturer = Build.MANUFACTURER ?: "unknown",
                brand = Build.BRAND ?: "unknown",
                device = Build.PRODUCT ?: "unknown",
                osVersion = Build.VERSION.SDK_INT.toString()
            )
        }

        // Manual overrides win over automatic selection.
        val model = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_MODEL, "") ?: ""
        val manufacturer = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_MANUFACTURER, "") ?: ""
        val brand = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_BRAND, "") ?: ""
        val osVersion = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_OS_VERSION, "") ?: ""

        if (model.isNotEmpty() || manufacturer.isNotEmpty() || brand.isNotEmpty()) {
            return DevicePreset(
                model = model.ifEmpty { Build.MODEL ?: "Android" },
                manufacturer = manufacturer.ifEmpty { Build.MANUFACTURER ?: "unknown" },
                brand = brand.ifEmpty { Build.BRAND ?: "unknown" },
                device = manualDeviceName(),
                osVersion = osVersion.ifEmpty { Build.VERSION.SDK_INT.toString() }
            )
        }

        val auto = autoPreset()
        return DevicePreset(
            model = auto.model,
            manufacturer = auto.manufacturer,
            brand = auto.brand,
            device = auto.device,
            osVersion = osVersion.ifEmpty { auto.osVersion }
        )
    }

    private fun manualDeviceName(): String {
        val model = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_MODEL, "") ?: ""
        return if (model.isNotEmpty()) model.replace("\\s+".toRegex(), "_").lowercase() else (Build.PRODUCT ?: "unknown")
    }

    /**
     * The automatic preset: deterministic per account when per-account
     * identity is on, otherwise one persisted random preset for the whole
     * installation.
     */
    private fun autoPreset(): DevicePreset {
        if (perAccountIdentity()) {
            val index = (identitySeed().first().toInt() and 0xFF) % PRESETS.size
            return PRESETS[index]
        }

        // Single installation-wide preset, persisted.
        val stored = Prefs.getString(PreferenceKeys.PRIVACY_DEVICE_AUTO, "") ?: ""
        if (stored.isNotEmpty()) {
            try {
                val obj = JSONObject(stored)
                return DevicePreset(
                    model = obj.getString("model"),
                    manufacturer = obj.getString("manufacturer"),
                    brand = obj.getString("brand"),
                    device = obj.getString("device"),
                    osVersion = obj.getString("osVersion")
                )
            } catch (e: Throwable) {
                LogUtils.log(TAG, "stored auto preset invalid, regenerating", e)
            }
        }
        return randomPreset().also { persistPreset(it) }
    }

    /** Picks a uniformly random preset (used by the settings "Randomize"). */
    @JvmStatic
    fun randomPreset(): DevicePreset = PRESETS[(0 until PRESETS.size).random()]

    @JvmStatic
    fun persistPreset(preset: DevicePreset) {
        Prefs.setString(
            PreferenceKeys.PRIVACY_DEVICE_AUTO,
            JSONObject()
                .put("model", preset.model)
                .put("manufacturer", preset.manufacturer)
                .put("brand", preset.brand)
                .put("device", preset.device)
                .put("osVersion", preset.osVersion)
                .toString()
        )
    }

    @JvmStatic
    fun clearManualDevice() {
        Prefs.removeValues(
            PreferenceKeys.PRIVACY_DEVICE_MODEL,
            PreferenceKeys.PRIVACY_DEVICE_MANUFACTURER,
            PreferenceKeys.PRIVACY_DEVICE_BRAND,
            PreferenceKeys.PRIVACY_DEVICE_OS_VERSION
        )
    }

    // ------------------------------------------------------------------
    // Per-account fingerprint material
    // ------------------------------------------------------------------

    /**
     * The device_vendor_id sent with every event. Derived from the auth
     * token when per-account identity is enabled, so each account has its
     * own stable identifier; otherwise a single install-wide UUID.
     */
    @JvmStatic
    fun deviceVendorId(): String {
        if (perAccountIdentity()) {
            return uuidFromSeed(identitySeed())
        }

        val stored = Prefs.getString(PreferenceKeys.RN_DEVICE_VENDOR_ID, "") ?: ""
        if (stored.isNotEmpty()) return stored
        val id = UUID.randomUUID().toString()
        Prefs.setString(PreferenceKeys.RN_DEVICE_VENDOR_ID, id)
        return id
    }

    /**
     * A stable, token-derived identifier for anything else that needs
     * per-account randomness (16 raw bytes).
     */
    private fun identitySeed(): ByteArray {
        val token = try {
            StoreUtils.getAuthToken()
        } catch (e: Throwable) {
            null
        }
        val material = "privicord-identity:" + (token ?: "anonymous")
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray())
    }

    /** Formats seed bytes as a version-4 style UUID (deterministic). */
    private fun uuidFromSeed(seed: ByteArray): String {
        val bytes = seed.copyOf(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte() // version 4
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte() // variant 10xx
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            sb.append(String.format("%02x", bytes[i]))
        }
        return sb.toString()
    }

    /** First 8 bytes of the identity seed as hex (for debugging/UI). */
    @JvmStatic
    fun currentIdentityTag(): String {
        val hex = identitySeed().joinToString("") { String.format("%02x", it) }
        return hex.substring(0, 8)
    }
}
