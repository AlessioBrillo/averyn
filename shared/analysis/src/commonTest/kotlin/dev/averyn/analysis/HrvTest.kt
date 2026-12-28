package dev.averyn.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic signals with a known answer. The accuracy on real hearts is measured apart (docs/metrics/hrv.md). */
class HrvTest {
    private val rate = 500

    /** Intervals of a heart at rest: 60 bpm that breathes, in ms. */
    private val rr = List(300) { 1_000.0 + 40 * sin(2 * PI * it / 5) }
    private val beats = rr.runningFold(500.0) { at, next -> at + next }

    /** An R wave of 1000 uV with a T wave after it, on a slow drift. */
    private fun ecg(
        noise: Double = 0.0,
        seconds: Int = 300,
    ): DoubleArray {
        val random = Random(1)
        val out =
            DoubleArray(seconds * rate) { 100 * sin(2 * PI * it / rate / 7) + noise * (random.nextDouble() - 0.5) }
        for (beat in beats) {
            for (i in ((beat - 100) * rate / 1000).toInt()..((beat + 500) * rate / 1000).toInt()) {
                if (i !in out.indices) continue
                val ms = i * 1000.0 / rate - beat
                out[i] += 1_000 * exp(-ms * ms / 200) + 200 * exp(-(ms - 280) * (ms - 280) / 4_000)
            }
        }
        return out
    }

    private val expectedRmssd =
        sqrt(rr.take(298).zipWithNext { a, b -> (b - a) * (b - a) }.average())

    private fun check(signal: DoubleArray) {
        val found = rPeaks(signal, rate).map { it * 1000 / rate }
        val inside = beats.filter { it < 299_000 }
        for (beat in inside) assertTrue(found.any { abs(it - beat) < 4 }, "no beat at $beat")
        assertTrue(found.size <= inside.size + 1, "${found.size} beats for ${inside.size}")
        assertEquals(expectedRmssd, assertNotNull(hrvOf(listOf(found.toDoubleArray()))).rmssdMs, 1.0)
    }

    @Test
    fun theBeatsOfACleanAndOfANoisyEcgAreFoundAndPlaced() {
        check(ecg())
        val noisy = rPeaks(ecg(noise = 250.0), rate).map { it * 1000 / rate }
        for (beat in beats.filter { it < 299_000 }) assertTrue(noisy.any { abs(it - beat) < 25 }, "no beat at $beat")
    }

    @Test
    fun noIntervalIsCountedAcrossAHoleAndAnExtraBeatIsLeftOut() {
        val before = beats.take(100).toDoubleArray()
        val after = beats.drop(150).take(100).toDoubleArray()
        assertEquals(expectedRmssd, assertNotNull(hrvOf(listOf(before, after))).rmssdMs, 1.0)

        val extra = (beats.take(200) + (beats[50] + 400)).sorted().toDoubleArray()
        assertEquals(expectedRmssd, assertNotNull(hrvOf(listOf(extra))).rmssdMs, 1.0)

        val random = Random(3)
        val chaos = List(200) { random.nextDouble(300.0, 2_000.0) }.runningFold(0.0) { a, b -> a + b }
        assertNull(hrvOf(listOf(chaos.toDoubleArray())), "no value rather than a wrong one")
        assertNull(hrvOf(listOf(doubleArrayOf(0.0, 1_000.0))))
    }

    @Test
    fun aWindowWithoutAValueSaysWhy() {
        val whole = BeatStretch(0.0, 300_000.0, beats.toDoubleArray())
        val half = BeatStretch(0.0, 150_000.0, beats.take(140).toDoubleArray())
        assertNull(hrvWindows(listOf(whole), 300_000).single().gap)
        assertEquals(HrvGap.TOO_LITTLE_SIGNAL, hrvWindows(listOf(half), 300_000).single().gap)
        val moving = hrvWindows(listOf(whole), 300_000) { _, _ -> 400.0 }.single()
        assertEquals(HrvGap.MOTION, moving.gap)
        assertNull(moving.rmssdMs)
        assertEquals(emptyList(), hrvWindows(listOf(whole), 299_999), "a window that is not whole")
    }

    @Test
    fun theIntervalsOfAStrapGiveTheSameNumberAndALostBeatIsAHole() {
        // Two at a time, as a strap that notifies once a second at more than 60 bpm does.
        val received = rr.mapIndexed { i, v -> (beats[i + 1].toLong() / 2_000 * 2_000 + 2_000) to v.toInt() }
        val stretches = beatsOfIntervals(received)
        assertEquals(1, stretches.size)
        assertEquals(expectedRmssd, assertNotNull(hrvOf(stretches.map { it.beatsMs })).rmssdMs, 1.5)

        val gap = received.take(100) + received.drop(110)
        assertEquals(2, beatsOfIntervals(gap).size)
    }
}
