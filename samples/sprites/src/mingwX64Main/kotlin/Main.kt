import dev.ruben.kfx.*
import dev.ruben.kfx.vulkan.VulkanBackend
import platform.windows.Sleep
import shaders.SpriteShader
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.system.exitProcess
import kotlin.time.TimeSource

private const val WIDTH = 1280
private const val HEIGHT = 720
private const val COUNT = 100_000
private const val SPRITE_SIZE = 8f
private const val ATLAS_SIZE = 32

/**
 * Shows 100,000 sprites that bounce around.
 *
 * `--validation` checks the use of Vulkan. `--bench` draws to a texture instead, as fast as possible, and prints the times
 * of a frame. `--draws=N` splits the sprites into N draws for that. `benches/wgpu-sprites` does the same with wgpu.
 */
fun main(args: Array<String>) {
    val device = Device(VulkanBackend, validation = "--validation" in args)
    val draws = args.firstNotNullOfOrNull { it.substringAfter("--draws=", "").toIntOrNull() } ?: 1
    if ("--bench" in args) bench(device, draws) else show(device)
}

private fun show(device: Device) {
    val window = Window("kfx sprites", WIDTH, HEIGHT)
    val surface = device.surface(window.handle)
    val scene = Sprites(device, surface.format)
    while (window.poll()) {
        val drawn = device.frame(surface) { target ->
            scene.update(this)
            render(target, clear = Color.Black) { scene.draw(this) }
        }
        if (!drawn) Sleep(10u)
    }
    device.close()
    window.close()
}

private fun bench(device: Device, draws: Int) {
    val scene = Sprites(device, Format.Rgba8UnormSrgb)
    val target = device.texture(WIDTH, HEIGHT, Format.Rgba8UnormSrgb, isTarget = true, name = "target")
    val cpuTimes = LongArray(1000)
    val clock = TimeSource.Monotonic
    fun draw(frame: Int) {
        var start = clock.markNow()
        device.frame {
            // The wait for the GPU is over.
            start = clock.markNow()
            scene.update(this)
            render(target, clear = Color.Black) { scene.draw(this, draws) }
        }
        cpuTimes[frame] = start.elapsedNow().inWholeNanoseconds
    }
    repeat(200) { draw(it) }
    var total = 0L
    val objects = objectsMadeBy {
        val start = clock.markNow()
        repeat(cpuTimes.size) { draw(it) }
        total = start.elapsedNow().inWholeMicroseconds
    }
    cpuTimes.sort()
    println("kfx, $draws draws: ${total / cpuTimes.size} us per frame, CPU median ${cpuTimes[cpuTimes.size / 2] / 1000} us, " +
        "99th percentile ${cpuTimes[cpuTimes.size * 99 / 100] / 1000} us, $objects objects")
    device.close()
    if (device.validationMessages > 0) exitProcess(1)
}

private class Sprites(device: Device, format: Format) {
    private val x = FloatArray(COUNT)
    private val y = FloatArray(COUNT)
    private val speedX = FloatArray(COUNT)
    private val speedY = FloatArray(COUNT)
    private val buffer = device.buffer(COUNT.toLong() * SpriteShader.Sprite.SIZE, "sprites")
    private val atlas = device.texture(ATLAS_SIZE, ATLAS_SIZE, Format.Rgba8UnormSrgb, name = "atlas")
    private val pipeline = device.renderPipeline(SpriteShader, format, Blend.Alpha)
    private val scene = SpriteShader.scene(device, buffer, atlas, device.sampler())
    private val projection =
        floatArrayOf(2f / WIDTH, 0f, 0f, 0f, 0f, 2f / HEIGHT, 0f, 0f, 0f, 0f, 1f, 0f, -1f, -1f, 0f, 1f)

    init {
        val random = Random(1)
        for (i in 0 until COUNT) {
            x[i] = random.nextFloat() * (WIDTH - SPRITE_SIZE)
            y[i] = random.nextFloat() * (HEIGHT - SPRITE_SIZE)
            speedX[i] = random.nextFloat() * 4 - 2
            speedY[i] = random.nextFloat() * 4 - 2
        }
        device.frame { write(atlas, circle()) }
    }

    fun update(frame: Frame) = frame.write(buffer, COUNT.toLong() * SpriteShader.Sprite.SIZE) { memory ->
        val sprites = SpriteShader.Sprite(memory)
        for (i in 0 until COUNT) {
            x[i] += speedX[i]
            y[i] += speedY[i]
            if (x[i] < 0 || x[i] > WIDTH - SPRITE_SIZE) speedX[i] = -speedX[i]
            if (y[i] < 0 || y[i] > HEIGHT - SPRITE_SIZE) speedY[i] = -speedY[i]
            val sprite = sprites[i]
            sprite.position(x[i], y[i])
            sprite.size(SPRITE_SIZE, SPRITE_SIZE)
            sprite.color((i and 255) / 255f, (i shr 8 and 255) / 255f, 1f, 1f)
        }
    }

    fun draw(pass: RenderPass, draws: Int = 1) {
        pass.pipeline(pipeline)
        pass.bind(scene) { memory ->
            val camera = SpriteShader.Scene(memory).camera
            camera.viewProjection(projection)
            camera.offset(0f, 0f)
        }
        val count = COUNT / draws
        for (i in 0 until draws) pass.draw(vertices = 6, instances = count, firstInstance = i * count)
    }

    private fun circle() = ByteArray(ATLAS_SIZE * ATLAS_SIZE * 4) {
        val center = (ATLAS_SIZE - 1) / 2f
        val distance = hypot(it / 4 % ATLAS_SIZE - center, it / 4 / ATLAS_SIZE - center)
        if (it % 4 != 3 || distance <= center) -1 else 0
    }
}
