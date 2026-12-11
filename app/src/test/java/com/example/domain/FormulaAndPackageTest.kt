package com.example.domain

import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.SheetCell
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Random
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FormulaAndPackageTest {

    @Test
    fun formulaEngine_evaluatesBudgetAndCircularErrors() {
        val cells = LumenDefaults.sampleBudgetCells().toMutableMap()
        cells["E1"] = SheetCell("=E2")
        cells["E2"] = SheetCell("=E1")
        cells["F1"] = SheetCell("=1/0")
        cells["G1"] = SheetCell("=IF(D5>4000,\"OK\",\"LOW\")")

        val eval = FormulaEngine.evaluateAll(cells)
        assertEquals("2650", FormulaEngine.formatValue(eval["D2"]))
        assertEquals("5020", FormulaEngine.formatValue(eval["D5"]))
        assertEquals("#CIRC!", eval["E1"])
        assertEquals("#DIV/0!", eval["F1"])
        assertEquals("OK", eval["G1"])
    }

    @Test
    fun formulaEngine_shiftsRelativeButKeepsAbsolute() {
        assertEquals("=SUM(B2:\$A\$10)", FormulaEngine.shiftFormula("=SUM(A1:\$A\$10)", dc = 1, dr = 1))
    }

    @Test
    fun sheetDependencyGraph_recalculatesOnlyAffectedDependents() {
        val cells = LumenDefaults.sampleBudgetCells().toMutableMap()
        cells["H1"] = SheetCell("10")
        cells["H2"] = SheetCell("=H1*2")
        val graph = FormulaEngine.SheetDependencyGraph(cells)
        assertEquals(2650.0, (graph.values()["D2"] as Number).toDouble(), 0.001)
        assertEquals(20.0, (graph.values()["H2"] as Number).toDouble(), 0.001)

        // Update B2 -> should recalculate B2, D2, D5, C5? No, C5=SUM(C2:C4); only B2 -> D2 -> D5
        cells["B2"] = SheetCell("2500")
        val recalced = graph.updateCell("B2", cells["B2"], cells)
        assertTrue(recalced.contains("B2"))
        assertTrue(recalced.contains("D2"))
        assertTrue(recalced.contains("D5"))
        assertFalse(recalced.contains("H2"))
        assertFalse(recalced.contains("C5"))
        assertEquals(3950.0, (graph.values()["D2"] as Number).toDouble(), 0.001)
    }

    @Test
    fun lumenPackage_roundTripsGzipWithAssets() {
        val sampleDataUrl = BitmapUtils.createSampleDataUrlSync()
        val doc = LumenNode(
            id = "doc-1",
            kind = "file",
            type = LumenNodeType.DOC.wire,
            name = "Spec",
            tags = listOf("design", "v1"),
            fav = true,
            content = mapOf("html" to "<p>Hello</p><img src=\"$sampleDataUrl\" />")
        )
        val bytes = LumenPackage.packSync(doc)
        assertEquals(0x1f.toByte(), bytes[0])
        assertEquals(0x8b.toByte(), bytes[1])

        val unpacked = LumenPackage.unpackSync(bytes)
        assertEquals("Spec", unpacked.name)
        assertEquals(LumenNodeType.DOC, unpacked.type)
        assertEquals(listOf("design", "v1"), unpacked.tags)
        assertTrue(unpacked.fav)
        val restoredHtml = unpacked.content["html"] as String
        assertTrue(restoredHtml.contains(sampleDataUrl))
    }

    @Test
    fun lumenPackage_rejectsUnsupportedVersionAndMalformedSchemas() {
        fun gzipJson(obj: JSONObject): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(obj.toString().toByteArray(StandardCharsets.UTF_8)) }
            return out.toByteArray()
        }

        val badVersion = JSONObject().apply {
            put("format", "lumen")
            put("version", 2)
            put("type", "doc")
            put("meta", JSONObject().put("name", "Future"))
            put("content", JSONObject().put("html", "<p>Hi</p>"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumenPackage.unpackSync(gzipJson(badVersion))
        }

        val badFormat = JSONObject().apply {
            put("format", "other")
            put("version", 1)
            put("type", "doc")
            put("content", JSONObject().put("html", "<p>Hi</p>"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumenPackage.unpackSync(gzipJson(badFormat))
        }

        val malformedDocContent = JSONObject().apply {
            put("format", "lumen")
            put("version", 1)
            put("type", "doc")
            put("content", JSONObject().put("html", 12345))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumenPackage.unpackSync(gzipJson(malformedDocContent))
        }

        val malformedSheetContent = JSONObject().apply {
            put("format", "lumen")
            put("version", 1)
            put("type", "sheet")
            put("content", JSONObject().put("cells", JSONArray()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumenPackage.unpackSync(gzipJson(malformedSheetContent))
        }

        val malformedSlidesContent = JSONObject().apply {
            put("format", "lumen")
            put("version", 1)
            put("type", "slides")
            put("content", JSONObject().put("slides", JSONArray().put("not-an-object")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LumenPackage.unpackSync(gzipJson(malformedSlidesContent))
        }
    }

    @Test
    fun lumenPackage_sanitizesExecutableHtmlInDocSlidesAndHistory() {
        val evilHtml = """
            <p>Safe text</p>
            <script>alert('xss')</script>
            <img src="javascript:alert(1)" onerror="fetch('https://evil.test')" />
            <svg onload="alert(2)"><path d="M0 0"/></svg>
            <a href="javascript:void(0)" onclick="evil()">Click</a>
        """.trimIndent()

        val root = JSONObject().apply {
            put("format", "lumen")
            put("version", 1)
            put("type", "doc")
            put("meta", JSONObject().put("name", "Untrusted Doc"))
            put("content", JSONObject().put("html", evilHtml))
            put("history", JSONArray().put(
                JSONObject().apply {
                    put("t", 1700000000000L)
                    put("content", JSONObject().put("html", "<script>bad()</script><p>Old</p>"))
                }
            ))
        }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(root.toString().toByteArray(StandardCharsets.UTF_8)) }

        val unpacked = LumenPackage.unpackSync(out.toByteArray())
        val cleaned = unpacked.content["html"] as String
        assertTrue(cleaned.contains("Safe text"))
        assertFalse(cleaned.contains("<script", ignoreCase = true))
        assertFalse(cleaned.contains("onerror", ignoreCase = true))
        assertFalse(cleaned.contains("<svg", ignoreCase = true))
        assertFalse(cleaned.contains("javascript:", ignoreCase = true))
        assertFalse(cleaned.contains("onclick", ignoreCase = true))

        @Suppress("UNCHECKED_CAST")
        val histHtml = ((unpacked.history.first()["content"]) as Map<String, Any?>)["html"] as String
        assertFalse(histHtml.contains("<script", ignoreCase = true))
        assertTrue(histHtml.contains("Old"))
    }

    @Test
    fun bitmapUtils_highEntropyPhotoStaysUnderFirestoreBudget() {
        val w = 800
        val h = 800
        val pixels = IntArray(w * h)
        val rng = Random(42L)
        for (i in pixels.indices) {
            pixels[i] = Color.rgb(rng.nextInt(256), rng.nextInt(256), rng.nextInt(256))
        }
        val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val url = BitmapUtils.bitmapToDataUrlSync(bmp, useJpegIfLarge = true)
        bmp.recycle()

        assertTrue(url.startsWith("data:image/jpeg;base64,"))
        assertTrue("Expected <= 340000 chars, got ${url.length}", url.length <= 340_000)
    }

    @Test
    fun lumenDefaults_buildsAndNormalizesLumenComAddresses() {
        assertEquals("alex.morgan@lumen.com", LumenDefaults.makeLumenAddress("Alex Morgan"))
        assertEquals("bahgoo1995@lumen.com", LumenDefaults.defaultLumenAddress("Bahgoo", "bahgoo1995@gmail.com"))
        assertEquals("local@lumen.com", LumenDefaults.defaultLumenAddress("Local Preview", null))
        assertEquals("sarah.lee@lumen.com", LumenDefaults.normalizeRecipientAddress("Sarah Lee"))
        assertEquals("friend@gmail.com", LumenDefaults.normalizeRecipientAddress("friend@gmail.com"))
        assertTrue(LumenDefaults.randomLumenAddress().endsWith("@lumen.com"))
    }
}
