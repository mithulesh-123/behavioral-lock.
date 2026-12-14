package com.block.behaviortlock

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.MotionEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.atan2
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
// ClockAligner — pure-Kotlin clock alignment between uptimeMillis (touches)
// and elapsedRealtimeNanos (SensorEvent.timestamp).
// ---------------------------------------------------------------------------

object ClockAligner {
    /** Minimum tap dwell (1ms) when hardware DOWN and UP share the same ms tick. */
    const val MIN_TAP_DWELL_NS = 1_000_000L

    fun touchNs(uptimeMillis: Long, touchStartNanos: Long): Long =
        (uptimeMillis * 1_000_000L - touchStartNanos).coerceAtLeast(0L)

    fun touchNsFromEventNanos(uptimeNanos: Long, touchStartNanos: Long): Long =
        (uptimeNanos - touchStartNanos).coerceAtLeast(0L)

    fun sensorNs(eventTimestampNanos: Long, sensorStartNanos: Long): Long =
        (eventTimestampNanos - sensorStartNanos).coerceAtLeast(0L)
}

// ---------------------------------------------------------------------------
// Recorder.kt — records sensors AND touches onto one aligned timeline.
//
// Key guarantees:
//   1. Separate aligned zero-points (`sensorStartNanos` on elapsedRealtimeNanos,
//      `touchStartNanos` on uptimeMillis) keep touch-conditioned inertial windows
//      synchronized even after hours of deep sleep.
//   2. Multi-touch (`ACTION_POINTER_DOWN` / `ACTION_POINTER_UP`), palm touches
//      (`TOOL_TYPE_PALM` / `FLAG_CANCELED`), and interrupted gestures (`ACTION_CANCEL`)
//      are handled cleanly without corrupting contacts or truncating dwell to 0ms.
//   3. All sensor callbacks execute on a dedicated `HandlerThread` with pre-allocated
//      scratch arrays so UI rendering remains jank-free.
// ---------------------------------------------------------------------------

class Recorder(private val sensorManager: SensorManager) : SensorEventListener {

    @Volatile private var sensorStartNanos = 0L
    @Volatile private var touchStartNanos = 0L
    @Volatile private var clockSet = false

    private val touchBuffer = mutableListOf<TouchPoint>()
    private val motionBuffer = mutableListOf<MotionPoint>()
    private var currentContactDownNs: Long = -1L
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID

    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null
    private val sensorThreadLock = Any()
    private val sessionSeq = AtomicLong(0L)
    // Confined strictly to BHT-SensorThread so unregisterListener IPC is skipped when already idle.
    private var sensorsRegisteredOnHandler = false

    // Single-thread (sensorHandler) scratch state — zero per-event allocations.
    private val latestAccel = FloatArray(3)
    private val latestLinearAccel = FloatArray(3)
    private val latestGyro = FloatArray(3)
    private val gravity = FloatArray(3)
    private val accelNoGravity = FloatArray(3)
    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var haveGravity = false
    private var haveLinearAccel = false
    private var haveAttitude = false
    private var latestPitch = Float.NaN
    private var latestRoll = Float.NaN

    @Volatile var livePitch: Float = 0f
        private set
    @Volatile var liveRoll: Float = 0f
        private set
    @Volatile var liveEnergy: Float = 0f
        private set
    @Volatile var liveGyroRate: Float = 0f
        private set
    @Volatile var liveAccelZ: Float = 0f
        private set

    @Volatile var touchCount: Int = 0
        private set
    @Volatile var motionCount: Int = 0
        private set
    @Volatile var isPointerDown: Boolean = false
        private set
    @Volatile var lastActionUpElapsedMs: Long = 0L
        private set
    private val _energyRevision = AtomicInteger(0)
    val energyRevision: Int get() = _energyRevision.get()

    // Non-blocking wakeup signal for asynchronous Dispatchers.Default segmentation.
    // CONFLATED/DROP_OLDEST ensures rapid back-to-back taps never block or queue up.
    private val _touchSignals = MutableSharedFlow<Int>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val touchSignals: SharedFlow<Int> = _touchSignals.asSharedFlow()
    private val signalSeq = AtomicInteger(0)
    @Volatile private var lastMoveSignalMs = 0L

    private fun emitTouchSignalImmediate() {
        _touchSignals.tryEmit(signalSeq.incrementAndGet())
    }

    @Volatile private var recording = false
    @Volatile private var currentKind: SegmentKind = SegmentKind.TAP

