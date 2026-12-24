// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import com.armsx2.bugreport.BugReport
import com.armsx2.bugreport.CrashMarker
import com.armsx2.config.ConfigStore
import com.armsx2.runtime.MainActivityRuntime

/**
 * The MaliSX2 driver shipped inside the app, so a Mali phone runs its tuned Vulkan driver from the
 * first game, with nothing to download or pick.
 *
 * The pack is the release's own zip, unchanged, at `assets/drivers/<release tag>/<asset>.zip`. It is
 * installed under the id the online driver list gives the same release, so the list shows it as
 * installed and the update offer does not offer it again. A build without the asset does nothing here.
 *
 * It is made the global driver once. A player who goes back to the system driver stays there, and
 * one on a newer pack is not taken back to this one ([selects]).
 *
 * A GPU driver talks straight to the kernel, and an early release of this one restarted some phones.
 * So the first game with it is a trial: if the app crashes, or the phone restarts, before a game has
 * run for [TRIAL_MS], the next launch puts the phone's own driver back and says so ([fallback]).
 */
object BundledDriver {
    private const val TAG = "BundledDriver"
    private const val ASSET_DIR = "drivers"

    /** The pack this app last looked at selecting; it is not selected a second time. */
    private const val KEY_HANDLED = "driver.bundled.handled"
    /** The pack still on trial. Removed when it passes or fails. */
    private const val KEY_TRIAL = "driver.bundled.trial"
    /** The pack that failed its trial. */
    private const val KEY_FAILED = "driver.bundled.failed"

    /** How long a game has to run for the driver to have passed. */
    private const val TRIAL_MS = 3 * 60_000L

    data class Pack(val id: String, val assetPath: String)

    enum class Failure { CRASHED, RESTARTED }

    /** Set when this launch went back to the system driver, for the notice in the library. */
    val fallback = mutableStateOf<Failure?>(null)

    private val prefs get() = MainActivityRuntime.prefs

    // ----- the decisions -----

    /**
     * Whether the bundled pack [packId] becomes the global driver. [handledId] is the pack this was
     * last decided for (null on a first run), [globalId] the driver in use (blank for the system's),
     * [globalIsMaliSX2] whether that is a malisx2 pack, and [newestMaliSX2Id] the newest one installed.
     */
    internal fun selects(
        packId: String, handledId: String?, globalId: String, globalIsMaliSX2: Boolean, newestMaliSX2Id: String?,
    ): Boolean = when {
        packId == handledId || packId == globalId -> false
        globalIsMaliSX2 -> newestMaliSX2Id == packId
        // The system driver on a later version of the app is where the player, or a failed trial, left it.
        globalId.isBlank() -> handledId == null
        else -> false
    }

    /** Whether the last run, described by its leftover [marker], failed the trial of [trialId]. */
    internal fun failureOf(
        trialId: String?, marker: CrashMarker.Marker?, myPid: Int, bootCount: Int, crashed: () -> Boolean,
    ): Failure? {
        if (trialId.isNullOrEmpty() || marker == null || marker.pid == myPid) return null
        // In the background a process ends for reasons of its own, and a restart is not the game's doing.
        if (marker.driverId != trialId || !marker.foreground) return null
        if (marker.bootCount >= 0 && bootCount >= 0 && marker.bootCount != bootCount) return Failure.RESTARTED
        return if (crashed()) Failure.CRASHED else null
    }

    // ----- acting on them -----

    /** The pack in this build, or null. */
    fun find(context: Context): Pack? = runCatching {
        val assets = context.assets
        assets.list(ASSET_DIR).orEmpty().firstNotNullOfOrNull { tag ->
            assets.list("$ASSET_DIR/$tag").orEmpty().firstOrNull { it.endsWith(".zip", ignoreCase = true) }
                ?.let { Pack(CustomDriver.maliSX2Id(tag, it), "$ASSET_DIR/$tag/$it") }
        }
    }.getOrNull()

    /** Whether this phone gets its driver from the app itself, so nothing has to offer it one. */
    fun covers(context: Context, renderer: String?): Boolean =
        CustomDriver.offersMaliSX2(renderer) && find(context) != null

    /** Whether [id] is the pack that failed on this phone. */
    fun hasFailed(id: String): Boolean = prefs.getString(KEY_FAILED, null) == id

    /**
     * Goes back to the system driver if the last run failed the trial. Call before the crash marker
     * of that run is dealt with (BugReport.onDataRootReady) and before a game can start.
     */
    fun judgeLastRun(context: Context) {
        val trial = prefs.getString(KEY_TRIAL, null) ?: return
        val marker = CrashMarker.read(context)
        val failure = failureOf(trial, marker, Process.myPid(), BugReport.bootCount(context)) {
            marker != null && BugReport.crashed(marker)
        } ?: return
        Log.w(TAG, "$trial: last run $failure, back to the system driver")
        prefs.edit(commit = true) {
            remove(KEY_TRIAL)
            putString(KEY_FAILED, trial)
        }
        if (ConfigStore.loadGlobal().output.customDriverId == trial) select("")
        fallback.value = failure
    }

    /** Installs the bundled pack and makes it the global driver, once. Reads and unpacks files:
     *  call it off the main thread, before a game can start. */
    fun selectOnce(context: Context) {
        val pack = find(context) ?: return
        val handled = prefs.getString(KEY_HANDLED, null)
        if (handled == pack.id || !CustomDriver.offersMaliSX2(GpuInfo.rendererName())) return
        if (CustomDriver.listInstalled(context).none { it.id == pack.id }) {
            val installed = runCatching {
                context.assets.open(pack.assetPath).use { CustomDriver.installPack(context, pack.id, it) }
            }.getOrNull()
            // Not marked as handled: the next launch tries again.
            if (installed == null) {
                Log.w(TAG, "${pack.id}: could not be installed")
                return
            }
        }
        val installed = CustomDriver.listInstalled(context)
        val globalId = ConfigStore.loadGlobal().output.customDriverId
        val global = installed.firstOrNull { it.id == globalId }
        val chosen = selects(
            packId = pack.id,
            handledId = handled,
            globalId = global?.id.orEmpty(),
            globalIsMaliSX2 = global != null && CustomDriver.isMaliSX2Pack(global.id, global.libraryName),
            newestMaliSX2Id = CustomDriver.installedMaliSX2(installed)?.id,
        )
        prefs.edit(commit = true) {
            putString(KEY_HANDLED, pack.id)
            if (chosen) putString(KEY_TRIAL, pack.id)
        }
        Log.i(TAG, "${pack.id}: installed, selected=$chosen")
        if (chosen) select(pack.id)
    }

    private fun select(id: String) {
        ConfigStore.saveSetupChoices(driver = id)
        MainActivityRuntime.customDriverId.value = id.ifBlank { null }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val passTrial = Runnable {
        val trial = prefs.getString(KEY_TRIAL, null)
        if (trial != null && MainActivityRuntime.eState.value == EmuState.RUNNING &&
            MainActivityRuntime.customDriverId.value == trial
        ) {
            Log.i(TAG, "$trial: passed its trial")
            prefs.edit { remove(KEY_TRIAL) }
        }
    }

    /** A game has started, or runs again after a pause: the trial needs [TRIAL_MS] without a break. */
    fun onGameRunning() {
        if (!prefs.contains(KEY_TRIAL)) return
        handler.removeCallbacks(passTrial)
        handler.postDelayed(passTrial, TRIAL_MS)
    }
}
