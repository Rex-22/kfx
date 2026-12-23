import kotlin.native.runtime.GC

/** Runs [action] without collecting garbage, and then counts what there is to collect. */
fun objectsMadeBy(action: () -> Unit): Long {
    GC.collect()
    GC.autotune = false
    GC.targetHeapBytes = Long.MAX_VALUE
    action()
    GC.collect()
    return GC.lastGCInfo!!.sweepStatistics.values.sumOf { it.sweptCount }
}
