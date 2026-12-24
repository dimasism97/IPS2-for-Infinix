// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.armsx2.GameInfo
import com.armsx2.i18n.str
import com.armsx2.ui.theme.LedDot
import com.armsx2.ui.theme.Skeuo
import com.armsx2.ui.theme.plasticKey
import com.armsx2.ui.theme.recessedDisplay
import com.armsx2.ui.theme.ribbedPlastic
import com.armsx2.ui.theme.seam
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.EllipsisV
import compose.icons.fontawesomeicons.solid.Play
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

/** One tile of the console home: a game's case, or a key that opens something. */
internal sealed interface ConsoleTile {
    val id: String

    class Game(val game: GameInfo) : ConsoleTile {
        override val id: String = game.uri.toString()
    }

    class Action(
        override val id: String,
        val icon: ImageVector,
        val title: String,
        val detail: String,
        val run: () -> Unit,
    ) : ConsoleTile
}

internal class ConsoleCategory(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val tiles: List<ConsoleTile>,
    /** Said on the display instead of the tile's own text: why there is no game here. */
    val note: String? = null,
)

/** A small key at the right of the top panel. [host] wraps it, for one that anchors a menu. */
internal class ConsoleKey(
    val icon: ImageVector,
    val label: String,
    val lit: Boolean = false,
    val host: @Composable (@Composable () -> Unit) -> Unit = { it() },
    val run: () -> Unit,
)

/** How the library draws a game, handed over so this screen needs no emulator state of its own. */
internal class ConsoleGameLook(
    val title: (GameInfo) -> String,
    val cover: @Composable (GameInfo, Modifier) -> Unit,
    /** Flat art, which goes into a drawn case. A 3D case render or a save icon stands as it is. */
    val inCase: @Composable (GameInfo) -> Boolean,
    val details: @Composable (GameInfo) -> Unit,
)

/**
 * The console home: the PS2 theme's front page. The phone is the machine: a ribbed top panel with
 * the categories as keys (the PS3's cross bar), a row of game cases standing on a lit ledge (the
 * Switch's home row), and a front panel with a glass display and the Play key.
 *
 * Nothing here moves unless the user moves it, and what moves (the case coming forward) is worked
 * out when the row is drawn, from the scroll itself, without recomposing.
 */
