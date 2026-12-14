package com.block.behaviortlock

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64

private val Context.tapMotionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tapmotion_dashboard_prefs"
)

/** One persisted unlock or verification attempt displayed in the encrypted Unlock History. */
data class UnlockLogEntry(
    val timestampMs: Long,
    val score: Float,
    val passed: Boolean,
    val method: String,
    val detail: String,
    val preset: String,
    val hasXRay: Boolean = false,
    val spatialScore: Float = 0f,
    val rhythmScore: Float = 0f,
    val gripScore: Float = 0f,
    val gripMeasured: Boolean = false,
    val recoilScore: Float = 0f,
    val recoilMeasured: Boolean = false,
    val livenessOk: Boolean = true,
    val pressureScore: Float = 100f,
    val pressureMeasured: Boolean = false
)

/** Maps a live behavioral [SessionResult] into an encrypted [UnlockLogEntry] with X-Ray telemetry. */
fun SessionResult.toUnlockLogEntry(
    timestampMs: Long,
    method: String,
    preset: String,
    detailOverride: String? = null
): UnlockLogEntry = UnlockLogEntry(
    timestampMs = timestampMs,
    score = totalScore,
    passed = passed,
    method = method,
    detail = detailOverride ?: headline,
    preset = preset,
    hasXRay = true,
    spatialScore = spatialScore,
    rhythmScore = rhythmScore,
    gripScore = gripScore,
    gripMeasured = gripMeasured,
    recoilScore = recoilScore,
    recoilMeasured = recoilMeasured,
    livenessOk = livenessOk,
    pressureScore = pressureScore,
    pressureMeasured = pressureMeasured
)

/**
 * Preferences DataStore repository backing the Dashboard `StateFlow` toggle and
 * AES-256-GCM encrypted Unlock History log entries.
 */
object DashboardPreferences {

    private const val MAX_HISTORY_ENTRIES = 40
    private const val ENCRYPTED_PREFIX = "ENC1:"
    private const val MAGIC_LOGS = 0x544D4C48 // "TMLH"
    private const val MAGIC_LOGS_V2 = 0x544D4C32 // "TML2"
    private const val MAGIC_LOGS_V3 = 0x544D4C33 // "TML3"
    private const val MAGIC_LOGS_V4 = 0x544D4C34 // "TML4"
    private val KEY_LOCK_ENABLED = booleanPreferencesKey("lock_enabled")
    private val KEY_UNLOCK_HISTORY = stringPreferencesKey("unlock_history_json")

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun lockEnabledFlow(context: Context, defaultValue: Boolean): Flow<Boolean> {
        val appContext = context.applicationContext
        return appContext.tapMotionDataStore.data
            .catch { error ->
                if (error is IOException) emit(emptyPreferences()) else throw error
            }
            .map { prefs -> prefs[KEY_LOCK_ENABLED] ?: defaultValue }
    }

    fun unlockLogsFlow(context: Context): Flow<List<UnlockLogEntry>> {
        val appContext = context.applicationContext
        return appContext.tapMotionDataStore.data
            .catch { error ->
                if (error is IOException) emit(emptyPreferences()) else throw error
            }
            .map { prefs ->
                decodeEncryptedLogs(prefs[KEY_UNLOCK_HISTORY].orEmpty(), AndroidKeystoreAesGcm)
            }
    }

