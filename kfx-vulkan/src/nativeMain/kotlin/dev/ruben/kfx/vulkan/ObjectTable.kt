package dev.ruben.kfx.vulkan

/** Gives a number to each object, because Vulkan needs more than one pointer for most of them. */
internal class ObjectTable<T : Any> {
    private val objects = ArrayList<T?>().apply { add(null) }
    private val free = ArrayList<Int>()

    /** The number is never 0. */
    fun add(value: T): Long {
        val index = free.removeLastOrNull() ?: objects.size.also { objects.add(null) }
        objects[index] = value
        return index.toLong()
    }

    operator fun get(id: Long): T = objects[id.toInt()]!!

    fun remove(id: Long): T = get(id).also {
        objects[id.toInt()] = null
        free.add(id.toInt())
    }
}
