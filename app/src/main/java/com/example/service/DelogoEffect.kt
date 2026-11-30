package com.example.service

import android.os.Build

/**
 * Configuration & device-detection helper for bottom watermark bounds ("mylivewallpapers.com").
 * R2 live wallpapers are pre-cleaned offline via FFmpeg, so runtime GL shader processing stays
 * disabled (`ENABLED_BY_DEFAULT = false`) to preserve Zero-Copy MediaCodec Surface rendering
 * and avoid pulling `media3-effect` into the production APK.
 */
class DelogoEffect(
    val boxLeft: Float = 0.20f,
    val boxRight: Float = 0.80f,
    val boxBottom: Float = 0.015f,
    val boxTop: Float = 0.055f,
) {
    init {
        require(boxLeft in 0f..1f && boxRight in 0f..1f && boxLeft < boxRight) {
            "Invalid horizontal delogo bounds: [$boxLeft, $boxRight]"
        }
        require(boxBottom in 0f..1f && boxTop in 0f..1f && boxBottom < boxTop) {
            "Invalid vertical delogo bounds: [$boxBottom, $boxTop]"
        }
    }

    companion object {
        fun isEmulatorDevice(
            fingerprint: String = Build.FINGERPRINT.orEmpty(),
            model: String = Build.MODEL.orEmpty(),
            manufacturer: String = Build.MANUFACTURER.orEmpty(),
            brand: String = Build.BRAND.orEmpty(),
            device: String = Build.DEVICE.orEmpty(),
            product: String = Build.PRODUCT.orEmpty(),
            hardware: String = Build.HARDWARE.orEmpty(),
        ): Boolean {
            val fp = fingerprint.lowercase()
            val mdl = model.lowercase()
            val mfg = manufacturer.lowercase()
            val brd = brand.lowercase()
            val dev = device.lowercase()
            val prd = product.lowercase()
            val hw = hardware.lowercase()
            return fp.startsWith("generic") ||
                fp.startsWith("unknown") ||
                fp.contains("emulator") ||
                mdl.contains("google_sdk") ||
                mdl.contains("emulator") ||
                mdl.contains("android sdk built for") ||
                mfg.contains("genymotion") ||
                (brd.startsWith("generic") && dev.startsWith("generic")) ||
                prd.contains("sdk_gphone") ||
                prd.contains("emulator") ||
                prd.contains("simulator") ||
                hw.contains("goldfish") ||
                hw.contains("ranchu")
        }

        const val ENABLED_BY_DEFAULT: Boolean = false

        fun isSupportedOnDevice(): Boolean = !isEmulatorDevice()

        fun shouldEnableRuntimeDelogo(): Boolean = ENABLED_BY_DEFAULT && isSupportedOnDevice()
    }
}
