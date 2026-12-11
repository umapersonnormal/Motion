package com.kinetrace.core.export

import java.util.Locale

/** Tiny JSON serialiser for exporter metadata (Map/List/String/Number/Boolean/null). */
object Json {
    fun stringify(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> {
                sb.append('"')
                for (c in v) when (c) {
                    '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n")
                    else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
                }
                sb.append('"')
            }
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Float -> sb.append(if (v.isFinite()) String.format(Locale.US, "%.9g", v) else "0")
            is Double -> sb.append(if (v.isFinite()) String.format(Locale.US, "%.12g", v) else "0")
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (value == null) continue
                    if (!first) sb.append(',')
                    first = false
                    write(sb, k.toString()); sb.append(':'); write(sb, value)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('['); var first = true
                for (e in v) { if (!first) sb.append(','); first = false; write(sb, e) }
                sb.append(']')
            }
            is DoubleArray -> write(sb, v.toList())
            is FloatArray -> write(sb, v.toList())
            is IntArray -> write(sb, v.toList())
            else -> write(sb, v.toString())
        }
    }
}
