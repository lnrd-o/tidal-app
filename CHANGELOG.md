# Changelog

All notable changes to OpenTune are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.8.0] - 2027-01-02

### Added

- The next song keeps its pitch while D'JAI moves its tempo to match. With the pitch kept, songs up to 8 % apart in tempo are mixed on the beat, and 6 % without. A phone that is hot or short of power goes back to the plain way in the middle of a mix, at the same speed and without a click.
- D'JAI repeats bars when the mix needs it: the last ones of a song that ends too soon, the intro of a song that is too short before its drop or its first words, and a loop that gets shorter before a drop. A loop starts on the 1 and is not made over words that are known to be sung there. The window says why it repeats.
- Several songs can be put next by hand. They play in the order in which you put them, also with shuffle on and after a restart. D'JAI prepares them first and never moves or replaces them, and the window says that you chose the song.

### Changed

- The next song stays exactly at the tempo of the one that plays for the whole mix, and then goes back to its own tempo over 16 to 64 beats, in place of a few beats before the end.
- Mixes come in softly. The next song rises slowly and the other one leaves as slowly, with the same level all through, over 32 beats where there is room and up to 64. It comes in as loud as the song that plays. The bass goes over in the last bar before the change, and not at once. The loop that gets shorter is now for loud songs, now and then.
- The 1 of the next song falls on the 1 of the song that plays, also when a cue lies a little beside it, and the kicks are laid on each other.
- One voice leaves before the other comes. D'JAI looks for a place where the next song is not sung yet, and when both are sung all the time it holds the middle of the new one back until the change.
- The match is that of the mix that is planned, and not only of the two songs. A tempo up to 3 % away counts in full, the keys count by how much of both melodies is heard together, and what is not known is left out in place of counting as half.
- Gold still starts at 90 %, and now also needs beats that are locked, a sure bar in both songs and no voices on top of each other. When a mix is not gold, the window says what it is short of.
- When D'JAI chooses the next song, it also looks at what could follow that one.

### Fixed

- On phones of Samsung with Android 17, D'JAI heard noise in place of most songs of CD quality: the FLAC decoder of the phone gives wrong samples when it is asked for floating point ones. So the tempos came out near 69, the energy and the match were no numbers, and the songs that it chose next were as good as random. D'JAI now asks for 16 bits and uses the decoders of Android. What it had worked out on those phones is thrown away once and worked out again. Your marks, cues, tempos and genres stay.
- For the same reason a song of CD quality could reach a USB DAC as noise with the app's own USB driver. The decoder of Android is used there too.
- The app could close when it ran out of memory while D'JAI read a whole song. The hidden players also keep less in memory.
- Dance songs with a bass between the beats were first read at two thirds of their tempo, such as 85 in place of 128. The tempo of the catalogue now also settles that, when the music bears it out. Silence no longer gets a tempo.
- A groove that was heard wrong kept songs of the same tempo from being mixed on the beat. It now counts only when several readings of the song agree, and only a full shuffle against a straight beat keeps two songs apart.
- Verses, choruses and intros were often named wrong. A chorus now ends where it ends, the lines before it are no longer taken for it, a verse whose drums step back stays a verse, and drums that come in during the intro are no drop. The parts come from the words, the energy and the harmony together, and a song that was heard whole is not named again from half of it. Songs are read again once.
- The kick could be measured on a note of the bass, which pulled two songs up to 30 ms apart that were together. It is now measured over many beats at once, and only used when it is clear.
- The key of a song is the same when D'JAI chooses it and when it mixes it.
- An intro without drums is mixed at the tempo of the rest of the song.
- The rhythm model on the NPU kept about 1 GB of memory after it was first prepared. It now gives it back.
- The clock, the lyrics, the cues and the saved position follow what is heard, also while a mix changes the tempo or a part loops. Before, they could be a few seconds ahead after a mix.
- The audio thread no longer asks for memory while it plays.
- Crossfades inside a loop keep their level.

## [1.7.0] - 2027-01-02

### Added

- D'JAI counts the bars over the whole song instead of guessing them from its last seconds, so the 2 is no longer taken for the 1 after a pickup, a break or a cut. It keeps every beat, and follows songs that speed up or slow down.
- The player says which part of the song is playing, what comes next and in how many bars, with a dot for each beat, in all six designs. Appearance has a switch for it.
- This is the 1: the D'JAI window counts the bar live, says how sure it is, and has a button to correct it. Your correction always wins, is never changed by a new analysis, and is in the backup.
- Licenses lists the models of the app, with what each one does, and the studies that D'JAI was built on.

### Changed

- A song that you put next by hand is analysed before any other, and interrupts the one being read.
- D'JAI now reads whole songs for everyone, on any network. Who had turned this off finds it on again; it can be turned off in the settings of D'JAI.
- When the 1 is not sure, D'JAI makes a soft mix, without the two basses at once and never a golden one.
- Cues, loops, parts and mixes all read the same beats.
- A release that is only a test is never offered as an update.

### Removed

- The backspin, or scratch. Songs that are far apart are left with an echo.

## [1.6.0] - 2027-01-01

### Added

- D'JAI sets the cues of every song by itself, as a DJ does when preparing a set: intro, before the drop, voice, first chorus, break, last chorus, mix out and outro, each on a bar. They follow a better reading of the song, and your own cues always stay and always lead.
- For each pair of songs D'JAI picks where the one is left and where the other is entered so that they fit: a quiet outro under an intro, or the end of the last chorus into the next drop or chorus. It weighs energy, the length of the outro and of the intro, tempo, genre and where each song is sung.
- The D'JAI window says which exit and which entry were chosen, and the cue that the coming mix leaves from is marked.

### Changed

