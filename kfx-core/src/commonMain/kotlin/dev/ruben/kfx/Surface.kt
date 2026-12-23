package dev.ruben.kfx

import dev.ruben.kfx.backend.BackendSurface

/** The part of a window that a [Device] draws to. */
public class Surface internal constructor(private val device: Device, internal val backend: BackendSurface) : AutoCloseable {
    public val format: Format get() = backend.format
    public val width: Int get() = backend.width
    public val height: Int get() = backend.height

    override fun close(): Unit = device.close(this)
}
