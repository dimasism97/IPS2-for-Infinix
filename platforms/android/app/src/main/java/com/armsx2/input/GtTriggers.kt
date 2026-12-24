// SPDX-FileCopyrightText: 2026 ARMSX2 Contributors
// SPDX-License-Identifier: GPL-3.0+

package com.armsx2.input

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.touch.TouchButtonId
import com.armsx2.ui.touch.TouchControls

/**
 * The phone's own shoulder triggers (Infinix GT Trigger).
 *
 * Android has no API for them, so there are two ways in and either may be the one a phone uses:
 *  - the phone's game panel turns a press into a TOUCH at a marker the player placed. The overlay
 *    has a trigger area for each side to put that marker on ([TouchButtonId.GT_LEFT] / GT_RIGHT);
 *  - the trigger arrives as a KEY. The settings screen listens for one and remembers it.
 * Both end in [press] and [release], and neither counts as a controller, which would hide the
 * on-screen buttons the player still needs.
 */
object GtTriggers {
    enum class Side { LEFT, RIGHT }

    const val MODE_OFF = 0
    /** Triggers and every on-screen button. */
    const val MODE_BOTH = 1
    /** The on-screen buttons the triggers already press are not shown. */
    const val MODE_REPLACE = 2

    private const val KEY_MODE = "gttrigger.mode"
    private const val KEY_MARKERS = "gttrigger.markers"
    private const val KEY_TARGET = "gttrigger.target."
    private const val KEY_KEY = "gttrigger.key."

    val mode = mutableIntStateOf(MODE_OFF)
    /** Draw the trigger areas in play. Hidden, they still work. */
    val showMarkers = mutableStateOf(true)
    private val targets = Side.entries.associateWith { mutableIntStateOf(0) }
    private val keys = Side.entries.associateWith { mutableStateOf("") }
    /** The side the settings screen is listening for, if any. */
    val capture = mutableStateOf<Side?>(null)