@Composable
internal fun ConsoleHome(
    categories: List<ConsoleCategory>,
    keys: List<ConsoleKey>,
    nav: ConsoleNav,
    look: ConsoleGameLook,
    brand: String,
    ready: Boolean,
    busy: String?,
    padActive: Boolean,
    ownBackdrop: Boolean,
    onLaunch: (GameInfo) -> Unit,
    onDetails: (GameInfo) -> Unit,
    onCategoryHold: (String) -> Unit = {},
    clock: @Composable () -> Unit = {},
) {
    // Before anything below reads the selection: what is on screen decides what can be selected.
    nav.sync(categories.map { it.id to it.tiles.size }, keys.size)
    val category = categories.firstOrNull { it.id == nav.category }
    val tile = category?.tiles?.getOrNull(nav.tile(category.id))

    fun activate(target: ConsoleTile) = when (target) {
        is ConsoleTile.Game -> onLaunch(target.game)
        is ConsoleTile.Action -> target.run()
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val start = insets.calculateStartPadding(direction) + 12.dp
        val end = insets.calculateEndPadding(direction) + 12.dp
        val roomy = maxWidth >= 720.dp

        if (ownBackdrop) ConsoleBackdrop(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .ribbedPlastic()
                    .padding(top = insets.calculateTopPadding(), start = start, end = end),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(if (wide) 62.dp else 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Nameplate(brand, ready, busy != null)
                    if (wide) {
                        CategoryKeys(categories, nav, padActive, onCategoryHold, Modifier.weight(1f).padding(horizontal = 10.dp))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (roomy || !wide) {
                        clock()
                        Spacer(Modifier.width(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        keys.forEachIndexed { index, item ->
                            val selected = padActive && nav.zone == ConsoleZone.Keys && nav.key == index
                            item.host {
                                PlasticButton(
                                    onClick = item.run,
                                    label = item.label,
                                    lit = item.lit,
                                    ring = selected,
                                    modifier = Modifier.size(42.dp),
                                ) { KeyIcon(item.icon, item.lit) }
                            }
                        }
                    }
                }
                if (!wide) {
                    CategoryKeys(categories, nav, padActive, onCategoryHold, Modifier.fillMaxWidth().padding(bottom = 10.dp))
                }
            }

            Box(
                Modifier.fillMaxWidth().weight(1f).drawBehind {
                    seam(0f, down = true)
                    seam(size.height, down = false)
                },
            ) {
                AnimatedContent(
                    targetState = nav.category,
                    transitionSpec = {
                        val from = categories.indexOfFirst { it.id == initialState }
                        val to = categories.indexOfFirst { it.id == targetState }
                        val side = if (to >= from) 1 else -1
                        (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { side * it / 7 }) togetherWith
                            (fadeOut(tween(110)) + slideOutHorizontally(tween(180)) { -side * it / 10 })
                    },
                    label = "console-category",
                ) { shown ->
                    val content = categories.firstOrNull { it.id == shown }
                    if (content != null) {
                        TileRow(content, nav, look, padActive, ::activate, onDetails)
                    } else {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }

            FrontPanel(
                wide = wide,
                title = when {
                    category?.note != null && tile !is ConsoleTile.Game -> category.note
                    tile is ConsoleTile.Game -> look.title(tile.game)
                    tile is ConsoleTile.Action -> tile.title
                    else -> category?.title.orEmpty()
                },
                counter = category?.takeIf { it.tiles.size > 1 && it.note == null }
                    ?.let { "${nav.tile(it.id) + 1} / ${it.tiles.size}" },
                busy = busy,
                details = {
                    when (tile) {
                        is ConsoleTile.Game -> look.details(tile.game)
                        is ConsoleTile.Action -> DisplayLine(tile.detail)
                        null -> Unit
                    }
                },
                isGame = tile is ConsoleTile.Game,
                onGo = { tile?.let(::activate) },
                onOptions = { (tile as? ConsoleTile.Game)?.let { onDetails(it.game) } },
                modifier = Modifier.padding(start = start, end = end, bottom = insets.calculateBottomPadding()),
            )
        }
    }
}

// -- The top panel -----------------------------------------------------------------------------

/** The name moulded into the case, and the power light beside it: green when the core is ready,
 *  amber while it starts or the library is being read. */
@Composable
private fun Nameplate(brand: String, ready: Boolean, busy: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LedDot(if (ready && !busy) Skeuo.PowerGreen else Skeuo.StandbyAmber)
        Spacer(Modifier.width(4.dp))
        Text(
            brand,
            color = Color(0xFFD5D9E2),
            fontSize = 21.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.5.sp,
            maxLines = 1,
            style = MaterialTheme.typography.titleLarge.copy(
                shadow = Shadow(Color.Black, Offset(0f, -2.5f), 1.5f),
            ),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryKeys(
    categories: List<ConsoleCategory>,
    nav: ConsoleNav,
    padActive: Boolean,
    onHold: (String) -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        categories.forEach { item ->
            key(item.id) {
                val chosen = item.id == nav.category
                val bring = remember { BringIntoViewRequester() }
                LaunchedEffect(chosen) { if (chosen) runCatching { bring.bringIntoView() } }
                PlasticButton(
                    onClick = {
                        nav.selectCategory(item.id)
                        nav.toItems()
                        com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.NAV)
                    },
                    onHold = { onHold(item.id) },
                    label = item.title,
                    lit = chosen,
                    chosen = chosen,
                    ring = padActive && chosen && nav.zone == ConsoleZone.Categories,
                    modifier = Modifier
                        .bringIntoViewRequester(bring)
                        .height(44.dp)
                        .widthIn(min = 48.dp)
                        .animateContentSize(tween(180)),
                ) {
                    KeyIcon(item.icon, chosen)
                    if (chosen) {
                        Spacer(Modifier.width(9.dp))
                        Text(
                            item.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyIcon(icon: ImageVector, lit: Boolean, size: Dp = 18.dp) {
    Image(
        icon,
        contentDescription = null,
        colorFilter = ColorFilter.tint(if (lit) Color.White else Skeuo.PlasticInk),
        modifier = Modifier.size(size),
    )
}

/** A key of the case. It sinks while a finger is on it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlasticButton(
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    lit: Boolean = false,
    chosen: Boolean? = null,
    ring: Boolean = false,
    onHold: (() -> Unit)? = null,
    corner: Dp = 11.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(corner)
    Row(
        modifier
            .graphicsLayer { translationY = if (pressed) 1.5.dp.toPx() else 0f }
            .then(if (ring) Modifier.border(2.dp, Color.White, shape).padding(3.dp) else Modifier)
            .plasticKey(shape, lit = lit, pressed = pressed)
            .combinedClickable(source, null, onLongClick = onHold, onClick = onClick, role = Role.Button)
            .semantics {
                contentDescription = label
                if (chosen != null) {
                    role = Role.Tab
                    selected = chosen
                }
            }
            .padding(horizontal = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

// -- The row of tiles --------------------------------------------------------------------------

/** How far the row is from having [index] in the middle, in tiles: 0 is centred, negative is left. */
private fun LazyListState.offsetFromCentre(index: Int): Float {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return 2f
    val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    val pitch = (item.size + info.mainAxisItemSpacing).coerceAtLeast(1)
    return (item.offset + item.size / 2f - centre) / pitch
}

private fun LazyListState.centredIndex(): Int? {
    val info = layoutInfo
    val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - centre) }?.index
}

private const val FocusGrowth = 0.34f

@Composable
private fun TileRow(
    category: ConsoleCategory,
    nav: ConsoleNav,
    look: ConsoleGameLook,
    padActive: Boolean,
    onActivate: (ConsoleTile) -> Unit,
    onDetails: (GameInfo) -> Unit,
) {
    val selected = nav.tile(category.id)
    val list = rememberLazyListState(selected)
    // The finger leads: while it drags the row, the case passing the middle becomes the selection,
    // and the row is not pulled back to the one selected before.
    var dragging by remember { mutableStateOf(false) }
    val currentSelected by rememberUpdatedState(selected)
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragging = true }
    }
    LaunchedEffect(list, category.id) {
        snapshotFlow { if (dragging) list.centredIndex() to list.isScrollInProgress else null }
            .distinctUntilChanged()
            .collect { at ->
                val (index, moving) = at ?: return@collect
                if (index != null && index != currentSelected) {
                    nav.selectTile(category.id, index)
                    com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.NAV)
                }
                if (!moving) dragging = false
            }
    }
    LaunchedEffect(selected, category.tiles.size) {
        if (!dragging) list.animateScrollToItem(selected)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Held upright there is height to spare: a shelf of small cases goes above, to jump along a
        // long row, and what is still left goes under the ledge as its lit floor.
        val shelf = if (maxHeight >= 420.dp && category.tiles.size > 3) 132.dp else 0.dp
        val focusedHeight = ((maxHeight - shelf - 20.dp) * 0.90f).coerceAtMost(maxWidth * 0.60f / 0.72f)
        val ledge = 20.dp + (maxHeight - shelf - 20.dp - focusedHeight / 0.90f).coerceAtLeast(0.dp) * 0.42f
        val tileHeight = focusedHeight / (1f + FocusGrowth)
        val tileWidth = tileHeight * 0.72f
        // The ledge the cases stand on: brushed metal, with the LED under it.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(ledge).drawWithCache {
                val metal = Brush.verticalGradient(
                    listOf(Color(0xFF9AA1B0), Color(0xFF565B68), Color(0xFF24262D)), endY = 6.dp.toPx(),
                )
                val lamp = Brush.horizontalGradient(
                    0f to Color.Transparent, 0.5f to Skeuo.Led.copy(alpha = 0.55f), 1f to Color.Transparent,
                )
                val fade = Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF03060F)), startY = 6.dp.toPx())
                onDrawBehind {
                    drawRect(lamp, Offset(0f, 6.dp.toPx()), Size(size.width, size.height - 6.dp.toPx()))
                    drawRect(fade, Offset(0f, 6.dp.toPx()), Size(size.width, size.height - 6.dp.toPx()))
                    drawRect(metal, size = Size(size.width, 6.dp.toPx()))
                }
            },
        )
        if (shelf > 0.dp) MiniShelf(category, selected, look, Modifier.fillMaxWidth().height(shelf)) { index ->
            nav.selectTile(category.id, index)
            com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.NAV)
        }
        LazyRow(
            state = list,
            modifier = Modifier.fillMaxSize().padding(top = shelf, bottom = ledge),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(tileWidth * 0.17f),
            contentPadding = PaddingValues(horizontal = (maxWidth - tileWidth) / 2),
            flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Center),
        ) {
            itemsIndexed(category.tiles, key = { _, tile -> tile.id }) { index, tile ->
                val focused = index == selected
                val closeness = { (1f - abs(list.offsetFromCentre(index))).coerceIn(0f, 1f) }
                Box(
                    Modifier
                        .zIndex(if (focused) 1f else 0f)
                        .size(tileWidth, tileHeight)
                        .graphicsLayer {
                            val away = list.offsetFromCentre(index)
                            val grow = 1f + FocusGrowth * (1f - abs(away)).coerceIn(0f, 1f)
                            scaleX = grow
                            scaleY = grow
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            // Room for the case that came forward, and for the disc at its right.
                            val push = if (away > 0f) 0.42f else 0.22f
                            translationX = away.coerceIn(-1f, 1f) * push * size.width
                        }
                        .tileClick(
                            label = (tile as? ConsoleTile.Action)?.title ?: look.title((tile as ConsoleTile.Game).game),
                            focused = focused,
                            onTap = {
                                // The Switch's way: a tap brings a game forward, and one on the
                                // game in front starts it. A key does what it says at once.
                                if (focused || tile is ConsoleTile.Action) {
                                    nav.selectTile(category.id, index)
                                    com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.SELECT)
                                    onActivate(tile)
                                } else {
                                    nav.selectTile(category.id, index)
                                    com.armsx2.MenuSfx.play(com.armsx2.MenuSfx.Event.NAV)
                                }
                            },
                            onHold = (tile as? ConsoleTile.Game)?.let { { nav.selectTile(category.id, index); onDetails(it.game) } },
                        ),
                ) {
                    TileGlow(closeness)
                    when (tile) {
                        is ConsoleTile.Game -> GameCase(tile.game, look, closeness)
                        is ConsoleTile.Action -> ActionTile(tile, focused)
                    }
                    if (focused && padActive && nav.zone == ConsoleZone.Items) {
                        Box(Modifier.fillMaxSize().border(1.5.dp, Skeuo.LedBright, RoundedCornerShape(5.dp)))
                    }
                }
            }
        }
    }
}

