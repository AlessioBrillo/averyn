package dev.averyn.backend.privacy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DrawingTest {
    private fun feature(vararg lines: IntRange) =
        lines.joinToString(",", """{"type":"Feature","geometry":{"type":"MultiLineString","coordinates":[""", "]}}") {
            it.joinToString(",", "[", "]") { i -> "[$i.0,0.0]" }
        }

    @Test
    fun aLongTrackIsSampledWithItsEndsAndItsGaps() {
        val drawing = drawingOf(feature(0..499, 1000..1499), maxPoints = 64)
        assertEquals(2, drawing.size, "two lines stay two: nothing is drawn across a hidden stretch")
        assertTrue(drawing.sumOf { it.size } <= 64)
        assertEquals(
            listOf(0.0, 499.0, 1000.0, 1499.0),
            drawing.flatMap { listOf(it.first()[0], it.last()[0]) },
        )
    }

    @Test
    fun aShortTrackIsKeptAndNoTrackDrawsNothing() {
        assertEquals(3, drawingOf(feature(0..2)).single().size)
        assertEquals(emptyList(), drawingOf("""{"type":"Feature","geometry":null}"""))
        assertTrue(drawingOf(feature(*Array(100) { it * 10..it * 10 + 3 })).sumOf { it.size } <= 64)
    }
}
