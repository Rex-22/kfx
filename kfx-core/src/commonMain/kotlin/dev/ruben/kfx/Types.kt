package dev.ruben.kfx

/** The format of the pixels in a texture. */
public enum class Format(public val bytesPerPixel: Int) {
    Bgra8UnormSrgb(4), Bgra8Unorm(4), Rgba8UnormSrgb(4), Rgba8Unorm(4)
}

/** How a pipeline mixes a new color with the one that is there. */
public enum class Blend { Alpha, PremultipliedAlpha }

/** How a [Sampler] reads between pixels. */
public enum class Filter { Nearest, Linear }

/** A linear color. */
public class Color(public val red: Float, public val green: Float, public val blue: Float, public val alpha: Float = 1f) {
    public companion object {
        public val Black: Color = Color(0f, 0f, 0f)
    }
}

/** A window that the application made. The numbers are the native pointers. */
public sealed class WindowHandle {
    public class Win32(public val hwnd: Long, public val hinstance: Long) : WindowHandle()
}

/** Something that a [BindGroup] can have. */
public sealed interface Resource

/** Memory of the GPU. */
public value class Buffer internal constructor(internal val handle: Long) : Resource

/** An image in the memory of the GPU. */
public value class Texture internal constructor(internal val handle: Long) : Resource

/** How a shader reads a [Texture]. */
public value class Sampler internal constructor(internal val handle: Long) : Resource

/** The resources for one `ParameterBlock` of a shader. */
public value class BindGroup internal constructor(internal val handle: Long)

/** How to draw: the shader and its settings. */
public value class RenderPipeline internal constructor(internal val handle: Long)

/** The GPU stopped working, for example because the driver crashed. The [Device] and everything of it is unusable. */
public class DeviceLostException : Exception("The GPU device was lost")
