import dev.ruben.kfx.Color
import dev.ruben.kfx.Device
import dev.ruben.kfx.vulkan.VulkanBackend
import platform.windows.Sleep
import shaders.TriangleShader
import kotlin.native.runtime.GC
import kotlin.system.exitProcess

private const val WARM_UP = 60

/**
 * Shows a triangle until the window is closed.
 *
 * `--validation` checks the use of Vulkan. `--frames=N` stops after N frames, and fails if there were validation messages
 * or if the frames made objects on the Kotlin heap. Debug builds always make some, because they don't optimize.
 */
fun main(args: Array<String>) {
    val frames = args.firstNotNullOfOrNull { it.substringAfter("--frames=", "").toIntOrNull() }
    val window = Window("kfx triangle", 800, 600)
    val device = Device(VulkanBackend, validation = "--validation" in args)
    val surface = device.surface(window.handle)
    val pipeline = device.renderPipeline(TriangleShader, surface.format)
    val background = Color(0.02f, 0.02f, 0.03f)
    val draw = {
        val drawn = device.frame(surface) { target ->
            render(target, clear = background) {
                pipeline(pipeline)
                draw(vertices = 3)
            }
        }
        // A minimized window.
        if (!drawn) Sleep(10u)
    }

    var objects = 0L
    if (frames == null) {
        while (window.poll()) draw()
    } else {
        repeat(WARM_UP) { window.poll(); draw() }
        objects = objectsMadeBy { repeat(frames) { window.poll(); draw() } }
        println("$frames frames at ${surface.width}x${surface.height} made $objects objects")
    }
    device.close()
    window.close()
    val messages = device.validationMessages
    if (frames != null) println("$messages validation messages")
    if (frames != null && (messages > 0 || objects > 0 && !Platform.isDebugBinary)) exitProcess(1)
}

/** Runs [action] without collecting garbage, and then counts what there is to collect. */
private fun objectsMadeBy(action: () -> Unit): Long {
    GC.collect()
    GC.autotune = false
    GC.targetHeapBytes = Long.MAX_VALUE
    action()
    GC.collect()
    return GC.lastGCInfo!!.sweepStatistics.values.sumOf { it.sweptCount }
}
