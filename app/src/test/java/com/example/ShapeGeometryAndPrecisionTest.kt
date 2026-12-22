package com.example

import android.graphics.Bitmap
import com.example.agent.ShapeGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShapeGeometryAndPrecisionTest {

    private val screenW = 1080
    private val screenH = 2400

    private fun boundingBox(strokes: List<List<Pair<Float, Float>>>): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (stroke in strokes) {
            for ((x, y) in stroke) {
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
            }
        }
        return floatArrayOf(minX, minY, maxX, maxY)
    }

    @Test
    fun `circle and square remain isotropic in pixels on tall 1080x2400 screen`() {
        val circle = ShapeGeometry.generateShapeStrokesPx(
            shapeName = "circle",
            screenW = screenW,
            screenH = screenH,
            cxNorm = 500,
            cyNorm = 500,
            radiusNorm = 200,
        )
        assertEquals(1, circle.size)
        val cBox = boundingBox(circle)
        val cWidth = cBox[2] - cBox[0]
        val cHeight = cBox[3] - cBox[1]
        assertTrue("Circle should be closed", hypot(circle[0].first().first - circle[0].last().first, circle[0].first().second - circle[0].last().second) < 1.5f)
        assertTrue("Expected isotropic circle, got w=$cWidth h=$cHeight", abs(cWidth - cHeight) < 4f)
        assertEquals(432f, cWidth, 5f)

        val square = ShapeGeometry.generateShapeStrokesPx(
            shapeName = "square",
            screenW = screenW,
            screenH = screenH,
            cxNorm = 500,
            cyNorm = 500,
            radiusNorm = 150,
        )
        assertEquals(1, square.size)
        val sBox = boundingBox(square)
        val sWidth = sBox[2] - sBox[0]
        val sHeight = sBox[3] - sBox[1]
        assertTrue("Expected isotropic square, got w=$sWidth h=$sHeight", abs(sWidth - sHeight) < 2f)
        assertTrue("Square should preserve exact corners", ShapeGeometry.shouldUseExactPolyline(square[0]))
    }

    @Test
    fun `triangle star heart house and smiley produce balanced multi-stroke geometry within bounds`() {
        val shapes = listOf("triangle", "star", "heart", "house", "smiley")
        for (shape in shapes) {
            val strokes = ShapeGeometry.generateShapeStrokesPx(
                shapeName = shape,
                screenW = screenW,
                screenH = screenH,
                cxNorm = 500,
                cyNorm = 550,
                radiusNorm = 220,
            )
            assertTrue("Shape $shape should generate strokes", strokes.isNotEmpty())
            val b = boundingBox(strokes)
            val ratio = (b[2] - b[0]) / (b[3] - b[1]).coerceAtLeast(1f)
            assertTrue("Shape $shape aspect ratio $ratio should be well-proportioned", ratio in 0.7f..1.35f)
            for (stroke in strokes) {
                for ((x, y) in stroke) {
                    assertTrue("x=$x out of bounds for $shape", x in 2f..(screenW - 2f))
                    assertTrue("y=$y out of bounds for $shape", y in 2f..(screenH - 2f))
                }
            }
        }

        val house = ShapeGeometry.generateShapeStrokesPx("house", screenW, screenH, 500, 500, radiusNorm = 200)
        assertEquals("House should have body, roof, and door", 3, house.size)
        val smiley = ShapeGeometry.generateShapeStrokesPx("smiley", screenW, screenH, 500, 500, radiusNorm = 200)
        assertEquals("Smiley should have head, 2 eyes, and mouth", 4, smiley.size)
    }

    @Test
    fun `line and arrow respect endpoints and clamp out-of-bounds coordinates`() {
        val line = ShapeGeometry.generateShapeStrokesPx(
            shapeName = "line",
            screenW = screenW,
            screenH = screenH,
            startXNorm = -50,
            startYNorm = 100,
            endXNorm = 1200,
            endYNorm = 900,
        )
        assertEquals(1, line.size)
        assertEquals(2f, line[0].first().first, 0.5f)
        assertEquals(240f, line[0].first().second, 1f)
        assertEquals(screenW - 2f, line[0].last().first, 0.5f)
        assertEquals(2160f, line[0].last().second, 1f)

        val arrow = ShapeGeometry.generateShapeStrokesPx(
            shapeName = "arrow",
            screenW = screenW,
            screenH = screenH,
            startXNorm = 200,
            startYNorm = 500,
            endXNorm = 800,
            endYNorm = 500,
        )
        assertEquals("Arrow should have shaft + head", 2, arrow.size)
        assertEquals(arrow[0].last(), arrow[1][1])
    }

    @Test
    fun `filterDuplicatePoints strips jitter while keeping start and end`() {
        val raw = listOf(
            100f to 100f,
            100.5f to 100.4f,
            101f to 100.2f,
            150f to 100f,
            150.2f to 100.2f,
            220f to 180f,
        )
        val filtered = ShapeGeometry.filterDuplicatePoints(raw, minDistancePx = 2.0f)
        assertEquals(listOf(100f to 100f, 150f to 100f, 220f to 180f), filtered)
    }

    @Test
    fun `computeOptimalStrokeDurationMs scales with distance and honors explicit override`() {
        val shortLine = listOf(100f to 100f, 110f to 100f)
        val longLine = listOf(0f to 0f, 1000f to 1200f)
        val shortDur = ShapeGeometry.computeOptimalStrokeDurationMs(shortLine)
        val longDur = ShapeGeometry.computeOptimalStrokeDurationMs(longLine)
        assertTrue("Short line needs >= 190ms for web canvas, got $shortDur", shortDur >= 190L)
        assertTrue("Long line should take longer ($longDur vs $shortDur)", longDur > shortDur + 400L)
        assertEquals(650L, ShapeGeometry.computeOptimalStrokeDurationMs(longLine, requestedDurationMs = 650L))
    }

    @Test
    fun `densifyPolyline subdivides long edges while preserving exact corners`() {
        val corners = listOf(100f to 100f, 360f to 100f, 360f to 360f)
        val dense = ShapeGeometry.densifyPolyline(corners, maxSegmentPx = 26f)
        assertTrue("Expected densified points > 15, got ${dense.size}", dense.size > 15)
        assertTrue("First corner preserved", dense.first() == corners[0])
        assertTrue("Middle sharp corner preserved", dense.contains(corners[1]))
        assertTrue("Last corner preserved", dense.last() == corners[2])
        for (i in 1 until dense.size) {
            val seg = hypot(dense[i].first - dense[i - 1].first, dense[i].second - dense[i - 1].second)
            assertTrue("Segment $seg should be <= 30px for smooth canvas events", seg <= 30f)
        }
    }

    @Test
    fun `shouldUseExactPolyline separates sharp polygons from smooth circles`() {
        val square = ShapeGeometry.generateShapeStrokesPx("square", screenW, screenH, 500, 500, radiusNorm = 200).first()
        val circle = ShapeGeometry.generateShapeStrokesPx("circle", screenW, screenH, 500, 500, radiusNorm = 200).first()
        val houseBody = ShapeGeometry.generateShapeStrokesPx("house", screenW, screenH, 500, 500, radiusNorm = 200).first()
        assertTrue("Square should use exact polyline", ShapeGeometry.shouldUseExactPolyline(square))
        assertTrue("House body should use exact polyline", ShapeGeometry.shouldUseExactPolyline(houseBody))
        assertFalse("Smooth 32-segment circle should use quadratic smoothing", ShapeGeometry.shouldUseExactPolyline(circle))
    }

    @Test
    fun `normalizeCoord converts normalized 0-1000, fractions 0-1, and accidental raw pixels`() {
        assertEquals(500, ShapeGeometry.normalizeCoord(500.0, screenW))
        assertEquals(750, ShapeGeometry.normalizeCoord(0.75, screenH, treatAsFraction = true))
        // Accidental raw pixels on 1080x2400 (> 1000 triggers axis scaling)
        assertEquals(500, ShapeGeometry.normalizeCoord(1200.0, screenH))
        assertEquals(1000, ShapeGeometry.normalizeCoord(1080.0, screenW))
        assertEquals(0, ShapeGeometry.normalizeCoord(-25.0, screenW))
    }

    @Test
    fun `drawCalibrationGrid preserves bitmap dimensions and renders visible grid pixels`() {
        val base = Bitmap.createBitmap(460, 1024, Bitmap.Config.ARGB_8888)
        base.eraseColor(android.graphics.Color.WHITE)
        val gridded = ShapeGeometry.drawCalibrationGrid(base)
        assertEquals(460, gridded.width)
        assertEquals(1024, gridded.height)
        // Center intersection (500, 500) must differ from pure white
        assertNotEquals(android.graphics.Color.WHITE, gridded.getPixel(230, 512))
        // Top label strip at X=500 must also differ from pure white
        assertNotEquals(android.graphics.Color.WHITE, gridded.getPixel(230, 10))
        base.recycle()
        if (gridded !== base) gridded.recycle()
    }
}
