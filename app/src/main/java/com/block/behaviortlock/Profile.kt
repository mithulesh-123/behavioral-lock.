package com.block.behaviortlock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

// ---------------------------------------------------------------------------
// Profile.kt — saves and loads the enrolled routine, presets, failure counter,
// and fallback PIN hash encrypted at rest with AES-256-GCM via Android Keystore.
// ---------------------------------------------------------------------------

/**
 * Progressive brute-force cooldown policy: triggers a 15s cooldown after 3
 * consecutive failed behavioral attempts and doubles on subsequent failed cycles
 * (`30s`, `60s`, ...) until a valid unlock resets [ProfileStore.Profile.failedAttempts].
 */
object LockoutPolicy {
    const val ATTEMPTS_PER_CYCLE = 3
    const val BASE_COOLDOWN_SECONDS = 15L
    private const val MAX_SHIFT = 5 // caps at 480s

    fun cooldownSecondsForFailure(
        failedAttempts: Int,
        attemptsPerCycle: Int = ATTEMPTS_PER_CYCLE
    ): Long {
        val cycle = attemptsPerCycle.coerceAtLeast(1)
        if (failedAttempts < cycle || failedAttempts % cycle != 0) return 0L
        val cycleIndex = (failedAttempts / cycle) - 1
        return BASE_COOLDOWN_SECONDS shl cycleIndex.coerceAtMost(MAX_SHIFT)
    }