/** Every tile of the category, small, standing on a glass shelf. A tap brings it to the front. */
@Composable
private fun MiniShelf(
    category: ConsoleCategory,
    selected: Int,
    look: ConsoleGameLook,
    modifier: Modifier,
    onPick: (Int) -> Unit,
) {
    val row = rememberLazyListState((selected - 1).coerceAtLeast(0))
    LaunchedEffect(selected) {
        val shown = row.layoutInfo.visibleItemsInfo
        val whole = shown.drop(1).dropLast(1).any { it.index == selected }
        if (!whole) row.animateScrollToItem((selected - 1).coerceAtLeast(0))
    }
    Box(modifier) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 10.dp).height(7.dp).drawWithCache {
                val glass = Brush.verticalGradient(
                    listOf(Color(0xFFBCD6FF).copy(alpha = 0.75f), Color(0xFF3E8BFF).copy(alpha = 0.22f), Color.Transparent),
                )
                onDrawBehind { drawRect(glass) }
            },
        )
        LazyRow(
            state = row,
            modifier = Modifier.fillMaxSize().padding(bottom = 17.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
        ) {
            itemsIndexed(category.tiles, key = { _, tile -> tile.id }) { index, tile ->
                val chosen = index == selected
                val shape = RoundedCornerShape(3.dp)
                Box(
                    Modifier
                        .size(width = 63.dp, height = 88.dp)
                        .tileClick(
                            label = (tile as? ConsoleTile.Action)?.title ?: look.title((tile as ConsoleTile.Game).game),
                            focused = chosen, onTap = { onPick(index) }, onHold = null,
                        )
                        .graphicsLayer { alpha = if (chosen) 1f else 0.72f },
                ) {
                    when (tile) {
                        is ConsoleTile.Game -> look.cover(tile.game, Modifier.fillMaxSize())
                        is ConsoleTile.Action -> Box(
                            Modifier.fillMaxSize().plasticKey(RoundedCornerShape(7.dp)),
                            contentAlignment = Alignment.Center,
                        ) { KeyIcon(tile.icon, chosen, 22.dp) }
                    }
                    Box(
                        Modifier.fillMaxSize().border(
                            if (chosen) 2.dp else 1.dp, if (chosen) Skeuo.LedBright else Color.White.copy(alpha = 0.18f), shape,
                        ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.tileClick(label: String, focused: Boolean, onTap: () -> Unit, onHold: (() -> Unit)?): Modifier =
    combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onTap,
        onLongClick = onHold,
        role = Role.Button,
    ).semantics {
        contentDescription = label
        selected = focused
    }

/** The LED's light on the wall behind the tile in front. */
@Composable
private fun TileGlow(closeness: () -> Float) {
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = closeness()
            scaleX = 2.1f
            scaleY = 1.5f
        }.drawWithCache {
            val glow = Brush.radialGradient(listOf(Skeuo.Led.copy(alpha = 0.50f), Color.Transparent))
            onDrawBehind { drawRect(glow) }
        },
    )
}

/** A DVD case with the game's cover behind its plastic, and the disc sliding out at the right as
 *  the case comes forward. */
@Composable
private fun GameCase(game: GameInfo, look: ConsoleGameLook, closeness: () -> Float) {
    val cased = look.inCase(game)
    Disc(
        Modifier.fillMaxSize().graphicsLayer {
            val near = closeness()
            alpha = if (near > 0.02f) 1f else 0f
            translationX = size.width * 0.27f * near
        },
    )
    if (!cased) {
        look.cover(game, Modifier.fillMaxSize())
        return
    }
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val r = CornerRadius(4.dp.toPx())
            val shell = Brush.horizontalGradient(
                0f to Color(0xFF07080A),
                0.018f to Color(0xFF565A66),
                0.045f to Color(0xFF1C1E24),
                0.062f to Color(0xFF050608),
                0.075f to Color(0xFF2B2E36),
                1f to Color(0xFF101115),
            )
            val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.40f), Color.Black.copy(alpha = 0.7f)))
            onDrawBehind {
                drawRoundRect(shell, cornerRadius = r)
                drawRoundRect(rim, cornerRadius = r, style = Stroke(1.dp.toPx()))
            }
        },
    ) {
        look.cover(game, Modifier.fillMaxSize().padding(start = 8.dp, top = 3.dp, end = 3.dp, bottom = 3.dp))
        // The clear sleeve over the art: one band of light across it, and its shaded hinge.
        Box(
            Modifier.fillMaxSize().padding(start = 8.dp, top = 3.dp, end = 3.dp, bottom = 3.dp).drawWithCache {
                val band = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width * 0.62f, 0f)
                    lineTo(size.width * 0.18f, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                val light = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.03f)),
                    Offset.Zero, Offset(size.width * 0.5f, size.height),
                )
                val hinge = Brush.horizontalGradient(
                    listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), endX = size.width * 0.07f,
                )
                onDrawBehind {
                    drawPath(band, light)
                    drawRect(hinge)
                }
            },
        )
    }
}

