package org.graphiks.hellowgpu4k

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.graphiks.wgpu.toolkit.Wgpu4kWebGpuToolkitExtension
import org.graphiks.wgpu.toolkit.WgpuSessionOptions
import org.graphiks.wgpu.toolkit.glfw.WgpuWindow
import org.graphiks.wgpu.toolkit.glfw.WgpuWindowEvent
import org.graphiks.wgpu.toolkit.glfw.WgpuWindowOptions
import org.graphiks.wgpu.toolkit.glfw.withWgpuWindow
import org.graphiks.wgpu.toolkit.surface.WgpuFrame
import org.graphiks.wgpu.toolkit.surface.WgpuPresentation
import org.graphiks.webgpu.toolkit.Session
import kotlin.time.Duration.Companion.seconds

// GLFW constants forwarded as-is by the toolkit's window events.
private const val GLFW_RELEASE = 0
private const val GLFW_PRESS = 1
private const val GLFW_BUTTON_LEFT = 0
private const val GLFW_KEY_R = 82
private const val GLFW_KEY_M = 77
private const val GLFW_KEY_ESCAPE = 256

/**
 * Desktop host: a GLFW window over the shared Cornell renderer. The radiosity lightmap
 * converges in surface space while M toggles the rasterizer (default) and raytracer
 * views; drag orbits, the wheel zooms, R resets, Escape closes.
 *
 * withWgpuWindow owns the main-loop pump and runs the block admitted on the
 * session's execution owner; the block receives the toolkit Session, and the
 * extension resolves the wgpu-typed handles (the HUD adapter name).
 */
fun main() = runBlocking {
    val camera = OrbitCamera()
    val extension = Wgpu4kWebGpuToolkitExtension()
    withWgpuWindow(
        windowOptions = WgpuWindowOptions(title = "hello-wgpu4k — Cornell box", width = 960, height = 720),
        sessionOptions = WgpuSessionOptions(startupTimeout = 60.seconds),
        extension = extension,
    ) { gpu, window, presentation ->
        val controls = OrbitControls(window, camera)
        val watcher = launch { controls.collect() }
        try {
            renderCornellFrames(extension, gpu, presentation, controls)
        } finally {
            watcher.cancelAndJoin()
        }
    }
}

/** Folded window input into one collector; cameraDirty signals an orbit change. */
private class OrbitControls(private val window: WgpuWindow, val camera: OrbitCamera) {
    @Volatile var closeRequested = false
    @Volatile var cameraDirty = true
    @Volatile var toggleMode = false
    private var dragging = false
    private var lastPointer: Pair<Double, Double>? = null

    suspend fun collect() {
        window.events.collect { event ->
            when (event) {
                is WgpuWindowEvent.PointerButton -> if (event.button == GLFW_BUTTON_LEFT) {
                    dragging = event.action != GLFW_RELEASE
                    if (!dragging) lastPointer = null
                }
                is WgpuWindowEvent.PointerMoved -> {
                    val previous = lastPointer
                    if (dragging && previous != null) {
                        camera.drag(event.x - previous.first, event.y - previous.second)
                        cameraDirty = true
                    }
                    lastPointer = event.x to event.y
                }
                is WgpuWindowEvent.Scroll -> {
                    camera.zoom(event.y)
                    cameraDirty = true
                }
                is WgpuWindowEvent.Key -> if (event.action == GLFW_PRESS) when (event.key) {
                    GLFW_KEY_R -> {
                        camera.reset()
                        cameraDirty = true
                    }
                    GLFW_KEY_M -> toggleMode = true
                    GLFW_KEY_ESCAPE -> window.requestClose()
                }
                WgpuWindowEvent.CloseRequested -> closeRequested = true
                else -> {}
            }
        }
    }
}

/** The desktop render loop: shared renderer, Kalligraphie HUD. */
private suspend fun renderCornellFrames(
    extension: Wgpu4kWebGpuToolkitExtension,
    gpu: Session,
    presentation: WgpuPresentation,
    controls: OrbitControls,
) {
    val renderer = CornellRenderer(
        gpu.device, gpu.queue, checkNotNull(presentation.configuration.value).format,
    )
    val overlay = GlyphOverlay(gpu.device, gpu.queue, renderer.format)
    // wgpu's adapter info can carry an empty description on some drivers; fall back
    // through the identifying fields so the HUD line never comes out empty (the
    // Kalligraphie facade refuses an empty editable line without an explicit BiDi level).
    val info = extension.wgpuAdapter(gpu).info
    val adapterName = sequenceOf(info.description, info.device, info.vendor)
        .firstOrNull { it.isNotBlank() } ?: "wgpu adapter"
    var mode = RenderMode.RASTERIZER
    var emaFrameMs = 16.0
    var lastHudAt = System.nanoTime()

    fun hudLines(): List<String> = statusLines((1000.0 / emaFrameMs).toInt(), renderer, mode, controls.camera) +
        listOf(adapterName)

    try {
        while (currentCoroutineContext().isActive && !controls.closeRequested) {
            if (controls.toggleMode) {
                controls.toggleMode = false
                mode = mode.toggled
                lastHudAt = 0L // force a HUD refresh with the new mode
            }
            if (controls.cameraDirty) {
                controls.cameraDirty = false
                renderer.updateCamera(controls.camera.basis())
            }
            val frameStartedAt = System.nanoTime()
            // A frame can be skipped (zero-sized or unavailable target): only a
            // presented frame feeds the fps estimate.
            val presented = presentation.withFrame { frame ->
                renderer.renderFrame(frame.toFrame(), mode, controls.camera) { encoder, rendered ->
                    overlay.draw(encoder, rendered)
                }
                frame.present()
            }
            val frameMs = (System.nanoTime() - frameStartedAt) / 1_000_000.0
            if (presented) {
                emaFrameMs = emaFrameMs * 0.9 + frameMs * 0.1
            }
            if (System.nanoTime() - lastHudAt > 500_000_000L) {
                lastHudAt = System.nanoTime()
                overlay.update(hudLines().joinToString("\n"))
            }
            delay(16)
        }
    } finally {
        withContext(NonCancellable) {
            try {
                gpu.queue.onSubmittedWorkDone().getOrThrow()
            } finally {
                renderer.close()
                overlay.close()
            }
        }
    }
}

private fun WgpuFrame.toFrame() =
    org.graphiks.hellowgpu4k.Frame(view, extent.width, extent.height)
