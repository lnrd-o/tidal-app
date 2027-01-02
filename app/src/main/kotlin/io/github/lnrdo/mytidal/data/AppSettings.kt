package io.github.lnrdo.mytidal.data

import android.content.Context
import io.github.lnrdo.mytidal.core.AudioQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val quality: AudioQuality = AudioQuality.LOSSLESS,
    val mobileQuality: AudioQuality = AudioQuality.LOSSLESS,
    val downloadOnWifi: Boolean = true,
    val offline: Boolean = false,
    /** Volume normalization from ReplayGain data: "off", "track" or "album". */
    val normalization: String = "off",
    val bitPerfect: Boolean = false,
    /** The app's own USB driver: a USB DAC is taken from Android and fed the song's own rate and bits, on any Android version. */
    val usbDriver: Boolean = false,
    /** D'JAI: mixes the queue as one continuous set. The players only decode and a mixer plays the result. */
    val djai: Boolean = false,
    /** Blends the end of a song into the next one for this many seconds. Zero is off. Albums stay gapless. */
    val crossfadeSeconds: Int = 0,
    /** Tone Lab: studio glue, tape and vinyl character, each from 0 to 100. It plays through the mixer, so bit-perfect output is off. */
    val elzar: Boolean = false,
    val elzarGlue: Int = 40,
    val elzarTape: Int = 30,
    val elzarVinyl: Int = 0,
    /** The index of the glue flavor, in the order of the Flavor enum. */
    /** The size of the cache of listened songs, in megabytes. At 0 nothing is kept. */
    val cacheMb: Int = 256,
    /** Colours the player and the spectrum with the main colour of the cover. Off keeps them white. */
    val adaptColor: Boolean = false,
    /** In every player held upright, whether the cover reaches the top of the screen, behind the status bar. */
    val coverEdge: Boolean = true,
    /** The part of the song and the beats of the bar, over the seek line of the player. */
    val songPart: Boolean = true,
    /** The most pictures a second that the audio animations draw. Zero: as many as the screen shows. */
    val animationFps: Int = 0,
    /** What a car shows of the song: 0 the cover only, 1 the lyrics on the cover, 2 the lyrics and the spectrum. */
    val carDisplay: Int = 2,
    /** Separating stems waits while the charge is at this percent or less and the phone is not charging; zero never waits. */
    val stemsMinBattery: Int = 30,
    /** D'JAI rolls a loop before the swap and uses the cue points of the songs. */
    /** The effects of D'JAI, each on its own. */
    val djRoll: Boolean = true,
    val djCues: Boolean = true,
    /** D'JAI picks among its ways of mixing, and keeps voices apart with the lyrics and the stems. */
    val djRecipes: Boolean = true,
    val djVoices: Boolean = true,
    val djEcho: Boolean = true,
    val djFilters: Boolean = true,
    /** How D'JAI chooses the next song: it matches grooves, it shapes the set, and it changes a next song that matches by less than [djMinMatch] percent. */
    val djGroove: Boolean = true,
    val djArc: Boolean = true,
    val djMinMatch: Int = 70,
    /** How many of the songs ahead are listened to. */
    val djListenAhead: Int = 12,
    /** When the song is changed by hand, the whole queue is checked again for a better song to mix with the one that plays. */
    val djRevalidate: Boolean = true,
    /** The look of the app, of the lyrics and of the spectrum, by id. */
    val lyricStyle: String = "classic",
    /** The size of the line that sings: 0 normal, 1 large, 2 huge. */
    val lyricSize: Int = 0,
    val spectrumStyle: String = "blocks",
    /** The design of the app, by id: square, or one of the round ones with its own player. */
    val design: String = "square",
    /** Light, dark, or as the system is: "light", "dark" or "system". */
    val appearance: String = "dark",
    /** Songs that mix on the beat are ranked first, and the ones that only blend softly go last. */
    val djBeatFirst: Boolean = true,
    /** The hidden players that prepare songs and listen ahead decode as fast as they can, and how many songs are prepared at once. */
    val djFastAnalysis: Boolean = true,
    val djWorkers: Int = 1,
    /** The Beat This! rhythm model reads each song whole, and where it runs: AUTO, NPU, GPU or CPU. */
    val djNeural: Boolean = true,
    /** The genre model (YAMNet) reads the style of each song that D'JAI prepares. */
    val djGenreAi: Boolean = true,
    /** The genre model runs on the GPU when the phone has one that can run it. Off by default: on the phones that were measured the CPU is quicker for a network this small. */
    val djGenreGpu: Boolean = false,
    /** The network that hears the genre: auto, yamnet or discogs (which the listener downloads). */
    val djGenreNetwork: String = "auto",
    /** Shows what the app takes of the CPU, the NPU and the GPU at the top of the cover, for debugging. */
    val djLoadOverlay: Boolean = false,
    /** The fingerprint of the device that the recommended settings were last applied for, so that they are applied again on another device. */
    val djProfile: String = "",
    /**
     * How the whole app is drawn: "none", "halftone", "dither" or "pixel", with the size of a cell in density-independent pixels, the contrast and the
     * brightness, the angle of the halftone grid, the shape of a dot ("circle", "square", "diamond"), and the duotone colours (ARGB) or the own colours.
     */
    /** The quality of music videos: "auto", which follows the connection, or a height in pixels such as "1080". */
    val videoQuality: String = "auto",
    /** The most that the stems of separated songs may take on the device, in megabytes. The songs used longest ago go first. */
    val stemsCacheMb: Int = 1500,
    /** The model that separates stems ("spleeter", "openunmix" or "both") and how steep the cut between stems is, from 2 (as Spleeter was trained) to 4. */
    /** "auto" (the best model that is installed and that the device runs well) or the id of a model; and whether the NPU may be used. */
    val stemsModel: String = "auto",
    val stemsNpu: Boolean = true,
    /** SCNet with 8-bit LSTMs: quicker, a little less clean. Off by default. */
    val stemsFast: Boolean = false,
    /** Whether the separation rests between chunks as the phone heats up, to stay below throttling. */
    val stemsCool: Boolean = false,
    /** Whether songs with stems play their mix, and the mix: the levels, the muted bits and the soloed stem, as [io.github.lnrdo.mytidal.stems.StemSwitch] keeps them. */
    val stemsOn: Boolean = false,
    val stemsMix: String = "1.0,1.0,1.0,1.0;0;-1",
    val stemsPower: Int = 2,
    /** The surround upmix for the system spatializer: "off", or a mode of [io.github.lnrdo.mytidal.core.spatial.SpatialMode] ("stage", "surround", "immersive", "focus"). */
    val spatialMode: String = "off",
    /** The surround layout of the upmix: 6 (5.1) or 8 (7.1). An output that spatializes only the other gets the other. */
    val spatialLayout: Int = 8,
    /** Whether the system's spatializer places the channels (where it says it can); else the app renders them, for headphones or speakers. */
    val spatialSystem: Boolean = false,
    val imageStyle: String = "none",
    val imageCell: Int = 8,
    val imageContrast: Float = 1.2f,
    val imageBrightness: Int = 0,
    val imageAngle: Int = 0,
    val imageShape: String = "circle",
    val imageDuotone: Boolean = true,
    val imageShadow: Int = 0xFF0A0A0A.toInt(),
    val imageLight: Int = 0xFFF2F2F2.toInt(),
    val djAccelerator: String = "AUTO",
    /** Shows the tempo, key and energy that D'JAI kept for a song in the lists. A mark shows in any case. */
    val showDjData: Boolean = true,
    /** The tempo that is shown blinks at its beats per minute. */
    val djPulse: Boolean = true,
    /** Where D'JAI may learn the tempo and key of the songs ahead without listening: 0 nowhere, 1 from TIDAL's own data, 2 also from Deezer by ISRC. */
    val onlineData: Int = 1,
    val elzarFlavor: Int = 0,
    val elzarTapeType: Int = 0,
    val elzarVinylCondition: Int = 1,
    /** True for a record at 45 rpm. */
    val elzarVinylFast: Boolean = false,
    val elzarConsole: Int = 0,
    val elzarTube: Int = 0,
    val elzarAir: Int = 0,
    val elzarClip: Int = 0,
    val elzarMidSide: Boolean = false,
    /** The voice of the studio bus (0 is the original) and the three amounts of each voice, from 0 to 100. */
    val elzarVoice: Int = 0,
    val elzarVoiceValues: List<Int> = listOf(40, 50, 60, 40, 40, 30, 50, 50, 30),
    /** Plays the original at the loudness of the processed sound. */
    val elzarBypass: Boolean = false,
    /** Downloads a track when it is saved with the heart button. At most one of [downloadSaved] and [downloadPlayed] is on. */
    val downloadSaved: Boolean = false,
    /** Downloads each track that counts as played. At most one of [downloadSaved] and [downloadPlayed] is on. */
    val downloadPlayed: Boolean = false,
    val scrobble: Boolean = false,
    val scrobbleServer: String = "https://api.listenbrainz.org",
    /** Whether the first-launch screen was answered. */
    val welcomeDone: Boolean = false,
    /** Keeps playing similar music from TIDAL when the queue ends. */
    val autoplay: Boolean = true,
    /** Tracks played within this many hours come last in shuffle and are left out of radio and autoplay. Zero turns it off. */
    val avoidRepeatHours: Int = 0,
    /** Looks for a newer release when the app opens. */
    val checkUpdates: Boolean = true,
    /** Fetches a new version in the background on an unmetered network, so that it is ready to install. */
    val downloadUpdates: Boolean = true,
    /** The permissions page has to be shown, because the first screen was answered and the page was not. */
    val setupPending: Boolean = false,
) {
    /** Turns the download of saved tracks on or off. Turning it on turns the download of played tracks off. */
    fun withDownloadSaved(on: Boolean) = copy(downloadSaved = on, downloadPlayed = downloadPlayed && !on)

    /** Turns the download of played tracks on or off. Turning it on turns the download of saved tracks off. */
    fun withDownloadPlayed(on: Boolean) = copy(downloadPlayed = on, downloadSaved = downloadSaved && !on)
}

