// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.armsx2.CoverArtStyle
import com.armsx2.EnglishTitles
import com.armsx2.GameCategories
import com.armsx2.GameInfo
import com.armsx2.i18n.Brand
import com.armsx2.i18n.str
import com.armsx2.navigation.AppRoute
import com.armsx2.navigation.SettingsCategory
import com.armsx2.navigation.UiNavigator
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.common.LibraryStatusCluster
import com.armsx2.ui.common.PadInput
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Bars
import compose.icons.fontawesomeicons.solid.Bolt
import compose.icons.fontawesomeicons.solid.Cog
import compose.icons.fontawesomeicons.solid.CompactDisc
import compose.icons.fontawesomeicons.solid.Cube
import compose.icons.fontawesomeicons.solid.EllipsisV
import compose.icons.fontawesomeicons.solid.FileImport
import compose.icons.fontawesomeicons.solid.Folder
import compose.icons.fontawesomeicons.solid.FolderOpen
import compose.icons.fontawesomeicons.solid.Gamepad
import compose.icons.fontawesomeicons.solid.History
import compose.icons.fontawesomeicons.solid.Image
import compose.icons.fontawesomeicons.solid.InfoCircle
import compose.icons.fontawesomeicons.solid.Magic
import compose.icons.fontawesomeicons.solid.Microchip
import compose.icons.fontawesomeicons.solid.Palette
import compose.icons.fontawesomeicons.solid.Play
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.PowerOff
import compose.icons.fontawesomeicons.solid.Save
import compose.icons.fontawesomeicons.solid.SdCard
import compose.icons.fontawesomeicons.solid.Search
import compose.icons.fontawesomeicons.solid.SyncAlt
import compose.icons.fontawesomeicons.solid.Tag
import compose.icons.fontawesomeicons.solid.Th
import compose.icons.fontawesomeicons.solid.Times
import compose.icons.fontawesomeicons.solid.Trophy
import compose.icons.fontawesomeicons.solid.Tv
import compose.icons.fontawesomeicons.solid.VolumeUp

/** What the pad does on the console home (see HomeInputController, which hands it over). */
internal interface ConsoleInput {
    fun move(dx: Int, dy: Int)
    fun turn(step: Int)
    fun confirm()
    /** False when there is nothing to step back from here. */
    fun back(): Boolean
    /** The game in front, for its menu. */
    fun game(): GameInfo?
}

/** The selection, kept while another screen is open, so coming back finds it where it was. */
private object ConsolePlace {
    val nav = ConsoleNav()
}

private const val Recent = "recent"
private const val Games = "games"

