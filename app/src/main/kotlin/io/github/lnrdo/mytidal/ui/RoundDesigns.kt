package io.github.lnrdo.mytidal.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.Track
import io.github.lnrdo.mytidal.core.formatDuration
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.DjPhase
import kotlinx.coroutines.delay

/**
 * What the round players are built from. The player that holds them owns the sheets, the menu and the gestures of the screen, so each design only says where
 * the parts go, and none of them can lose a function that the others have.
 */
@UnstableApi
internal class PlayerParts(
    val state: AppState, val vm: MainViewModel, val track: Track, val accent: Color, val scale: Float, val side: Dp,
    /** The lyrics have been opened. */
    val lyrics: Boolean, val onLyrics: (Boolean) -> Unit, val onQueue: () -> Unit, val onDj: () -> Unit, val onCredits: (Track) -> Unit, val onPath: () -> Unit,
    /** Something is open over the player, which must not change under it. */
    val busy: Boolean,
    val title: @Composable () -> Unit, val now: @Composable () -> Unit, val seek: @Composable () -> Unit, val transport: @Composable () -> Unit, val tools: @Composable () -> Unit,
) {
    val edge get() = state.settings.coverEdge
}

/** The room in which a player is laid out. */
internal class PlayerRoom(val width: Dp, val height: Dp) {
    val landscape = width > height && width >= 480.dp
    /** Too low for all the parts at once: what is beside or under the cover scrolls. */
    val low = height < if (landscape) 420.dp else 620.dp
    val tablet = minOf(width, height) >= 600.dp
}

/** The blurred cover behind everything, up to the top edge, or under a black strip behind the notifications when the edge is off. */
@UnstableApi
@Composable
private fun SoftStage(p: PlayerParts, shade: Float = 1f) {
    val scheme = MaterialTheme.colorScheme
    // In light the stage keeps more of the cover and a touch of its dark tone, so that the white panes stand out.
    val dark = LocalAppTheme.current.dark
    val base = if (dark) scheme.background else androidx.compose.ui.graphics.lerp(scheme.background, scheme.primary, .16f)
    SoftCover(p.track.artwork, Modifier.fillMaxSize())
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(base.copy(alpha = .30f * shade), base.copy(alpha = .48f * shade), base.copy(alpha = (if (dark) .78f else .62f) * shade)))))
    if (p.state.settings.adaptColor) Box(Modifier.fillMaxSize().background(p.accent.copy(alpha = .08f)))
    if (!p.edge) BlackTop()
}

@Composable
private fun BlackTop() = Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Color.Black))

@Composable
private fun Pane(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.clip(MaterialTheme.shapes.extraLarge).blurPane(MaterialTheme.shapes.extraLarge, fill = .45f).padding(padding), content = content)

/** The cover, or the lyrics in its place, in a frame with round corners. */
@UnstableApi
@Composable
private fun Framed(p: PlayerParts, modifier: Modifier, square: Boolean) {
    val shape = MaterialTheme.shapes.extraLarge
    if (p.lyrics) Box(modifier.clip(shape).blurPane(shape, fill = .3f).padding(horizontal = 12.dp).testTag("lyrics")) { LyricsPanel(p.state, p.vm, Modifier.fillMaxSize()) }
    else if (square) BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.size(minOf(maxWidth, maxHeight)).clip(shape)) { Cover(p.state, p.vm, p.track, p.accent, Modifier.fillMaxSize(), fade = false, onCredits = p.onCredits) }
    } else BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // A cover is a square: a room that is much wider shows it whole on a blur of itself, and a taller one leaves air, so that no title is cut off.
        val wide = maxWidth > maxHeight * 1.2f
        Box(Modifier.size(maxWidth, minOf(maxWidth, maxHeight)).clip(shape), contentAlignment = Alignment.Center) {
            if (wide) { SoftCover(p.track.artwork, Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = .25f))) }
            Cover(p.state, p.vm, p.track, p.accent, if (wide) Modifier.fillMaxHeight().aspectRatio(1f) else Modifier.fillMaxSize(), fade = false, onCredits = p.onCredits)
        }
    }
}

