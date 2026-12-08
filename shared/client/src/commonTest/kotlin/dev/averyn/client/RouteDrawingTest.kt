package dev.averyn.client

import kotlin.test.Test
import kotlin.test.assertEquals

class RouteDrawingTest {
    @Test
    fun `the drawing fits the box with north up and keeps the lines apart`() {
        val lines =
            listOf(
                listOf(listOf(0.0, 0.0), listOf(1.0, 0.0)),
                listOf(listOf(1.0, 1.0), listOf(0.0, 1.0)),
            )
        assertEquals(
            listOf(listOf(0f to 100f, 100f to 100f), listOf(100f to 0f, 0f to 0f)),
            routeDrawing(lines, 100f, 100f),
        )
    }

    @Test
    fun `nothing is drawn without two different points`() {
        assertEquals(emptyList(), routeDrawing(emptyList(), 100f, 100f))
        assertEquals(emptyList(), routeDrawing(listOf(listOf(listOf(1.0, 1.0), listOf(1.0, 1.0))), 100f, 100f))
    }
}
