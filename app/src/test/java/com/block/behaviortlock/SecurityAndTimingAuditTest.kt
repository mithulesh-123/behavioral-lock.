package com.block.behaviortlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.sin

// ---------------------------------------------------------------------------
// SecurityAndTimingAuditTest.kt â€” comprehensive verification for:
//   (a) Non-zero dwell & flight timing + single-tap / zero-length guards
//   (b) Genuine (Â±15% human jitter) vs. shoulder-surfed impostor scoring
//       and Relaxed / Standard / Strict preset calibration
//   (c) NaN / Infinity / missing-sensor / flat-desk edge cases
//   (d) Clock-domain alignment & [t_i - 50ms, t_i + 150ms] inertial windows
//   (e) PinHasher & encrypted ProfileStore corruption recovery
// ---------------------------------------------------------------------------

class SecurityAndTimingAuditTest {

    private fun makeTap(
        downNs: Long,
        dwellMs: Long,
        x: Float = 540f,
        y: Float = 1200f
    ): List<TouchPoint> = listOf(
        TouchPoint(downNs, x, y, 1, 1f, TouchPhase.DOWN),
        TouchPoint(downNs + dwellMs * 1_000_000L, x + 2f, y + 1f, 1, 1f, TouchPhase.UP)
    )

    private fun heldMotion(
        count: Int,
        pitch: Float,
        roll: Float,
        wobbleDeg: Float = 1.5f,
        stepNs: Long = 20_000_000L,
        tapDownsNs: List<Long> = emptyList()
    ): List<MotionPoint> = (0 until count).map { i ->
        val t = i * stepNs
        val recoilBoost = tapDownsNs.any { downNs ->
            t in downNs..(downNs + 90_000_000L)
        }.let { hit -> if (hit) 0.85f else 0f }
        MotionPoint(
            t = t,
            accelX = 0.22f * sin(i * 0.7).toFloat() + recoilBoost,
            accelY = 0.16f * kotlin.math.cos(i * 0.5).toFloat(),
            accelZ = recoilBoost * 0.4f,
            gyroX = 0.20f * sin(i * 0.65).toFloat() + recoilBoost * 0.25f,
            gyroY = 0.16f * kotlin.math.cos(i * 0.45).toFloat(),
            gyroZ = 0.14f * sin(i * 0.85).toFloat(),
            pitch = pitch + wobbleDeg * sin(i * 0.4).toFloat(),
            roll = roll + wobbleDeg * sin(i * 0.3).toFloat()
        )
    }

    // -- (a) Dwell, flight timing & single-tap / zero-length safety -----------

