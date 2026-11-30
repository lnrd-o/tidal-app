package io.github.lnrdo.mytidal

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lnrdo.mytidal.core.stems.ScnetSeparator
import io.github.lnrdo.mytidal.core.stems.StageClock
import io.github.lnrdo.mytidal.core.stems.Stem
import io.github.lnrdo.mytidal.core.stems.StemSeparator
import io.github.lnrdo.mytidal.core.stems.StemSink
import io.github.lnrdo.mytidal.playback.dj.neural.Accelerator
import io.github.lnrdo.mytidal.stems.SongCapture
import io.github.lnrdo.mytidal.stems.SongPcm
import io.github.lnrdo.mytidal.stems.StemModel
import io.github.lnrdo.mytidal.stems.StemNetworks
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone's side of the stem separation benchmark (tools/bench/run_bench.py drives it). Everything lives in files/bench/:
 *
 *  - action=capture, query=…, name=…, [trackId=…]: finds a song on TIDAL (the one with trackId, when given) and keeps its audio as files/bench/in/NAME.wav,
 *    with NAME.json beside it (the track, the quality streamed, the length), so that every phone of a study separates the same audio.
 *  - action=separate, name=…, model=scnet|spleeter|openunmix|both, npu=true|false, fast=true|false, threads=N: separates in/NAME.wav once and writes
 *    out/{stem}_{channel}.f32 (32-bit floats, as the separation gives them) and out/result.json (time of each stage, peak resident memory).
 *
 * Energy is measured here, in the app, with Android's own battery readings (BatteryManager's current and the battery's voltage), twice a second: the same way
 * on every phone, also where adb may not read the current. First for "idle" seconds before the work, then during it; the result has the joules, the mean and
 * the idle watts, and whether the phone was on power (then the figures say nothing about what the work takes).
 *
 * The result line is also logged as "PaperBench RESULT {json}".
 */
@RunWith(AndroidJUnit4::class)
class PaperBenchTest {
    private val args get() = InstrumentationRegistry.getArguments()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OpenTuneApp
    private val root get() = File(app.filesDir, "bench").apply { mkdirs() }

    /** Reads the battery's current and voltage twice a second, until stopped. */
    private inner class Power : Thread("bench-power") {
        private val manager = app.getSystemService(android.os.BatteryManager::class.java)
        /** Time in seconds, current as the system gives it (its unit differs between phones), voltage in volts. */
        val samples = java.util.Collections.synchronizedList(ArrayList<DoubleArray>())
        @Volatile private var running = true

        override fun run() {
            while (running) {
                val current = manager.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                val intent = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val millivolts = intent?.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
                if (current != Long.MIN_VALUE && millivolts > 0) samples.add(doubleArrayOf(SystemClock.elapsedRealtime() / 1000.0, kotlin.math.abs(current.toDouble()), millivolts / 1000.0))
                sleep(500)
            }
        }

        fun finish() { running = false; join(2000) }

        /** Joules between two moments (trapezium rule); the current in microamps on most phones and in milliamps on some, told apart by its size. */
        fun joules(from: Double, to: Double): Double? {
            val all = synchronized(samples) { samples.map { it.copyOf() } }
            if (all.size < 3) return null
            val perAmp = if (all.maxOf { it[1] } > 20_000) 1e6 else 1e3
            var total = 0.0
            for (i in 0 until all.size - 1) {
                val a = maxOf(all[i][0], from)
                val b = minOf(all[i + 1][0], to)
                if (b > a) total += (all[i][1] * all[i][2] + all[i + 1][1] * all[i + 1][2]) / 2 / perAmp * (b - a)
            }
            return total
        }
    }

    private fun onPower(): Boolean = (app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    private fun peakMb(): Long = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }?.filter { it.isDigit() }?.toLong()?.div(1024) ?: -1

    @Test fun run() {
        when (args.getString("action") ?: "separate") {
            "capture" -> capture()
            else -> separate()
        }
    }