- All six designs were drawn and gone over one by one, in light and dark, upright and on their side: one track for the parts of the song and the progress, a clearer play button, panes that can be read on light covers, long titles that move, and a picture for songs without a cover.
- Immersive keeps the lyrics above the controls while these are shown.
- The lyric styles are cleaner: Mist has a real fog, Echo leaves softer copies, Poster shows the words to come faintly, and letters are no longer cut at their edges.
- The spectrums have softer edges, and Flower is even all around.

### Fixed

- The line that is sung rests in the upper third of the lyrics, as it was meant to, so that the lines to come can be read. It stood too low in every design.
- A cue of yours that leaves a song more than 75 seconds before its end was not used, as the next song was started too late.

## [1.5.0] - 2027-01-01

### Added

- A live window of what D'JAI does: the way of mixing and the step that runs now in words, both songs with their volume, bass, filters, loops and cues, and what comes next. It is drawn from the same steps that the mixer runs. Before a mix it says why the song was chosen, and after it what the mix was.
- Eight ways of mixing: bass swap, filter out, slow opening, looped intro, tension and drop, echo out, backspin and stem swap. D'JAI picks one by tempo, key, energy, genre, cues and voices, and every filter starts and ends on a bar.
- Eight cues of your own for each song, A to H, with a name and a colour. They are set on the nearest beat, D'JAI proposes the first four, and mixes enter and leave songs at yours. They are in the backup.
- Loops of 4, 8 and 16 beats, half and twice as long, rolls while you hold, and jumps of 4, 16 and 32 beats that keep the beat.
- A countdown in bars to the next part of the song.
- Voices are kept apart: D'JAI reads in the lyrics where each song is sung and mixes where they do not sing at once. When a song has stems, its voice and bass are faded on their own.

### Changed

- A genre that is not sure counts less in the choice of the next song.
- While a set is climbing, two or seven steps up the Camelot wheel count as a lift.

## [1.4.0] - 2027-01-01

### Added

- A genre model that knows 400 styles, among them reggaeton, trap, dancehall, cumbia and salsa: Discogs-EffNet, 18 MB, downloaded from the D'JAI settings when you want it. It works without a connection. It is not for commercial use (CC BY-NC-SA 4.0).
- The genre picker shows the two likeliest genres first, and how sure D'JAI is. When it is not sure it says so with a question mark.
- The D'JAI settings show how often each network, and what was learned from your library, name the genres that you corrected.

### Changed

- The genre of a song is decided from all that is known of it: what the network hears, what was learned from your corrections, and the genre of the album in the catalogue as a hint. Your correction always wins.
- What is learned from your library is used only when it is right more often than the network alone, on songs that it did not learn from. Genres with few songs count as much as the others.
- Songs that were heard before take the better genre once D'JAI has learned more.

### Fixed

- A genre that was only guessed from the tempo was kept as if it were known, and the genre model never listened to that song.
- The genre that Deezer gives is that of the album, and it was taken as true for each of its songs.
- Keeping what was heard of one song wrote a file of up to 8 MB anew each time. Now only the song is added.

## [1.3.0] - 2027-01-01

### Added

- Four designs, each with a player of its own: Cards, with each part in a round card; Glass, with one pane over the blurred cover; Immersive, with the cover or the lyrics on the whole screen and controls that leave after a moment; and Compact, with the lyrics and the queue always in view. The top edge, light and dark, landscape and tablets work in all of them. With a screen reader the controls of Immersive stay.
- Five lyric styles: Poster, Wave, Cascade, Echo and 3D.
- Ten spectrums: Ring, Mountains, Particles, Ribbon, Tunnel, Waterfall, Needles, Mirror, Constellation and Liquid.
- The line that sings is larger, from 32 to 44 sp by the width of the screen, and it can be made Large or Huge.
- Three dots count down the long waits between lines.
- The styles of the lyrics and of the spectrum are chosen from small pictures of what they do. Only the chosen one moves.

### Changed

- The seven lyric styles are drawn again, letter by letter or word by word. The lyrics only say when a line starts, so the time of each word is an estimate from its syllables and may not match the voice exactly.
- Lines that are not sung are easier to read, and the list fades softly at its top and foot.

## [1.2.8] - 2027-01-01

### Added

- Every stem model is listed with what can be done with it on this phone: use it, download it, delete it, or why it does not run here. Before, the downloads showed only while no model was installed.
- A model can be picked for one song, and a song can be separated again with another model. The stems that it has stay until the new ones are ready.
- The edge-to-edge cover works in the square player too. It is one switch for the whole app and it is on, so the square player changes when you update, unless you had turned it off.

### Changed

- Separating works whenever the phone is plugged in, at any charge, also when the phone protects its battery and does not charge. The stems sheet follows the cable while it is open.
- The settings open with seven groups instead of one long list. Nothing was taken out. Appearance shows the designs as drawings, and the image effects, the frame rate and the car screen have a page of their own.
- Both designs share one set of corners, and the small labels are larger. The tools of the square player share its width evenly.
- The blurred backdrop of the players is made once for each song, and not blurred again for every frame, and the glass buttons over it no longer blur either.
- The lyrics, the playing bars and the D'JAI mark ask for no frames while the music is paused, and they stand still when the phone is set to remove animations.

### Removed

- The unused color themes Glass, Analog and Gold.

## [1.2.7] - 2027-01-01

### Changed