    private var loaded = false
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    private val presses = GtTriggerPresses(
        now = SystemClock::uptimeMillis,
        post = { delay, task -> handler.postDelayed(task, delay) },
        cancel = { handler.removeCallbacks(it) },
        send = ::send,
    )

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val p = MainActivityRuntime.prefs
        mode.intValue = p.getInt(KEY_MODE, MODE_OFF).coerceIn(MODE_OFF, MODE_REPLACE)
        showMarkers.value = p.getBoolean(KEY_MARKERS, true)
        for (side in Side.entries) {
            targets.getValue(side).intValue = p.getInt(KEY_TARGET + side.name, defaultTarget(side))
            keys.getValue(side).value = p.getString(KEY_KEY + side.name, "").orEmpty()
        }
    }

    private fun defaultTarget(side: Side) =
        if (side == Side.LEFT) KeyEvent.KEYCODE_BUTTON_L1 else KeyEvent.KEYCODE_BUTTON_R1

    val enabled: Boolean get() = mode.intValue != MODE_OFF

    fun target(side: Side): Int = targets.getValue(side).intValue

    fun hasKey(side: Side): Boolean = keys.getValue(side).value.isNotEmpty()

    fun setMode(value: Int) {
        presses.releaseAll()
        mode.intValue = value.coerceIn(MODE_OFF, MODE_REPLACE)
        MainActivityRuntime.prefs.edit { putInt(KEY_MODE, mode.intValue) }
    }

    fun setShowMarkers(value: Boolean) {
        showMarkers.value = value
        MainActivityRuntime.prefs.edit { putBoolean(KEY_MARKERS, value) }
    }

    fun setTarget(side: Side, code: Int) {
        targets.getValue(side).intValue = code
        MainActivityRuntime.prefs.edit { putInt(KEY_TARGET + side.name, code) }
    }

    fun clearKey(side: Side) = setKey(side, "")

    private fun setKey(side: Side, token: String) {
        presses.releaseAll()
        // One key, one side: learning it again for the other side moves it.
        if (token.isNotEmpty()) for (other in Side.entries) {
            if (other != side && keys.getValue(other).value == token) setKey(other, "")
        }
        keys.getValue(side).value = token
        MainActivityRuntime.prefs.edit { putString(KEY_KEY + side.name, token) }
        // The phone's own input device may have been taken for a gamepad until now ([ownsDevice]).
        TouchControls.refreshGamepadConnected()
    }

    /** What a trigger can press: 0 = nothing, a pad keycode, or a macro as minus its number. */
    val choices: List<Pair<Int, String>> by lazy {
        listOf(TouchButtonId.L1, TouchButtonId.R1, TouchButtonId.L2, TouchButtonId.R2,
            TouchButtonId.L3, TouchButtonId.R3, TouchButtonId.CROSS, TouchButtonId.CIRCLE,
            TouchButtonId.SQUARE, TouchButtonId.TRIANGLE).map { it.keycode to it.label } +
            macros.mapIndexed { i, id -> -(i + 1) to id.label }
    }

    private val macros = listOf(
        TouchButtonId.MACRO1, TouchButtonId.MACRO2, TouchButtonId.MACRO3, TouchButtonId.MACRO4)

    /** On-screen buttons left out in play because a trigger presses them ([MODE_REPLACE]). */
    fun replacedButtons(): Set<TouchButtonId> {
        if (mode.intValue != MODE_REPLACE) return emptySet()
        val codes = Side.entries.map(::target).filter { it != 0 }
        return TouchButtonId.entries.filterTo(mutableSetOf()) { id ->
            (id.keycode != 0 && id.kind in REPLACEABLE && id.keycode in codes) ||
                -(macros.indexOf(id) + 1) in codes
        }
    }

    private val REPLACEABLE = setOf(
        TouchButtonId.Kind.FACE, TouchButtonId.Kind.SHOULDER, TouchButtonId.Kind.MENU)

    fun press(side: Side, source: String) {
        if (enabled) presses.press("gt:${side.name}:$source", target(side))
    }

    fun release(side: Side, source: String) = presses.release("gt:${side.name}:$source")

    private fun send(owner: String, code: Int, down: Boolean) {
        val port = TouchControls.playerPort
        val macro = macros.getOrNull(-code - 1)
        if (macro == null) {
            TouchControls.outputs.set(owner, port, code, down, null)
        } else TouchControls.fireMacro(macro, owner, down) { c, on, o, range ->
            TouchControls.outputs.set(o, port, c, on, range)
        }
    }

    /**
     * A key event, before anything else reads it. True = it was a trigger and goes no further.
     * [playing]: the game has the controls, no menu is up.
     */
    fun onKey(event: KeyEvent, playing: Boolean): Boolean {
        ensureLoaded()
        val listening = capture.value
        if (listening != null) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) capture.value = null
                return true
            }
            if (!learnable(event.keyCode, event.scanCode, isExternal(event.device))) return false
            // Learned on release, so that release can't reach the menu behind.
            if (event.action == KeyEvent.ACTION_UP) {
                setKey(listening, token(event))
                capture.value = null
            }
            return true
        }
        if (!enabled || Side.entries.none(::hasKey)) return false
        val token = token(event)
        val side = Side.entries.firstOrNull { keys.getValue(it).value == token } ?: return false
        // A release always gets through, or a menu opened mid-press would leave the button down.
        if (event.action == KeyEvent.ACTION_UP) release(side, "key")
        else if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && playing) press(side, "key")
        return true
    }

    private fun token(event: KeyEvent) =
        keyToken(event.device?.descriptor.orEmpty(), event.keyCode, event.scanCode)

    private fun isExternal(device: InputDevice?): Boolean =
        device != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && device.isExternal

    /** A learned trigger belongs to this input device: it is part of the phone, not a gamepad. */
    fun ownsDevice(descriptor: String?): Boolean {
        if (descriptor.isNullOrEmpty()) return false
        ensureLoaded()
        return keys.values.any { it.value.startsWith("$descriptor|") }
    }

    /** Names one key of one device; the scan code stands in where Android has no key code for it. */
    internal fun keyToken(descriptor: String, keyCode: Int, scanCode: Int): String =
        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) "$descriptor|k$keyCode" else "$descriptor|s$scanCode"

    /** Not a key the phone needs for itself, nor one of a separate controller or keyboard. */
    internal fun learnable(keyCode: Int, scanCode: Int, external: Boolean): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_UNKNOWN -> scanCode != 0 && !external
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_APP_SWITCH,
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> false
        else -> !external
    }
}

/**
 * Presses held by owner. A game panel's tap can be shorter than the interval at which the game
 * reads the pad, so a press is kept down for at least [MIN_PRESS_MS] or the game would miss it.
 */
internal class GtTriggerPresses(
    private val now: () -> Long,
    private val post: (Long, Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val send: (owner: String, code: Int, down: Boolean) -> Unit,
) {
    private class Press(val code: Int, val since: Long, var ending: Runnable? = null)

    private val held = HashMap<String, Press>()

    fun press(owner: String, code: Int) {
        held[owner]?.let { old ->
            if (old.ending == null) return
            finish(owner)
        }
        if (code == 0) return
        held[owner] = Press(code, now())
        send(owner, code, true)
    }

    /** Lifts the button that went down, even if the assignment changed meanwhile. */
    fun release(owner: String) {
        val press = held[owner] ?: return
        if (press.ending != null) return
        val left = MIN_PRESS_MS - (now() - press.since)
        if (left <= 0) return finish(owner)
        val task = Runnable { finish(owner) }
        press.ending = task
        post(left, task)
    }

    fun releaseAll() = held.keys.toList().forEach(::finish)

    private fun finish(owner: String) {
        val press = held.remove(owner) ?: return
        press.ending?.let(cancel)
        send(owner, press.code, false)
    }

    companion object {
        /** Two 60 Hz frames, and over one at a PAL game's 50. */
        const val MIN_PRESS_MS = 34L
    }
}
