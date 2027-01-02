package io.github.lnrdo.mytidal.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pages that hold a licence text, with the asset file of each. */
val LicenceDocuments: Map<SettingsPage, String> = linkedMapOf(
    SettingsPage.Apache to "Apache-2.0.txt", SettingsPage.Mit to "MIT.txt",
    SettingsPage.DmSans to "DM-Sans-OFL.txt", SettingsPage.Mono to "JetBrains-Mono-OFL.txt",
    SettingsPage.GenreModel to "Discogs-EffNet.txt",
)

/** A component of the list. [project] is empty for OpenTune itself. */
class LicenceEntry(val name: String, val project: String, val licence: Int, val page: SettingsPage)

private val FontPages = mapOf("DM Sans" to SettingsPage.DmSans, "JetBrains Mono" to SettingsPage.Mono)

/**
 * Reads the components from the table of `THIRD_PARTY_NOTICES.txt`: the component, a link to its project and its licence.
 * OpenTune comes first, with its own licence.
 */
fun licenceEntries(notices: String, appName: String): List<LicenceEntry> {
    val link = Regex("\\[([^]]+)]\\(([^)]+)\\)")
    val components = notices.lines().filter { it.startsWith("| ") }.drop(2).mapNotNull { row ->
        val cells = row.trim().trim('|').split('|').map(String::trim)
        if (cells.size != 3) return@mapNotNull null
        val project = link.find(cells[1])?.groupValues?.get(1) ?: cells[1]
        when (cells[2]) {
            "Apache-2.0" -> LicenceEntry(cells[0], project, R.string.licenses_apache, SettingsPage.Apache)
            "MIT" -> LicenceEntry(cells[0], project, R.string.licenses_mit, SettingsPage.Mit)
            "CC BY-NC-SA 4.0" -> LicenceEntry(cells[0], project, R.string.licenses_ccncsa, SettingsPage.GenreModel)
            "OFL-1.1" -> FontPages[cells[0]]?.let { LicenceEntry(cells[0], project, R.string.licenses_ofl, it) }
            else -> null
        }
    }
    return listOf(LicenceEntry(appName, "", R.string.licenses_apache, SettingsPage.Apache)) + components
}

/** The neural networks, and what each one does here. The rest of the components are libraries and fonts. */
internal val ModelUses = linkedMapOf(
    "Beat This!" to R.string.credit_use_beat_this, "YAMNet" to R.string.credit_use_yamnet, "Discogs-EffNet" to R.string.credit_use_discogs,
    "Spleeter" to R.string.credit_use_stems, "Open-Unmix" to R.string.credit_use_stems, "SCNet" to R.string.credit_use_stems,
)

/** A study that the app was built on: its idea is here, and nothing of its code. [use] says what was taken from it. */
internal class Study(val title: String, val authors: String, val venue: String, val url: String, @androidx.annotation.StringRes val use: Int)