- The stems are mixed onto the song itself instead of replacing it. With every stem at 100% the song is heard exactly as it is, and with a stem muted only that stem is taken out, so the rest keeps its full quality, also above 44.1 kHz. The place of the stems is checked against the sound to the sample; where it cannot be found, the mix is made of the stems alone, as before.
- The mix of the stems turns on and off with a short fade, no longer lowers the loudest peaks of a song that is within full scale, and reads only the stems that it changes.
- Stems are kept rounded to the nearest 16-bit step instead of cut off, which halves their error. Stems made before stay valid.
- Separating spends less time and memory between runs of the network: the spectrums are turned in strips, and the networks' inputs and outputs are made once for each song instead of once for each chunk. The stems are the same to the sample.
- MyTidal Visual draws its background and its lyrics once and not for every frame, and rests while the music is paused. Nothing of it runs any more while no car shows it.

### Fixed

- MyTidal Visual stayed without the song, its lyrics and the spectrum when it was opened before the player had started. It now starts the player itself, finds it whenever it starts, and its play button takes up the songs heard last.
- A song that was cancelled while its network was being built kept the network, with up to gigabytes of memory, until the app was closed.
- A separation that the low battery stopped went on reading the song to its end, and one that failed left its unfinished files behind.
- An app that was closed while it built a graph for the NPU lost the NPU until the next update: it now takes two such times.
- The graphs kept for the NPU are built again when the model or the runtime changes, instead of going on with the old one.
- The genre model tried the GPU again after the GPU had taken the app down.

## [1.2.6] - 2026-12-05

### Added

- MyTidal Visual has two views and the controls of the music: the buttons of its strip go back, play or pause, and forward, and the last one changes between the controls (the cover, the song and how far it has played) and the visualizer (the lyric that sings now and the spectrum).

### Fixed

- A song started over when the app left the screen: the picture that the app put on the cover for a car and for the notification made the player prepare the song again. The cover is no longer touched; the lyrics and the spectrum are drawn only on the MyTidal Visual screen of the car, which does not touch the player.

## [1.2.5] - 2026-12-05

### Added

- MyTidal Visual: a screen of the car that the app draws itself, as navigation apps such as Waze do with their map. It shows the cover, the song, the lyric that sings now between the lines around it, and the bars of the spectrum, redrawn about thirty times a second. It appears in the car as its own app, "MyTidal Visual", where the car (Android Auto, or a box such as ZLink) allows navigation apps; its Style button changes between the cover, the lyrics, and the lyrics with the spectrum. A media screen of a car cannot draw, which is why the cover has to carry the picture there.

### Fixed

- The app showed no icon in the cars' lists: the music service had an icon of its own that is drawn as a vector, which several hosts cannot. It has the app's icon now.
- A host that Android does not call trusted (ZLink and the like) was refused, and the car showed the app as "open on the phone". Whoever asks to browse is let in.
- The picture on the cover of a media screen now takes the place of the cover (the address of the plain cover is taken out while it is in), so that a host that prefers the address does not show the plain cover.

## [1.2.4] - 2026-12-05

### Added

- Share: the player has a Share button (in its menu, on its top bar and with its tools). It opens a sheet with three ways: the link of the song (copied), the link with another app, or a story, which opens the choice of the design to share.
- Spatial audio shows in the player: the icon joins the quality badge in one pill (and the quality line of the rounded player) while the upmix is on.
- Stems wait at low battery: at 30% or less, and not charging, no new song is separated (a separation under way stops). Stems has a choice for the level: 20, 30, 40, 50 or never. Songs that are already separated play as always.
- The notification and the lock screen show the same picture as a car (the lyrics and the spectrum on the cover) while the screen is on and the app is not in front.

### Changed

- Settings are in groups that follow what they do: Account, Playback, Sound, TIDAL quality and network, Appearance, Storage and downloads, Listening, Data and About. The Experimental group is gone: each of its settings is with its kind.
- Closing the app from the recent apps stops the music, removes the notification and ends the service, whatever was playing.

## [1.2.3] - 2026-12-05

### Added

- Car screen: while a car is connected, the cover that it shows carries the line of the lyrics that sings now between the lines around it, and the spectrum as bars below, redrawn a few times a second. Look has three choices: lyrics and spectrum, lyrics only (it changes only with each line), or the cover as it is. The phone's notification shows the same picture while the car is connected.
- Run in the background: Look and the first page ask Android to leave the app out of its battery limits, so that a car, or the phone while it is locked, can start and change songs. Without it Android 12 and later may refuse to start the music while the app is closed.

### Changed

- The apps of a car (Android Auto, and the media apps of cars that run Android) may connect to the player even where Android does not call them trusted.

## [1.2.2] - 2026-12-05

### Added

- Stems: the models are no longer something to find and install by hand. The Stems sheet offers to download Spleeter, Open-Unmix or SCNet (with the size of each) from this project's `models-1` release, resumes a cut download, and keeps a file only when its size and SHA-256 are the ones that the app expects. Installing a file of your own still works.

## [1.2.1] - 2026-12-03

### Changed

- The app is now a release build: it is shrunk and signed with its own key, and weighs about 97 MB instead of 120 MB. This version is not signed with the old test key, so it does not install over 1.2.0: uninstall that one first (back up from Settings if you want to keep your data).

## [1.2.0] - 2026-12-03

### Added

- The app updates itself: it downloads the new version from its release on GitHub (resuming a cut download), checks its size, its SHA-256 and that it is signed with the same key, and hands it to Android to install. No browser, no file to find. Android asks once to allow MyTidal to install apps. Settings, "Fetch updates on Wi-Fi", has the new version ready in the background and tells you.

## [1.1.7] - 2026-12-03

### Added

- Share to story: eight more layouts (Halftone, Equaliser, Cassette, Museum, Film, Neon, Mosaic and Ticket). The Max sheet no longer carries a caption.

### Changed

- Rewind, TIDAL view: it now reads the listening history that TIDAL keeps for the account ("My Most Listened", the top songs of each month of the year), and tells the year month by month, then your most listened artists and songs. An account with no history yet still gets the songs saved in the year.

## [1.1.6] - 2026-12-02