class AppSettings(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun quality(key: String, fallback: AudioQuality) = runCatching {
        AudioQuality.valueOf(preferences.getString(key, fallback.name)!!)
    }.getOrDefault(fallback)
    private val mutable = MutableStateFlow(Settings(
        quality = quality("quality", AudioQuality.LOSSLESS), mobileQuality = quality("mobileQuality", AudioQuality.LOSSLESS),
        downloadOnWifi = preferences.getBoolean("downloadOnWifi", true), offline = preferences.getBoolean("offline", false),
        normalization = preferences.getString("normalization", "off") ?: "off",        bitPerfect = preferences.getBoolean("bitPerfect", false), usbDriver = preferences.getBoolean("usbDriver", false), djai = preferences.getBoolean("djai", false), crossfadeSeconds = preferences.getInt("crossfadeSeconds", 0).coerceIn(0, 12), elzar = preferences.getBoolean("elzar", false),
        elzarGlue = preferences.getInt("elzarGlue", 40).coerceIn(0, 100), elzarTape = preferences.getInt("elzarTape", 30).coerceIn(0, 100), elzarVinyl = preferences.getInt("elzarVinyl", 0).coerceIn(0, 100), elzarFlavor = preferences.getInt("elzarFlavor", 0).coerceIn(0, 6), cacheMb = preferences.getInt("cacheMb", 256).coerceIn(0, 8192), adaptColor = preferences.getBoolean("adaptColor", false), coverEdge = preferences.getBoolean("coverEdge", true), animationFps = preferences.getInt("animationFps", 0), carDisplay = preferences.getInt("carDisplay", 2).coerceIn(0, 2), stemsMinBattery = preferences.getInt("stemsMinBattery", 30).coerceIn(0, 90), djRoll = preferences.getBoolean("djRoll", preferences.getBoolean("djEffects", true)),
        djCues = preferences.getBoolean("djCues", preferences.getBoolean("djEffects", true)), djEcho = preferences.getBoolean("djEcho", preferences.getBoolean("djEffects", true)),
        djRecipes = preferences.getBoolean("djRecipes", true), songPart = preferences.getBoolean("songPart", true), djVoices = preferences.getBoolean("djVoices", true), djFilters = preferences.getBoolean("djFilters", true), djGroove = preferences.getBoolean("djGroove", true), djArc = preferences.getBoolean("djArc", true),
        djMinMatch = preferences.getInt("djMinMatch", 70).coerceIn(50, 90), djListenAhead = preferences.getInt("djListenAhead", 12).coerceIn(4, 16), djRevalidate = preferences.getBoolean("djRevalidate", true), djBeatFirst = preferences.getBoolean("djBeatFirst", true), djFastAnalysis = preferences.getBoolean("djFastAnalysis", true), djWorkers = preferences.getInt("djWorkers", 1).coerceIn(1, 3), djNeural = preferences.getBoolean("djWholeSong", true), djGenreAi = preferences.getBoolean("djGenreAi", true), djGenreGpu = preferences.getBoolean("djGenreGpu", false), djGenreNetwork = preferences.getString("djGenreNetwork", "auto") ?: "auto", djLoadOverlay = preferences.getBoolean("djLoadOverlay", false), design = io.github.lnrdo.mytidal.ui.AppDesign.kept(preferences.getString("design", null), preferences.getBoolean("rounded", preferences.getBoolean("playerV2", false))), appearance = preferences.getString("appearance", "dark") ?: "dark", djProfile = preferences.getString("djProfile", "") ?: "",
        videoQuality = preferences.getString("videoQuality", "auto") ?: "auto", stemsCacheMb = preferences.getInt("stemsCacheMb", 1500).coerceIn(200, 8000), stemsModel = preferences.getString("stemsChoice", "auto") ?: "auto", stemsNpu = preferences.getBoolean("stemsNpu", true), stemsFast = preferences.getBoolean("stemsFast", false), stemsCool = preferences.getBoolean("stemsPauses", false), stemsOn = preferences.getBoolean("stemsOn", false), stemsMix = preferences.getString("stemsMix", "1.0,1.0,1.0,1.0;0;-1") ?: "1.0,1.0,1.0,1.0;0;-1", stemsPower = preferences.getInt("stemsPower", 2).coerceIn(2, 4), spatialMode = preferences.getString("spatialMode", "off") ?: "off", spatialLayout = if (preferences.getInt("spatialLayout", 8) == 6) 6 else 8, spatialSystem = preferences.getBoolean("spatialSystem", false), imageStyle = preferences.getString("imageStyle", "none") ?: "none", imageCell = preferences.getInt("imageCell", 8).coerceIn(2, 40),
        imageContrast = preferences.getFloat("imageContrast", 1.2f).coerceIn(.4f, 3f), imageBrightness = preferences.getInt("imageBrightness", 0).coerceIn(-80, 80),
        imageAngle = preferences.getInt("imageAngle", 0).coerceIn(0, 90), imageShape = preferences.getString("imageShape", "circle") ?: "circle",
        imageDuotone = preferences.getBoolean("imageDuotone", true), imageShadow = preferences.getInt("imageShadow", 0xFF0A0A0A.toInt()),
        imageLight = preferences.getInt("imageLight", 0xFFF2F2F2.toInt()), djAccelerator = preferences.getString("djAccelerator", "AUTO") ?: "AUTO",
        lyricStyle = preferences.getString("lyricStyle", "classic") ?: "classic", lyricSize = preferences.getInt("lyricSize", 0).coerceIn(0, 2), spectrumStyle = preferences.getString("spectrumStyle", "blocks") ?: "blocks", showDjData = preferences.getBoolean("showDjData", true), djPulse = preferences.getBoolean("djPulse", true), onlineData = preferences.getInt("onlineData", 1).coerceIn(0, 2),
        elzarTapeType = preferences.getInt("elzarTapeType", 0).coerceIn(0, 3), elzarVinylCondition = preferences.getInt("elzarVinylCondition", 1).coerceIn(0, 2),
        elzarVinylFast = preferences.getBoolean("elzarVinylFast", false), elzarConsole = preferences.getInt("elzarConsole", 0).coerceIn(0, 100),
        elzarTube = preferences.getInt("elzarTube", 0).coerceIn(0, 100), elzarAir = preferences.getInt("elzarAir", 0).coerceIn(0, 100),
        elzarClip = preferences.getInt("elzarClip", 0).coerceIn(0, 100), elzarMidSide = preferences.getBoolean("elzarMidSide", false),
        elzarVoice = preferences.getInt("elzarVoice", 0).coerceIn(0, 3),
        elzarVoiceValues = (preferences.getString("elzarVoiceValues", null)?.split(",")?.mapNotNull { it.toIntOrNull()?.coerceIn(0, 100) }?.takeIf { it.size == 9 } ?: listOf(40, 50, 60, 40, 40, 30, 50, 50, 30)),
        elzarBypass = preferences.getBoolean("elzarBypass", false),
        // The option that kept saved tracks offline became the download of saved tracks.
        downloadSaved = preferences.getBoolean("downloadSaved", preferences.getBoolean("keepFavoritesOffline", false)),
        downloadPlayed = preferences.getBoolean("downloadPlayed", false),
        scrobble = preferences.getBoolean("scrobble", false), scrobbleServer = preferences.getString("scrobbleServer", "https://api.listenbrainz.org") ?: "https://api.listenbrainz.org",
        welcomeDone = preferences.getBoolean("welcomeDone", false), autoplay = preferences.getBoolean("autoplay", true),
        avoidRepeatHours = preferences.getInt("avoidRepeatHours", 0),
        checkUpdates = preferences.getBoolean("checkUpdates", true), downloadUpdates = preferences.getBoolean("downloadUpdates", true), setupPending = preferences.getBoolean("setupPending", false)).exclusive())
    val state = mutable.asStateFlow()
    fun update(transform: (Settings) -> Settings) {
        val next = transform(mutable.value).exclusive()
        preferences.edit().putString("quality", next.quality.name).putString("mobileQuality", next.mobileQuality.name)
            .putBoolean("downloadOnWifi", next.downloadOnWifi).putBoolean("offline", next.offline)
            .remove("theme").remove("colorTheme").remove("equalizer").remove("equalizerLevels").remove("equalizerCustom").remove("equalizerUsesCustom").remove("visualizer")
            .putString("normalization", next.normalization).putBoolean("bitPerfect", next.bitPerfect).putBoolean("usbDriver", next.usbDriver).putBoolean("djai", next.djai).putInt("crossfadeSeconds", next.crossfadeSeconds)
            .putBoolean("djRecipes", next.djRecipes).putBoolean("songPart", next.songPart).putBoolean("djVoices", next.djVoices).putBoolean("elzar", next.elzar).putInt("elzarGlue", next.elzarGlue).putInt("elzarTape", next.elzarTape).putInt("elzarVinyl", next.elzarVinyl).putInt("elzarFlavor", next.elzarFlavor).putInt("cacheMb", next.cacheMb).putBoolean("adaptColor", next.adaptColor).putBoolean("coverEdge", next.coverEdge).putInt("animationFps", next.animationFps).putInt("carDisplay", next.carDisplay).putInt("stemsMinBattery", next.stemsMinBattery).putBoolean("djRoll", next.djRoll).putBoolean("djCues", next.djCues).putBoolean("djEcho", next.djEcho).putBoolean("djFilters", next.djFilters)
            .putBoolean("djGroove", next.djGroove).putBoolean("djArc", next.djArc).putInt("djMinMatch", next.djMinMatch).putInt("djListenAhead", next.djListenAhead).putBoolean("djRevalidate", next.djRevalidate).putBoolean("djBeatFirst", next.djBeatFirst).putBoolean("djFastAnalysis", next.djFastAnalysis).putInt("djWorkers", next.djWorkers).putBoolean("djWholeSong", next.djNeural).remove("djNeural").putBoolean("djGenreAi", next.djGenreAi).putBoolean("djGenreGpu", next.djGenreGpu).putString("djGenreNetwork", next.djGenreNetwork).putBoolean("djLoadOverlay", next.djLoadOverlay).putString("djProfile", next.djProfile)
            .putString("videoQuality", next.videoQuality).putInt("stemsCacheMb", next.stemsCacheMb).putString("stemsChoice", next.stemsModel).putBoolean("stemsNpu", next.stemsNpu).putBoolean("stemsFast", next.stemsFast).putBoolean("stemsPauses", next.stemsCool).putBoolean("stemsOn", next.stemsOn).putString("stemsMix", next.stemsMix).putInt("stemsPower", next.stemsPower).putString("spatialMode", next.spatialMode).putInt("spatialLayout", next.spatialLayout).putBoolean("spatialSystem", next.spatialSystem).putString("imageStyle", next.imageStyle).putInt("imageCell", next.imageCell).putFloat("imageContrast", next.imageContrast).putInt("imageBrightness", next.imageBrightness)
            .putInt("imageAngle", next.imageAngle).putString("imageShape", next.imageShape).putBoolean("imageDuotone", next.imageDuotone).putInt("imageShadow", next.imageShadow)
            .putInt("imageLight", next.imageLight).putString("design", next.design).remove("rounded").remove("playerV2").putString("appearance", next.appearance).putString("djAccelerator", next.djAccelerator).remove("appTheme").putString("lyricStyle", next.lyricStyle).putInt("lyricSize", next.lyricSize).putString("spectrumStyle", next.spectrumStyle).putBoolean("showDjData", next.showDjData).putBoolean("djPulse", next.djPulse).putInt("onlineData", next.onlineData)
            .putInt("elzarTapeType", next.elzarTapeType).putInt("elzarVinylCondition", next.elzarVinylCondition).putBoolean("elzarVinylFast", next.elzarVinylFast)
            .putInt("elzarConsole", next.elzarConsole).putInt("elzarTube", next.elzarTube).putInt("elzarAir", next.elzarAir).putInt("elzarClip", next.elzarClip)
            .putBoolean("elzarMidSide", next.elzarMidSide).putInt("elzarVoice", next.elzarVoice).putString("elzarVoiceValues", next.elzarVoiceValues.joinToString(",")).putBoolean("elzarBypass", next.elzarBypass)
            .putBoolean("downloadSaved", next.downloadSaved).putBoolean("downloadPlayed", next.downloadPlayed).remove("keepFavoritesOffline").putBoolean("scrobble", next.scrobble)
            .putString("scrobbleServer", next.scrobbleServer).putBoolean("welcomeDone", next.welcomeDone).putBoolean("autoplay", next.autoplay)
            .putInt("avoidRepeatHours", next.avoidRepeatHours).putBoolean("checkUpdates", next.checkUpdates).putBoolean("downloadUpdates", next.downloadUpdates).putBoolean("setupPending", next.setupPending).apply()
        mutable.value = next
    }
}

/** Settings that arrive from storage or a backup may have both automatic downloads on. The download of saved tracks stays. */
private fun Settings.exclusive() = if (downloadSaved && downloadPlayed) copy(downloadPlayed = false) else this