/** The library and the app's pages as the console home's categories. */
@Composable
internal fun ConsoleLibrary(
    state: HomeUiState,
    viewModel: HomeViewModel,
    showRecents: Boolean,
    hasFolders: Boolean,
    nativeReady: Boolean,
    onOpenMenu: () -> Unit,
    onExit: () -> Unit,
    onDetails: (GameInfo) -> Unit,
    onManageCategory: (String) -> Unit,
    onSearch: () -> Unit,
    onMore: () -> Unit,
    moreHost: @Composable (@Composable () -> Unit) -> Unit,
    wallpaper: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val icons = FontAwesomeIcons.Solid
    val searching = state.query.isNotBlank()
    // Until the library is read there is nothing to choose a first category by, so the place kept
    // for later is left alone.
    val waiting = remember { ConsoleNav() }
    val nav = if (state.initialized) ConsolePlace.nav else waiting

    fun open(route: AppRoute): () -> Unit = { UiNavigator.navigate(route) }
    fun settings(category: SettingsCategory) = open(AppRoute.Settings(category))

    val importGames = ConsoleTile.Action("add.import", icons.FileImport, str("import.menu"), str("console.import.detail")) {
        com.armsx2.data.library.ImportActivity.open(context)
    }.takeIf { com.armsx2.data.library.AutoLibrary.offered }
    val folders = ConsoleTile.Action("add.folder", icons.Folder, str("games.overflow.setup"), str("console.folder.detail")) {
        MainActivityRuntime.reopenSetup()
    }

    // Why there is no game to show, and then the ways to add some in the games' place.
    val note = if (!state.initialized || state.visibleGames.isNotEmpty()) null else when {
        searching -> str("games.empty.noGames.title")
        com.armsx2.ArcadeOnly.enabled.value -> str("games.empty.arcade.title")
        !hasFolders -> str("games.empty.noFolders.title")
        state.error != null -> str("games.empty.scanFailed.body")
        state.allGames.isNotEmpty() -> str("games.empty.filtered.body")
        else -> str("games.empty.noGames.title")
    }

    val categories = buildList {
        if (showRecents && !searching && state.recentGames.isNotEmpty()) {
            add(ConsoleCategory(Recent, str("console.recent"), icons.History, state.recentGames.take(10).map { ConsoleTile.Game(it) }))
        }
        add(
            ConsoleCategory(
                Games, str(if (searching) "console.search" else "console.games"), icons.CompactDisc,
                if (note == null) state.visibleGames.map { ConsoleTile.Game(it) } else listOfNotNull(importGames, folders),
                note = note,
            ),
        )
        if (!searching) for (name in GameCategories.names()) {
            val members = GameCategories.members(name)
            val games = state.visibleGames.filter { g -> g.settingsKey?.let { it in members } == true }
            if (games.isNotEmpty()) add(ConsoleCategory("own.$name", name, icons.Tag, games.map { ConsoleTile.Game(it) }))
        }
        add(
            ConsoleCategory(
                "add", str("console.add"), icons.Plus,
                listOfNotNull(
                    importGames,
                    ConsoleTile.Action("add.once", icons.FolderOpen, str("action.launchGame"), str("console.openOnce.detail")) { MainActivityRuntime.promptLaunchGame() },
                    folders,
                    ConsoleTile.Action("add.scan", icons.SyncAlt, str("games.card.refresh"), str("console.rescan.detail"), viewModel::refresh),
                    ConsoleTile.Action("add.arcade", icons.Cube, str("arcade.title"), str("console.arcade.detail"), open(AppRoute.Arcade)),
                ),
            ),
        )
        add(
            ConsoleCategory(
                "memory", str("console.memory"), icons.SdCard,
                listOf(
                    ConsoleTile.Action("memory.cards", icons.SdCard, str("memcard.title"), str("console.cards.detail"), open(AppRoute.MemoryCardManager())),
                    ConsoleTile.Action("memory.saves", icons.Save, str("savestate.title.loadManage"), str("console.saves.detail"), open(AppRoute.SaveManager())),
                    ConsoleTile.Action("memory.patches", icons.Magic, str("patches.dialog.patchesAndCheats"), str("console.patches.detail"), open(AppRoute.PatchManager)),
                    ConsoleTile.Action("memory.textures", icons.Image, str("renderer.section.texturePacks"), str("console.textures.detail"), open(AppRoute.TextureManager)),
                ),
            ),
        )
        add(
            ConsoleCategory(
                "settings", str("console.settings"), icons.Cog,
                listOf(
                    ConsoleTile.Action("set.performance", icons.Bolt, str("tab.performance"), str("console.performance.detail"), settings(SettingsCategory.Performance)),
                    ConsoleTile.Action("set.graphics", icons.Tv, str("tab.renderer"), str("console.graphics.detail"), settings(SettingsCategory.Graphics)),
                    ConsoleTile.Action("set.controls", icons.Gamepad, str("tab.controls"), str("console.controls.detail"), settings(SettingsCategory.Controls)),
                    ConsoleTile.Action("set.audio", icons.VolumeUp, str("tab.audio"), str("console.audio.detail"), settings(SettingsCategory.Audio)),
                    ConsoleTile.Action("set.general", icons.Palette, str("tab.app"), str("console.general.detail"), settings(SettingsCategory.General)),
                ),
            ),
        )
        add(
            ConsoleCategory(
                "system", str("console.system"), icons.PowerOff,
                listOf(
                    ConsoleTile.Action("sys.ps2", icons.Cube, str("ps2.mode"), str("console.ps2Mode.detail")) { com.armsx2.ui.ps2.Ps2Mode.enter() },
                    ConsoleTile.Action("sys.bios", icons.Play, str("bios.boot.title"), str("console.bios.detail")) { MainActivityRuntime.startBios() },
                    ConsoleTile.Action("sys.biosFile", icons.Microchip, str("setup.step.bios.title"), str("console.biosFile.detail"), open(AppRoute.BiosManager())),
                    ConsoleTile.Action("sys.trophies", icons.Trophy, str("ra.title"), str("console.achievements.detail"), open(AppRoute.Achievements)),
                    ConsoleTile.Action("sys.menu", icons.Bars, str("console.menu"), str("console.menu.detail"), onOpenMenu),
                    ConsoleTile.Action("sys.about", icons.InfoCircle, str("about.title"), Brand.name, open(AppRoute.About)),
                    ConsoleTile.Action("sys.exit", icons.PowerOff, str("games.toolbar.exit"), str("console.exit.detail"), onExit),
                ),
            ),
        )
    }

    val keys = listOf(
        if (searching) ConsoleKey(icons.Times, str("games.search.clear"), lit = true) { viewModel.setQuery("") }
        else ConsoleKey(icons.Search, str("games.search.placeholder"), run = onSearch),
        ConsoleKey(icons.Th, str("console.view"), run = viewModel::toggleLayout),
        ConsoleKey(icons.EllipsisV, str("games.toolbar.more"), host = moreHost, run = onMore),
    )

    // A search shows its results, from the first; so does another order of the same games.
    var shownQuery by remember { mutableStateOf(state.query) }
    var shownSort by remember { mutableStateOf(state.sort) }
    LaunchedEffect(state.query, state.sort) {
        if (state.query != shownQuery) {
            nav.selectCategory(Games)
            nav.rewind(Games)
        }
        if (state.sort != shownSort) nav.rewind(Games)
        shownQuery = state.query
        shownSort = state.sort
    }

    val launch: (GameInfo) -> Unit = {
        // It is the most recent game now, so Recently Played starts with it.
        nav.rewind(Recent)
        viewModel.launch(it)
    }

    val currentCategories by rememberUpdatedState(categories)
    val currentKeys by rememberUpdatedState(keys)
    val currentLaunch by rememberUpdatedState(launch)
    DisposableEffect(nav) {
        val input = object : ConsoleInput {
            private fun tile() = currentCategories.firstOrNull { it.id == nav.category }?.let { it.tiles.getOrNull(nav.tile(it.id)) }
            private fun sound(moved: Boolean) {
                if (moved) com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.NAV)
            }

            override fun move(dx: Int, dy: Int) = sound(nav.move(dx, dy))
            override fun turn(step: Int) = sound(nav.turn(step))
            override fun confirm() {
                when (nav.zone) {
                    ConsoleZone.Keys -> currentKeys.getOrNull(nav.key)?.run?.invoke()
                    ConsoleZone.Categories -> nav.toItems()
                    ConsoleZone.Items -> when (val tile = tile()) {
                        is ConsoleTile.Game -> currentLaunch(tile.game)
                        is ConsoleTile.Action -> tile.run()
                        null -> Unit
                    }
                }
            }

            override fun back(): Boolean {
                if (nav.zone == ConsoleZone.Items) return false
                nav.toItems()
                return true
            }

            override fun game(): GameInfo? = (tile() as? ConsoleTile.Game)?.game
        }
        HomeInputController.console = input
        onDispose { if (HomeInputController.console === input) HomeInputController.console = null }
    }

    // The wallpaper the user chose stays theirs; without one the console home has its own, which
    // stands still and so costs nothing while the library is open.
    val ownBackdrop = LibraryBackground.uri.value == null && !LibraryBackground.solid.value &&
        !LibraryBackground.flurry.value && !LibraryBackground.animated2D.value
    val english = EnglishTitles.enabled.value
    val scanning = str("games.scanningRoms")
    Box(modifier.fillMaxSize()) {
        if (!ownBackdrop) wallpaper()
        ConsoleHome(
            categories = categories,
            keys = keys,
            nav = nav,
            look = ConsoleGameLook(
                title = { it.displayTitle(english) },
                cover = { game, m ->
                    GameCover(game, m, cornerRadius = 2.dp, contentScale = if (flatCover(game)) ContentScale.Crop else ContentScale.Fit)
                },
                inCase = { flatCover(it) },
                details = { GameMetadata(it) },
            ),
            brand = Brand.name.substringBefore(' '),
            ready = nativeReady,
            busy = scanning.takeIf { state.scanning || !state.initialized },
            padActive = PadInput.active.value,
            ownBackdrop = ownBackdrop,
            onLaunch = launch,
            onDetails = onDetails,
            onCategoryHold = { id -> if (id.startsWith("own.")) onManageCategory(id.removePrefix("own.")) },
            clock = { LibraryStatusCluster() },
        )
    }
}

/** Flat box art, which the drawn case is made for. A 3D render is a case already, and a save icon
 *  is not a cover. */
@Composable
private fun flatCover(game: GameInfo): Boolean = !CoverArtStyle.use3d.value && !showsMemcardCover(game)