/** Only studies that changed something in the app. The notes on all that were read are in docs/papers. */
internal val Studies = listOf(
    Study("Beat This! Accurate Beat Tracking Without DBN Postprocessing", "F. Foscarin, J. Schlüter, G. Widmer", "ISMIR 2024", "https://arxiv.org/abs/2407.21658", R.string.study_beat_this),
    Study("Explore This! Beat and Downbeat Tracking From a Learned Tatum Grid", "R. Kihlborg, A. Holzapfel, J. Schlüter", "ISMIR 2026", "https://arxiv.org/abs/2610.14817", R.string.study_explore_this),
    Study("BeatNet: CRNN and Particle Filtering for Online Joint Beat Downbeat and Meter Tracking", "M. Heydari, F. Cwitkowitz, Z. Duan", "ISMIR 2021", "https://arxiv.org/abs/2108.03576", R.string.study_beatnet),
    Study("Beat Transformer: Demixed Beat and Downbeat Tracking with Dilated Self-Attention", "J. Zhao, G. Xia, Y. Wang", "ISMIR 2022", "https://arxiv.org/abs/2209.07140", R.string.study_beat_transformer),
    Study("A Music Structure Informed Downbeat Tracking System Using Skip-chain Conditional Random Fields and Deep Learning", "M. Fuentes, B. McFee, H. C. Crayencour, S. Essid, J. P. Bello", "ICASSP 2019",
        "https://researchportal.ip-paris.fr/en/publications/a-music-structure-informed-downbeat-tracking-system-using-skip-ch/", R.string.study_structure_downbeat),
    Study("All-In-One Metrical and Functional Structure Analysis with Neighborhood Attentions on Demixed Audio", "T. Kim, J. Nam", "WASPAA 2023", "https://arxiv.org/abs/2307.16425", R.string.study_all_in_one),
    Study("To Catch a Chorus, Verse, Intro, or Anything Else: Analyzing a Song with Structural Functions", "J.-C. Wang, Y.-N. Hung, J. B. L. Smith", "ICASSP 2022", "https://arxiv.org/abs/2205.14700", R.string.study_functions),
    Study("Automatic Playlist Sequencing and Transitions", "R. M. Bittner, M. Gu, G. Hernandez, E. J. Humphrey, T. Jehan, P. H. McCurry, N. Montecchio", "ISMIR 2017", "https://archives.ismir.net/ismir2017/paper/000086.pdf", R.string.study_sequencing),
    Study("A Computational Analysis of Real-World DJ Mixes using Mix-To-Track Subsequence Alignment", "T. Kim, M. Choi, E. Sacks, Y.-H. Yang, J. Nam", "ISMIR 2020", "https://arxiv.org/abs/2008.10267", R.string.study_djmix),
)

/** What the app is made of, each part with its licence, and the studies it was built on. A row opens the text of the licence, or the page of the study. */
@Composable
fun LicencesPage(onOpen: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val appName = stringResource(R.string.brand_name)
    val entries by produceState<List<LicenceEntry>?>(null) {
        value = withContext(Dispatchers.IO) { licenceEntries(context.assets.open("licenses/THIRD_PARTY_NOTICES.txt").bufferedReader().use { it.readText() }, appName) }
    }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val list = entries
    if (list == null) CircularProgressIndicator(Modifier.padding(24.dp))
    else LazyColumn(Modifier.fillMaxSize().testTag("licences-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(list.filter { it.name !in ModelUses }) { Entry(it, null, onOpen) }
        item { SectionTitle(stringResource(R.string.credits_models)) }
        items(list.filter { it.name in ModelUses }.sortedBy { ModelUses.keys.indexOf(it.name) }) { Entry(it, stringResource(ModelUses.getValue(it.name)), onOpen) }
        item {
            SectionTitle(stringResource(R.string.credits_studies))
            Text(stringResource(R.string.credits_studies_text), Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(Studies) { study ->
            SettingRow(OpenTuneIcons.MusicNote, study.title, stringResource(R.string.credits_study, study.authors, study.venue, stringResource(study.use)), { runCatching { links.openUri(study.url) } },
                trailing = { Icon(OpenTuneIcons.ChevronRight, null) })
        }
    }
}

@Composable
private fun Entry(entry: LicenceEntry, use: String?, onOpen: (SettingsPage) -> Unit) {
    val licence = stringResource(entry.licence)
    val from = if (entry.project.isEmpty()) licence else stringResource(R.string.licenses_entry, entry.project, licence)
    SettingRow(OpenTuneIcons.Description, entry.name, if (use == null) from else "$from\n$use", { onOpen(entry.page) }, trailing = { Icon(OpenTuneIcons.ChevronRight, null) })
}

/** The text of one licence, which can be selected. */
@Composable
fun LicenceDocumentPage(page: SettingsPage) {
    val context = LocalContext.current
    val file = LicenceDocuments.getValue(page)
    val text by produceState<String?>(null, file) { value = withContext(Dispatchers.IO) { context.assets.open("licenses/$file").bufferedReader().use { it.readText() } } }
    Column(Modifier.fillMaxSize().testTag("licence-document").verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        val document = text
        if (document == null) CircularProgressIndicator(Modifier.padding(top = 16.dp))
        else SelectionContainer { Text(document, style = MaterialTheme.typography.bodySmall) }
    }
}
