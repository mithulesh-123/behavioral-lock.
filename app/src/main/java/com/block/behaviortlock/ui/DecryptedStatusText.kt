package com.block.behaviortlock.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// DecryptedStatusText.kt — ReactBits-inspired character-scrambling text that
// cycles cryptographic glyphs at 35ms/frame and resolves left-to-right over
// 550ms while preserving spaces & punctuation for jitter-free layout width.
// ---------------------------------------------------------------------------

object DecryptedTextEngine {
    const val CRYPTO_GLYPHS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789#%&*ΔΞ"
    const val DEFAULT_FRAME_MS = 35L
    const val DEFAULT_DURATION_MS = 550L

    /**
     * Generates a single scrambled frame of [target] while keeping exact string length,
     * spaces, and punctuation (`-`, `.`, `!`, `:`, etc.) completely fixed in place.
     *
     * When [loopPulse] is false, characters lock progressively from index `0` rightward
     * according to [progress] (`0f..1f`), resolving cleanly to [target] at `1f`.
     * When [loopPulse] is true, a 3-character rolling cipher wave cycles continuously
     * across alphanumeric positions (ideal for live `VERIFYING...` status).
     */
    fun scrambledFrame(
        target: String,
        progress: Float,
        frameSeed: Int,
        loopPulse: Boolean = false
    ): String {
        if (target.isEmpty()) return ""
        val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 1f
        if (!loopPulse && p >= 1f) return target

        val len = target.length
        val out = CharArray(len)

        if (!loopPulse) {
            val lockedCount = (len * p).toInt().coerceIn(0, len)
            for (i in 0 until len) {
                val ch = target[i]
                out[i] = when {
                    !ch.isLetterOrDigit() -> ch
                    i < lockedCount -> ch
                    else -> glyphFor(frameSeed, i)
                }
            }
        } else {
            val activePos = ((frameSeed % (len + 4)) + (len + 4)) % (len + 4)
            for (i in 0 until len) {
                val ch = target[i]
                val inWave = i in (activePos - 2)..activePos
                out[i] = when {
                    !ch.isLetterOrDigit() -> ch
                    inWave -> glyphFor(frameSeed, i)
                    else -> ch
                }
            }
        }
        return String(out)
    }

    private fun glyphFor(seed: Int, index: Int): Char {
        val mixed = ((seed * 31 + index * 17) and 0x7FFFFFFF) % CRYPTO_GLYPHS.length
        return CRYPTO_GLYPHS[mixed]
    }
}

/**
 * Animated cryptographic status label cycling [DecryptedTextEngine.CRYPTO_GLYPHS] every
 * `35ms` before locking characters left-to-right over `550ms` (or pulsing continuously
 * when [loopPulse] is `true`).
 */
@Composable
fun DecryptedStatusText(
    text: String,
    modifier: Modifier = Modifier,
    loopPulse: Boolean = false,
    durationMs: Long = DecryptedTextEngine.DEFAULT_DURATION_MS,
    frameIntervalMs: Long = DecryptedTextEngine.DEFAULT_FRAME_MS,
    animationKey: Any? = text,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = 1
) {
    var displayed by remember(text, animationKey) {
        mutableStateOf(
            if (text.isEmpty()) "" else DecryptedTextEngine.scrambledFrame(text, 0f, 0, loopPulse)
        )
    }

    LaunchedEffect(text, loopPulse, animationKey) {
        if (text.isEmpty()) {
            displayed = ""
            return@LaunchedEffect
        }
        val frameMs = frameIntervalMs.coerceAtLeast(16L)
        val totalFrames = (durationMs / frameMs).coerceAtLeast(1L).toInt()
        var tick = 0
        if (loopPulse) {
            while (true) {
                displayed = DecryptedTextEngine.scrambledFrame(
                    target = text,
                    progress = 0f,
                    frameSeed = tick,
                    loopPulse = true
                )
                tick++
                delay(frameMs)
            }
        } else {
            for (step in 0..totalFrames) {
                val p = step.toFloat() / totalFrames.toFloat()
                displayed = DecryptedTextEngine.scrambledFrame(
                    target = text,
                    progress = p,
                    frameSeed = step,
                    loopPulse = false
                )
                if (step < totalFrames) delay(frameMs)
            }
            displayed = text
        }
    }

    Text(
        text = displayed,
        modifier = modifier.semantics { contentDescription = text },
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Clip,
        style = style.copy(fontFeatureSettings = "tnum")
    )
}
