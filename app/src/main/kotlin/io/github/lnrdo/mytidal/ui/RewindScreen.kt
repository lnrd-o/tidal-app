package io.github.lnrdo.mytidal.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.Rewind
import io.github.lnrdo.mytidal.core.RewindSource
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Whether the year in review is open. Settings and the home screen set it, and the root of the app shows the review. */
object RewindEntry {
    var open by mutableStateOf(false)

    /** The year of the review: this one, and from November the banner on the home screen invites to see it. */
    val year: Int get() = LocalDate.now().year
    val inSeason: Boolean get() = LocalDate.now().monthValue >= 11
}

/**
 * The year in review as pages that can be shared one by one. Two views of it: what was played in MyTidal, and what the TIDAL account holds. TIDAL does not tell
 * apps what was played, so its view counts the songs that were saved in the year.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun RewindScreen(vm: MainViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val year = remember { RewindEntry.year }
    var source by rememberSaveable { mutableStateOf(RewindSource.MYTIDAL.name) }
    val chosen = RewindSource.valueOf(source)
    var data by remember { mutableStateOf<Rewind?>(null) }
    var pictures by remember { mutableStateOf<RewindPictures?>(null) }
    var pages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(chosen) {
        data = null; pages = emptyList(); failed = false
        val loaded = runCatching { vm.rewind(chosen, year) }.getOrNull()
        if (loaded == null) { failed = true; return@LaunchedEffect }
        val covers = RewindRenderer.pictures(context, loaded)
        pictures = covers; data = loaded
        pages = RewindSlide.entries.map { RewindRenderer.slide(context, loaded, it, covers, .5f) }
    }
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    val savedToast = stringResource(R.string.share_toast_saved)
    fun share(action: suspend (Context, Bitmap, Uri) -> Unit) {
        val review = data ?: return
        val covers = pictures ?: return
        scope.launch {
            val card = RewindRenderer.slide(context, review, RewindSlide.entries[pager.currentPage.coerceIn(0, RewindSlide.entries.lastIndex)], covers, 1f)
            action(context, card, TidalStoryRenderer.saveStoryToCache(context, card))
        }
    }
    val text = stringResource(R.string.rewind_share_text, year)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF050506)).statusBarsPadding().navigationBarsPadding().testTag("rewind")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(OpenTuneIcons.Close, stringResource(R.string.action_close), tint = Color.White) }
                Text(stringResource(R.string.rewind_title, year), Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                listOf(RewindSource.TIDAL to R.string.rewind_mode_tidal, RewindSource.MYTIDAL to R.string.rewind_mode_app).forEach { (mode, label) ->
                    val on = chosen == mode
                    Text(stringResource(label), Modifier.padding(start = 6.dp, end = if (mode == RewindSource.MYTIDAL) 12.dp else 0.dp)
                        .border(1.dp, if (on) Color.White else Color.White.copy(alpha = .25f), RectangleShape).background(if (on) Color.White else Color.Transparent)
                        .clickable(role = Role.Tab) { source = mode.name }.padding(horizontal = 12.dp, vertical = 8.dp),
                        fontFamily = AppFonts.body, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (on) Color.Black else Color.White.copy(alpha = .8f))
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                when {
                    failed -> Text(stringResource(R.string.rewind_failed), Modifier.padding(32.dp), fontFamily = AppFonts.body, fontSize = 15.sp, color = Color.White.copy(alpha = .8f))
                    pages.isEmpty() -> CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 1.5.dp)
                    else -> HorizontalPager(pager, Modifier.fillMaxHeight().aspectRatio(9f / 16f).testTag("rewind-pages"), pageSpacing = 12.dp) { page ->
                        Image(pages[page].asImageBitmap(), stringResource(R.string.rewind_title, year), Modifier.fillMaxSize())
                    }
                }
            }
            val ready = pages.isNotEmpty()
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 12.dp)) {
                Button({ share { c, _, uri -> TidalStoryRenderer.shareImageToInstagram(c, uri, text) } }, Modifier.fillMaxWidth().height(50.dp), enabled = ready, shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                    Icon(OpenTuneIcons.Instagram, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.share_to_instagram), fontFamily = AppFonts.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ share { c, _, uri -> TidalStoryRenderer.shareImage(c, uri, text) } }, Modifier.weight(1f).height(44.dp), enabled = ready, shape = RectangleShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .25f)), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                        Icon(OpenTuneIcons.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share_to_other_apps), fontFamily = AppFonts.body, fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton({ share { c, card, _ -> if (TidalStoryRenderer.saveImageToGallery(c, card, "MyTidalRewind_${year}_${System.currentTimeMillis()}.png")) Toast.makeText(c, savedToast, Toast.LENGTH_SHORT).show() } },
                        Modifier.weight(1f).height(44.dp), enabled = ready, shape = RectangleShape, border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .25f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                        Icon(OpenTuneIcons.SaveAlt, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share_save_to_device), fontFamily = AppFonts.body, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