    suspend fun setLockEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        appContext.tapMotionDataStore.edit { prefs ->
            prefs[KEY_LOCK_ENABLED] = enabled
        }
    }

    suspend fun seedLockEnabledIfUnset(context: Context, initialValue: Boolean) {
        val appContext = context.applicationContext
        appContext.tapMotionDataStore.edit { prefs ->
            if (!prefs.contains(KEY_LOCK_ENABLED)) {
                prefs[KEY_LOCK_ENABLED] = initialValue
            }
        }
    }

    fun recordUnlockAttemptAsync(context: Context, entry: UnlockLogEntry) {
        val appContext = context.applicationContext
        ioScope.launch {
            runCatching {
                appContext.tapMotionDataStore.edit { prefs ->
                    val current = decodeEncryptedLogs(
                        prefs[KEY_UNLOCK_HISTORY].orEmpty(),
                        AndroidKeystoreAesGcm
                    )
                    val updated = (listOf(entry) + current).take(MAX_HISTORY_ENTRIES)
                    prefs[KEY_UNLOCK_HISTORY] = encodeEncryptedLogs(updated, AndroidKeystoreAesGcm)
                }
            }
        }
    }

    suspend fun clearUnlockLogs(context: Context) {
        val appContext = context.applicationContext
        appContext.tapMotionDataStore.edit { prefs ->
            prefs.remove(KEY_UNLOCK_HISTORY)
        }
    }

    internal fun encodeEncryptedLogs(entries: List<UnlockLogEntry>, cipher: ByteCipher): String {
        val payload = encodeBinaryLogs(entries)
        val encrypted = cipher.encrypt(payload)
        return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(encrypted)
    }

    internal fun decodeEncryptedLogs(raw: String, cipher: ByteCipher): List<UnlockLogEntry> {
        if (raw.isBlank()) return emptyList()
        if (raw.startsWith(ENCRYPTED_PREFIX)) {
            return runCatching {
                val ciphertext = Base64.getDecoder().decode(raw.removePrefix(ENCRYPTED_PREFIX))
                val plaintext = cipher.decrypt(ciphertext)
                if (plaintext.isNotEmpty() && plaintext[0] == '['.code.toByte()) {
                    decodeLegacyJsonLogs(plaintext.toString(Charsets.UTF_8))
                } else {
                    decodeBinaryLogs(plaintext)
                }
            }.getOrDefault(emptyList())
        }
        return decodeLegacyJsonLogs(raw)
    }

    private fun finiteOrZero(v: Float): Float = if (v.isFinite()) v else 0f

    internal fun encodeBinaryLogs(entries: List<UnlockLogEntry>): ByteArray {
        val capped = entries.take(MAX_HISTORY_ENTRIES)
        val baos = ByteArrayOutputStream(256)
        DataOutputStream(baos).use { out ->
            out.writeInt(MAGIC_LOGS_V4)
            out.writeInt(capped.size)
            for (e in capped) {
                out.writeLong(e.timestampMs)
                out.writeFloat(finiteOrZero(e.score))
                out.writeBoolean(e.passed)
                out.writeUTF(e.method)
                out.writeUTF(e.detail)
                out.writeUTF(e.preset)
                out.writeBoolean(false) // legacy highPriority slot
                out.writeUTF("") // legacy intruderPhotoId slot
                out.writeBoolean(e.hasXRay)
                out.writeFloat(finiteOrZero(e.spatialScore))
                out.writeFloat(finiteOrZero(e.rhythmScore))
                out.writeFloat(finiteOrZero(e.gripScore))
                out.writeBoolean(e.gripMeasured)
                out.writeFloat(finiteOrZero(e.recoilScore))
                out.writeBoolean(e.recoilMeasured)
                out.writeBoolean(e.livenessOk)
                out.writeFloat(finiteOrZero(e.pressureScore))
                out.writeBoolean(e.pressureMeasured)
            }
        }
        return baos.toByteArray()
    }

    internal fun decodeBinaryLogs(bytes: ByteArray): List<UnlockLogEntry> {
        if (bytes.size < 8) return emptyList()
        return runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
                val magic = inp.readInt()
                if (magic != MAGIC_LOGS &&
                    magic != MAGIC_LOGS_V2 &&
                    magic != MAGIC_LOGS_V3 &&
                    magic != MAGIC_LOGS_V4
                ) {
                    return emptyList()
                }
                val hasPhotoId = magic != MAGIC_LOGS
                val hasXRayFields = magic == MAGIC_LOGS_V3 || magic == MAGIC_LOGS_V4
                val hasPressureFields = magic == MAGIC_LOGS_V4
                val count = inp.readInt().coerceIn(0, MAX_HISTORY_ENTRIES)
                buildList(count) {
                    repeat(count) {
                        add(
                            UnlockLogEntry(
                                timestampMs = inp.readLong(),
                                score = inp.readFloat(),
                                passed = inp.readBoolean(),
                                method = inp.readUTF(),
                                detail = inp.readUTF(),
                                preset = inp.readUTF(),
                                hasXRay = run {
                                    inp.readBoolean() // skip legacy highPriority
                                    if (hasPhotoId) inp.readUTF() // skip legacy photoId
                                    if (hasXRayFields) inp.readBoolean() else false
                                },
                                spatialScore = if (hasXRayFields) inp.readFloat() else 0f,
                                rhythmScore = if (hasXRayFields) inp.readFloat() else 0f,
                                gripScore = if (hasXRayFields) inp.readFloat() else 0f,
                                gripMeasured = if (hasXRayFields) inp.readBoolean() else false,
                                recoilScore = if (hasXRayFields) inp.readFloat() else 0f,
                                recoilMeasured = if (hasXRayFields) inp.readBoolean() else false,
                                livenessOk = if (hasXRayFields) inp.readBoolean() else true,
                                pressureScore = if (hasPressureFields) inp.readFloat() else 100f,
                                pressureMeasured = if (hasPressureFields) inp.readBoolean() else false
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeLegacyJsonLogs(raw: String): List<UnlockLogEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        UnlockLogEntry(
                            timestampMs = obj.optLong("ts", 0L),
                            score = obj.optDouble("score", 0.0).toFloat(),
                            passed = obj.optBoolean("passed", false),
                            method = obj.optString("method", "Behavioral"),
                            detail = obj.optString("detail", ""),
                            preset = obj.optString("preset", "Standard")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