### Fixed

- Rewind (TIDAL view) read only the first page of saved songs, about 95, so it showed a few weeks of the year. It now reads them all, as the saved songs list does.

## [1.1.5] - 2026-12-02

### Added

- Rewind 2026 (Settings, and a card on the home screen from November): your year in music as eight cards to share, with your top artist, songs, minutes, the hours you listen at and how much of it was lossless. Two views: MyTidal (what you played in the app) and TIDAL (the songs you saved on your account, because TIDAL does not tell apps what was played).
- Share to story: seven new layouts (Vinyl, Polaroid, Receipt, Max sheet, Type, Player and Ripple). Every card now tells the best quality that TIDAL has for the song, not the one that plays now: Max in gold and HiFi in cyan, also when the song is heard in AAC.

## [1.1.4] - 2026-12-02

### Added

- Android Auto and other cars: a Shuffle entry at the top of every list of songs (saved, downloads, playlists, albums, artists, songs with stems), D'JAI Smart Flow at the top of Recent, followed Artists and Songs with stems in the Library, and searches that group songs, albums, artists and playlists under their titles.
- A song chosen in the car now queues the rest of its list and starts there, and playback resumes with the songs played last when the car starts.
- Songs show their length and a mark when they are kept on the device or are explicit; a Similar songs button and a D'JAI button that says when it is mixing.

## [1.1.3] - 2026-11-30

### Added

- Tap the cover with two fingers to see the audio animation in its place, again for the animation over the cover, and again for the cover alone. A tap with one finger changes the animation.
- "Edge-to-edge cover" (Settings, Appearance, Rounded design): off, the top stays black behind the notifications and the cover is a square centred under it, as in the classic design.
- Audio animations draw as fast as the screen shows (up to its maximum), with a choice of frame rate under Settings, Appearance.
- Download in the player's menu (Rounded design), and Spatial audio in every song's menu.

### Changed

- "Spatial sound" is now called Spatial audio.

### Fixed

- The audio animation on the cover stuttered: it now draws outside the blurred backdrop, and rests while paused. The other analyzers use less too.
- Shuffle played long lists such as the saved tracks in their own order after the first song.

## [1.1.2] - 2026-11-30

### Changed

- ONNX Runtime threads no longer spin while they wait, and the NPU runs in its sustained mode. On a Galaxy Tab A9 separation was 5 to 9 % faster; on a Galaxy S24 Ultra time was unchanged and no energy was saved.
- While the phone is hot or stems are being separated, the interface drops its blur and draws animations at fewer frames.

### Added

- "Keep the phone cool" (Settings, Stems), off by default: separation rests between chunks as the phone heats up.
- A benchmark of stem separation on a real phone: time, energy, memory, temperature and quality (tools/bench).

## [1.1.1] - 2026-11-25

### Added

- Stems: separate a song into vocals, drums, bass and other on the phone, with SCNet (the cleanest, on phones with 7 GB of memory or more), Spleeter, Open-Unmix or both. A switch turns the stems on for every song that has them: the app's own player plays your mix, with a fader, mute and solo for each stem and a Reset button, in both designs. Settings has a Stems page with the options and the songs that have stems.
- Faster SCNet (8-bit), an option: about a third quicker, a little less clean.
- Spatial sound: stereo upmixed to 5.1 or 7.1 for headphones and speakers, with four modes and a view of where the instruments come from.
- The Rounded design, with light, dark and system modes; halftone, dither and pixel effects; a video player with a quality selector; the buffered part on the seek bar and a page of the songs in the cache.
- A live monitor of the phone for development (tools/monitor).

### Changed

- Stem separation runs while the song is still being read, and its transforms do half the work.

### Fixed

- SCNet no longer runs on phones with less than 7 GB of memory, where the app ran out of memory.
- Voice stems no longer crack: stems are kept with headroom and drum hits stay out of the voice.

## [1.0.2] - 2026-11-19

### Fixed

- Liked songs: the list stopped at the first page that held fewer than 100 songs (about 95 for some accounts) and left the rest out. It now reads on until TIDAL's own total is reached, and the "load more" button follows the same total.
- Mix countdown: the time over the cover kept counting down while the music was paused, and during a mix it ran on its own clock. It now follows the decks: it stops and dims while paused or waiting for data, and during a mix it counts from the mixer's own progress.

## [1.0.1] - 2026-11-19

### Added

- Peak hold, a new spectrum style: the blocks of the analyzer, with a red block on each frequency at the highest level that it reached in the last 3 seconds. The red block drops when that peak is older than the window.

## [1.0.0] - 2026-11-19

### Changed

- The app is now MyTidal under the application ID `io.github.lnrdo.mytidal`, and the Kotlin package is `io.github.lnrdo.mytidal`. Debug builds no longer have their own `.debug` ID. It installs as a new app next to older builds: export a backup from Settings first if you want your library, and restore it in the new app. It has a new icon.

### Added

