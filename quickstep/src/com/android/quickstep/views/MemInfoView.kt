/*
 * Copyright (C) 2022 Project Kaleidoscope
 *               2024-2026 crDroid Android Project
 *               2026 emerald-lineage
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.quickstep.views

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.text.format.Formatter
import android.util.AttributeSet
import android.util.Log
import android.widget.TextView

import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR

import java.io.BufferedReader
import java.io.FileReader
import java.io.IOException
import java.lang.ref.WeakReference

/**
 * One-line memory summary shown under the recents cards, between the "Screenshot / Clear all"
 * row and the navigation bar (e.g. "Доступно: 5,2 ГБ | Всего: 12 ГБ", with " + 4 ГБ" when ZRAM
 * info is enabled).
 *
 * <p>It only uses public APIs ({@link ActivityManager.MemoryInfo}) plus the zram sysfs node and
 * /proc/swaps for the optional ZRAM part, so no framework or SystemUI changes are needed. When
 * the zram size cannot be read (e.g. SELinux denies it) the RAM part is still shown.
 */
class MemInfoView(context: Context, attrs: AttributeSet?) :
    TextView(context, attrs) {

    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val memInfo = ActivityManager.MemoryInfo()
    private val totalResult: String = formatTotalMemory()

    @Volatile
    private var monitorHandler: Handler? = null
    private val worker = MemoryWorker(this)
    // Cached "Memory info" preference: setViewAlpha() runs on every animation frame, so it must
    // not touch SharedPreferences there.
    @Volatile
    private var prefEnabled: Boolean = LauncherPrefs.RECENTS_MEMINFO.get(context)
    @Volatile
    private var zramErrorLogged = false

    // The memory line is informational only: it is not clickable and has no click listener, so
    // tapping it does nothing (and does not consume touches).

    override fun setVisibility(visibility: Int) {
        prefEnabled = LauncherPrefs.RECENTS_MEMINFO.get(context)
        var vis = visibility
        if (vis == VISIBLE && !prefEnabled) {
            vis = GONE
        }
        super.setVisibility(vis)
        if (vis == VISIBLE) {
            startMemoryMonitoring()
        } else {
            stopMemoryMonitoring()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE && prefEnabled) {
            startMemoryMonitoring()
        }
    }

    override fun onDetachedFromWindow() {
        stopMemoryMonitoring()
        super.onDetachedFromWindow()
    }

    /**
     * Applies the alpha that OverviewActionsView computes for the whole bottom area. The line
     * is only really shown while that alpha is non-zero: as soon as the bottom area fades out
     * (home screen, app launch, hidden flags, grouped task) the view becomes INVISIBLE and the
     * memory polling stops, so nothing runs in the background while "Recents" is not on screen.
     * INVISIBLE (not GONE) is used so the layout of the action row stays untouched.
     */
    fun setViewAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0f, 1f)
        this.alpha = clamped
        if (!prefEnabled) {
            if (visibility != GONE) {
                setVisibility(GONE)
            }
            return
        }
        val wanted = if (clamped > 0.001f) VISIBLE else INVISIBLE
        if (visibility != wanted) {
            setVisibility(wanted)
        }
    }

    /** Re-reads the preferences and refreshes the text right away. */
    fun refresh() {
        prefEnabled = LauncherPrefs.RECENTS_MEMINFO.get(context)
        stopMemoryMonitoring()
        if (visibility == VISIBLE && prefEnabled) {
            startMemoryMonitoring()
        }
    }

    /** Logs a ZRAM read failure only once per view instead of every refresh tick. */
    private fun logZramOnce(message: String, e: Exception) {
        if (!zramErrorLogged) {
            zramErrorLogged = true
            Log.w(TAG, message, e)
        }
    }

    private fun formatTotalMemory(): String {
        activityManager.getMemoryInfo(memInfo)
        val totalMemoryGB = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val roundedMemoryGB = roundToNearestKnownRamSize(totalMemoryGB)
        // Formatted with the same localized formatter as the available part, so both halves use
        // the same unit: "8,0 ГБ" in Russian, "8.0 GB" in English, etc.
        return Formatter.formatShortFileSize(
            context,
            roundedMemoryGB.toLong() * 1024L * 1024L * 1024L,
        )
    }

    private fun roundToNearestKnownRamSize(memoryGB: Double): Int {
        val knownSizes = intArrayOf(1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64)
        if (memoryGB <= 0) return 1
        for (size in knownSizes) {
            if (memoryGB <= size) return size
        }
        return knownSizes.last()
    }

    private fun getZramSize(): Long {
        if (!LauncherPrefs.RECENTS_MEMINFO_ZRAM.get(context)) return 0L

        var zramSize = 0L
        try {
            BufferedReader(FileReader("/sys/block/zram0/disksize")).use { reader ->
                zramSize = reader.readLine()?.trim()?.toLong() ?: 0L
            }
        } catch (e: IOException) {
            logZramOnce("zram disksize is not readable", e)
        } catch (e: NumberFormatException) {
            logZramOnce("zram disksize is not a number", e)
        }

        if (zramSize == 0L) {
            try {
                BufferedReader(FileReader("/proc/swaps")).use { reader ->
                    reader.forEachLine { rawLine ->
                        if (rawLine.contains("zram0")) {
                            val parts = rawLine.trim().split(Regex("\\s+"))
                            if (parts.size > 2) {
                                zramSize = (parts[2].toLongOrNull() ?: 0L) * 1024L // KB to bytes
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                logZramOnce("/proc/swaps is not readable", e)
            }
        }
        return zramSize
    }

    private fun startMemoryMonitoring() {
        if (monitorHandler == null) {
            val handler = MODEL_EXECUTOR.handler
            monitorHandler = handler
            handler.post(worker)
        }
    }

    private fun stopMemoryMonitoring() {
        monitorHandler?.removeCallbacks(worker)
        monitorHandler = null
    }

    private class MemoryWorker(view: MemInfoView) : Runnable {
        private val viewRef = WeakReference(view)

        override fun run() {
            val view = viewRef.get() ?: return
            // Bail out if monitoring was stopped while this callback was queued.
            if (view.monitorHandler == null) return

            view.activityManager.getMemoryInfo(view.memInfo)
            val availBytes = view.memInfo.availMem
            val zramSize = view.getZramSize()

            val availResult = Formatter.formatShortFileSize(view.context, availBytes)
            val totalResult = if (zramSize > 0) {
                val zramResult = Formatter.formatShortFileSize(view.context, zramSize)
                "${view.totalResult} + $zramResult"
            } else {
                view.totalResult
            }
            val text = view.context.getString(R.string.meminfo_text, availResult, totalResult)

            MAIN_EXECUTOR.handler.post {
                if (viewRef.get() === view) {
                    view.text = text
                }
            }

            // Reschedule only if still monitoring.
            view.monitorHandler?.let {
                it.removeCallbacks(this)
                it.postDelayed(this, REFRESH_INTERVAL_MS)
            }
        }
    }

    companion object {
        private const val TAG = "MemInfoView"
        private const val REFRESH_INTERVAL_MS = 3000L
    }
}
