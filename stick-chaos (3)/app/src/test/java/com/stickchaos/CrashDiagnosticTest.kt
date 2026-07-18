package com.stickchaos

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashDiagnosticTest {

    @Test
    fun testActivityLaunch() {
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java)
            controller.setup()
            println("=== Diagnostics: MainActivity launched successfully! ===")
        } catch (t: Throwable) {
            println("=== Diagnostics Crash Encountered ===")
            t.printStackTrace()
            throw t
        }
    }
}
