package dev.averyn.metrics

import dev.averyn.domain.LocationSample
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val METERS_PER_DEGREE = 111_195.08

/** Made-up tracks with a noise that drifts like the one of a receiver; the seed is fixed. */
class DistanceCandidatesTest {
    private class Noise(
        seed: Int,
        private val sdM: Double,
        tauS: Double = 30.0,
    ) {
        private val random = Random(seed)
        private val keep = exp(-1 / tauS)
        private var value = 0.0

        fun next(): Double {
            val gauss = sqrt(-2 * ln(1 - random.nextDouble())) * cos(2 * PI * random.nextDouble())
            value = keep * value + sdM * sqrt(1 - keep * keep) * gauss
            return value
        }
    }

    private fun sample(
        second: Int,
        xM: Double,
        yM: Double,
        speedMps: Double? = null,
        accuracyM: Double? = 5.0,
    ) = LocationSample(
        second * 1000L,
        second * 1000L,
        yM / METERS_PER_DEGREE,
        xM / METERS_PER_DEGREE,
        accuracyM,
        speedMps = speedMps,
        speedAccuracyMps = speedMps?.let { 0.3 },
    )

    private fun of(samples: List<LocationSample>) = DistanceCandidates().apply { samples.forEach(::onSample) }

    private fun assertNear(
        expectedM: Double,
        actualM: Double,
        toleranceM: Double,
        name: String,
    ) = assertEquals(expectedM, actualM, toleranceM, name)

    @Test
    fun withoutNoiseEveryCandidateIsTheLengthOfTheLine() {
        val c = of(List(601) { sample(it, it * 3.0, 0.0, speedMps = 3.0) })

        assertNear(1800.0, c.cleanM, 1.0, "clean")
        assertNear(1800.0, c.gatedM, 6.0, "gated") // the last step may be shorter than the gate
        assertNear(1800.0, c.speedM, 1.0, "speed")
        assertNear(1800.0, c.mixedM, 1.0, "mixed")
    }

    @Test
    fun aNoisyWalkIsTooLongForTheFirstVersionAndNotForTheSpeed() {
        val x = Noise(1, 3.0)
        val y = Noise(2, 3.0)
        val walk = List(901) { sample(it, it * 1.4 + x.next(), y.next(), speedMps = 1.4) }
        val truthM = 900 * 1.4

        val c = of(walk)

        assertTrue(distanceMeters(walk) > truthM * 1.08, "v1 ${distanceMeters(walk)}")
        assertTrue(c.gatedM < c.cleanM, "gated ${c.gatedM}, clean ${c.cleanM}")
        assertNear(truthM, c.speedM, truthM * 0.01, "speed")
        assertNear(truthM, c.mixedM, truthM * 0.01, "mixed")
    }

    @Test
    fun fiveMinutesStandingStillAreNotADistance() {
        val x = Noise(3, 2.0, tauS = 60.0)
        val y = Noise(4, 2.0, tauS = 60.0)
        val still = List(301) { sample(it, x.next(), y.next(), speedMps = 0.0) }

        val c = of(still)

        assertTrue(distanceMeters(still) > 50, "v1 ${distanceMeters(still)}")
        assertTrue(c.gatedM < distanceMeters(still) / 2, "gated ${c.gatedM}")
        assertEquals(0.0, c.speedM)
    }

    @Test
    fun aTightCurveIsNotCut() {
        val radiusM = 20.0
        val curve = List(601) { sample(it, radiusM * cos(it * 0.15), radiusM * sin(it * 0.15), speedMps = 3.0) }

        val c = of(curve)

        assertNear(1800.0, c.cleanM, 5.0, "clean")
        assertNear(1800.0, c.gatedM, 36.0, "gated") // 2 %: the chords of a step of 6 m
    }

    @Test
    fun aFixNobodyCanReachAndAPoorOneAddNothing() {
        val line = List(11) { sample(it, it * 3.0, 0.0) }.toMutableList()
        line[5] = sample(5, 15.0, 400.0)
        line[8] = sample(8, 24.0, 60.0, accuracyM = 80.0)

        assertTrue(distanceMeters(line) > 800, "v1 ${distanceMeters(line)}")
        assertNear(30.0, of(line).cleanM, 0.5, "clean")
    }

    @Test
    fun aHoleIsOneStepAndNotTheSpeedAllAlong() {
        val c = of(listOf(sample(0, 0.0, 0.0, 3.0), sample(300, 100.0, 0.0, 3.0)))

        assertNear(100.0, c.speedM, 0.5, "speed") // not 900
    }

    @Test
    fun aPauseIsNotAStep() {
        val c = DistanceCandidates()
        c.onSample(sample(0, 0.0, 0.0))
        c.onBreak()
        c.onSample(sample(60, 200.0, 0.0))

        assertEquals(listOf(0.0, 0.0, 0.0, 0.0), listOf(c.cleanM, c.gatedM, c.speedM, c.mixedM))
    }
}
