package io.github.lnrdo.mytidal.ui

import io.github.lnrdo.mytidal.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import io.github.lnrdo.mytidal.core.LyricTiming
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.core.Lyrics

/** How long automatic scrolling waits after the listener drags the lyrics. */
private const val MANUAL_SCROLL_PAUSE_MS = 4_000L

/** Lyrics that follow the song. Lines with timing highlight and scroll as the track plays, and a tap on a line seeks to it. */
@UnstableApi
@Composable
fun LyricsPanel(state: AppState, vm: MainViewModel, modifier: Modifier = Modifier) {
    Box(modifier.testTag("lyrics-panel"), contentAlignment = Alignment.Center) {
        val lyrics = state.lyrics
        when {
            state.lyricsStatus == LyricsStatus.Loading || state.lyricsStatus == LyricsStatus.Idle -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 1.5.dp)
            state.lyricsStatus == LyricsStatus.Ready && lyrics != null -> if (lyrics.synced) SyncedLyrics(lyrics, LyricStyle.of(state.settings.lyricStyle), state.settings.lyricSize, vm::seek) else PlainLyrics(lyrics)
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(when (state.lyricsStatus) {
                    LyricsStatus.Offline -> stringResource(R.string.lyrics_offline)
                    LyricsStatus.Error -> stringResource(R.string.lyrics_error)
                    else -> stringResource(R.string.lyrics_none)
                }, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.lyricsStatus == LyricsStatus.Error) TextButton(onClick = vm::retryLyrics) { Text(stringResource(R.string.action_retry)) }
            }
        }
    }
}

@Composable
private fun SyncedLyrics(given: Lyrics, style: LyricStyle, large: Int, onSeek: (Long) -> Unit) {
    // The long waits between lines are lines of their own, which show how long there is to go.
    val lyrics = remember(given) { given.copy(lines = LyricTiming.withRests(given.lines)) }
    val clock = rememberLyricClock(style)
    val position = LocalPlaybackPosition.current.collectAsStateWithLifecycle()
    // The view changes only when the line changes, not each time the position does.
    val current by remember(lyrics) { derivedStateOf { lyrics.lineAt(position.value + LEAD_MS) } }
    val listState = rememberLazyListState()
    var pausedUntil by remember { mutableLongStateOf(0L) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) pausedUntil = System.currentTimeMillis() + MANUAL_SCROLL_PAUSE_MS }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The place of a line is counted from under the margin at the top: the line that sings comes to rest there. A low panel gives the margin to the words.
        val top = maxHeight * if (maxHeight < 240.dp) .16f else .3f
        LaunchedEffect(current) {
            if (current >= 0 && System.currentTimeMillis() >= pausedUntil) listState.animateScrollToItem(current)
            // Nothing to wait for: the scroll is short and the spring on the lines gives the motion.
        }
        val size = lyricSize(maxWidth, large)
        CompositionLocalProvider(LocalLayoutDirection provides if (lyrics.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            if (style.stage) LyricStage(style, lyrics.lines, current, clock, size, Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp), onSeek = onSeek)
            else LazyColumn(Modifier.fillMaxSize().softEdges(), state = listState, contentPadding = PaddingValues(top = top, bottom = maxHeight * 0.6f, start = 8.dp, end = 8.dp)) {
                itemsIndexed(lyrics.lines, key = { index, line -> "$index:${line.timeMs}" }) { index, line ->
                    val end = lyrics.lines.getOrNull(index + 1)?.timeMs ?: (line.timeMs + 5_000L)
                    LyricLineView(style, line.text, line.timeMs, end, index, current, lyrics.rightToLeft, clock, size) { onSeek(line.timeMs) }
                }
                item(key = "credit") { Attribution(lyrics) }
            }
        }
    }
}

/** Lines come in and go out softly at the top and at the foot of the list. */
private fun Modifier.softEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0f to Color.Transparent, .09f to Color.Black, .88f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

@Composable
private fun PlainLyrics(lyrics: Lyrics) {
    CompositionLocalProvider(LocalLayoutDirection provides if (lyrics.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(lyrics.plain, style = MaterialTheme.typography.bodyLarge, lineHeight = 28.sp)
            Attribution(lyrics)
        }
    }
}

@Composable
private fun Attribution(lyrics: Lyrics) {
    if (lyrics.provider.isNotBlank()) Text(stringResource(R.string.lyrics_credit, lyrics.provider.lowercase().replaceFirstChar(Char::uppercase)), Modifier.padding(top = 18.dp),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Lines switch slightly before their timestamp so the highlight is not behind the singer. */
private const val LEAD_MS = 250L