/** The disc, its rainbow standing still. */
@Composable
private fun Disc(modifier: Modifier) {
    Box(
        modifier.drawWithCache {
            val radius = size.width * 0.47f
            val centre = Offset(size.width / 2f, size.height * 0.5f)
            val sheen = Brush.sweepGradient(
                listOf(
                    Color(0xFFF4F6FA), Color(0xFF86D3E6), Color(0xFF8F9BE8), Color(0xFFD79BE0), Color(0xFFE9EDF5),
                    Color(0xFF9BA9CC), Color(0xFFDDE4F0), Color(0xFF8FA6D8), Color(0xFFE6B7D2), Color(0xFFF0DFA4),
                    Color(0xFF9FE0BC), Color(0xFFF4F6FA),
                ),
                centre,
            )
            onDrawBehind {
                drawCircle(Color.Black.copy(alpha = 0.5f), radius + 1.5.dp.toPx(), centre)
                drawCircle(sheen, radius, centre)
                drawCircle(Color.White.copy(alpha = 0.35f), radius * 0.42f, centre, style = Stroke(1.dp.toPx()))
                drawCircle(Color(0xFFC9D0DE), radius * 0.36f, centre)
                drawCircle(Color(0xFF0A1024), radius * 0.14f, centre)
            }
        },
    )
}