- Hardware per device: on first run D'JAI reads the chip, memory, GPU and audio features, classes the device (high, medium or basic), checks whether its NPU can run the bundled models (Qualcomm Hexagon v68 and later on Android 12 or later) and sets the neural rhythm model, workers and songs ahead to what suits it. A new About > Hardware page shows each part, and "Use the recommended settings" applies them again. The processor load overlay is now off by default.
- Genres: D'JAI now names 29 genres (pop, disco, funk, soul, R&B, hip-hop, trap, reggaeton, latin, salsa and bachata, reggae, dancehall, afrobeats, house, techno, trance, EDM, drum and bass, dubstep, rock, indie, punk, metal, jazz, blues, country, folk, classical, ambient), each in one of 11 families that decide how well two songs follow each other. Tap the style in the D'JAI sheet to say what genre a song is: it is kept, wins over the model, and teaches a classifier that learns the genres of your library from YAMNet's embedding of each song (including those that YAMNet has no name for, such as reggaeton). The Mixes tab builds a mix for each genre.
- Genre with AI: a small neural network (YAMNet, from Google, Apache 2.0) listens to each song that D'JAI prepares and names its style family (house and techno, drum and bass, hip-hop, latin, pop, rock, soul, chill). It runs on the phone in about a second per song, never replaces a genre that Deezer gave, and is used to keep sets in one style. Switch: D'JAI settings, Analysis. The D'JAI sheet shows the style of the song that plays and of the next one, and the part of the song that plays now.
- The player's seek line shows the phases of the song (chorus, drop and peak tall and bright, build-ups in between, verses, bridges, breaks, intro and outro low and faint) instead of pins, and lights the one that plays.
- D'JAI has its own sheet: the D'JAI button on the player now opens a popup with the on/off switch, the match and time of the next mix, where the rhythm model runs, the picture of the transition and the tempo question, so the player stays clean. The D'JAI settings page is regrouped into five sections (D'JAI, Mixing, Song choice, Analysis, Library and data), and the loop roll and the echo wash are removed.
- Neural rhythm model: Beat This! (small0, MIT licence) reads each song that D'JAI prepares and finds its beats, bars and tempo. On the Galaxy S24 Ultra it runs on the Hexagon NPU at 70 ms per 10 s of music (2.4 times the CPU); the first start builds the NPU graph once (about 2 minutes) and keeps it. You confirm or correct its tempo on the player (Right, Half, Double or Tap), your answers train a calibration on the phone, and it is exported and imported as a JSON file. The D'JAI button shows a square: white on the CPU, blue on the GPU, gold on the NPU. An accelerator that crashes while its graph is built is not tried again.
- The D'JAI page shows the processors of the device under Speed: the CPU (chip, cores and clusters) with what D'JAI takes of it now and how many songs it is reading, the GPU (from its driver) and the NPU (from the model of the chip). The GPU and NPU switches stay off, with the reason: nothing in the analysis runs faster there.
- A countdown on the cover, in the lower right corner, for the last minute before a D'JAI transition, and while it runs.
- D'JAI reads songs at full speed: the hidden players that listen ahead and prepare songs no longer play silence at 4 or 8 times the speed of the music. A sink of their own takes the decoded audio as fast as the phone decodes it (measured on a Galaxy S24 Ultra: a 3-minute song in 3.5 s instead of 46 s, the same tempo found). Several songs are prepared at once on separate cores (1 to 3): three take about as long as one. Both are on the D'JAI page under Speed.
- D'JAI across genres: songs at twice or half the tempo of each other (hip-hop at 86 into drum and bass at 172, 64 into 128) are now mixed on the beat at half or double time. Each song gets a family of style (house and techno, drum and bass, hip-hop and R&B, latin and Caribbean, pop, rock, soul and disco, chill), from Deezer's album genres when online data is set to Deezer, or guessed from the sound in clear cases. The family counts in the choice of the next song, a jump between styles gets the short blend, and the Mixes tab has a mix for each style.
- Better cue points: the start and the end of the sound are found, so D'JAI no longer mixes into the silence at the end of a file or starts the next song in its silence. A fade at the end is now an outro. Soft transitions (between songs that cannot be beat-matched) now fall on a phrase of the outgoing song, with the next song's downbeat landing on it.
- Tone Lab: the Studio bus has voices. Original leaves it as it is, and More space (a deep hall), Ambience (a room around the music) and Wide soundstage (the image opens, the bass stays centred) each open their own settings panel. A live compression curve (threshold, knee, ratio, angle of the slope and a moving point for the level and the reduction) shows while the glue is on.
- Appearance page in Settings with three choices. App themes: the original square Dark, Glass (blurred colour and frosted panels), Analog (black steel, green glow, technical type) and Gold (black and gold with a serif title). Seven lyric styles, bigger than before: Classic, Mist (lines come out of the mist and vanish into it), Typewriter (each line is written as it is sung), Karaoke, Word by word, Glow and Focus. Six spectrum styles, all in the one accent colour: Blocks, Bars, Wave, Oscilloscope, Flower and Dots. A tap on the full-screen spectrum goes to the next style.
- When you skip or jump to another song, D'JAI checks the whole queue again (up to 30 songs) against the new song and moves the one that mixes clearly better to the next place. A song that you put next yourself is not moved. Switch on the D'JAI page.
- Beat mixes first, soft blends last: D'JAI ranks the songs of the queue by how they mix, songs that can be mixed on the beat first and from the best match down, and songs that only blend softly at the end. Switch on the D'JAI page.
- D'JAI finds the drop, breaks and outro of the songs it hears and keeps them. In the next mix it starts the blend at the outro of the song that ends and enters the song that follows so that its drop lands on the swap.
- D'JAI finds the verses, choruses and bridge of a song from its timed lyrics when it has them: the lines that come back are the chorus. It is more reliable than listening for it, and the music still gives the peak, drops and outro.
- When TIDAL (or Deezer) gives the tempo of a song, D'JAI uses it to choose between a tempo and its double or half, and confirms it by listening. A tempo that the music does not support is not taken.
- A Mixes tab, with playlists that D'JAI builds from the songs it has analysed, in an order that gives good transitions: a journey from calm to intense, mixes by energy, by tempo and by key.
- A change of song by hand (skip, jump, a new queue) or a move inside the song makes D'JAI start again for the song that plays, also in the tail of a mix. Adding songs to the queue no longer cancels the transition that is prepared.
- A song chosen in a search plays alone. With Autoplay on, songs like it (its artist and genre) follow; with Autoplay off nothing is queued.
- A song is added to the queue once: a second swipe or menu action does not add it again, and Play next moves a song that is queued already.
- Android Auto: the app shows as a spectrum mark, its library is four tabs with icons (recently played, saved songs, playlists, and a library with albums and downloads), albums and playlists show as a grid, search is offered, and the player has buttons to save the song, shuffle, repeat and turn D'JAI on or off. The phone's media controls get the same buttons.
- D'JAI cues the next song as a DJ does: it parks it just before its entry and starts it right before the mix. Before, the next song ran on silently from its preparation, so the mix could enter it at a random place off the beat and time the next mix too early. The incoming song also stays at the matched tempo while the outgoing one can still be heard.
- D'JAI follows the kick of a song to settle its tempo, so that busy hats and snares no longer make a song read at double, or at three to two. Tempos that were kept before are read again.
- D'JAI keeps the match that it saw when it chose the next song: songs known only by a guess no longer pass for songs that were listened to, the mix reads the same song as the choice did, a mix that has to be soft keeps its match, and a mix whose match turns out low is given a better song from the queue when there is time.
- The tempo that D'JAI shows, in song lists and in its strip, blinks at its own beats per minute on the real clock, whatever the animation speed of the system, and in the strip on the beats that are heard, so that two songs that do not agree can be seen to disagree. A switch on the D'JAI page turns it off. Keys show with their note in musical notation after the Camelot code, for example 8A Am.
- D'JAI now finds the verses, choruses, bridge and most intense part of songs with a sung structure, by the harmony that comes back, and not only the drops and breaks of dance music. The cue points of earlier versions are found again when a song is heard or analyzed.
- A D'JAI page in Settings with all of its options: the automix, filter sweeps, loop roll, cue points, echo wash, matching grooves, shaping the set, the match below which the next song is changed, how many songs are listened to ahead, the online source for tempo and key, and a button to forget what it learned.
- Song lists mark the songs that D'JAI has kept with a G, and can show their tempo, key and energy under the name.
- When two songs do not match, D'JAI washes the song that leaves out with an echo that rings under the new one, in place of a plain crossfade.
- D'JAI reads the groove of each song, straight or swung. It does not lock a straight song on a swung one, and a close pair gets a shorter blend.
- D'JAI keeps the shape of the set: after a run of loud songs, or of quiet ones, it prefers a next song that breaks the run, as long as that song goes well with the one that plays.
- An "Analyze for D'JAI" button in the menu of a song (long press or the three dots) reads the whole song at four times its speed, without playing it, and keeps its tempo, key, energy and cue points. A song that was analyzed is not read again.
- The cue points that D'JAI found in a song are shown as small pins above the seek line of the player. A drop is marked in white, the others fainter.
- D'JAI listens to the songs ahead at eight times the speed, to twelve songs instead of six, and starts at once after a song is changed by hand.
- D'JAI rolls a loop over the last two beats before the swap when both songs are loud, and the song comes back in time. A switch, D'JAI effects, turns the roll and the cue points off.

