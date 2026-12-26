package io.github.liquidglass

import java.util.WeakHashMap

/** Counters and a text dump of every [LiquidGlassState], for bug reports. Cheap: only increments fields. */
public object LiquidGlassDiagnostics {
    private val states = WeakHashMap<LiquidGlassState, Int>()
    private var next = 0
    private val notes = ArrayDeque<String>()

    internal fun register(state: LiquidGlassState) {
        synchronized(this) { states[state] = next++ }
    }

    /** Remembers a one-line event (kept: the last 30). */
    public fun note(text: String) {
        synchronized(this) {
            notes.addLast("${System.currentTimeMillis() % 100000000} $text")
            while (notes.size > 30) notes.removeFirst()
        }
    }

    public fun dump(): String = synchronized(this) {
        val sb = StringBuilder()
        sb.appendLine("LiquidGlass states: ${states.size}")
        for ((s, id) in states.entries.sortedBy { it.value }.map { it.key to it.value }) {
            val c = s.sourceCoordinates
            val place = runCatching {
                if (c == null) "none" else "attached=${c.isAttached} size=${c.size.width}x${c.size.height}"
            }.getOrDefault("error")
            sb.appendLine(
                "  #$id engine=${s.engine} recorded=${s.sourceRecorded} draws=${s.drawCount} " +
                    "lastDraw=${s.lastDrawWidth}x${s.lastDrawHeight} onScreen=${s.lastOnScreen} bg=${s.lastHadBackground} " +
                    "layerSize=${runCatching { s.sourceLayer.size }.getOrNull()} coords=$place",
            )
        }
        sb.appendLine("Events:")
        notes.forEach { sb.appendLine("  $it") }
        sb.toString()
    }
}