    @Test
    fun `dwellMs and inter-tap flightMs are non-zero and accurately computed`() {
        val touches = makeTap(100_000_000L, dwellMs = 95L) +
            makeTap(100_000_000L + 95_000_000L + 1_420_000_000L, dwellMs = 110L)
        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, emptyList()))

        assertEquals(2, session.events.size)
        assertEquals(95f, session.events[0].durationMs, 0.5f)
        assertEquals(110f, session.events[1].durationMs, 0.5f)
        assertEquals(1420f, session.events[1].gapBeforeMs, 0.5f)
        assertTrue(session.events[0].durationMs > 0f)
        assertTrue(session.events[1].gapBeforeMs > 0f)
    }

    @Test
    fun `single-tap and zero-length path never divide by zero or yield NaN`() {
        val singleTap = listOf(
            TouchPoint(0L, 540f, 1200f, 1, 1f, TouchPhase.DOWN),
            TouchPoint(ClockAligner.MIN_TAP_DWELL_NS, 540f, 1200f, 1, 1f, TouchPhase.UP)
        )
        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, singleTap, emptyList()))
        assertEquals(1, session.events.size)
        assertTrue(session.events[0].durationMs >= 1f)

        val shape = ShapeBuilder.build(Trace(SegmentKind.DRAW, singleTap, emptyList()))
        assertEquals(SHAPE_POINTS, shape.dots.size)
        assertFalse(shape.durationMs.isNaN())
        assertFalse(shape.peakSpeed.isNaN())

        val result = SessionScorer.compare(session, session)
        assertTrue(result.totalScore.isFinite())
        assertTrue(result.rhythmScore.isFinite())
        assertTrue(result.passed)
    }

    // -- (b) Genuine vs. shoulder-surfed impostor & presets ------------------

    @Test
    fun `genuine attempt with plus-minus 15 percent human timing jitter passes Standard`() {
        // Enrolled: Tap(0), gap 240ms, Tap(1), gap 1100ms, Tap(2), gap 260ms, Tap(3)
        val enrolledTouches = makeTap(0L, 80L, 300f, 800f) +
            makeTap(320_000_000L, 85L, 540f, 1000f) +
            makeTap(1_505_000_000L, 90L, 780f, 800f) +
            makeTap(1_855_000_000L, 75L, 540f, 1400f)
        val enrolled = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, heldMotion(120, pitch = 32f, roll = -10f, wobbleDeg = 1.6f))
        )

        // Genuine attempt: ~+12% slower gaps and slight natural position & tilt variance
        val genuineTouches = makeTap(0L, 88L, 312f, 815f) +
            makeTap(358_000_000L, 94L, 528f, 1012f) +
            makeTap(1_685_000_000L, 98L, 765f, 814f) +
            makeTap(2_075_000_000L, 82L, 552f, 1388f)
        val genuine = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, genuineTouches, heldMotion(120, pitch = 35f, roll = -8f, wobbleDeg = 2.0f))
        )

        val result = SessionScorer.compare(enrolled, genuine, SecurityPreset.STANDARD)
        assertTrue("Genuine Â±15% attempt should pass, got ${result.headline} (${result.totalScore})", result.passed)
    }

    @Test
    fun `shoulder-surfed impostor with exact XY and uniform timing fails`() {
        // Enrolled with distinctive short-long-short rhythm: 180ms, 1350ms, 180ms
        val enrolledTouches = makeTap(0L, 70L, 300f, 800f) +
            makeTap(250_000_000L, 70L, 540f, 1000f) +
            makeTap(1_670_000_000L, 70L, 780f, 800f) +
            makeTap(1_920_000_000L, 70L, 540f, 1400f)
        val enrolled = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, heldMotion(110, pitch = 30f, roll = -12f))
        )

        // Impostor copies exact (X, Y) coordinates but taps with uniform 600ms pauses
        val impostorTouches = makeTap(0L, 70L, 300f, 800f) +
            makeTap(670_000_000L, 70L, 540f, 1000f) +
            makeTap(1_340_000_000L, 70L, 780f, 800f) +
            makeTap(2_010_000_000L, 70L, 540f, 1400f)
        val impostor = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, impostorTouches, heldMotion(110, pitch = 30f, roll = -12f))
        )

        val result = SessionScorer.compare(enrolled, impostor, SecurityPreset.STANDARD)
        assertFalse("Uniform-timing shoulder-surfer must be rejected", result.passed)
        assertFalse(result.rhythmOk)
    }

    @Test
    fun `shoulder-surfed impostor with exact XY and timing but wrong grip angle fails`() {
        val enrolledTouches = makeTap(0L, 70L, 300f, 800f) +
            makeTap(320_000_000L, 70L, 540f, 1000f) +
            makeTap(1_200_000_000L, 70L, 780f, 800f)
        val enrolled = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, heldMotion(80, pitch = 36f, roll = -14f))
        )

        // Exact same touches & gaps, but held at a different angle (-15 deg pitch, +18 deg roll)
        val impostor = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, heldMotion(80, pitch = -15f, roll = 18f))
        )

        val result = SessionScorer.compare(enrolled, impostor, SecurityPreset.STANDARD)
        assertFalse("Wrong grip angle must reject impostor", result.passed)
        assertFalse(result.gripOk)
    }

    @Test
    fun `Relaxed Standard and Strict presets enforce distinct thresholds`() {
        val enrolledTouches = makeTap(0L, 80L, 300f, 800f) +
            makeTap(380_000_000L, 80L, 540f, 1000f) +
            makeTap(760_000_000L, 80L, 780f, 800f)
        val enrolled = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, heldMotion(60, pitch = 30f, roll = -10f, wobbleDeg = 1.0f))
        )

        // Attempt with ~16 deg tilt shift and ~35% slower gaps
        val driftedTouches = makeTap(0L, 110L, 300f, 800f) +
            makeTap(515_000_000L, 110L, 540f, 1000f) +
            makeTap(1_030_000_000L, 110L, 780f, 800f)
        val drifted = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, driftedTouches, heldMotion(60, pitch = 14f, roll = -10f, wobbleDeg = 1.2f))
        )

        val relaxed = SessionScorer.compare(enrolled, drifted, SecurityPreset.RELAXED)
        val strict = SessionScorer.compare(enrolled, drifted, SecurityPreset.STRICT)

        assertTrue("Relaxed preset should allow moderate drift", relaxed.passed)
        assertFalse("Strict preset must reject 16deg tilt + 35% timing drift", strict.passed)
    }

    // -- (c) NaN / Infinity / missing-sensor / flat-desk edge cases ----------

    @Test
    fun `NaN and Infinity touch or sensor inputs never crash or produce NaN scores`() {
        val dirtyTouches = listOf(
            TouchPoint(0L, Float.NaN, 100f, 1, Float.POSITIVE_INFINITY, TouchPhase.DOWN),
            TouchPoint(50_000_000L, 500f, Float.POSITIVE_INFINITY, 1, Float.NaN, TouchPhase.MOVE),
            TouchPoint(100_000_000L, 505f, 505f, 1, 1f, TouchPhase.UP)
        )
        val dirtyMotion = listOf(
            MotionPoint(0L, Float.NaN, 0f, 0f, Float.POSITIVE_INFINITY, 0f, 0f, Float.NaN, Float.NaN),
            MotionPoint(20_000_000L, 0f, 0f, 0f, 0f, 0f, 0f, Float.NaN, Float.NaN)
        )

        val shape = ShapeBuilder.build(Trace(SegmentKind.DRAW, dirtyTouches, dirtyMotion))
        assertTrue(shape.durationMs.isFinite())
        assertTrue(shape.peakSpeed.isFinite())
        assertTrue(shape.motionEnergy.isFinite())
        assertFalse(shape.hasAttitude)

        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, dirtyTouches, dirtyMotion))
        val res = SessionScorer.compare(session, session)
        assertTrue(res.totalScore.isFinite())
        assertTrue(res.rhythmScore.isFinite())
        assertTrue(res.gripScore.isFinite())
    }

    @Test
    fun `missing attitude sensors cleanly skip grip without rejecting unlock`() {
        val touches = makeTap(0L, 80L) + makeTap(380_000_000L, 80L)
        val noAttitude = (0 until 20).map { i ->
            MotionPoint(i * 20_000_000L, 0.1f, 0f, 0f, 0f, 0f, 0f, Float.NaN, Float.NaN)
        }
        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, noAttitude))
        val attempt = AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, emptyList()))

        val res = SessionScorer.compare(enrolled, attempt)
        assertFalse(res.gripMeasured)
        assertTrue(res.gripOk)
        assertTrue(res.passed)
    }

    // -- (d) Clock alignment & touch-conditioned inertial windows ------------

    @Test
    fun `ClockAligner aligns uptimeMillis and elapsedRealtimeNanos across deep sleep`() {
        // Simulate 4 hours of deep sleep between uptimeMillis and elapsedRealtimeNanos.
        val touchStartNs = 1_000L * 1_000_000L
        val deepSleepDeltaNs = 4L * 3600L * 1_000_000_000L
        val sensorStartNs = touchStartNs + deepSleepDeltaNs

        val tTouch = ClockAligner.touchNs(uptimeMillis = 1_250L, touchStartNanos = touchStartNs)
        val tSensor = ClockAligner.sensorNs(
            eventTimestampNanos = sensorStartNs + 250_000_000L,
            sensorStartNanos = sensorStartNs
        )

        assertEquals(250_000_000L, tTouch)
        assertEquals(250_000_000L, tSensor)
    }

    @Test
    fun `AutoSegmenter slices touch-conditioned inertial window t-50ms to t+150ms`() {
        // Tap spans 200ms..220ms; inertial window should slice [150ms..370ms].
        val touches = makeTap(downNs = 200_000_000L, dwellMs = 20L)
        val motion = listOf(
            MotionPoint(100_000_000L, 0f, 0f, 0f, 0f, 0f, 0f, 20f, 0f), // before -50ms (excluded)
            MotionPoint(160_000_000L, 1f, 0f, 0f, 0f, 0f, 0f, 20f, 0f), // inside [-50ms, 0]
            MotionPoint(210_000_000L, 2f, 0f, 0f, 0f, 0f, 0f, 20f, 0f), // during contact
            MotionPoint(350_000_000L, 1f, 0f, 0f, 0f, 0f, 0f, 20f, 0f), // inside [0, +150ms]
            MotionPoint(420_000_000L, 0f, 0f, 0f, 0f, 0f, 0f, 20f, 0f)  // after +150ms (excluded)
        )

        val session = AutoSegmenter.segment(Trace(SegmentKind.DRAW, touches, motion))
        assertEquals(1, session.events.size)
        val sliced = session.events[0].motion
        assertEquals(3, sliced.size)
        assertEquals(160_000_000L, sliced.first().t)
        assertEquals(350_000_000L, sliced.last().t)
    }

    // -- (e) Cryptographic storage, corruption recovery & PIN hashing --------

    @Test
    fun `PinHasher verifies matching PIN and rejects wrong PIN`() {
        val hashed = PinHasher.hash("258049")
        assertTrue(PinHasher.verify("258049", hashed.hashHex, hashed.saltHex))
        assertFalse(PinHasher.verify("258048", hashed.hashHex, hashed.saltHex))
        assertFalse(PinHasher.verify("", hashed.hashHex, hashed.saltHex))
    }

    @Test
    fun `ProfileStore encrypts round-trip and recovers cleanly from corrupted file`() {
        val tempDir = Files.createTempDirectory("tapmotion_test_").toFile()
        try {
            val xorCipher = object : ByteCipher {
                var resetCount = 0
                override fun encrypt(plaintext: ByteArray): ByteArray =
                    ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor 0x5A).toByte() }

                override fun decrypt(ciphertext: ByteArray): ByteArray =
                    ByteArray(ciphertext.size) { i -> (ciphertext[i].toInt() xor 0x5A).toByte() }

                override fun resetKey() { resetCount++ }
            }

            val hashed = PinHasher.hash("1357")
            val touches = makeTap(0L, 80L) + makeTap(300_000_000L, 90L)
            val original = ProfileStore.Profile(
                enrolledTrace = Trace(SegmentKind.DRAW, touches, emptyList()),
                enrolledSummary = "Tap, Tap",
                lockEnabled = true,
                securityLevel = "Strict",
                fallbackPinHash = hashed.hashHex,
                fallbackPinSalt = hashed.saltHex,
                failedAttempts = 2
            )

            ProfileStore.saveToDir(tempDir, original, xorCipher)
            val loaded = ProfileStore.loadFromDir(tempDir, xorCipher)
            assertTrue(loaded.lockEnabled)
            assertEquals("Strict", loaded.securityLevel)
            assertEquals(2, loaded.failedAttempts)
            assertTrue(PinHasher.verify("1357", loaded.fallbackPinHash, loaded.fallbackPinSalt))
            assertTrue(loaded.isRoutineUsable())

            // Corrupt the encrypted file on disk and ensure graceful reset (never lockout).
            java.io.File(tempDir, "profile.enc").writeBytes(byteArrayOf(0x01, 0x02, 0x03))
            val recovered = ProfileStore.loadFromDir(tempDir, xorCipher)
            assertFalse(recovered.lockEnabled)
            assertEquals(null, recovered.enrolledTrace)
            assertEquals(1, xorCipher.resetCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // -- (f) Liveness micro-tremor & 150ms tap-impact recoil -----------------

    @Test
    fun `zero-variance synthetic ADB tap replay is rejected despite matching XY timing and angle`() {
        val enrolledTouches = makeTap(0L, 80L, 300f, 800f) +
            makeTap(340_000_000L, 85L, 540f, 1000f) +
            makeTap(720_000_000L, 90L, 780f, 800f)
        val tapTimes = listOf(0L, 340_000_000L, 720_000_000L)
        val enrolled = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                enrolledTouches,
                heldMotion(60, pitch = 32f, roll = -12f, tapDownsNs = tapTimes)
            )
        )

        // Synthetic ADB replay: identical XY, identical gaps, even spoofed tilted pitch/roll,
        // but zero gyroscope & accelerometer variance (clamped / emulator / injected stream).
        val zeroVarianceMotion = (0 until 60).map { i ->
            MotionPoint(
                t = i * 20_000_000L,
                accelX = 0f,
                accelY = 0f,
                accelZ = 0f,
                gyroX = 0f,
                gyroY = 0f,
                gyroZ = 0f,
                pitch = 32f,
                roll = -12f
            )
        }
        val syntheticReplay = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, zeroVarianceMotion)
        )

        val result = SessionScorer.compare(enrolled, syntheticReplay, SecurityPreset.STANDARD)
        assertFalse("Zero-variance synthetic tap replay must be rejected", result.passed)
        assertFalse("Liveness check must fail on zero-variance IMU", result.livenessOk)
        assertEquals(0f, result.totalScore, 0.001f)
    }

    @Test
    fun `sub-threshold gyroscope variance below 0_015 fails handheld liveness`() {
        val enrolledTouches = makeTap(0L, 80L, 300f, 800f) +
            makeTap(340_000_000L, 85L, 540f, 1000f)
        val tapTimes = listOf(0L, 340_000_000L)
        val enrolled = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                enrolledTouches,
                heldMotion(45, pitch = 28f, roll = -8f, tapDownsNs = tapTimes)
            )
        )

        // Tiny synthetic micro-noise (~0.01 rad/s -> variance ~0.00015 << 0.015f).
        val flatGyroMotion = (0 until 45).map { i ->
            MotionPoint(
                t = i * 20_000_000L,
                accelX = 0.02f * sin(i.toDouble()).toFloat(),
                accelY = 0f,
                accelZ = 0f,
                gyroX = 0.01f * sin(i.toDouble()).toFloat(),
                gyroY = 0.01f * kotlin.math.cos(i.toDouble()).toFloat(),
                gyroZ = 0f,
                pitch = 28f + 1.2f * sin(i * 0.4).toFloat(),
                roll = -8f + 1.2f * sin(i * 0.3).toFloat()
            )
        }
        val spoofed = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, flatGyroMotion)
        )

        val result = SessionScorer.compare(enrolled, spoofed, SecurityPreset.STANDARD)
        assertTrue(result.gyroscopeVariance <= 0.015f)
        assertFalse("Sub-threshold gyro variance must fail liveness", result.livenessOk)
        assertFalse(result.passed)
    }

    @Test
    fun `genuine handheld attempt with micro-tremor and 150ms tap recoil passes`() {
        val enrolledTouches = makeTap(100_000_000L, 80L, 300f, 800f) +
            makeTap(450_000_000L, 85L, 540f, 1000f) +
            makeTap(850_000_000L, 82L, 780f, 800f)
        val enrolled = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                enrolledTouches,
                heldMotion(
                    count = 65,
                    pitch = 34f,
                    roll = -10f,
                    tapDownsNs = listOf(100_000_000L, 450_000_000L, 850_000_000L)
                )
            )
        )

        val genuineTouches = makeTap(100_000_000L, 86L, 310f, 812f) +
            makeTap(475_000_000L, 90L, 530f, 1010f) +
            makeTap(890_000_000L, 88L, 770f, 814f)
        val genuine = AutoSegmenter.segment(
            Trace(
                SegmentKind.DRAW,
                genuineTouches,
                heldMotion(
                    count = 65,
                    pitch = 36f,
                    roll = -8f,
                    wobbleDeg = 1.8f,
                    tapDownsNs = listOf(100_000_000L, 475_000_000L, 890_000_000L)
                )
            )
        )

        val result = SessionScorer.compare(enrolled, genuine, SecurityPreset.STANDARD)
        assertTrue("Expected livenessOk=true, gyroVar=${result.gyroscopeVariance}", result.livenessOk)
        assertTrue(result.gyroscopeVariance > 0.015f)
        assertTrue("Expected 150ms tap recoil window to be measured", result.recoilMeasured)
        assertTrue("Expected high recoil score, got ${result.recoilScore}", result.recoilScore > 60f)
        assertTrue("Genuine handheld attempt should pass: ${result.headline} (${result.totalScore})", result.passed)
    }

    @Test
    fun `150ms tap recoil window extracts t_i-30ms to t_i+120ms and penalizes missing impact`() {
        val enrolledTouches = makeTap(200_000_000L, 60L, 400f, 900f) +
            makeTap(600_000_000L, 60L, 600f, 900f)
        // Enrolled with pronounced physical finger tap impact inside [t_i - 30ms, t_i + 120ms].
        val enrolledMotion = heldMotion(
            count = 50,
            pitch = 30f,
            roll = -6f,
            tapDownsNs = listOf(200_000_000L, 600_000_000L)
        )
        val enrolled = AutoSegmenter.segment(Trace(SegmentKind.DRAW, enrolledTouches, enrolledMotion))

        // Mimic with ambient gyro tremor outside the tap impact window, but zero recoil inside [t_i-30, t_i+120].
        val noImpactAttemptMotion = (0 until 50).map { i ->
            val t = i * 20_000_000L
            val inTapWindow = (t in 170_000_000L..320_000_000L) || (t in 570_000_000L..720_000_000L)
            MotionPoint(
                t = t,
                accelX = if (inTapWindow) 0f else 0.3f * sin(i * 0.7).toFloat(),
                accelY = 0f,
                accelZ = 0f,
                gyroX = if (inTapWindow) 0f else 0.32f * sin(i * 0.65).toFloat(),
                gyroY = if (inTapWindow) 0f else 0.25f * kotlin.math.cos(i * 0.45).toFloat(),
                gyroZ = 0f,
                pitch = 30f,
                roll = -6f
            )
        }
        val noImpactAttempt = AutoSegmenter.segment(
            Trace(SegmentKind.DRAW, enrolledTouches, noImpactAttemptMotion)
        )

        val genuineRes = SessionScorer.compare(enrolled, enrolled, SecurityPreset.STANDARD)
        val noImpactRes = SessionScorer.compare(enrolled, noImpactAttempt, SecurityPreset.STANDARD)

        assertTrue(genuineRes.recoilMeasured)
        assertTrue(noImpactRes.recoilMeasured)
        assertTrue(
            "Zero tap-impact recoil (${noImpactRes.recoilScore}) must score far below genuine recoil (${genuineRes.recoilScore})",
            noImpactRes.recoilScore < genuineRes.recoilScore
        )
    }

    // -- (g) Runtime threat-context detection (USB Debugging elevation) ------

    @Test
    fun `ThreatContext elevates Relaxed and Standard to Strict when USB Debugging is active`() {
        val relaxedElevated = ThreatContext.resolveEffectivePreset(
            selected = SecurityPreset.RELAXED,
            usbDebuggingActive = true
        )
        assertEquals(SecurityPreset.STRICT, relaxedElevated.effective)
        assertTrue(relaxedElevated.elevatedByUsbDebugging)

        val standardElevated = ThreatContext.resolveEffectivePreset(
            selected = SecurityPreset.STANDARD,
            usbDebuggingActive = true
        )
        assertEquals(SecurityPreset.STRICT, standardElevated.effective)
        assertTrue(standardElevated.elevatedByUsbDebugging)

        // When user already chose Strict, effective remains Strict without re-labeling as temporary override.
        val strictUnchanged = ThreatContext.resolveEffectivePreset(
            selected = SecurityPreset.STRICT,
            usbDebuggingActive = true
        )
        assertEquals(SecurityPreset.STRICT, strictUnchanged.effective)
        assertFalse(strictUnchanged.elevatedByUsbDebugging)

        // Turning USB Debugging off restores Relaxed 75% and Standard 85% immediately.
        val relaxedNormal = ThreatContext.resolveEffectivePreset(
            selected = SecurityPreset.RELAXED,
            usbDebuggingActive = false
        )
        assertEquals(SecurityPreset.RELAXED, relaxedNormal.effective)
        assertEquals("Relaxed 75%", relaxedNormal.effective.dashboardChipLabel())
        assertFalse(relaxedNormal.elevatedByUsbDebugging)

        val standardNormal = ThreatContext.resolveEffectivePreset(
            selected = SecurityPreset.STANDARD,
            usbDebuggingActive = false
        )
        assertEquals(SecurityPreset.STANDARD, standardNormal.effective)
        assertEquals("Standard 85%", standardNormal.effective.dashboardChipLabel())
        assertFalse(standardNormal.elevatedByUsbDebugging)
    }

    // -- (h) Progressive lockout cooldown ------------------------------------

    @Test
    fun `LockoutPolicy enforces 15s after 3 failures and doubles to 30s and 60s across cycles`() {
        assertEquals(0L, LockoutPolicy.cooldownSecondsForFailure(1))
        assertEquals(0L, LockoutPolicy.cooldownSecondsForFailure(2))
        assertEquals(15L, LockoutPolicy.cooldownSecondsForFailure(3))
        assertEquals(0L, LockoutPolicy.cooldownSecondsForFailure(4))
        assertEquals(0L, LockoutPolicy.cooldownSecondsForFailure(5))
        assertEquals(30L, LockoutPolicy.cooldownSecondsForFailure(6))
        assertEquals(60L, LockoutPolicy.cooldownSecondsForFailure(9))

        var profile = ProfileStore.Profile()
        val t0 = 1_000_000L

        // Fails 1 & 2: no cooldown yet.
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = t0)
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = t0 + 1_000L)
        assertEquals(2, profile.failedAttempts)
        assertEquals(0, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = t0 + 1_000L))

        // Fail 3 -> 15s cooldown.
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = t0 + 2_000L)
        assertEquals(3, profile.failedAttempts)
        assertEquals(15, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = t0 + 2_000L))
        assertEquals(5, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = t0 + 12_000L))
        assertEquals(0, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = t0 + 17_000L))

        // Cycle 2 (fails 4, 5, 6 after initial cooldown elapsed) -> 30s cooldown.
        val tCycle2 = t0 + 20_000L
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle2)
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle2 + 1_000L)
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle2 + 2_000L)
        assertEquals(6, profile.failedAttempts)
        assertEquals(30, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = tCycle2 + 2_000L))

        // Cycle 3 (fails 7, 8, 9) -> 60s cooldown.
        val tCycle3 = tCycle2 + 35_000L
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle3)
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle3 + 1_000L)
        profile = ProfileStore.applyFailedAttempt(profile, nowMs = tCycle3 + 2_000L)
        assertEquals(9, profile.failedAttempts)
        assertEquals(60, LockoutPolicy.remainingSeconds(profile.lockoutUntilMs, nowMs = tCycle3 + 2_000L))
    }
    // -- (i) Encrypted unlock history -------------------------------------

    @Test
    fun `DashboardPreferences encrypts behavioral unlock logs and round-trips X-Ray metrics`() {
        val xorCipher = object : ByteCipher {
            override fun encrypt(plaintext: ByteArray): ByteArray =
                ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor 0x3C).toByte() }
            override fun decrypt(ciphertext: ByteArray): ByteArray =
                ByteArray(ciphertext.size) { i -> (ciphertext[i].toInt() xor 0x3C).toByte() }
            override fun resetKey() {}
        }

        val logs = listOf(
            UnlockLogEntry(
                timestampMs = 1_700_000_000_000L,
                score = 92.4f,
                passed = true,
                method = "Behavioral",
                detail = "Verified within active threshold",
                preset = "Standard",
                hasXRay = true,
                spatialScore = 94f,
                rhythmScore = 90f
            )
        )
        val encryptedBlob = DashboardPreferences.encodeEncryptedLogs(logs, xorCipher)
        assertTrue(encryptedBlob.startsWith("ENC1:"))
        assertFalse("Encrypted log payload must not leak plaintext marker", encryptedBlob.contains("Behavioral"))

        val decoded = DashboardPreferences.decodeEncryptedLogs(encryptedBlob, xorCipher)
        assertEquals(1, decoded.size)
        assertEquals("Behavioral", decoded[0].method)
        assertEquals(94f, decoded[0].spatialScore, 0.01f)
    }
}