## [0.8.0] - 2026-11-12

### Added

- D'JAI, an automix: it listens to the songs ahead and mixes into the next one on the beat, matching tempo, key and energy, with a bass swap and a filter sweep. When the next song matches by less than 70 percent it picks a better one from the queue. Albums play as released.
- Crossfade between songs, from 0 to 12 seconds, without D'JAI.
- Tone Lab, for the sound: studio glue in seven flavors (also on the centre and the sides apart), console and tube saturation, four kinds of tape, air, a soft clip, and vinyl with its condition and speed. A switch compares with the original at the same loudness.
- A signal path sheet, opened from the quality badge, and a full-screen spectrum analyzer in portrait and landscape. In landscape it shows the artwork.
- An adjustable audio cache for the songs that were listened to, with its size, its use and a button to clear it. D'JAI remembers what it learned about songs between sessions.
- Online song data: D'JAI can take the tempo and the key from TIDAL, and the tempo from Deezer, so that it can pick a better next song sooner.
- A switch that colours the player and the spectrum with the main colour of the cover.
- Twelve layouts for sharing a song to an Instagram story, three of them with the release date and the credits.
- Swipe a song to the right to play it next, to the left to add it to the queue, and press it for the menu. The sleep timer fades out over twelve seconds. A press on the artwork shows the credits.
- A layout for tablets and wide screens, and a report of the last crash that can be shared.

### Changed

- The update check ignores test versions, such as 0.7.1-rc1, so only a published release is offered.
- When TIDAL stops accepting the app, a listener who is signed in sees that message at once and stays signed in, in place of a message about an expired session.
- A new look: square corners, a dark monochrome theme, the DM Sans font and a player that is driven by gestures. The app is now called MyTidal.
- The player in landscape keeps its text and controls under the top bar and scrolls when the D'JAI strip is open.
- The page title is left out in landscape, to leave room for the list.

### Fixed

- The app no longer crashes on Settings and on the library on phones that report no locale, such as some that run Android apps through HarmonyOS.

### Removed

- Adding audio files from the device. Downloads from TIDAL stay.

## [0.7.0] - 2026-11-08

### Added

- A finished download is one tagged audio file in the Music/OpenTune folder, with title, artist, album, track number and cover, and any file manager or music player can open it. Settings shows the folder.
- A page after the first screen asks for the permissions that the version of Android needs: notifications on Android 13 and later, and storage on Android 9 and older.

### Changed

- Downloads from earlier versions move into the folder once, in the background. A download that cannot move keeps playing as before.
- A download whose file was removed elsewhere is a stream again.
- A folder scan leaves the files of downloads out, so a track does not appear twice.

### Removed

- Export audio file, because the download is the file.

## [0.6.4] - 2026-11-07

### Changed

