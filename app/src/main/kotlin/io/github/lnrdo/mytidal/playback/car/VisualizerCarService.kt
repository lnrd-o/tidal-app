package io.github.lnrdo.mytidal.playback.car

import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.playback.CarDisplay

/**
 * The screen of the app in a car, drawn by the app itself. A media screen of a car cannot draw, but a navigation screen of the Car App Library gives an app a
 * surface to draw on, as Waze does with its map. It has two views: the controls (the cover, the song, how far it has played, with the buttons of the car's strip:
 * back, play or pause, forward) and the visualizer (the cover, the lyric that sings now and the bars of the spectrum).
 *
 * Any host may connect: the car is the listener's own, and the app only draws what plays.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VisualizerCarService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = VisualizerScreen(carContext)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class VisualizerScreen(context: CarContext) : Screen(context), SurfaceCallback {
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    @Volatile private var running = false
    @Volatile private var visual = false
    private var thread: Thread? = null
    private val handler = Handler(Looper.getMainLooper())
    private var shownPlaying: Boolean? = null

    /** The buttons show the state of the player: when it plays or stops somewhere else, the strip is made again. */
    private val watch = object : Runnable {
        override fun run() {
            val now = CarDisplay.current?.isPlaying()
            if (now != shownPlaying) invalidate()
            handler.postDelayed(this, 1_000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                carContext.getCarService(AppManager::class.java).setSurfaceCallback(this@VisualizerScreen)
                handler.post(watch)
            }
            override fun onDestroy(owner: LifecycleOwner) { handler.removeCallbacks(watch); stop() }
        })
    }

    private fun icon(resource: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, resource)).build()

    private fun button(resource: Int, onClick: () -> Unit) = Action.Builder().setIcon(icon(resource)).setOnClickListener { onClick(); invalidate() }.build()

    override fun onGetTemplate(): Template {
        val display = CarDisplay.current
        val playing = display?.isPlaying() == true
        shownPlaying = display?.isPlaying()
        val strip = ActionStrip.Builder()
            .addAction(button(R.drawable.ic_car_prev) { CarDisplay.current?.previous() })
            .addAction(button(if (playing) R.drawable.ic_car_pause else R.drawable.ic_car_play) { CarDisplay.current?.togglePlay() })
            .addAction(button(R.drawable.ic_car_next) { CarDisplay.current?.next() })
            .addAction(button(if (visual) R.drawable.ic_car_cover else R.drawable.ic_car_spectrum) { visual = !visual })
            .build()
        return NavigationTemplate.Builder().setActionStrip(strip).setBackgroundColor(CarColor.createCustom(Color.BLACK, Color.BLACK)).build()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        stop()
        surface = container.surface; width = container.width; height = container.height
        CarDisplay.current?.surface(true)
        running = true
        thread = Thread({ drawLoop() }, "car-visual").also { it.isDaemon = true; it.start() }
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) { stop() }

    private fun stop() {
        if (running) CarDisplay.current?.surface(false)
        running = false
        thread?.join(500); thread = null
        surface = null
    }

    private fun drawLoop() {
        val target = surface ?: return
        while (running && target.isValid) {
            val began = System.nanoTime()
            val canvas = runCatching { target.lockCanvas(null) }.getOrNull() ?: break
            try {
                val display = CarDisplay.current
                if (display != null) display.drawFrame(canvas, width, height, visual) else canvas.drawColor(Color.BLACK)
            } finally { runCatching { target.unlockCanvasAndPost(canvas) } }
            val spent = (System.nanoTime() - began) / 1_000_000
            if (spent < FRAME_MS) Thread.sleep(FRAME_MS - spent)
        }
    }

    private companion object { const val FRAME_MS = 33L }
}
