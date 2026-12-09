package com.aura.benchmark

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates `app/src/main/baseline-prof.txt` by driving the real UI:
 * cold start (splash → Home), Library tab (list + search field focus),
 * back to Home, Settings, back. Run on a device with:
 *
 *     ./gradlew :app:generateBaselineProfile
 *
 * Deliberately avoids anything data- or network-dependent (no song taps),
 * so the journey is identical on a fresh install.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            maxIterations = 3,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait(
                Intent().setClassName(TARGET_PACKAGE, "$TARGET_PACKAGE.MainActivity")
            )

            // Cold start lands on Home once the splash hands off.
            // NOTE: no bare device.waitForIdle() anywhere — continuous
            // animations (shimmer, ambient wave) can keep UiAutomator from
            // ever reporting idle, which hung a previous run for 85 minutes.
            device.wait(Until.hasObject(By.text("AURA Music")), 10_000)

            // Library tab: exercises the merged list, filters and search field.
            // Bottom-nav items expose their label as text (no content-desc),
            // verified against the live UI hierarchy on device.
            clickByText(device, "Library")
            device.wait(Until.hasObject(By.text("Your Music Library")), 10_000)
            clickByText(device, "Search your music")
            device.wait(Until.hasObject(By.desc("Search music")), 5_000)
            device.pressBack()

            // Back to Home, then Settings and back.
            clickByText(device, "Home")
            device.wait(Until.hasObject(By.text("AURA Music")), 10_000)
            clickByDesc(device, "Settings")
            device.wait(Until.hasObject(By.text("Settings")), 10_000)
            device.pressBack()
        }
    }

    /** Wait for an element to appear, then tap it (survives slow first paints). */
    private fun clickByText(device: UiDevice, text: String) {
        device.wait(Until.hasObject(By.text(text)), 10_000)
        device.findObject(By.text(text))?.click()
    }

    private fun clickByDesc(device: UiDevice, desc: String) {
        device.wait(Until.hasObject(By.desc(desc)), 10_000)
        device.findObject(By.desc(desc))?.click()
    }

    private companion object {
        const val TARGET_PACKAGE = "com.aura.music"
    }
}
