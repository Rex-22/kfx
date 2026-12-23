package dev.ruben.kfx

/** The format of the pixels in a texture. */
public enum class Format { Bgra8UnormSrgb, Bgra8Unorm, Rgba8UnormSrgb, Rgba8Unorm }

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

/** A vertex and a fragment shader. The Slang plugin generates these. */
public abstract class RenderShader(
    public val name: String,
    public val vertexEntry: String,
    public val fragmentEntry: String,
) {
    public abstract val spirv: ByteArray
}

/** A pipeline of a [Device]. It stays valid until [Device.destroy]. */
public value class RenderPipeline internal constructor(internal val handle: Long)

/** The GPU stopped working, for example because the driver crashed. The [Device] and everything of it is unusable. */
public class DeviceLostException : Exception("The GPU device was lost")
