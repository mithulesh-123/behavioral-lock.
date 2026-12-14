package com.block.behaviortlock

import android.content.Context
import android.provider.Settings
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// ---------------------------------------------------------------------------
// SecurityPreset.kt — calibrated verification thresholds for Relaxed,
// Standard, and Strict presets, plus PBKDF2-HMAC-SHA256 fallback PIN hashing.
// ---------------------------------------------------------------------------

/** Calibrated matching strictness presets selectable in Settings. */
enum class SecurityPreset(
    val label: String,
    val gapTolerance: Float,
    val sharedGapTolerance: Float,
    val tempoMin: Float,
    val tempoMax: Float,
    val rhythmMin: Float,
    val durationTolerance: Float,
    val speedTolerance: Float,
    val shapeMin: Float,
    val positionMin: Float,
    val gripAngleBaseDeg: Float,
    val gripWobbleScale: Float,
    val gripMaxExtraDeg: Float,
    val gripAngleMin: Float,
    val minTotalScore: Float,
    val minTimingSpreadRatio: Float,
    val pressureMin: Float
) {
    RELAXED(
        label = "Relaxed",
        gapTolerance = 0.68f,
        sharedGapTolerance = 0.45f,
        tempoMin = 0.35f,
        tempoMax = 2.60f,
        rhythmMin = 30f,
        durationTolerance = 0.62f,
        speedTolerance = 0.80f,
        shapeMin = 52f,
        positionMin = 45f,
        gripAngleBaseDeg = 24f,
        gripWobbleScale = 1.4f,
        gripMaxExtraDeg = 8f,
        gripAngleMin = 35f,
        minTotalScore = 45f,
        minTimingSpreadRatio = 0.10f,
        pressureMin = 25f
    ),
    STANDARD(
        label = "Standard",
        gapTolerance = 0.55f,
        sharedGapTolerance = 0.35f,
        tempoMin = 0.45f,
        tempoMax = 2.20f,
        rhythmMin = 40f,
        durationTolerance = 0.50f,
        speedTolerance = 0.65f,
        shapeMin = 62f,
        positionMin = 55f,
        gripAngleBaseDeg = 18f,
        gripWobbleScale = 1.2f,
        gripMaxExtraDeg = 6f,
        gripAngleMin = 45f,
        minTotalScore = 55f,
        minTimingSpreadRatio = 0.20f,
        pressureMin = 35f
    ),
    STRICT(
        label = "Strict",
        gapTolerance = 0.38f,
        sharedGapTolerance = 0.22f,
        tempoMin = 0.62f,
        tempoMax = 1.65f,
        rhythmMin = 58f,
        durationTolerance = 0.34f,
        speedTolerance = 0.45f,
        shapeMin = 74f,
        positionMin = 68f,
        gripAngleBaseDeg = 13f,
        gripWobbleScale = 0.8f,
        gripMaxExtraDeg = 4f,
        gripAngleMin = 55f,
        minTotalScore = 68f,
        minTimingSpreadRatio = 0.32f,
        pressureMin = 50f
    );

    /**
     * Effective +/- degree hold-angle tolerance baked into the scoring gate:
     * `gripAngleBaseDeg * (1 - gripAngleMin / 100)` (`±15°` Relaxed, `±9°` Standard, `±5°` Strict).
     */
    val holdAngleToleranceDeg: Int
        get() = (gripAngleBaseDeg * (1f - gripAngleMin / 100f)).toInt().coerceAtLeast(1)

    companion object {
        fun fromLabel(label: String?): SecurityPreset =
            entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: STANDARD
    }
}

/** Display chip text for each security preset on the dashboard. */
fun SecurityPreset.dashboardChipLabel(): String = when (this) {
    SecurityPreset.RELAXED -> "Relaxed 75%"
    SecurityPreset.STANDARD -> "Standard 85%"
    SecurityPreset.STRICT -> "Strict 92%"
}

/** Snapshot of user-selected preset vs runtime threat-elevated preset. */
data class EffectiveSecurityContext(
    val selected: SecurityPreset,
    val effective: SecurityPreset,
    val usbDebuggingActive: Boolean,
    val elevatedByUsbDebugging: Boolean
)

/**
 * Runtime threat-context detector: checks whether USB Debugging
 * (`Settings.Global.ADB_ENABLED == 1`) is active and temporarily elevates
 * Relaxed/Standard presets to Strict (92%) while active.
 */
object ThreatContext {
    fun isUsbDebuggingEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    }.getOrDefault(false)

    fun resolveEffectivePreset(
        selected: SecurityPreset,
        usbDebuggingActive: Boolean
    ): EffectiveSecurityContext {
        val elevated = usbDebuggingActive &&
            (selected == SecurityPreset.RELAXED || selected == SecurityPreset.STANDARD)
        val effective = if (elevated) SecurityPreset.STRICT else selected
        return EffectiveSecurityContext(
            selected = selected,
            effective = effective,
            usbDebuggingActive = usbDebuggingActive,
            elevatedByUsbDebugging = elevated
        )
    }

    fun resolve(context: Context, selected: SecurityPreset): EffectiveSecurityContext =
        resolveEffectivePreset(selected, isUsbDebuggingEnabled(context))
}

/** Salted PBKDF2-HMAC-SHA256 helper for the emergency fallback PIN. */
object PinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private val rng = SecureRandom()

    data class HashedPin(val hashHex: String, val saltHex: String)

    fun hash(pin: String): HashedPin {
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val hash = derive(pin, salt)
        return HashedPin(hashHex = toHex(hash), saltHex = toHex(salt))
    }

    fun verify(pin: String, hashHex: String, saltHex: String): Boolean {
        if (pin.isEmpty() || hashHex.isEmpty() || saltHex.isEmpty()) return false
        val salt = fromHex(saltHex) ?: return false
        val expected = fromHex(hashHex) ?: return false
        val actual = derive(pin, salt)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            append(((b.toInt() shr 4) and 0xF).toString(16))
            append((b.toInt() and 0xF).toString(16))
        }
    }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return try {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (_: NumberFormatException) {
            null
        }
    }
}
