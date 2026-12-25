package com.vagsuite.edc

import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vagsuite.map.MapDefinition

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-night-hdpi")
class PreviewShots {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val state get() = ViewModelProvider(rule.activity)[AppState::class.java]

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    private fun openDemo() {
        val img = ByteArray(0x80000)
        val defs = ArrayList<MapDefinition>()
        val names = listOf("Driver wish", "Boost target map", "Injector duration 00", "Start of injection (N146)", "Smoke limitation", "N75 duty cycle", "Torque limiter")
        for ((k, n) in names.withIndex()) {
            val at = 0x50000 + k * 0x1000
            val cols = 13 - k % 3; val rows = 16 - k
            for (r in 0 until rows) for (c in 0 until cols) {
                val x = c / (cols - 1.0); val y = r / (rows - 1.0)
                val v = (300 + 4000 * y * Math.exp(-(x - 0.6) * (x - 0.6) / 0.12) + 200 * x).toInt()
                val i = at + (r * cols + c) * 2
                img[i] = (v shr 8).toByte(); img[i + 1] = v.toByte()
            }
            defs += MapDefinition(n, at, cols, rows, factor = 0.01)
        }
        val f = java.io.File.createTempFile("demo", ".bin"); f.writeBytes(img)
        rule.runOnUiThread { state.openFile(Uri.fromFile(f), "demo_edc.bin") }
        val end = System.currentTimeMillis() + 30000
        while (state.session == null && System.currentTimeMillis() < end) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        rule.runOnUiThread { state.addFoundMaps(defs); state.toast = null }
    }

    private fun live() {
        rule.runOnUiThread {
            state.setSimulation(true); state.setSimEngineRunning(true); state.goRoot(Screen.Live)
            LiveSession.start(state, rule.activity, listOf(1, 3, 11), "x")
        }
        val end = System.currentTimeMillis() + 14000
        while (System.currentTimeMillis() < end) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    }

    private fun go(s: Screen) = rule.runOnUiThread { state.goRoot(s) }

    @Test fun a_empty() { shot("01-start") }
    @Test fun b_file() { openDemo(); go(Screen.Files); shot("02-wsad"); go(Screen.MapList); shot("03-mapy")
        go(Screen.MapEditor("Boost target map", 0x51000)); shot("04-edytor") }
    @Test @Config(qualifiers = "w400dp-h860dp-night-hdpi") fun c_live() { go(Screen.Live); shot("05-zywo"); go(Screen.Ecu); shot("06-sterownik"); go(Screen.Tools); shot("07-narzedzia") }
    @Test @Config(qualifiers = "w400dp-h3000dp-night-hdpi") fun d_liveRun() { live(); shot("08-zywo-praca"); rule.runOnUiThread { LiveSession.stop(state) } }
    @Test @Config(qualifiers = "w400dp-h1900dp-night-hdpi") fun e_other() { go(Screen.Faults); shot("09-bledy"); go(Screen.Adaptation); shot("10-adaptacje"); go(Screen.OutputTest); shot("11-testy"); go(Screen.Obd); shot("12-obd"); go(Screen.RamProbe); shot("23-ram") }
    @Test @Config(qualifiers = "w400dp-h2400dp-notnight-hdpi") fun f_light() { openDemo(); go(Screen.Files); shot("13-jasny-wsad"); go(Screen.MapList); shot("14-jasny-mapy") }
    @Test @Config(qualifiers = "w400dp-h3000dp-notnight-hdpi") fun g_lightLive() { live(); shot("15-jasny-zywo"); rule.runOnUiThread { LiveSession.stop(state) } }

    @Test @Config(qualifiers = "w360dp-h740dp-night-hdpi") fun h_small() {
        openDemo(); go(Screen.MapEditor("Boost target map", 0x51000)); shot("16-maly-edytor")
        go(Screen.Live); shot("17-maly-zywo"); go(Screen.Files); shot("18-maly-wsad"); go(Screen.Hex(0x50000)); shot("19-maly-hex") }
    @Test @Config(qualifiers = "w360dp-h740dp-night-hdpi") fun k_nosim() {
        rule.runOnUiThread { state.setSimulation(false) }; shot("24-start-bez-symulacji"); go(Screen.Live); shot("25-zywo-bez-symulacji") }
    @Test fun i_dialog() {
        go(Screen.Faults); shot("20-bledy")
        rule.onAllNodesWithText("Zmień…")[0].performClick(); rule.mainClock.advanceTimeBy(600)
        rule.onNode(isDialog()).captureRoboImage("build/shots/21-dialog.png") }
    @Test @Config(qualifiers = "w400dp-h2000dp-night-hdpi") fun j_faults() {
        rule.runOnUiThread { state.setSimulation(true); state.goRoot(Screen.Faults) }
        rule.waitForIdle(); rule.onNodeWithText("Odczytaj błędy").performClick()
        val end = System.currentTimeMillis() + 9000
        while (System.currentTimeMillis() < end) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        shot("22-bledy-odczyt") }
}