// Cards

/** Each part of the player in a card of its own: the cover, the song, the controls, the line that is sung, D'JAI and the queue. */
@UnstableApi
@Composable
internal fun CardsPlayer(p: PlayerParts, room: PlayerRoom) {
    SoftStage(p)
    val gap = 10.dp
    val cards: @Composable ColumnScope.() -> Unit = {
        Pane(Modifier.fillMaxWidth()) { p.title() }
        Pane(Modifier.fillMaxWidth(), PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)) { p.seek(); Spacer(Modifier.height(6.dp)); p.transport() }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
            LyricCard(p, Modifier.weight(1f).fillMaxHeight())
            DjCard(p, Modifier.weight(1f).fillMaxHeight())
        }
        QueueCard(p, Modifier.fillMaxWidth())
    }
    val margin = if (room.tablet) 28.dp else 12.dp
    if (room.landscape) Row(Modifier.fillMaxSize().safeDrawingPadding().padding(margin), horizontalArrangement = Arrangement.spacedBy(margin)) {
        Framed(p, Modifier.weight(1f).fillMaxHeight(), square = false)
        Column(Modifier.weight(1.1f).widthIn(max = 560.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically), content = cards)
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = margin, vertical = 8.dp).then(if (room.low) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
        Handle(Modifier)
        Framed(p, (if (room.low) Modifier.height(room.height * .5f) else Modifier.weight(1f)).widthIn(max = 620.dp).fillMaxWidth(), square = false)
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap), content = cards)
    }
}

