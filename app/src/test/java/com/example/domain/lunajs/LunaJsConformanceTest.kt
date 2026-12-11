package com.example.domain.lunajs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden-file conformance: each `lunajs/NN_name.js` program was run under Node 22 and its stdout saved
 * as `NN_name.expected`. LunaJs must reproduce it byte for byte.
 */
class LunaJsConformanceTest {
    private fun resource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("lunajs/$name")!!.readBytes().toString(Charsets.UTF_8)

    private fun runProgram(src: String): String {
        var out = ""
        val t = Thread(null, {
            val it = Interp()
            it.global.declare("this", it.newObject())
            try {
                it.execProgram(Parser.parseProgram(src), it.global)
                it.runLoop(null)
            } catch (e: JsSyntaxError) { it.output += "SyntaxError: ${e.message}"
            } catch (e: JsThrow) { it.output += "UNCAUGHT " + it.describeThrown(e.value).substringBefore("  (")
            } catch (e: WatchdogError) { it.output += "WATCHDOG" }
            it.shutdown()
            out = it.output.joinToString("\n")
        }, "lunajs-test", 256L * 1024 * 1024)
        t.start(); t.join()
        return out
    }

    @Test
    fun allGoldenProgramsMatchNode() {
        val names = (1..18).map { n -> n }.flatMap { n -> listOf(String.format("%02d", n)) }
        val failures = ArrayList<String>()
        var count = 0
        for (prefix in names) {
            val js = javaClass.classLoader!!.getResource("lunajs")!!.let { java.io.File(it.toURI()).listFiles { f -> f.name.startsWith("${prefix}_") && f.name.endsWith(".js") }!! }
            for (f in js) {
                count++
                val expected = resource(f.name.removeSuffix(".js") + ".expected").trimEnd('\n')
                val actual = runProgram(resource(f.name)).trimEnd('\n')
                if (expected != actual) failures += "${f.name}\n--- expected\n$expected\n--- actual\n$actual"
            }
        }
        assertTrue("no golden programs found", count >= 18)
        assertEquals("Mismatches:\n" + failures.joinToString("\n\n"), 0, failures.size)
    }
}
