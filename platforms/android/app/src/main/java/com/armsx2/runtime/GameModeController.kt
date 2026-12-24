// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.runtime

import android.app.Activity
import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import com.armsx2.config.Settings
import kr.co.iefriends.pcsx2.NativeApp

/**
 * Android's Game Mode (Android 12 and up): the Standard / Performance / Battery saver switch in the
 * Game Dashboard, and in the game space of phones that set the same thing.
 *
 * The app says it handles the modes itself (res/xml/game_mode_config.xml), so this is what they do:
 *  - Performance: the CPU clock hint (ADPF) on, so the emulation threads' clocks are raised toward
 *    each frame's deadline, and Sustained Performance off, because that caps the peak clock.
 *  - Battery saver: the hint off, Sustained Performance on, and the internal resolution held to the
 *    PS2's own (1x). Nothing is written to the user's settings: a higher resolution they chose is
 *    back the moment the mode is.
 *  - Standard, or no mode from the phone: the user's own settings, exactly as they were.
 *
 * A phone maker's game space does not have to pass its switch on to Android, and an app cannot tell
 * one that keeps it to itself from one left on Standard. So Settings has a choice of its own on top
 * ([Choice]) and shows what the phone reports ([system]).
 *
 * It also tells the phone what the game is doing ([report]): Android 13 raises the clocks while a
 * game says it is loading in Performance mode, and phones use the rest to hold back interruptions.
 */
object GameModeController {
    private const val TAG = "ARMSX2"
    internal const val PREF_CHOICE = "ui.gameMode"

    /** Battery saver holds the internal resolution to the PS2's own. */
    internal const val BATTERY_MAX_UPSCALE = 1.0f

    /** What the user picked in Settings. [key] is what is stored; the order is the picker's. */
    enum class Choice(val key: String) {
        FOLLOW("follow"),
        PERFORMANCE("performance"),
        BATTERY("battery"),
        OFF("off");

        companion object {
            fun fromKey(key: String?): Choice = entries.firstOrNull { it.key == key } ?: FOLLOW
        }
    }

    /** The mode the phone reports. */
    enum class Mode { UNAVAILABLE, STANDARD, PERFORMANCE, BATTERY, CUSTOM }

    /** What a mode asks for. [maxUpscale] is null where the user's internal resolution stands. */
    data class Profile(val adpf: Boolean, val sustained: Boolean, val maxUpscale: Float? = null)

    /** What the game is doing, for [report]. */
    enum class Doing { MENU, LOADING, PLAYING, PAUSED }

    /** The mode the phone last reported, for Settings to show. */
    val system = mutableStateOf(Mode.UNAVAILABLE)

    /** The mode in use, after the user's own [Choice]. */
    @Volatile
    var active: Mode = Mode.UNAVAILABLE
        private set

    private var lastReported: Doing? = null

    // ----- the decisions, with nothing of Android in them -----

    /** GameManager.GAME_MODE_*, by number: CUSTOM only exists from Android 14. */
    internal fun modeOf(raw: Int): Mode = when (raw) {
        1 -> Mode.STANDARD
        2 -> Mode.PERFORMANCE
        3 -> Mode.BATTERY
        4 -> Mode.CUSTOM
        else -> Mode.UNAVAILABLE
    }

    internal fun effective(choice: Choice, system: Mode): Mode = when (choice) {
        Choice.FOLLOW -> system
        Choice.PERFORMANCE -> Mode.PERFORMANCE
        Choice.BATTERY -> Mode.BATTERY
        Choice.OFF -> Mode.STANDARD
    }

    internal fun profile(mode: Mode, savedAdpf: Boolean, savedSustained: Boolean): Profile = when (mode) {
        Mode.PERFORMANCE -> Profile(adpf = true, sustained = false)
        Mode.BATTERY -> Profile(adpf = false, sustained = true, maxUpscale = BATTERY_MAX_UPSCALE)
        // Custom is the phone's own mix (its frame rate or resolution override): nothing to add to it.
        Mode.STANDARD, Mode.CUSTOM, Mode.UNAVAILABLE -> Profile(savedAdpf, savedSustained)
    }

    internal fun capped(upscale: Float, max: Float?): Float =
        if (max == null || upscale <= max) upscale else max

    // ----- applying them -----

    var choice: Choice
        get() = runCatching { Choice.fromKey(MainActivityRuntime.prefs.getString(PREF_CHOICE, null)) }
            .getOrDefault(Choice.FOLLOW)
        private set(value) = MainActivityRuntime.prefs.edit { putString(PREF_CHOICE, value.key) }

    /** From Settings. Takes effect at once, on a running game too. */
    fun choose(value: Choice) {
        choice = value
        MainActivityRuntime.instance?.let(::refresh)
    }

    /**
     * Reads the phone's mode again and applies the result. Called whenever the app comes back in
     * front of the user, as that is how a mode changes: through a panel over the app (which takes
     * only its focus) or from another screen (which pauses it).
     */
    fun refresh(activity: Activity) {
        system.value = readSystemMode(activity)
        val before = active
        active = effective(choice, system.value)
        val prefs = MainActivityRuntime.prefs
        val profile = profile(active, prefs.getBoolean("ui.adpf", false), prefs.getBoolean("ui.sustainedPerf", false))
        runCatching { activity.window.setSustainedPerformanceMode(profile.sustained) }
        runCatching { NativeApp.setAdpfEnabled(profile.adpf) }
        if (before != active) {
            Log.i(TAG, "game mode: phone=${system.value} choice=${choice.key} -> $active $profile")
            if (before == Mode.BATTERY || active == Mode.BATTERY) MainActivityRuntime.reapplyInternalResolution()
        }
    }

    /** [settings] as the mode in use lets a game run with them. The stored settings are not touched. */
    fun forBoot(settings: Settings): Settings {
        val max = profile(active, savedAdpf = false, savedSustained = false).maxUpscale
        val upscale = capped(settings.output.upscaleFloat, max)
        if (upscale == settings.output.upscaleFloat) return settings
        return settings.copy(output = settings.output.copy(upscaleFloat = upscale))
    }

    private fun readSystemMode(context: Context): Mode {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return Mode.UNAVAILABLE
        return runCatching {
            modeOf(context.getSystemService(GameManager::class.java)?.gameMode ?: 0)
        }.getOrDefault(Mode.UNAVAILABLE)
    }

    /** Tells the phone what the game is doing. Cheap to call again with the same answer. */
    fun report(context: Context, state: Doing) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || lastReported == state) return
        lastReported = state
        runCatching { reportState(context, state) }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun reportState(context: Context, state: Doing) {
        val mode = when (state) {
            Doing.PLAYING -> GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE
            Doing.LOADING, Doing.PAUSED -> GameState.MODE_GAMEPLAY_INTERRUPTIBLE
            Doing.MENU -> GameState.MODE_NONE
        }
        context.getSystemService(GameManager::class.java)
            ?.setGameState(GameState(state == Doing.LOADING, mode))
    }
}
