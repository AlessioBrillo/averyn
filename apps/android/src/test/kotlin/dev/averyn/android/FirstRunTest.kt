package dev.averyn.android

import android.Manifest
import kotlin.test.Test
import kotlin.test.assertEquals

class FirstRunTest {
    private fun stepsOn(
        sdk: Int,
        granted: Set<String>,
        answers: Map<FirstRunStep, Boolean> = emptyMap(),
    ): List<FirstRunStep> {
        val held = granted.toMutableSet()
        return generateSequence(FirstRunStep.WELCOME) { step ->
            if (answers[step] == true) held += firstRunPermissions(step, sdk) { it in held }
            firstRunNext(step, sdk) { it in held }
        }.toList()
    }

    @Test
    fun aNewPhoneSeesEveryStepWhenItAllowsTheLocation() {
        assertEquals(
            FirstRunStep.entries.toList(),
            stepsOn(34, emptySet(), mapOf(FirstRunStep.LOCATION to true)),
        )
    }

    @Test
    fun notNowOnTheLocationSkipsItsSecondHalfAndGoesOn() {
        assertEquals(
            listOf(
                FirstRunStep.WELCOME,
                FirstRunStep.LOCATION,
                FirstRunStep.NOTIFICATIONS,
                FirstRunStep.SENSOR,
            ),
            stepsOn(34, emptySet()),
        )
    }

    @Test
    fun anApproximateLocationIsAskedAgainWithThePreciseOne() {
        val coarse = setOf(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            firstRunPermissions(FirstRunStep.LOCATION, 34) { it in coarse },
        )
    }

    @Test
    fun anOldAndroidIsNotAskedForWhatItDoesNotHave() {
        // Android 8: only the location exists as a question.
        assertEquals(
            listOf(FirstRunStep.WELCOME, FirstRunStep.LOCATION),
            stepsOn(26, emptySet(), mapOf(FirstRunStep.LOCATION to true)),
        )
        assertEquals(
            listOf(FirstRunStep.WELCOME),
            stepsOn(26, setOf(Manifest.permission.ACCESS_FINE_LOCATION)),
        )
    }
}