- OpenTune is licensed under Apache-2.0 and no longer under GPL-3.0-or-later. Releases up to 0.6.3 stay under the GPL for those who have them.
- Signing in opens the browser at once, without a sheet in between. A bar shows while the app completes the sign-in, and a failure appears as a message.
- The first screen reads "Unofficial open source music player for TIDAL with local playback", and its note puts each sentence on its own line.
- The card and the account row read "Sign in to stream, download and manage your TIDAL library". Privacy reads "No ads, analytics or tracking. Streaming is provided by TIDAL."
- The version row has the title Version and the number below it.
- A line of text that holds one sentence has no full stop. Text with several sentences keeps its full stops.
- The empty list of On device sits in the middle of the free space.

## [0.6.3] - 2026-11-07

### Changed

- The card and the account row read "Connect TIDAL" with "Sign in to use TIDAL features and settings."
- Light comes before Dark in the theme picker.
- The equalizer has a Custom entry that keeps the bands that you set. Its preset field is inactive while the equalizer is off, and its list shows four entries at a time and opens below the field.
- The information button of the listening statistics sits on the line of the title, and a change of period no longer flashes a loading indicator.
- About starts with Check for updates, and the version has no description. The title of an empty list is centred.

## [0.6.2] - 2026-11-07

### Added

- Check for updates, under About, looks for a newer release when the app opens and shows a dialog when there is one. A switch turns it off.
- The theme picker shows the swiped theme in the whole app at once. Use keeps it, and closing the picker brings back the saved theme.
- Listening statistics has an information button that explains when a track counts as played.

### Changed

- Licenses lists OpenTune and each component with its licence, and a row opens the licence text. The notices carry no other text.
- The first screen, the sign-in sheet, the empty list of On device, the account row, the About text and the explanations of Avoid repeats and Clear listening history have new wording. The sign-in sheet no longer carries the password sentence.
- Avoid repeats names its list Avoided tracks, and the action on a track is Allow.
- The text of the statistics states the real rule: a track counts after half its length or 4 minutes, whichever comes first, and never before 30 seconds. The selected period is a filled segment.
- Add files and Add folder fit narrow screens.

## [0.6.1] - 2026-11-07

### Added

- Avoid repeats has its own page. It lists the excluded tracks with the time of their last play and the time that remains, and Include lets a track play again at once.
- Experimental has two download options. Download saved tracks downloads a track when it is saved with the heart button. Download played tracks downloads each track that counts as played and asks for confirmation. Turning one on turns the other off.
- Listening statistics has its own page, and the period is chosen with a segmented button.
- The equalizer chooses its preset from a list that shows the current preset.

### Changed

- Without an account, On device is the only place, with its text filter and no navigation bar. Settings that only apply to TIDAL appear once an account is connected.
- Experimental is a section of the Settings list and no longer a collapsed row.
- The licences open as a list with one page for each document, in place of a dialog with seven tabs.
- New installs follow the theme of the device. Audiophile Gold is named Gold, and the themes no longer carry descriptions.
- The About section names OpenTune as an unofficial open source Android music player for TIDAL, for every version.
- Offline mode is switched off when the account is disconnected.

### Removed

- Keep saved tracks offline, which became Download saved tracks. A saved track is downloaded when it is saved, and tracks that were saved earlier are no longer downloaded in the background.
- The Audio output list, which only repeated what Android reports.

## [0.6.0] - 2026-11-07

### Added

- Local files are known by their document, so a file that you add by hand and that a folder holds is one track. A file is read again when it changes.
- Local files show their bit depth, sample rate and bitrate, carry a Local mark and have a details sheet with their location, folder and size. A file without a picture takes the cover of its folder, or a coloured tile with a note.
- On device sorts by date added, title, artist or album, and filters by text. Downloads and Local files have their own filters.
- The queue shows artwork, reorders by dragging a row and removes a track with a swipe. A swipe on the mini player stops playback.
- Playlists of the account and playlists made on the device share one list in Library. A playlist page has Add songs, which searches TIDAL and the local files and adds tracks without leaving the page. A new playlist is created on the account or on the device.
- Avoid repeats puts recently played tracks last in shuffle and leaves them out of radio and autoplay.
- A visualizer shows the spectrum of the music over the artwork in the player, on Android 11 and later.
- Download over mobile data, with a confirmation before it turns on.
- A download notification shows its progress and has a Cancel button.

### Changed

- Shuffle reorders the queue itself. The queue shows what plays next, and play next and reordering work while shuffle is on. Turning shuffle off restores the earlier order.
- Settings put the equalizer, ListenBrainz, the visualizer and bit-perfect USB output under Experimental, which is hidden until opened. Switches respond to a tap anywhere on their row. The wording of the settings is shorter.
- The theme picker fits on one screen, and the licence texts open in a dialog with one row of tabs.
- Biographies keep their paragraphs.
- A local file that cannot be read gives a clear message, and a folder scan that fails keeps what it found before.
- Track radio is named Play similar music.
- The Settings icon is a gear. Opening an album or an artist from the player works when Settings is open behind it.
- Downloads use the mobile data setting in place of Wi-Fi only.

### Fixed

- A folder on a memory card that was not available at the time of a scan no longer empties the library of its files.
- The licence texts open without a delay.

## [0.5.0] - 2026-11-02

### Added

- A welcome screen on the first launch. Sign in to TIDAL, or use local music only. Without an account the app offers On device and Search.
- On device replaces Downloads. It holds the tracks downloaded from TIDAL, audio files, folders and playlists made on the device, with filters for each.
- Folders on the device. Add a folder with the system folder picker and OpenTune scans it, reads its subfolders and keeps it up to date.
- Twelve themes: Dark, Light, Obsidian, Audiophile Gold, Cyberpunk, Neon, Ocean, Ember, Forest, Paper, Sky and Rose, and a choice that follows the device. Each has its own colours, corner shapes and type. The theme picker previews each theme with the real interface.
- The player title opens the album, and the artist name opens the artist page.
- Autoplay keeps similar music playing when the queue ends. It is on by default and can be turned off under Settings.
- Save playlists from other people, such as editorial playlists, from the playlist page.
- Space Grotesk and JetBrains Mono join the bundled fonts, with their licences.

