package dev.ruben.kfx

/** All resources of one kind: their handles, the objects of the backend, and those that wait to be destroyed. */
internal class ResourcePool(private val what: String, private val destroy: (Long) -> Unit) {
    private val handles = HandlePool(what)
    private val retired = RetireQueue()
    private var natives = LongArray(handles.capacity)
    private var names = arrayOfNulls<String>(handles.capacity)

    val capacity: Int get() = handles.capacity

    fun add(native: Long, name: String?): Long {
        val handle = handles.allocate()
        if (natives.size < handles.capacity) {
            natives = natives.copyOf(handles.capacity)
            names = names.copyOf(handles.capacity)
        }
        val index = handles.index(handle)
        natives[index] = native
        names[index] = name
        return handle
    }

    /** The slot of [handle], for arrays next to this pool. Throws if it was destroyed. */
    fun index(handle: Long): Int = handles.index(handle)

    fun native(index: Int): Long = natives[index]

    fun describe(index: Int): String = "The $what ${names[index]?.let { "\"$it\"" } ?: "without a name"}"

    /** Frees [handle] now, and destroys its object once [frame] is done. */
    fun free(handle: Long, frame: Long) {
        val native = natives[handles.index(handle)]
        handles.free(handle)
        retired.retire(native, frame)
    }

    fun destroyUnused(completedFrame: Long) = retired.drain(completedFrame) { destroy(it) }

    /** Destroys everything. The GPU has to be idle. */
    fun close() {
        destroyUnused(Long.MAX_VALUE)
        handles.forEachIndex { destroy(natives[it]) }
    }
}
