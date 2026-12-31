package com.shengji.asr.core

/** Minimal JSON reader/writer, usable both on Android and in plain JVM tests. */
object Json {
    fun parse(s: String): Any? = Reader(s).value()

    fun quote(s: String, out: StringBuilder = StringBuilder()): StringBuilder {
        out.append('"')
        for (c in s) when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' -> out.append(String.format("\\u%04x", c.code))
            else -> out.append(c)
        }
        return out.append('"')
    }

    fun write(v: Any?): String = StringBuilder().also { write(v, it) }.toString()

    private fun write(v: Any?, o: StringBuilder) {
        when (v) {
            null -> o.append("null")
            is String -> quote(v, o)
            is Float -> o.append(if (v.isFinite()) v.toString() else "0")
            is Double -> o.append(if (v.isFinite()) v.toString() else "0")
            is Number, is Boolean -> o.append(v.toString())
            is Map<*, *> -> {
                o.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) o.append(',')
                    first = false
                    quote(k.toString(), o).append(':')
                    write(x, o)
                }
                o.append('}')
            }
            is Iterable<*> -> {
                o.append('[')
                var first = true
                for (x in v) {
                    if (!first) o.append(',')
                    first = false
                    write(x, o)
                }
                o.append(']')
            }
            else -> quote(v.toString(), o)
        }
    }

    private class Reader(val s: String) {
        var i = 0

        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }

        fun value(): Any? {
            ws()
            if (i >= s.length) throw IllegalArgumentException("unexpected end of JSON")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else throw IllegalArgumentException("bad JSON at $i")
            }
        }

        fun lit(t: String, v: Any?): Any? {
            require(s.startsWith(t, i)) { "bad JSON at $i" }
            i += t.length
            return v
        }

        fun num(): Double {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(st, i).toDouble()
        }

        fun str(): String {
            i++
            val st = i
            while (s[i] != '"' && s[i] != '\\') i++
            if (s[i] == '"') return s.substring(st, i++)
            val b = StringBuilder(s.subSequence(st, i))
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> when (val e = s[i++]) {
                        'n' -> b.append('\n')
                        't' -> b.append('\t')
                        'r' -> b.append('\r')
                        'b' -> b.append('\b')
                        'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> b.append(e)
                    }
                    else -> b.append(c)
                }
            }
        }

        fun arr(): List<Any?> {
            i++
            val l = ArrayList<Any?>()
            ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value())
                ws()
                if (s[i++] == ']') return l
            }
        }

        fun obj(): Map<String, Any?> {
            i++
            val m = HashMap<String, Any?>()
            ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws()
                val k = str()
                ws(); i++ // ':'
                m[k] = value()
                ws()
                if (s[i++] == '}') return m
            }
        }
    }
}