@UnstableApi
@Composable
private fun LyricCard(p: PlayerParts, modifier: Modifier) {
    val position = LocalPlaybackPosition.current.collectAsStateWithLifecycle()
    val lyrics = p.state.lyrics.takeIf { p.state.lyricsStatus == LyricsStatus.Ready && p.state.lyricsTrackId == p.track.id && it?.synced == true }
    val index by remember(lyrics) { derivedStateOf { lyrics?.lineAt(position.value + 250) ?: -1 } }
    val line = lyrics?.lines?.getOrNull(index)?.text?.trim().orEmpty()
    SmallCard(modifier, stringResource(R.string.player_lyrics), line.ifEmpty { if (lyrics != null) "…" else stringResource(R.string.cards_no_line) }, { p.onLyrics(!p.lyrics) }) {
        Icon(OpenTuneIcons.Lyrics, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@UnstableApi
@Composable
private fun DjCard(p: PlayerParts, modifier: Modifier) {
    val ui = DjMix.ui.collectAsStateWithLifecycle()
    val on = p.state.settings.djai
    val phase by remember(on) { derivedStateOf { if (on) ui.value.phase else DjPhase.OFF } }
    val seconds by remember { derivedStateOf { (ui.value.startsInMs + 999) / 1000 } }
    val next by remember { derivedStateOf { ui.value.nextTitle } }
    val step by remember { derivedStateOf { ui.value.step } }
    val text = when (phase) {
        DjPhase.OFF -> stringResource(if (on) R.string.cards_dj_listening else R.string.cards_dj_off)
        DjPhase.WAITING, DjPhase.READING -> stringResource(R.string.cards_dj_listening)
        DjPhase.PLANNED -> next?.let { stringResource(R.string.rounded_dj_mix_in, formatDuration(seconds * 1000), it) } ?: stringResource(R.string.rounded_dj_mix_in_plain, formatDuration(seconds * 1000))
        DjPhase.MIXING -> step?.let { stepWords(it) } ?: next?.let { stringResource(R.string.rounded_dj_mixing, it) } ?: stringResource(R.string.rounded_dj_mixing_plain)
    }
    SmallCard(modifier, stringResource(R.string.djai_name), text, p.onDj) { DjaiMark(18.dp, live = on, playing = p.state.playback.playing, tint = MaterialTheme.colorScheme.primary) }
}

/** The next song, which opens the queue, and where the sound goes, which opens the signal path. */
@UnstableApi
@Composable
private fun QueueCard(p: PlayerParts, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onBackground
    val playback = p.state.playback
    val label = stringResource(R.string.queue_title)
    Row(modifier.clip(MaterialTheme.shapes.extraLarge).blurPane(MaterialTheme.shapes.extraLarge, fill = .45f), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(role = Role.Button, onClick = p.onQueue).heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp).semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
            Icon(OpenTuneIcons.QueueMusic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(playback.queue.getOrNull(playback.nextIndex)?.let { stringResource(R.string.rounded_up_next, it.title) } ?: label, Modifier.padding(start = 10.dp), fontFamily = AppFonts.body, fontSize = 13.sp,
                fontWeight = FontWeight.Medium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(rememberOutputName(), Modifier.widthIn(max = 130.dp).clickable(role = Role.Button, onClick = p.onPath).padding(horizontal = 14.dp, vertical = 15.dp), fontFamily = AppFonts.body, fontSize = 12.sp,
            color = ink.copy(alpha = .65f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SmallCard(modifier: Modifier, label: String, text: String, onClick: () -> Unit, mark: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    Column(modifier.clip(MaterialTheme.shapes.extraLarge).blurPane(MaterialTheme.shapes.extraLarge, fill = .45f).clickable(role = Role.Button, onClick = onClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { mark(); Text(label, Modifier.padding(start = 8.dp), fontFamily = AppFonts.body, fontSize = 12.sp, color = ink.copy(alpha = .65f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // Always two lines high, so that the cards do not move as the lines change.
        Text(text, Modifier.padding(top = 6.dp), fontFamily = AppFonts.body, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, color = ink, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Glass

/** The blurred cover fills the screen, the sharp one floats on it, and everything else is on one pane of glass. */
@UnstableApi
@Composable
internal fun GlassPlayer(p: PlayerParts, room: PlayerRoom) {
    SoftStage(p, shade = .7f)
    val panel: @Composable (Modifier) -> Unit = { modifier ->
        Pane(modifier, PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            p.title(); Spacer(Modifier.height(10.dp)); p.now(); Spacer(Modifier.height(14.dp * p.scale)); p.seek(); Spacer(Modifier.height(12.dp * p.scale)); p.transport(); Spacer(Modifier.height(14.dp * p.scale)); p.tools()
        }
    }
    if (room.landscape) Row(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = p.side, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(p.side), verticalAlignment = Alignment.CenterVertically) {
        Framed(p, Modifier.weight(1f).fillMaxHeight(), square = true)
        Column(Modifier.weight(1.1f).widthIn(max = 540.dp).verticalScroll(rememberScrollState())) { panel(Modifier.fillMaxWidth()) }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 14.dp, end = 14.dp, bottom = 12.dp).then(if (room.low) Modifier.verticalScroll(rememberScrollState()) else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
        Handle(Modifier.padding(top = 8.dp))
        Framed(p, (if (room.low) Modifier.height(room.height * .5f) else Modifier.weight(1f)).widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = if (p.lyrics) 0.dp else 14.dp, vertical = 14.dp), square = true)
        panel(Modifier.widthIn(max = 620.dp).fillMaxWidth())
    }
}

// Immersive

private const val HIDE_MS = 4_500

/** The cover, or the lyrics, on the whole screen. The controls leave when nothing is touched for a while and come back with a touch. */
@UnstableApi
@Composable
internal fun ImmersivePlayer(p: PlayerParts, room: PlayerRoom) {
    val base = MaterialTheme.colorScheme.background
    val context = LocalContext.current
    var touched by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    val keep = !p.state.playback.playing || p.busy || rememberNeedsControls()
    LaunchedEffect(touched, keep, p.track.id, p.lyrics) {
        shown = true
        if (!keep) { delay(hideAfter(context).toLong()); shown = false }
    }
    var controls by remember { mutableIntStateOf(0) }
    // The touch that brings the controls back does nothing else; a drag still scrolls the lyrics or changes the song.
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val hidden = !shown
            touched++
            var moved = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop } || event.changes.size > 1) moved = true
                if (hidden && !moved && event.changes.none { it.pressed }) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            touched++
        }
    }.testTag("immersive")) {
        if (p.lyrics) {
            SoftCover(p.track.artwork, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(base.copy(alpha = .58f)))
            val foot = with(LocalDensity.current) { controls.toDp() }
            // The words stand over the controls while these are shown, and take the whole screen when they leave. A phrase that fills its panel keeps its place. Lying on
            // its side the screen has no room for both: the words step back.
            val stage = LyricStyle.of(p.state.settings.lyricStyle).stage
            val lift by androidx.compose.animation.core.animateDpAsState(if (room.landscape || !shown && !stage) 0.dp else (foot - if (stage) 0.dp else 40.dp).coerceAtLeast(0.dp), tween(420), label = "words-lift")
            val faint by androidx.compose.animation.core.animateFloatAsState(if (room.landscape && shown) .12f else 1f, tween(300), label = "words-faint")
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = p.side).padding(bottom = lift).graphicsLayer { alpha = faint }, contentAlignment = Alignment.TopCenter) {
                LyricsPanel(p.state, p.vm, Modifier.widthIn(max = 720.dp).fillMaxSize().testTag("lyrics"))
            }
        } else {
            Cover(p.state, p.vm, p.track, p.accent, Modifier.fillMaxSize(), fade = false, onCredits = p.onCredits, animate = false)
            CoverAnimation(p.state, p.accent, Modifier.fillMaxSize(), Modifier.safeDrawingPadding())
        }
        // The status bar stays readable over any picture.
        if (p.edge) Box(Modifier.fillMaxWidth().height(96.dp).background(Brush.verticalGradient(listOf(base.copy(alpha = .55f), Color.Transparent)))) else BlackTop()
        if (!room.landscape) AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter = fadeIn(tween(180)), exit = fadeOut(tween(500))) { Handle(Modifier.statusBarsPadding().padding(top = 8.dp)) }
        AnimatedVisibility(shown, Modifier.align(if (room.landscape) Alignment.BottomEnd else Alignment.BottomCenter), enter = fadeIn(tween(180)), exit = fadeOut(tween(500))) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, .24f to base.copy(alpha = if (LocalAppTheme.current.dark) .66f else .84f), 1f to base.copy(alpha = .95f)))
                .onSizeChanged { controls = it.height }, contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.navigationBarsPadding().padding(horizontal = p.side).padding(top = if (room.low) 24.dp else 72.dp, bottom = 12.dp).widthIn(max = 620.dp).fillMaxWidth()
                    .heightIn(max = room.height * .86f).then(if (room.low) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                    p.title()
                    Spacer(Modifier.height(10.dp)); if (!p.lyrics) { p.now(); Spacer(Modifier.height(12.dp * p.scale)) }
                    p.seek(); Spacer(Modifier.height(12.dp * p.scale)); p.transport(); Spacer(Modifier.height(14.dp * p.scale)); p.tools()
                }
            }
        }
    }
}

private fun manager(context: Context) = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager

/** The device may ask for more time to reach the controls. */
private fun hideAfter(context: Context): Int = if (Build.VERSION.SDK_INT < 29) HIDE_MS else manager(context).getRecommendedTimeoutMillis(HIDE_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_ICONS)

/** True while the phone is used with a screen reader or switches: controls that hide would be lost to them. */
@Composable
private fun rememberNeedsControls(): Boolean {
    val manager = manager(LocalContext.current)
    fun needed() = manager.isTouchExplorationEnabled || manager.isEnabled && manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN or AccessibilityServiceInfo.FEEDBACK_BRAILLE or AccessibilityServiceInfo.FEEDBACK_HAPTIC).isNotEmpty()
    var needs by remember { mutableStateOf(needed()) }
    DisposableEffect(manager) {
        val touch = AccessibilityManager.TouchExplorationStateChangeListener { needs = needed() }
        val any = AccessibilityManager.AccessibilityStateChangeListener { needs = needed() }
        manager.addTouchExplorationStateChangeListener(touch); manager.addAccessibilityStateChangeListener(any)
        onDispose { manager.removeTouchExplorationStateChangeListener(touch); manager.removeAccessibilityStateChangeListener(any) }
    }
    return needs
}

// Compact

/** A small cover beside the song at the top; the lyrics and the songs that follow are always in view. Opening the lyrics gives them the room of both. */
@UnstableApi
@Composable
internal fun CompactPlayer(p: PlayerParts, room: PlayerRoom) {
    SoftStage(p)
    val head: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp * p.scale).clip(MaterialTheme.shapes.medium)) { Cover(p.state, p.vm, p.track, p.accent, Modifier.fillMaxSize(), fade = false, onCredits = p.onCredits, small = true) }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f)) { p.title() }
        }
    }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.clip(MaterialTheme.shapes.extraLarge).blurPane(MaterialTheme.shapes.extraLarge, fill = .3f).padding(horizontal = 12.dp).testTag("lyrics")) { LyricsPanel(p.state, p.vm, Modifier.fillMaxSize()) }
    }
    if (room.landscape) Row(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = p.side, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(p.side)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) { head(); p.seek(); p.transport(); p.tools() }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            words(Modifier.weight(1.3f).fillMaxWidth())
            if (!p.lyrics && !room.low) NextSongs(p, Modifier.weight(1f).fillMaxWidth())
        }
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Handle(Modifier.align(Alignment.CenterHorizontally))
            head()
            words(Modifier.weight(1.35f).fillMaxWidth())
            // A short screen has room for one of the two; the queue is still a touch away.
            if (!p.lyrics && !room.low) NextSongs(p, Modifier.weight(1f).fillMaxWidth())
            p.seek(); p.transport(); p.tools()
        }
    }
}

