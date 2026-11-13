package com.rrrcamera.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PACKAGE = "com.rrrcamera.app.profile"
private const val SHUTTER = "Take photo"
private const val UI_TIMEOUT_MS = 10_000L
private const val ITERATIONS = 5

/**
 * The doc 01 §1 capture goals on a real phone (design-review plan Phase 5.4).
 * Each test reports p50/p90 (and min/max) per metric across [ITERATIONS]:
 *
 * - `rrr:<shot>:take`: shutter press → frames in hand (the shutter is free again);
 * - `rrr:<shot>:process`: decode → stages → saved, in the background;
 * - `rrr:stage:<name>`: one processing stage (clean, skin, night merge, HDR fuse…);
 * - memory: the app's peak heap/RSS while shooting.
 *
 * Run it on the vivo and on a low-RAM emulator (e.g. 2 GB, API 30) for the
 * Phase 5 exit gate. Needs camera hardware or the emulator's virtual scene.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class CaptureBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startup() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = ITERATIONS,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.DEFAULT,
        setupBlock = { grantPermissions() }
    ) {
        startActivityAndWait()
        device.wait(Until.hasObject(By.desc(SHUTTER)), UI_TIMEOUT_MS)
    }

    /** Three photos in a row, as fast as the shutter allows. */
    @Test
    fun photo() = shoot(mode = null, shots = 3, settleMs = 8_000L)

    /** One Night shot (vendor extension where the phone has one, else rrr's burst merge). */
    @Test
    fun night() = shoot(mode = "Night", shots = 1, settleMs = 20_000L)

    private fun shoot(mode: String?, shots: Int, settleMs: Long) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(
            TraceSectionMetric("rrr:%:take", TraceSectionMetric.Mode.Average),
            TraceSectionMetric("rrr:%:process", TraceSectionMetric.Mode.Average),
            TraceSectionMetric("rrr:stage:clean", TraceSectionMetric.Mode.Average),
            TraceSectionMetric("rrr:stage:night merge", TraceSectionMetric.Mode.Average),
            MemoryUsageMetric(MemoryUsageMetric.Mode.Max)
        ),
        iterations = ITERATIONS,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.DEFAULT,
        setupBlock = {
            grantPermissions()
            startActivityAndWait()
            device.wait(Until.hasObject(By.desc(SHUTTER)), UI_TIMEOUT_MS)
            if (mode != null) device.findObject(By.text(mode))?.click()
            SystemClock.sleep(1_500) // the camera reopens for the mode
        }
    ) {
        repeat(shots) {
            device.wait(Until.findObject(By.desc(SHUTTER).enabled(true)), UI_TIMEOUT_MS)?.click()
            SystemClock.sleep(400)
        }
        // Background processing has to finish inside the trace.
        SystemClock.sleep(settleMs)
    }

    private fun MacrobenchmarkScope.grantPermissions() {
        listOf("CAMERA", "RECORD_AUDIO").forEach { device.executeShellCommand("pm grant $PACKAGE android.permission.$it") }
    }
}
