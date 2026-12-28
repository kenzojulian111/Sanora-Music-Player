package com.sonora.ui.theme

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

enum class SonoraRenderProfile { Ultra, Balanced, Performance }

/**
 * Samples Android's UI and GPU frame durations while the activity is visible.
 * Sustained misses lower the effective rendering profile; a stable interval
 * restores it one step at a time. A manually selected Performance profile is
 * kept as the user's floor and is never changed by this monitor.
 */
internal object SonoraRenderQualityMonitor : Window.OnFrameMetricsAvailableListener {
    private const val DOWNGRADE_AFTER = 24
    private const val RESTORE_AFTER_MS = 10_000L
    private const val HISTORY_SIZE = 240
    private val handler = Handler(Looper.getMainLooper())
    private val uiHistory = LongArray(HISTORY_SIZE)
    private val gpuHistory = LongArray(HISTORY_SIZE)
    private var historySize = 0
    private var historyCursor = 0
    private var overBudgetFrames = 0
    private var lastInstabilityAt = 0L
    private var lastSnapshotAt = 0L
    private var frameBudgetNs = 16_700_000L

    var downgradeLevel by mutableIntStateOf(0)
        private set
    var snapshot by androidx.compose.runtime.mutableStateOf(RenderFrameSnapshot())
        private set

    fun attach(window: Window) {
        val refreshRate = window.decorView.display?.refreshRate?.takeIf { it > 0f } ?: 60f
        // Floor the budget at 60fps: TOTAL_DURATION on a 120Hz panel routinely
        // exceeds 8.3ms even for healthy frames, which falsely downgraded the
        // profile to Performance and disabled capture/loops within seconds.
        frameBudgetNs = maxOf(16_700_000L, (1_000_000_000f / refreshRate).toLong())
        window.addOnFrameMetricsAvailableListener(this, handler)
    }

    fun detach(window: Window) {
        window.removeOnFrameMetricsAvailableListener(this)
    }

    override fun onFrameMetricsAvailable(window: Window, frameMetrics: FrameMetrics, dropCountSinceLastInvocation: Int) {
        val now = SystemClock.elapsedRealtime()
        val ui = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION).coerceAtLeast(0L)
        val gpu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            frameMetrics.getMetric(FrameMetrics.GPU_DURATION).coerceAtLeast(0L)
        } else 0L
        uiHistory[historyCursor] = ui
        gpuHistory[historyCursor] = gpu
        historyCursor = (historyCursor + 1) % HISTORY_SIZE
        historySize = minOf(historySize + 1, HISTORY_SIZE)

        // Sustained jank only: heavy screen transitions legitimately burst a
        // few 2x-budget frames; degrading permanently for that (and then
        // never restoring while the user keeps interacting) is the failure
        // mode this threshold exists to avoid. Require real overruns.
        val missed = ui > frameBudgetNs * 3 || gpu > frameBudgetNs * 3 || dropCountSinceLastInvocation >= 5
        if (missed) {
            overBudgetFrames++
            lastInstabilityAt = now
            if (overBudgetFrames >= DOWNGRADE_AFTER && downgradeLevel < 2) {
                downgradeLevel++
                overBudgetFrames = 0
            }
        } else {
            overBudgetFrames = 0
            if (downgradeLevel > 0 && now - lastInstabilityAt >= RESTORE_AFTER_MS) {
                downgradeLevel--
                lastInstabilityAt = now
            }
        }

        if (now - lastSnapshotAt >= 2_000L) {
            snapshot = RenderFrameSnapshot(
                uiP50Ms = percentile(uiHistory, historySize, .50f),
                uiP95Ms = percentile(uiHistory, historySize, .95f),
                gpuP50Ms = percentile(gpuHistory, historySize, .50f),
                gpuP95Ms = percentile(gpuHistory, historySize, .95f),
                missedFrames = uiHistory.take(historySize).count { it > frameBudgetNs },
                samples = historySize,
            )
            lastSnapshotAt = now
        }
    }

    private fun percentile(history: LongArray, size: Int, p: Float): Float {
        if (size == 0) return 0f
        val values = history.take(size).filter { it > 0L }.sorted()
        if (values.isEmpty()) return 0f
        val index = ((values.lastIndex * p).toInt()).coerceIn(0, values.lastIndex)
        return values[index] / 1_000_000f
    }
}

data class RenderFrameSnapshot(
    val uiP50Ms: Float = 0f,
    val uiP95Ms: Float = 0f,
    val gpuP50Ms: Float = 0f,
    val gpuP95Ms: Float = 0f,
    val missedFrames: Int = 0,
    val samples: Int = 0,
)

internal fun effectiveRenderProfile(requested: String, downgradeLevel: Int): SonoraRenderProfile {
    val manual = when (requested) {
        "Ultra" -> SonoraRenderProfile.Ultra
        "Performance" -> SonoraRenderProfile.Performance
        else -> SonoraRenderProfile.Balanced
    }
    if (manual == SonoraRenderProfile.Performance) return manual
    val effectiveIndex = maxOf(manual.ordinal, downgradeLevel.coerceIn(0, 2))
    return SonoraRenderProfile.entries[effectiveIndex]
}