/** The songs of the queue from the one that plays on. A touch plays one; the title opens the whole queue, where songs are moved and taken out. */
@UnstableApi
@Composable
private fun NextSongs(p: PlayerParts, modifier: Modifier) {
    val queue = p.state.playback.queue; val current = p.state.playback.index
    val ink = MaterialTheme.colorScheme.onBackground
    val list = rememberLazyListState()
    LaunchedEffect(current) { if (current in queue.indices) list.animateScrollToItem(current) }
    Column(modifier.clip(MaterialTheme.shapes.extraLarge).blurPane(MaterialTheme.shapes.extraLarge, fill = .3f).testTag("compact-queue")) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = p.onQueue).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.queue_title), Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ink.copy(alpha = .7f))
            Icon(OpenTuneIcons.ChevronRight, null, Modifier.size(18.dp), tint = ink.copy(alpha = .55f))
        }
        val playing = stringResource(R.string.queue_now_playing)
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 12.dp)) {
            items(queue.size, key = { "$it:${queue[it].id}" }) { index ->
                val track = queue[index]; val now = index == current
                Row(Modifier.fillMaxWidth().clickable { p.vm.jumpTo(index) }.padding(horizontal = 16.dp, vertical = 6.dp).then(if (now) Modifier.semantics { contentDescription = playing } else Modifier), verticalAlignment = Alignment.CenterVertically) {
                    TrackArtwork(track, null, Modifier.size(36.dp).clip(MaterialTheme.shapes.extraSmall))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(track.title, fontFamily = AppFonts.body, fontSize = 14.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.Medium, color = if (now) MaterialTheme.colorScheme.primary else ink.copy(alpha = if (index < current) .5f else 1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, fontFamily = AppFonts.body, fontSize = 12.sp, color = ink.copy(alpha = .6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (now) PlayingBars(p.state.playback.playing, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