    @Volatile var screenWidth: Float = 1080f
    @Volatile var screenHeight: Float = 2400f

    val liveTouchBuffer: List<TouchPoint>
        get() = synchronized(touchBuffer) { touchBuffer.toList() }

    val liveMotionBuffer: List<MotionPoint>
        get() = synchronized(motionBuffer) { motionBuffer.toList() }

    @Volatile var enrolledSession: DetectedSession = DetectedSession()

    private val energyWindow = ArrayDeque<Float>()

    private fun pushEnergy(value: Float) {
        val safe = if (value.isFinite()) value else 0f
        liveEnergy = safe
        synchronized(energyWindow) {
            energyWindow.addLast(safe)
            while (energyWindow.size > ENERGY_WINDOW_SIZE) energyWindow.removeFirst()
        }
        _energyRevision.incrementAndGet()
    }

    fun energyTrace(): List<Float> =
        synchronized(energyWindow) { energyWindow.toList() }

    /** Copies live energy samples into a caller-owned scratch array with zero heap allocation. */
    fun copyEnergyInto(dest: FloatArray): Int {
        synchronized(energyWindow) {
            val count = minOf(dest.size, energyWindow.size)
            var idx = 0
            val iter = energyWindow.iterator()
            while (iter.hasNext() && idx < count) {
                dest[idx++] = iter.next()
            }
            return count
        }
    }

    companion object {
        const val ENERGY_WINDOW_SIZE = 96
        private const val MAX_PALM_TOUCH_MAJOR_PX = 260f
    }

    val isRecording: Boolean get() = recording

    private fun ensureSensorHandler(): Handler {
        synchronized(sensorThreadLock) {
            val existing = sensorHandler
            if (existing != null && sensorThread?.isAlive == true) return existing
            val thread = HandlerThread("BHT-SensorThread", Thread.NORM_PRIORITY).apply { start() }
            val handler = Handler(thread.looper)
            sensorThread = thread
            sensorHandler = handler
            return handler
        }
    }

    // -- availability --------------------------------------------------------

    val hasAccelerometer: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    val hasGyroscope: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