@Composable
private fun ActionTile(tile: ConsoleTile.Action, focused: Boolean) {
    Column(
        Modifier.fillMaxSize().plasticKey(RoundedCornerShape(9.dp)).padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth(0.62f).weight(1f), contentAlignment = Alignment.Center) {
            val well = if (maxWidth < maxHeight) maxWidth else maxHeight
            Box(Modifier.size(well).recessedDisplay(well / 2), contentAlignment = Alignment.Center) {
                Image(
                    tile.icon,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(if (focused) Skeuo.LedBright else Skeuo.DisplayInkDim),
                    modifier = Modifier.size(well * 0.46f),
                )
            }
        }
        Text(
            tile.title,
            color = if (focused) Color.White else Skeuo.PlasticInk,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// -- The front panel ---------------------------------------------------------------------------

@Composable
internal fun DisplayLine(text: String) {
    Text(
        text,
        color = Skeuo.DisplayInkDim,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FrontPanel(
    wide: Boolean,
    title: String,
    counter: String?,
    busy: String?,
    details: @Composable () -> Unit,
    isGame: Boolean,
    onGo: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    val display: @Composable (Modifier) -> Unit = { m ->
        Row(
            m.recessedDisplay().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    color = Skeuo.DisplayInk,
                    style = MaterialTheme.typography.titleMedium.copy(shadow = Shadow(Skeuo.Led.copy(alpha = 0.9f), Offset.Zero, 14f)),
                    fontWeight = FontWeight.Bold,
                    maxLines = if (wide) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (busy != null) DisplayLine(busy) else details()
            }
            if (counter != null) {
                Spacer(Modifier.width(12.dp))
                Text(counter, color = Skeuo.DisplayInkDim, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
    val buttons: @Composable RowScope.(Boolean) -> Unit = { fill ->
        if (isGame) {
            val options = str("console.options")
            PlasticButton(onOptions, options, Modifier.height(50.dp).then(if (fill) Modifier.weight(1f) else Modifier)) {
                KeyIcon(FontAwesomeIcons.Solid.EllipsisV, false, 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(options, color = Skeuo.PlasticInk, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        val go = str(if (isGame) "console.play" else "console.open")
        PlasticButton(
            onGo, go,
            Modifier.height(50.dp).then(if (fill) Modifier.weight(1.5f) else Modifier.widthIn(min = 132.dp)),
            lit = true,
        ) {
            if (isGame) {
                KeyIcon(FontAwesomeIcons.Solid.Play, true, 16.dp)
                Spacer(Modifier.width(9.dp))
            }
            Text(go, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
    Box(Modifier.fillMaxWidth().ribbedPlastic()) {
        if (wide) {
            Row(
                modifier.fillMaxWidth().padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                display(Modifier.weight(1f).heightIn(min = 58.dp))
                buttons(false)
            }
        } else {
            Column(
                modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                display(Modifier.fillMaxWidth().heightIn(min = 76.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons(true) }
            }
        }
    }
}

// -- The wall behind the cases -----------------------------------------------------------------

/** Deep blue haze with a few glass blocks in it. Drawn once into its own layer and kept. */
@Composable
private fun ConsoleBackdrop(modifier: Modifier) {
    Box(
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val unit = size.minDimension
            val haze = Brush.radialGradient(
                listOf(Color(0xFF14387F), Color(0xFF0A1B42), Color(0xFF040814)),
                Offset(size.width * 0.5f, size.height * 0.62f), size.maxDimension * 0.62f,
            )
            val drift = Brush.radialGradient(
                listOf(Color(0xFF4A3DA8).copy(alpha = 0.38f), Color.Transparent),
                Offset(size.width * 0.12f, size.height * 0.30f), size.maxDimension * 0.36f,
            )
            onDrawBehind {
                drawRect(haze)
                drawRect(drift)
                for ((x, y, s, turn) in Blocks) {
                    val side = s * unit
                    val at = Offset(size.width * x - side / 2f, size.height * y - side / 2f)
                    val r = CornerRadius(side * 0.10f)
                    rotate(turn, Offset(at.x + side / 2f, at.y + side / 2f)) {
                        drawRoundRect(
                            Brush.linearGradient(
                                listOf(Color(0xFF9CC4FF).copy(alpha = 0.17f), Color(0xFF2A62D8).copy(alpha = 0.03f)),
                                at, Offset(at.x + side, at.y + side),
                            ),
                            at, Size(side, side), r,
                        )
                        drawRoundRect(
                            Brush.linearGradient(
                                listOf(Color.White.copy(alpha = 0.30f), Color.Transparent), at, Offset(at.x + side, at.y + side),
                            ),
                            at, Size(side, side), r, style = Stroke(1.2.dp.toPx()),
                        )
                    }
                }
            }
        },
    )
}

private class Block(val x: Float, val y: Float, val side: Float, val turn: Float) {
    operator fun component1() = x
    operator fun component2() = y
    operator fun component3() = side
    operator fun component4() = turn
}

private val Blocks = listOf(
    Block(0.08f, 0.40f, 0.30f, 24f), Block(0.22f, 0.70f, 0.16f, -12f), Block(0.34f, 0.24f, 0.13f, 38f),
    Block(0.68f, 0.30f, 0.20f, -28f), Block(0.80f, 0.62f, 0.12f, 16f), Block(0.94f, 0.42f, 0.34f, 9f),
)