    private fun capture() = runBlocking {
        val name = args.getString("name") ?: error("name")
        val query = (args.getString("query") ?: error("query")).replace('_', ' ')
        val seconds = args.getString("seconds")?.toInt()
        val wanted = args.getString("trackId")
        val found = app.tidal.search(query).tracks
        val track = if (wanted != null) found.firstOrNull { it.id == wanted } ?: error("track $wanted is not among: ${found.take(5).map { "${it.id} ${it.title}" }}") else found.first()
        val song = SongCapture.read(app, track, {}, { false }) ?: error("capture failed")
        val length = if (seconds != null) minOf(song.length, seconds * 44_100) else song.length
        val file = File(root, "in/$name.wav").also { it.parentFile?.mkdirs() }
        file.outputStream().buffered().use { out ->
            out.write(header(length))
            val block = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
            var at = 0
            while (at < length) {
                val n = minOf(4096, length - at)
                block.clear()
                for (i in 0 until n) { block.putShort(song.left[at + i]); block.putShort(song.right[at + i]) }
                out.write(block.array(), 0, n * 4)
                at += n
            }
        }
        val meta = JSONObject().put("trackId", track.id).put("title", track.title).put("artist", track.artist).put("quality", app.sources.quality(track.id) ?: "unknown")
            .put("frames", length).put("sha256", sha256(file))
        File(root, "in/$name.json").writeText(meta.toString())
        Log.i("PaperBench", "CAPTURED $meta")
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val block = ByteArray(1 shl 16); while (true) { val n = input.read(block); if (n < 0) break; digest.update(block, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun ramGb(): Double = android.app.ActivityManager.MemoryInfo().also {
        app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem / 1e9

    /** Reads a 16-bit stereo WAV at 44.1 kHz (mono is doubled). */
    private fun wav(file: File): SongPcm {
        val bytes = file.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12
        var channels = 2
        var bits = 16
        var data = -1
        var size = 0
        while (at + 8 <= bytes.size) {
            val id = String(bytes, at, 4)
            val length = b.getInt(at + 4)
            if (id == "fmt ") {
                channels = b.getShort(at + 10).toInt()
                require(b.getInt(at + 12) == 44_100) { "the input must be at 44.1 kHz" }
                bits = b.getShort(at + 22).toInt()
            } else if (id == "data") { data = at + 8; size = minOf(length, bytes.size - data); break }
            at += 8 + length + (length and 1)
        }
        require(data >= 0 && bits == 16 && channels in 1..2) { "the input must be 16-bit PCM, mono or stereo" }
        val frames = size / (2 * channels)
        val left = ShortArray(frames) { b.getShort(data + it * 2 * channels) }
        val right = if (channels == 2) ShortArray(frames) { b.getShort(data + it * 4 + 2) } else left
        return SongPcm(left, right)
    }

    private fun header(frames: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + frames * 4); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(2); putInt(44_100); putInt(44_100 * 4); putShort(4); putShort(16); put("data".toByteArray()); putInt(frames * 4)
    }.array()

    private fun separate() {
        val name = args.getString("name") ?: error("name")
        val model = StemModel.of(args.getString("model") ?: "scnet")
        val npu = args.getString("npu") != "false"
        val fast = args.getString("fast") == "true"
        args.getString("threads")?.toIntOrNull()?.let { StemNetworks.threads = it }
        StemNetworks.spinning = args.getString("spin") == "true"
        args.getString("npuMode")?.let { StemNetworks.npuMode = it }
        val pace = args.getString("pace") == "true"
        io.github.lnrdo.mytidal.perf.ThermalGovernor.init(app)
        // The time of each chunk (rests left out), to see how much it slows as the phone heats up.
        val chunks = ArrayList<Long>()
        var maxStatus = 0
        var chunkFrom = 0L
        var rested = 0L
        val progress = { _: Float ->
            val now = SystemClock.elapsedRealtime()
            val work = now - chunkFrom
            chunks.add(work)
            if (android.os.Build.VERSION.SDK_INT >= 29) maxStatus = maxOf(maxStatus, app.getSystemService(android.os.PowerManager::class.java).currentThermalStatus)
            if (pace) io.github.lnrdo.mytidal.perf.ThermalGovernor.restMs(work).let { if (it > 0) { Thread.sleep(it); rested += it } }
            chunkFrom = SystemClock.elapsedRealtime()
        }
        val keep = args.getString("keep") != "false"
        val input = File(root, "in/$name.wav")
        val song = wav(input)
        val hash = sha256(input)
        val quality = runCatching { JSONObject(File(root, "in/$name.json").readText()).getString("quality") }.getOrDefault("file")
        val out = File(root, "out").apply { deleteRecursively(); mkdirs() }
        // The stems are appended as 32-bit floats, one file for each stem and channel: writing in order costs little, as the app's own store does.
        val writers = if (keep) Array(4) { s -> Array(2) { c -> File(out, "${Stem.entries[s].id}_$c.f32").outputStream().buffered(1 shl 16) } } else null
        var scratch = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        val sink = object : StemSink {
            override fun write(stem: Int, channel: Int, offset: Int, samples: FloatArray, count: Int) {
                val stream = writers?.get(stem)?.get(channel) ?: return
                if (scratch.capacity() < count * 4) scratch = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) scratch.putFloat(i * 4, samples[i])
                stream.write(scratch.array(), 0, count * 4)
            }
        }
        // The screen stays on while measuring, on every phone alike (unplugged, a phone would turn it off part way).
        @Suppress("DEPRECATION")
        val screen = app.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "mytidal:bench")
        screen.acquire(60 * 60_000L)
        // Let the screen settle before the idle power is measured.
        Thread.sleep(3000)
        val idleSeconds = args.getString("idle")?.toDoubleOrNull() ?: 0.0
        val power = if (idleSeconds > 0) Power().also { it.start() } else null
        val idleFrom = SystemClock.elapsedRealtime() / 1000.0
        if (power != null) Thread.sleep((idleSeconds * 1000).toLong())
        val workFrom = SystemClock.elapsedRealtime() / 1000.0
        val wanted = if (npu) Accelerator.NPU else Accelerator.CPU
        val clock = StageClock(ScnetSeparator.STAGES)
        val began = SystemClock.elapsedRealtime()
        var where = "?"
        var opened = 0L
        // The start and the end of the work are logged, so the runner can measure the energy between them.
        Log.i("PaperBench", "START $name ${model.id}")
        chunkFrom = SystemClock.elapsedRealtime()
        val ok = if (model == StemModel.SCNET) {
            val network = StemNetworks.openScnet(app, wanted, fast) ?: error("SCNet is not installed")
            opened = SystemClock.elapsedRealtime() - began
            where = network.where.name
            network.use { ScnetSeparator(network, clock = clock).separate(song, sink, progress) }
        } else {
            val network = StemNetworks.open(app, model, if (model == StemModel.OPEN_UNMIX) Accelerator.CPU else wanted) ?: error("${model.id} is not installed")
            opened = SystemClock.elapsedRealtime() - began
            where = network.where.name
            network.use { StemSeparator(network).separate(song, sink, progress) }
        }
        val total = SystemClock.elapsedRealtime() - began
        Log.i("PaperBench", "END $name ${model.id}")
        val workTo = SystemClock.elapsedRealtime() / 1000.0
        power?.let { sleep ->
            Thread.sleep(600)
            sleep.finish()
        }
        writers?.forEach { c -> c.forEach { it.close() } }
        // The first chunk carries the warm-up and the last may be short: compare the thirds in between.
        val inner = if (chunks.size > 4) chunks.subList(1, chunks.size - 1) else chunks
        val third = maxOf(1, inner.size / 3)
        val firstThird = inner.take(third).average()
        val lastThird = inner.takeLast(third).average()
        val result = JSONObject().put("name", name).put("model", model.id).put("npu", npu).put("fast", fast).put("threads", args.getString("threads") ?: "default")
            .put("where", where).put("audio_seconds", song.length / 44_100.0).put("input_sha256", hash).put("input_quality", quality)
            .put("soc", if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else android.os.Build.BOARD).put("android", android.os.Build.VERSION.RELEASE)
            .put("ram_gb", Math.round(ramGb() * 10) / 10.0).put("app_version", BuildConfig.VERSION_NAME).put("total_ms", total).put("open_ms", opened).put("peak_rss_mb", peakMb())
        result.put("spin", StemNetworks.spinning).put("npu_mode", StemNetworks.npuMode).put("pace", pace).put("rested_ms", rested).put("chunks", chunks.size)
            .put("first_third_ms", firstThird).put("last_third_ms", lastThird).put("throttle_ratio", if (firstThird > 0) lastThird / firstThird else 1.0).put("thermal_status_max", maxStatus)
        if (model == StemModel.SCNET) result.put("stages", JSONObject().apply { ScnetSeparator.STAGES.forEachIndexed { i, s -> put(s, clock.seconds(i)) } })
        if (power != null) {
            val idle = power.joules(idleFrom, workFrom)?.div(workFrom - idleFrom)
            val work = power.joules(workFrom, workTo)
            if (idle != null && work != null) result.put("energy_j", work).put("mean_w", work / (workTo - workFrom)).put("idle_w", idle)
                .put("net_energy_j", work - idle * (workTo - workFrom)).put("power_samples", power.samples.size).put("on_power", onPower())
        }
        runCatching { screen.release() }
        File(out, "result.json").writeText(result.toString())
        Log.i("PaperBench", "RESULT $result")
        assertTrue(ok)
    }
}