    val hasGravity: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY) != null

    val hasRotationVector: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) != null ||
            sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

    val hasLinearAcceleration: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null

    fun supportedSegments(): Set<SegmentKind> {
        val set = mutableSetOf<SegmentKind>()
        set += SegmentKind.TAP
        set += SegmentKind.HOLD
        set += SegmentKind.SWIPE
        set += SegmentKind.DRAW
        if (hasLinearAcceleration || hasAccelerometer) set += SegmentKind.SHAKE
        return set
    }

    private fun postUnregisterSensors() {
        val handler = synchronized(sensorThreadLock) { sensorHandler } ?: return
        handler.post {
            if (sensorsRegisteredOnHandler) {
                runCatching { sensorManager.unregisterListener(this) }
                sensorsRegisteredOnHandler = false
            }
        }
    }

    // -- recording lifecycle --------------------------------------------------

    fun start(kind: SegmentKind) {
        synchronized(touchBuffer) {
            touchBuffer.clear()
            currentContactDownNs = -1L
            activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        synchronized(motionBuffer) { motionBuffer.clear() }
        synchronized(energyWindow) { energyWindow.clear() }
        touchCount = 0
        motionCount = 0
        isPointerDown = false
        lastActionUpElapsedMs = 0L
        _energyRevision.incrementAndGet()
        lastMoveSignalMs = 0L
        liveEnergy = 0f
        livePitch = 0f
        liveRoll = 0f
        liveGyroRate = 0f
        liveAccelZ = 0f
        isPointerDown = false
        lastActionUpElapsedMs = 0L

        sensorStartNanos = SystemClock.elapsedRealtimeNanos()
        touchStartNanos = SystemClock.uptimeMillis() * 1_000_000L
        clockSet = true
        currentKind = kind
        val token = sessionSeq.incrementAndGet()
        recording = true

        val handler = ensureSensorHandler()
        handler.post {
            haveGravity = false
            haveLinearAccel = false
            haveAttitude = false
            latestPitch = Float.NaN
            latestRoll = Float.NaN
            latestAccel.fill(0f)
            latestLinearAccel.fill(0f)
            latestGyro.fill(0f)
            gravity.fill(0f)

            if (!recording || sessionSeq.get() != token) {
                if (sensorsRegisteredOnHandler) {
                    runCatching { sensorManager.unregisterListener(this) }
                    sensorsRegisteredOnHandler = false
                }
                return@post
            }
            if (sensorsRegisteredOnHandler) return@post

            val delay = SensorManager.SENSOR_DELAY_GAME
            var anyRegistered = false
            fun reg(type: Int): Boolean {
                val sensor = sensorManager.getDefaultSensor(type) ?: return false
                val ok = runCatching {
                    sensorManager.registerListener(this, sensor, delay, 0, handler)
                }.getOrDefault(false)
                if (ok) anyRegistered = true
                return ok
            }
            reg(Sensor.TYPE_ACCELEROMETER)
            reg(Sensor.TYPE_LINEAR_ACCELERATION)
            reg(Sensor.TYPE_GRAVITY)
            if (!reg(Sensor.TYPE_GAME_ROTATION_VECTOR)) {
                reg(Sensor.TYPE_ROTATION_VECTOR)
            }
            reg(Sensor.TYPE_GYROSCOPE)
            sensorsRegisteredOnHandler = anyRegistered
        }
    }

    fun stop(): Trace {
        sessionSeq.incrementAndGet()
        recording = false
        isPointerDown = false
        postUnregisterSensors()
        val touches = synchronized(touchBuffer) {
            closeOpenContactLocked()
            touchBuffer.toList()
        }
        val motion = synchronized(motionBuffer) { motionBuffer.toList() }
        return Trace(currentKind, touches, motion)
    }

    fun clear() {
        sessionSeq.incrementAndGet()
        recording = false
        postUnregisterSensors()
        livePitch = 0f
        liveRoll = 0f
        liveEnergy = 0f
        liveGyroRate = 0f
        liveAccelZ = 0f
        isPointerDown = false
        lastActionUpElapsedMs = 0L
        touchCount = 0
        motionCount = 0
        isPointerDown = false
        lastActionUpElapsedMs = 0L
        _energyRevision.incrementAndGet()
        lastMoveSignalMs = 0L
        synchronized(touchBuffer) {
            touchBuffer.clear()
            currentContactDownNs = -1L
            activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        synchronized(motionBuffer) { motionBuffer.clear() }
        synchronized(energyWindow) { energyWindow.clear() }
    }

    fun cancel() {
        sessionSeq.incrementAndGet()
        recording = false
        synchronized(sensorThreadLock) {
            if (sensorHandler != null) {
                runCatching { sensorManager.unregisterListener(this) }
            }
            sensorsRegisteredOnHandler = false
            sensorThread?.quitSafely()
            sensorThread = null
            sensorHandler = null
        }
        livePitch = 0f
        liveRoll = 0f
        liveEnergy = 0f
        liveGyroRate = 0f
        liveAccelZ = 0f
        isPointerDown = false
        lastActionUpElapsedMs = 0L
        touchCount = 0
        motionCount = 0
        isPointerDown = false
        lastActionUpElapsedMs = 0L
        _energyRevision.incrementAndGet()
        lastMoveSignalMs = 0L
        synchronized(touchBuffer) {
            touchBuffer.clear()
            currentContactDownNs = -1L
            activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        synchronized(motionBuffer) { motionBuffer.clear() }
        synchronized(energyWindow) { energyWindow.clear() }
    }

    private fun closeOpenContactLocked() {
        if (currentContactDownNs >= 0L && touchBuffer.isNotEmpty()) {
            val last = touchBuffer.last()
            if (last.phase != TouchPhase.UP) {
                val upT = maxOf(last.t, currentContactDownNs + ClockAligner.MIN_TAP_DWELL_NS)
                touchBuffer += last.copy(t = upT, phase = TouchPhase.UP)
                touchCount = touchBuffer.size
            }
        }
        currentContactDownNs = -1L
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun discardOpenContactLocked() {
        if (currentContactDownNs < 0L || touchBuffer.isEmpty()) {
            currentContactDownNs = -1L
            activePointerId = MotionEvent.INVALID_POINTER_ID
            return
        }
        while (touchBuffer.isNotEmpty()) {
            val removed = touchBuffer.removeAt(touchBuffer.lastIndex)
            if (removed.phase == TouchPhase.DOWN) break
        }
        touchCount = touchBuffer.size
        currentContactDownNs = -1L
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    // -- touch input ----------------------------------------------------------

    fun addTouch(
        uptimeMillis: Long,
        x: Float,
        y: Float,
        pressure: Float = 1f,
        size: Float = 0f,
        touchMajor: Float = 0f,
        touchMinor: Float = 0f
    ) {
        if (!recording || !clockSet || !x.isFinite() || !y.isFinite()) return
        val safePressure = if (pressure.isFinite() && pressure >= 0f) pressure else 1f
        val safeSize = if (size.isFinite() && size >= 0f) size else 0f
        val safeMajor = if (touchMajor.isFinite() && touchMajor >= 0f) touchMajor else 0f
        val safeMinor = if (touchMinor.isFinite() && touchMinor >= 0f) touchMinor else 0f
        val t = ClockAligner.touchNs(uptimeMillis, touchStartNanos)
        val fingers = currentFingers.coerceAtLeast(1)
        synchronized(touchBuffer) {
            val monotonicT = touchBuffer.lastOrNull()?.let { maxOf(t, it.t) } ?: t
            touchBuffer += TouchPoint(
                t = monotonicT,
                x = x,
                y = y,
                fingers = fingers,
                pressure = safePressure,
                phase = TouchPhase.MOVE,
                size = safeSize,
                touchMajor = safeMajor,
                touchMinor = safeMinor
            )
            touchCount = touchBuffer.size
        }
    }

    @Volatile
    var currentFingers: Int = 1
        set(value) { field = value.coerceAtLeast(1) }

    fun onDown(
        uptimeMillis: Long,
        x: Float,
        y: Float,
        fingers: Int = 1,
        pressure: Float = currentPressure,
        size: Float = 0f,
        touchMajor: Float = 0f,
        touchMinor: Float = 0f
    ) {
        if (!recording || !clockSet || !x.isFinite() || !y.isFinite()) return
        val safePressure = if (pressure.isFinite() && pressure >= 0f) pressure else currentPressure
        val safeSize = if (size.isFinite() && size >= 0f) size else 0f
        val safeMajor = if (touchMajor.isFinite() && touchMajor >= 0f) touchMajor else 0f
        val safeMinor = if (touchMinor.isFinite() && touchMinor >= 0f) touchMinor else 0f
        val t = ClockAligner.touchNs(uptimeMillis, touchStartNanos)
        currentFingers = fingers
        isPointerDown = true
        synchronized(touchBuffer) {
            // Ensure monotonic start relative to any prior UP.
            val prevT = touchBuffer.lastOrNull()?.t ?: 0L
            val downT = maxOf(t, prevT)
            currentContactDownNs = downT
            touchBuffer += TouchPoint(
                t = downT,
                x = x,
                y = y,
                fingers = fingers.coerceAtLeast(1),
                pressure = safePressure,
                phase = TouchPhase.DOWN,
                size = safeSize,
                touchMajor = safeMajor,
                touchMinor = safeMinor
            )
            touchCount = touchBuffer.size
        }
    }

    fun onUp(
        uptimeMillis: Long,
        x: Float,
        y: Float,
        fingers: Int = 1,
        pressure: Float = currentPressure,
        size: Float = 0f,
        touchMajor: Float = 0f,
        touchMinor: Float = 0f
    ) {
        if (!recording || !clockSet || !x.isFinite() || !y.isFinite()) return
        val safePressure = if (pressure.isFinite() && pressure >= 0f) pressure else currentPressure
        val safeSize = if (size.isFinite() && size >= 0f) size else 0f
        val safeMajor = if (touchMajor.isFinite() && touchMajor >= 0f) touchMajor else 0f
        val safeMinor = if (touchMinor.isFinite() && touchMinor >= 0f) touchMinor else 0f
        val rawT = ClockAligner.touchNs(uptimeMillis, touchStartNanos)
        synchronized(touchBuffer) {
            val minUp = if (currentContactDownNs >= 0L) {
                currentContactDownNs + ClockAligner.MIN_TAP_DWELL_NS
            } else {
                0L
            }
            val lastT = touchBuffer.lastOrNull()?.t ?: 0L
            val upT = maxOf(rawT, maxOf(minUp, lastT))
            touchBuffer += TouchPoint(
                t = upT,
                x = x,
                y = y,
                fingers = fingers.coerceAtLeast(1),
                pressure = safePressure,
                phase = TouchPhase.UP,
                size = safeSize,
                touchMajor = safeMajor,
                touchMinor = safeMinor
            )
            touchCount = touchBuffer.size
            currentContactDownNs = -1L
        }
        isPointerDown = false
        lastActionUpElapsedMs = SystemClock.elapsedRealtime()
        emitTouchSignalImmediate()
    }

    fun onCancelGesture() {
        if (!recording) return
        synchronized(touchBuffer) {
            discardOpenContactLocked()
        }
        isPointerDown = false
        lastActionUpElapsedMs = SystemClock.elapsedRealtime()
        emitTouchSignalImmediate()
    }

    @Volatile var currentPressure: Float = 1f

    fun onTouchEvent(event: MotionEvent) {
        if (!recording || !clockSet) return

        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            onCancelGesture()
            return
        }

        val fingers = event.pointerCount.coerceAtLeast(1)
        currentFingers = fingers

        fun isPalmPointer(index: Int): Boolean {
            if (index !in 0 until event.pointerCount) return true
            if (event.getToolType(index) == MotionEvent.TOOL_TYPE_UNKNOWN) return true
            if (event.getTouchMajor(index) > MAX_PALM_TOUCH_MAJOR_PX) return true
            return false
        }

        fun eventNanos(fallbackMs: Long): Long {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ClockAligner.touchNsFromEventNanos(event.eventTimeNanos, touchStartNanos)
            } else {
                ClockAligner.touchNs(fallbackMs, touchStartNanos)
            }
        }

        fun safePressure(index: Int): Float {
            val p = if (index in 0 until event.pointerCount) event.getPressure(index) else 1f
            return if (p.isFinite() && p >= 0f) p else 1f
        }

        fun safeNonNegative(value: Float): Float =
            if (value.isFinite() && value >= 0f) value else 0f

        fun safeSize(index: Int): Float =
            if (index in 0 until event.pointerCount) safeNonNegative(event.getSize(index)) else 0f

        fun safeMajor(index: Int): Float =
            if (index in 0 until event.pointerCount) safeNonNegative(event.getTouchMajor(index)) else 0f

        fun safeMinor(index: Int): Float =
            if (index in 0 until event.pointerCount) safeNonNegative(event.getTouchMinor(index)) else 0f

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (isPalmPointer(0)) return
                val x = event.getX(0)
                val y = event.getY(0)
                if (!x.isFinite() || !y.isFinite()) return
                activePointerId = event.getPointerId(0)
                isPointerDown = true
                val t = eventNanos(event.eventTime)
                synchronized(touchBuffer) {
                    val prevT = touchBuffer.lastOrNull()?.t ?: 0L
                    val downT = maxOf(t, prevT)
                    currentContactDownNs = downT
                    touchBuffer += TouchPoint(
                        t = downT,
                        x = x,
                        y = y,
                        fingers = fingers,
                        pressure = safePressure(0),
                        phase = TouchPhase.DOWN,
                        size = safeSize(0),
                        touchMajor = safeMajor(0),
                        touchMinor = safeMinor(0)
                    )
                    touchCount = touchBuffer.size
                }
                emitTouchSignalImmediate()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex.coerceIn(0, fingers - 1)
                if (isPalmPointer(idx)) return
                // If an active contact is already open, update finger count on MOVE rather
                // than splitting a multi-finger tap into two separate contacts.
                if (currentContactDownNs < 0L) {
                    val x = event.getX(idx)
                    val y = event.getY(idx)
                    if (!x.isFinite() || !y.isFinite()) return
                    activePointerId = event.getPointerId(idx)
                    isPointerDown = true
                    val t = eventNanos(event.eventTime)
                    synchronized(touchBuffer) {
                        val prevT = touchBuffer.lastOrNull()?.t ?: 0L
                        val downT = maxOf(t, prevT)
                        currentContactDownNs = downT
                        touchBuffer += TouchPoint(
                            t = downT,
                            x = x,
                            y = y,
                            fingers = fingers,
                            pressure = safePressure(idx),
                            phase = TouchPhase.DOWN,
                            size = safeSize(idx),
                            touchMajor = safeMajor(idx),
                            touchMinor = safeMinor(idx)
                        )
                        touchCount = touchBuffer.size
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val ptrIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                if (isPalmPointer(ptrIdx)) return
                synchronized(touchBuffer) {
                    for (h in 0 until event.historySize) {
                        val hx = event.getHistoricalX(ptrIdx, h)
                        val hy = event.getHistoricalY(ptrIdx, h)
                        if (!hx.isFinite() || !hy.isFinite()) continue
                        val ht = ClockAligner.touchNs(event.getHistoricalEventTime(h), touchStartNanos)
                        val monotonicHt = touchBuffer.lastOrNull()?.let { maxOf(ht, it.t) } ?: ht
                        val hp = event.getHistoricalPressure(ptrIdx, h).let {
                            if (it.isFinite() && it >= 0f) it else 1f
                        }
                        val hSize = safeNonNegative(event.getHistoricalSize(ptrIdx, h))
                        val hMajor = safeNonNegative(event.getHistoricalTouchMajor(ptrIdx, h))
                        val hMinor = safeNonNegative(event.getHistoricalTouchMinor(ptrIdx, h))
                        touchBuffer += TouchPoint(
                            t = monotonicHt,
                            x = hx,
                            y = hy,
                            fingers = fingers,
                            pressure = hp,
                            phase = TouchPhase.MOVE,
                            size = hSize,
                            touchMajor = hMajor,
                            touchMinor = hMinor
                        )
                    }
                    val x = event.getX(ptrIdx)
                    val y = event.getY(ptrIdx)
                    if (x.isFinite() && y.isFinite()) {
                        val t = eventNanos(event.eventTime)
                        val monotonicT = touchBuffer.lastOrNull()?.let { maxOf(t, it.t) } ?: t
                        touchBuffer += TouchPoint(
                            t = monotonicT,
                            x = x,
                            y = y,
                            fingers = fingers,
                            pressure = safePressure(ptrIdx),
                            phase = TouchPhase.MOVE,
                            size = safeSize(ptrIdx),
                            touchMajor = safeMajor(ptrIdx),
                            touchMinor = safeMinor(ptrIdx)
                        )
                    }
                    touchCount = touchBuffer.size
                }
                val nowMoveMs = event.eventTime
                if (nowMoveMs - lastMoveSignalMs >= 160L) {
                    lastMoveSignalMs = nowMoveMs
                    emitTouchSignalImmediate()
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex.coerceIn(0, fingers - 1)
                if ((event.flags and MotionEvent.FLAG_CANCELED) != 0) {
                    onCancelGesture()
                    return
                }
                val liftedId = event.getPointerId(idx)
                if (liftedId == activePointerId) {
                    // Hand off to another remaining non-palm pointer if one is still touching.
                    var replacementIdx = -1
                    for (p in 0 until fingers) {
                        if (p != idx && !isPalmPointer(p)) {
                            replacementIdx = p
                            break
                        }
                    }
                    if (replacementIdx >= 0) {
                        activePointerId = event.getPointerId(replacementIdx)
                    }
                }
                emitTouchSignalImmediate()
            }

            MotionEvent.ACTION_UP -> {
                val ptrIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                val x = event.getX(ptrIdx)
                val y = event.getY(ptrIdx)
                if (!x.isFinite() || !y.isFinite()) {
                    onCancelGesture()
                    return
                }
                val rawT = eventNanos(event.eventTime)
                synchronized(touchBuffer) {
                    val minUp = if (currentContactDownNs >= 0L) {
                        currentContactDownNs + ClockAligner.MIN_TAP_DWELL_NS
                    } else {
                        0L
                    }
                    val lastT = touchBuffer.lastOrNull()?.t ?: 0L
                    val upT = maxOf(rawT, maxOf(minUp, lastT))
                    touchBuffer += TouchPoint(
                        t = upT,
                        x = x,
                        y = y,
                        fingers = fingers,
                        pressure = safePressure(ptrIdx),
                        phase = TouchPhase.UP,
                        size = safeSize(ptrIdx),
                        touchMajor = safeMajor(ptrIdx),
                        touchMinor = safeMinor(ptrIdx)
                    )
                    touchCount = touchBuffer.size
                    currentContactDownNs = -1L
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
                isPointerDown = false
                lastActionUpElapsedMs = SystemClock.elapsedRealtime()
                emitTouchSignalImmediate()
            }
        }
    }

    // -- sensor input (runs on BHT-SensorThread) -----------------------------

    override fun onSensorChanged(event: SensorEvent) {
        if (!recording || !clockSet) return
        val t = ClockAligner.sensorNs(event.timestamp, sensorStartNanos)

        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, latestAccel, 0, 3)
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                System.arraycopy(event.values, 0, latestLinearAccel, 0, 3)
                haveLinearAccel = true
            }
            Sensor.TYPE_GRAVITY -> {
                System.arraycopy(event.values, 0, gravity, 0, 3)
                haveGravity = true
            }
            Sensor.TYPE_GYROSCOPE -> {
                System.arraycopy(event.values, 0, latestGyro, 0, 3)
            }
        }

        val carriesAttitude = event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            event.sensor.type == Sensor.TYPE_ROTATION_VECTOR
        val pitch: Float
        val roll: Float
        if (carriesAttitude) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            SensorManager.getOrientation(rotationMatrix, orientation)
            pitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
            roll = Math.toDegrees(orientation[2].toDouble()).toFloat()
            if (pitch.isFinite() && roll.isFinite()) {
                haveAttitude = true
                latestPitch = pitch
                latestRoll = roll
                livePitch = pitch
                liveRoll = roll
            }
        } else if (!haveAttitude && haveGravity) {
            // Fallback tilt from gravity vector when rotation vector sensor is absent.
            val gx = gravity[0].toDouble()
            val gy = gravity[1].toDouble()
            val gz = gravity[2].toDouble()
            val norm = sqrt(gx * gx + gy * gy + gz * gz)
            if (norm > 1.0) {
                val gPitch = Math.toDegrees(atan2(-gy, sqrt(gx * gx + gz * gz))).toFloat()
                val gRoll = Math.toDegrees(atan2(gx, gz)).toFloat()
                if (gPitch.isFinite() && gRoll.isFinite()) {
                    latestPitch = gPitch
                    latestRoll = gRoll
                    livePitch = gPitch
                    liveRoll = gRoll
                    pitch = gPitch
                    roll = gRoll
                } else {
                    pitch = latestPitch
                    roll = latestRoll
                }
            } else {
                pitch = latestPitch
                roll = latestRoll
            }
        } else {
            pitch = latestPitch
            roll = latestRoll
        }

        synchronized(motionBuffer) {
            val last = motionBuffer.lastOrNull()
            if (last != null && last.t == t) {
                if (carriesAttitude && (last.pitch.isNaN() || last.roll.isNaN()) &&
                    pitch.isFinite() && roll.isFinite()
                ) {
                    motionBuffer[motionBuffer.lastIndex] = last.copy(pitch = pitch, roll = roll)
                }
                return
            }
            val sample = buildMotion(t, pitch, roll)
            motionBuffer += sample
            motionCount = motionBuffer.size

            val mag = sqrt(
                (sample.accelX * sample.accelX +
                    sample.accelY * sample.accelY +
                    sample.accelZ * sample.accelZ).toDouble()
            ).toFloat()
            val gyroMag = sqrt(
                (sample.gyroX * sample.gyroX +
                    sample.gyroY * sample.gyroY +
                    sample.gyroZ * sample.gyroZ).toDouble()
            ).toFloat()
            val instantGyro = (gyroMag / 3.2f).coerceIn(0f, 1f)
            liveGyroRate = (liveGyroRate * 0.35f + instantGyro * 0.65f).coerceIn(0f, 1f)
            val instantAz = if (sample.accelZ.isFinite()) kotlin.math.abs(sample.accelZ) else 0f
            liveAccelZ = maxOf(instantAz, liveAccelZ * 0.7f)
            val baseline = if (haveLinearAccel || haveGravity) 0f else 9.81f
            pushEnergy(((mag - baseline) / 9.81f) + gyroMag / 6f)
        }
    }

    private fun buildMotion(t: Long, pitch: Float, roll: Float): MotionPoint {
        val a = when {
            haveLinearAccel -> latestLinearAccel
            haveGravity -> {
                accelNoGravity[0] = latestAccel[0] - gravity[0]
                accelNoGravity[1] = latestAccel[1] - gravity[1]
                accelNoGravity[2] = latestAccel[2] - gravity[2]
                accelNoGravity
            }
            else -> latestAccel
        }
        return MotionPoint(
            t = t,
            accelX = if (a[0].isFinite()) a[0] else 0f,
            accelY = if (a[1].isFinite()) a[1] else 0f,
            accelZ = if (a[2].isFinite()) a[2] else 0f,
            gyroX = if (latestGyro[0].isFinite()) latestGyro[0] else 0f,
            gyroY = if (latestGyro[1].isFinite()) latestGyro[1] else 0f,
            gyroZ = if (latestGyro[2].isFinite()) latestGyro[2] else 0f,
            pitch = pitch,
            roll = roll
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