### Changed

- The player keeps its controls at the bottom of the screen on every screen height and display size. The actions below the transport controls are equal columns with captions, so longer translations shorten a caption and never move a button.
- Playback buffers up to 90 seconds ahead. Lossless tracks used to run down to an empty buffer between loads, which paused the music after a short hiccup. A silent connection now fails after 12 seconds, loads retry for longer, and playback resumes by itself when the network returns.
- Covers that fail to load are requested again after a pause and when the network returns.
- Only the progress views redraw while a track plays. The rest of the screen no longer updates twice a second, which keeps scrolling and navigation smooth during playback.
- Settings are grouped into Account, Playback, Offline and downloads, Appearance, Listening, Data and Advanced. Bit-perfect USB output moved to Advanced. Scrobbling is named ListenBrainz.
- The wording of settings, messages and errors is revised.
- Home replaces Listen in the navigation.
- The theme setting is a single choice. Existing settings and backups map to the closest theme.

## [0.4.0] - 2026-11-01

### Added

- Playlist folders: Library shows your TIDAL folders and the playlists inside them. Create, rename and delete folders, and move a playlist into a folder with its folder button. Deleting a folder moves its playlists to the top level first.
- Translation support. All text in the interface, the widget, the notifications and the error messages comes from string resources, and the system language settings list every language that has translations. [docs/translating.md](docs/translating.md) explains how to add a language. Only English ships so far.
- TIDAL pages, such as Home and Explore, now ask TIDAL for text in the language of the device.
- Checks for translation: a script rejects text that is written in code, and a device test runs the main screens in a pseudo-language to show that no text is left untranslated.

### Fixed

- Missing fields from TIDAL no longer appear as the word "null" in lists.
- The button row at the bottom of the player wraps onto a second line when the labels do not fit, instead of squeezing them. This affects small screens and longer text.

### Changed

- The ATMOS badge is gone. TIDAL sends this client the stereo mix of every track that also has an Atmos mix, so OpenTune cannot play Atmos. The limit is listed in the usage guide.

## [0.3.0] - 2026-11-01

OpenTune now has its own application ID, `io.github.yyan115.opentune`. It installs next to the earlier prerelease builds and does not update them. Downloads and the TIDAL session from those builds do not carry over, so export any downloads you want to keep before you uninstall.

### Added

- Synced lyrics in the player. The current line is highlighted and centred, and a tap on a line seeks to it. Lyrics are kept on the device after the first load.
- Personal sections on Listen from TIDAL: your mixes, radio stations, albums based on what you played, new releases and editors' playlists. Pull down to refresh.
- Explore in Search: genres, moods, decades and the Hi-Res page. Recent searches stay on the device.
- Search shows a top result and has tabs for tracks, albums, artists, playlists and videos.
- Artist pages with biography, popular tracks, albums, singles, playlists, videos and related artists. Follow artists and play artist radio.
- Album pages with TIDAL's review, quality badges and full credits. Mix pages for your daily mixes.
- Track radio and track credits in the track menu.
- Library lists followed artists and can filter and sort saved tracks and albums. Shuffle plays all filtered tracks.
- Sleep timer in the player: 15 to 90 minutes, or the end of the current track.
- Volume normalization from TIDAL's ReplayGain values, by track or by album. It is off by default.
- Equalizer with presets, using the equalizer that Android provides.
- Audio output information in Settings, showing where music plays and which sample rates the output accepts.
- Bit-perfect output to a USB DAC on Android 14 and later. It is off by default.
- Listening history on the device, with a statistics view for top tracks and artists.
- Optional scrobbling to ListenBrainz or a compatible server. It is off by default and queues listens while the server is out of reach.
- Music videos from artist pages and search, with picture-in-picture.
- Back up and restore for settings, device playlists and listening history.
- Keep saved tracks offline: downloads your saved TIDAL tracks in the background.
- Move tracks up and down in your playlists, on the device and in TIDAL.
- Mixes in Library, "Playing from" in the player and saving the queue as a playlist.
- Browsing for cars and Bluetooth devices, including Android Auto, and voice requests such as "play Nujabes".
- A home screen widget with the current track and playback buttons.

### Changed

- Sign in through the browser only. The device-code option, the pasted-link option and the client override setting were removed.
- OpenTune no longer appears in the Android share sheet.
- Releases are built, signed and published by a GitHub Actions workflow with a build provenance attestation. They use a new signing key, listed in the README.

## [0.2.0] - 2026-10-31

Published under the application ID `io.github.yyan115.undertow`.

### Added

- Gallery design across the whole app, with serif headings, custom icons and a floating player.
- Seven color themes, each with light, dark and system appearance.
- Source details in the player showing codec, bit depth and sample rate.

### Changed

- Renamed the app to OpenTune.

## [0.1.1] - 2026-10-30

### Added

- Browser sign-in that returns to the app automatically.

### Changed

- Lossless quality settings reject lossy responses.
- New installs default to lossless quality on Wi-Fi and mobile data.

## [0.1.0] - 2026-10-30

### Added

- TIDAL search, collection browsing and full-track lossless playback.
- Downloads that play without an account.
- Export of downloads as tagged FLAC files without re-encoding.
- Local audio import, device and TIDAL playlists, queue editing, shuffle and repeat.
- Background playback with notification, lock screen and Bluetooth controls.