    fun remainingSeconds(
        lockoutUntilMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val diffMs = lockoutUntilMs - nowMs
        if (diffMs <= 0L) return 0
        return ((diffMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    }
}

object ProfileStore {

    private const val ENCRYPTED_FILE = "profile.enc"
    private const val LEGACY_FILE = "profile.json"
    private const val TEMP_FILE = "profile.enc.tmp"
    private const val MAGIC_V1 = 0x544D4C31 // "TML1"
    private const val MAGIC_V2 = 0x544D4C32 // "TML2" (adds touch size, major, minor)

    const val DEFAULT_ATTEMPTS_BEFORE_PIN = 3

    /** Everything persisted inside the AES-256-GCM encrypted store. */
    data class Profile(
        val enrolledTrace: Trace? = null,
        val extraTraces: List<Trace> = emptyList(),
        val enrolledSummary: String = "",
        val lockEnabled: Boolean = false,
        val securityLevel: String = "Standard",
        val attemptsBeforePin: Int = DEFAULT_ATTEMPTS_BEFORE_PIN,
        val lockDelaySeconds: Int = 0,
        val setupDone: Boolean = false,
        val stringMode: Boolean = false,
        val fallbackPinHash: String = "",
        val fallbackPinSalt: String = "",
        val failedAttempts: Int = 0,
        val lockoutUntilMs: Long = 0L
    ) {
        val hasFallbackPin: Boolean
            get() = fallbackPinHash.isNotEmpty() && fallbackPinSalt.isNotEmpty()

        val preset: SecurityPreset
            get() = SecurityPreset.fromLabel(securityLevel)

        /** The detected events for the enrolled routine, derived on demand. */
        fun enrolledSession(): DetectedSession =
            enrolledTrace?.let { AutoSegmenter.segment(it, stringMode) } ?: DetectedSession()

        /** True when the enrolled routine is strong enough to lock the device. */
        fun isRoutineUsable(): Boolean {
            val trace = enrolledTrace ?: return false
            return AutoSegmenter.isUsableSession(
                session = enrolledSession(),
                stringMode = stringMode,
                rawTouchCount = trace.touches.size
            )
        }

        fun allTraces(): List<Trace> =
            listOfNotNull(enrolledTrace) + extraTraces

        fun allSessions(): List<DetectedSession> =
            allTraces().map { AutoSegmenter.segment(it, stringMode) }
    }

    // -- public API ----------------------------------------------------------

    fun load(context: Context): Profile = synchronized(this) {
        loadFromDir(context.filesDir, AndroidKeystoreAesGcm)
    }

    fun save(context: Context, profile: Profile) = synchronized(this) {
        saveToDir(context.filesDir, profile, AndroidKeystoreAesGcm)
    }

    fun verifyFallbackPin(context: Context, pin: String): Boolean {
        val profile = load(context)
        return PinHasher.verify(pin, profile.fallbackPinHash, profile.fallbackPinSalt)
    }

    fun setFallbackPin(context: Context, pin: String): Profile {
        val hashed = PinHasher.hash(pin)
        val updated = load(context).copy(
            fallbackPinHash = hashed.hashHex,
            fallbackPinSalt = hashed.saltHex
        )
        save(context, updated)
        return updated
    }

    fun recordFailedAttempt(context: Context): Profile = synchronized(this) {
        val current = load(context)
        val updated = applyFailedAttempt(current, nowMs = System.currentTimeMillis())
        save(context, updated)
        return updated
    }

    internal fun applyFailedAttempt(current: Profile, nowMs: Long): Profile {
        val newFailedAttempts = current.failedAttempts + 1
        val cycleSize = current.attemptsBeforePin.coerceAtLeast(LockoutPolicy.ATTEMPTS_PER_CYCLE)
        val cooldownSec = LockoutPolicy.cooldownSecondsForFailure(newFailedAttempts, cycleSize)
        val nextLockoutUntil = if (cooldownSec > 0L) {
            maxOf(current.lockoutUntilMs, nowMs + cooldownSec * 1000L)
        } else {
            current.lockoutUntilMs
        }
        return current.copy(
            failedAttempts = newFailedAttempts,
            lockoutUntilMs = nextLockoutUntil
        )
    }

    fun resetFailedAttempts(context: Context): Profile = synchronized(this) {
        val current = load(context)
        if (current.failedAttempts == 0 && current.lockoutUntilMs == 0L) return current
        val updated = current.copy(failedAttempts = 0, lockoutUntilMs = 0L)
        save(context, updated)
        return updated
    }

    // -- testable internal storage -------------------------------------------

    internal fun loadFromDir(dir: File, cipher: ByteCipher): Profile {
        val encFile = File(dir, ENCRYPTED_FILE)
        val legacyFile = File(dir, LEGACY_FILE)
        return try {
            when {
                encFile.exists() -> {
                    val plaintext = cipher.decrypt(encFile.readBytes())
                    decodeBytes(plaintext)
                }
                legacyFile.exists() -> {
                    val migrated = parseProfile(JSONObject(legacyFile.readText()))
                    saveToDir(dir, migrated, cipher)
                    legacyFile.delete()
                    migrated
                }
                else -> Profile()
            }
        } catch (_: Throwable) {
            // Corrupt ciphertext, tampered tag, or invalidated Keystore key:
            // reset gracefully to un-enrolled state so the user is never locked out.
            runCatching { encFile.delete() }
            runCatching { legacyFile.delete() }
            runCatching { cipher.resetKey() }
            Profile()
        }
    }

    internal fun saveToDir(dir: File, profile: Profile, cipher: ByteCipher) {
        try {
            if (!dir.exists()) dir.mkdirs()
            val payload = encodeBytes(profile)
            val encrypted = cipher.encrypt(payload)
            val tmpFile = File(dir, TEMP_FILE)
            val encFile = File(dir, ENCRYPTED_FILE)
            tmpFile.writeBytes(encrypted)
            if (encFile.exists() && !encFile.delete()) {
                encFile.writeBytes(encrypted)
                tmpFile.delete()
            } else if (!tmpFile.renameTo(encFile)) {
                encFile.writeBytes(encrypted)
                tmpFile.delete()
            }
            val legacyFile = File(dir, LEGACY_FILE)
            if (legacyFile.exists()) legacyFile.delete()
        } catch (_: Throwable) {
            // Persistence failure should not crash the lock or app process.
        }
    }

    // -- binary codec (JVM-safe & fast) with JSON legacy fallback -----------

    private fun encodeBytes(p: Profile): ByteArray {
        val baos = ByteArrayOutputStream(512)
        DataOutputStream(baos).use { out ->
            out.writeInt(MAGIC_V2)
            writeTrace(out, p.enrolledTrace)
            out.writeInt(p.extraTraces.size)
            for (t in p.extraTraces) writeTrace(out, t)
            out.writeUTF(p.enrolledSummary)
            out.writeBoolean(p.lockEnabled)
            out.writeBoolean(false) // legacy strongMode slot
            out.writeUTF(p.securityLevel)
            out.writeInt(p.attemptsBeforePin)
            out.writeInt(p.lockDelaySeconds)
            out.writeBoolean(p.setupDone)
            out.writeBoolean(p.stringMode)
            out.writeUTF(p.fallbackPinHash)
            out.writeUTF(p.fallbackPinSalt)
            out.writeInt(p.failedAttempts)
            out.writeLong(p.lockoutUntilMs)
        }
        return baos.toByteArray()
    }

    private fun decodeBytes(bytes: ByteArray): Profile {
        if (bytes.isNotEmpty() && bytes[0] == '{'.code.toByte()) {
            return parseProfile(JSONObject(bytes.toString(Charsets.UTF_8)))
        }
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val magic = inp.readInt()
            if (magic != MAGIC_V1 && magic != MAGIC_V2) throw IllegalArgumentException("Invalid profile header")
            val hasContactGeometry = magic == MAGIC_V2
            val enrolled = readTrace(inp, hasContactGeometry)
            val extraCount = inp.readInt().coerceIn(0, 16)
            val extras = ArrayList<Trace>(extraCount)
            repeat(extraCount) {
                readTrace(inp, hasContactGeometry)?.let { extras += it }
            }
            val summary = inp.readUTF()
            val lockEnabled = inp.readBoolean()
            inp.readBoolean() // skip legacy strongMode slot
            val securityLevel = inp.readUTF()
            val attemptsBeforePin = inp.readInt().coerceAtLeast(1)
            val lockDelaySeconds = inp.readInt().coerceAtLeast(0)
            val setupDone = inp.readBoolean()
            val stringMode = inp.readBoolean()
            val fallbackPinHash = inp.readUTF()
            val fallbackPinSalt = inp.readUTF()
            val failedAttempts = inp.readInt().coerceAtLeast(0)
            val lockoutUntilMs = if (inp.available() >= 8) {
                inp.readLong().coerceAtLeast(0L)
            } else {
                0L
            }

            return Profile(
                enrolledTrace = enrolled,
                extraTraces = extras,
                enrolledSummary = summary,
                lockEnabled = lockEnabled,
                securityLevel = securityLevel,
                attemptsBeforePin = attemptsBeforePin,
                lockDelaySeconds = lockDelaySeconds,
                setupDone = setupDone,
                stringMode = stringMode,
                fallbackPinHash = fallbackPinHash,
                fallbackPinSalt = fallbackPinSalt,
                failedAttempts = failedAttempts,
                lockoutUntilMs = lockoutUntilMs
            )
        }
    }

    private fun writeTrace(out: DataOutputStream, trace: Trace?) {
        if (trace == null) {
            out.writeBoolean(false)
            return
        }
        out.writeBoolean(true)
        out.writeUTF(trace.kind.name)
        out.writeInt(trace.touches.size)
        for (t in trace.touches) {
            out.writeLong(t.t)
            out.writeFloat(t.x)
            out.writeFloat(t.y)
            out.writeInt(t.fingers)
            out.writeFloat(t.pressure)
            out.writeUTF(t.phase.name)
            out.writeFloat(t.size)
            out.writeFloat(t.touchMajor)
            out.writeFloat(t.touchMinor)
        }
        out.writeInt(trace.motion.size)
        for (m in trace.motion) {
            out.writeLong(m.t)
            out.writeFloat(m.accelX)
            out.writeFloat(m.accelY)
            out.writeFloat(m.accelZ)
            out.writeFloat(m.gyroX)
            out.writeFloat(m.gyroY)
            out.writeFloat(m.gyroZ)
            out.writeFloat(m.pitch)
            out.writeFloat(m.roll)
        }
    }

    private fun readTrace(inp: DataInputStream, hasContactGeometry: Boolean): Trace? {
        if (!inp.readBoolean()) return null
        val kind = SegmentKind.fromName(inp.readUTF())
        val touchCount = inp.readInt().coerceIn(0, 100_000)
        val touches = ArrayList<TouchPoint>(touchCount)
        repeat(touchCount) {
            touches += TouchPoint(
                t = inp.readLong(),
                x = inp.readFloat(),
                y = inp.readFloat(),
                fingers = inp.readInt().coerceAtLeast(1),
                pressure = inp.readFloat(),
                phase = runCatching { TouchPhase.valueOf(inp.readUTF()) }.getOrDefault(TouchPhase.MOVE),
                size = if (hasContactGeometry) inp.readFloat() else 0f,
                touchMajor = if (hasContactGeometry) inp.readFloat() else 0f,
                touchMinor = if (hasContactGeometry) inp.readFloat() else 0f
            )
        }
        val motionCount = inp.readInt().coerceIn(0, 100_000)
        val motion = ArrayList<MotionPoint>(motionCount)
        repeat(motionCount) {
            motion += MotionPoint(
                t = inp.readLong(),
                accelX = inp.readFloat(),
                accelY = inp.readFloat(),
                accelZ = inp.readFloat(),
                gyroX = inp.readFloat(),
                gyroY = inp.readFloat(),
                gyroZ = inp.readFloat(),
                pitch = inp.readFloat(),
                roll = inp.readFloat()
            )
        }
        return Trace(kind, touches, motion)
    }

    // -- serialisation -------------------------------------------------------

    internal fun serializeProfile(p: Profile): JSONObject {
        val json = JSONObject()
        if (p.enrolledTrace != null) {
            json.put("enrolledTrace", serializeTrace(p.enrolledTrace))
        }
        if (p.extraTraces.isNotEmpty()) {
            val arr = JSONArray()
            for (t in p.extraTraces) arr.put(serializeTrace(t))
            json.put("extraTraces", arr)
        }
        json.put("enrolledSummary", p.enrolledSummary)
        json.put("lockEnabled", p.lockEnabled)
        json.put("securityLevel", p.securityLevel)
        json.put("attemptsBeforePin", p.attemptsBeforePin)
        json.put("lockDelaySeconds", p.lockDelaySeconds)
        json.put("setupDone", p.setupDone)
        json.put("stringMode", p.stringMode)
        json.put("fallbackPinHash", p.fallbackPinHash)
        json.put("fallbackPinSalt", p.fallbackPinSalt)
        json.put("failedAttempts", p.failedAttempts)
        json.put("lockoutUntilMs", p.lockoutUntilMs)
        return json
    }

    internal fun parseProfile(json: JSONObject): Profile = Profile(
        enrolledTrace = json.optJSONObject("enrolledTrace")
            ?.let { parseTrace(it, SegmentKind.DRAW) },
        extraTraces = json.optJSONArray("extraTraces")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { parseTrace(it, SegmentKind.DRAW) }
            }
        } ?: emptyList(),
        enrolledSummary = json.optString("enrolledSummary", ""),
        lockEnabled = json.optBoolean("lockEnabled", false),
        securityLevel = json.optString("securityLevel", "Standard"),
        attemptsBeforePin = json.optInt("attemptsBeforePin", DEFAULT_ATTEMPTS_BEFORE_PIN)
            .coerceAtLeast(1),
        lockDelaySeconds = json.optInt("lockDelaySeconds", 0).coerceAtLeast(0),
        setupDone = json.optBoolean("setupDone", false),
        stringMode = json.optBoolean("stringMode", false),
        fallbackPinHash = json.optString("fallbackPinHash", ""),
        fallbackPinSalt = json.optString("fallbackPinSalt", ""),
        failedAttempts = json.optInt("failedAttempts", 0).coerceAtLeast(0),
        lockoutUntilMs = json.optLong("lockoutUntilMs", 0L).coerceAtLeast(0L)
    )

    private fun serializeTrace(trace: Trace): JSONObject {
        val json = JSONObject()
        json.put("kind", trace.kind.name)

        val ta = JSONArray()
        for (p in trace.touches) {
            val o = JSONObject()
            o.put("t", p.t); o.put("x", p.x); o.put("y", p.y)
            o.put("f", p.fingers); o.put("p", p.pressure); o.put("ph", p.phase.name)
            if (p.size > 0f) o.put("sz", p.size)
            if (p.touchMajor > 0f) o.put("tmaj", p.touchMajor)
            if (p.touchMinor > 0f) o.put("tmin", p.touchMinor)
            ta.put(o)
        }
        json.put("touches", ta)

        val ma = JSONArray()
        for (p in trace.motion) {
            val o = JSONObject()
            o.put("t", p.t)
            o.put("ax", p.accelX); o.put("ay", p.accelY); o.put("az", p.accelZ)
            o.put("gx", p.gyroX); o.put("gy", p.gyroY); o.put("gz", p.gyroZ)
            o.put("pi", if (p.pitch.isFinite()) p.pitch.toDouble() else JSONObject.NULL)
            o.put("ro", if (p.roll.isFinite()) p.roll.toDouble() else JSONObject.NULL)
            ma.put(o)
        }
        json.put("motion", ma)
        return json
    }

    private fun parseTrace(json: JSONObject, kind: SegmentKind): Trace {
        val touches = mutableListOf<TouchPoint>()
        val ta = json.optJSONArray("touches") ?: JSONArray()
        for (i in 0 until ta.length()) {
            val o = ta.optJSONObject(i) ?: continue
            touches += TouchPoint(
                t = o.optLong("t"),
                x = o.optDouble("x", 0.0).toFloat(),
                y = o.optDouble("y", 0.0).toFloat(),
                fingers = o.optInt("f", 1).coerceAtLeast(1),
                pressure = o.optDouble("p", 1.0).toFloat(),
                phase = runCatching { TouchPhase.valueOf(o.optString("ph", "MOVE")) }
                    .getOrDefault(TouchPhase.MOVE),
                size = o.optDouble("sz", 0.0).toFloat(),
                touchMajor = o.optDouble("tmaj", 0.0).toFloat(),
                touchMinor = o.optDouble("tmin", 0.0).toFloat()
            )
        }

        val motion = mutableListOf<MotionPoint>()
        val ma = json.optJSONArray("motion") ?: JSONArray()
        for (i in 0 until ma.length()) {
            val o = ma.optJSONObject(i) ?: continue
            val pitch = if (o.isNull("pi")) Float.NaN else o.optDouble("pi", Double.NaN).toFloat()
            val roll = if (o.isNull("ro")) Float.NaN else o.optDouble("ro", Double.NaN).toFloat()
            motion += MotionPoint(
                t = o.optLong("t"),
                accelX = o.optDouble("ax", 0.0).toFloat(),
                accelY = o.optDouble("ay", 0.0).toFloat(),
                accelZ = o.optDouble("az", 0.0).toFloat(),
                gyroX = o.optDouble("gx", 0.0).toFloat(),
                gyroY = o.optDouble("gy", 0.0).toFloat(),
                gyroZ = o.optDouble("gz", 0.0).toFloat(),
                pitch = pitch,
                roll = roll
            )
        }

        return Trace(kind, touches, motion)
    }
}
