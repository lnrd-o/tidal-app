package io.github.lnrdo.mytidal.playback.car

import android.content.Intent
import android.graphics.Color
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
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.playback.CarDisplay

/**
 * The screen of the lyrics and the spectrum in a car. A media screen of a car cannot draw, but a navigation screen of the Car App Library gives an app a surface to
 * draw on, as Waze does with its map: here it is drawn with the cover, the song, the lyric that sings now and the bars of the spectrum.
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
    private var thread: Thread? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) { carContext.getCarService(AppManager::class.java).setSurfaceCallback(this@VisualizerScreen) }
            override fun onDestroy(owner: LifecycleOwner) { stop() }
        })
    }

    override fun onGetTemplate(): Template {
        val strip = ActionStrip.Builder().addAction(Action.Builder().setTitle(carContext.getString(io.github.lnrdo.mytidal.R.string.car_visual_style)).setOnClickListener { cycle() }.build()).build()
        return NavigationTemplate.Builder().setActionStrip(strip).setBackgroundColor(CarColor.createCustom(Color.BLACK, Color.BLACK)).build()
    }

    /** The choice between the cover, the lyrics, and the lyrics with the spectrum, that the settings hold too. */
    private fun cycle() {
        val app = carContext.applicationContext as? OpenTuneApp ?: return
        app.settings.update { it.copy(carDisplay = (it.carDisplay + 1) % 3) }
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
                if (display != null) display.drawFrame(canvas, width, height) else canvas.drawColor(Color.BLACK)
            } finally { runCatching { target.unlockCanvasAndPost(canvas) } }
            val spent = (System.nanoTime() - began) / 1_000_000
            if (spent < FRAME_MS) Thread.sleep(FRAME_MS - spent)
        }
    }

    private companion object { const val FRAME_MS = 33L }
}
