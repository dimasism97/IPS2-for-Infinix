// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.i18n

import com.armsx2.BuildConfig

/**
 * The app's name in its own texts. A build under another name (-Parmsx2.brand) says that name where
 * a text means this app, and still says ARMSX2 where it means the project: its credits and license,
 * the drivers it makes, its Remote Play, and files that any ARMSX2 can read.
 */
object Brand {
    private const val UPSTREAM = "ARMSX2"

    private val UPSTREAM_TEXTS = listOf(
        "about.", "app.bootIntro.", "app.bootLogo", "app.gameSettings.", "backend.driver.", "bugreport.", "driverOffer.", "friends.",
        "overlay.toggle.freeSoftwareNotice", "remoteplay.", "setup.step.driver.", "update.",
    )

    val name: String get() = BuildConfig.BRAND
    val isUpstream: Boolean get() = name == UPSTREAM

    fun apply(key: String, text: String): String = rename(key, text, name)

    internal fun rename(key: String, text: String, name: String): String = when {
        name == UPSTREAM -> text
        // Whose work this is, said first in About.
        key == "about.pcsx2.description" -> "$name is a modified version of ARMSX2. $text"
        UPSTREAM !in text || UPSTREAM_TEXTS.any(key::startsWith) -> text
        else -> text.replace(UPSTREAM, name)
    }
}
