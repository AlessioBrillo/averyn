package dev.averyn.android

import dev.averyn.android.ble.GattStepper
import dev.averyn.android.ble.Once
import dev.averyn.android.ble.awaitOrFalse
import dev.averyn.android.ble.synapseNotifyPlan
import dev.averyn.sensors.SYNAPSE_FEATURE_CHARACTERISTIC_UUID
import dev.averyn.sensors.SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS
import dev.averyn.sensors.SYNAPSE_STATUS_CHARACTERISTIC_UUID
import dev.averyn.sensors.SynapseConsents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GattStepperTest {
    @Test
    fun aSecondMtuAnswerDoesNotDiscoverTheServicesAgain() {
        val discovery = Once()
        var discoveries = 0
        repeat(2) { discovery.run { discoveries++ } }
        assertEquals(1, discoveries)
    }

    @Test
    fun aStepEndsWithItsCallback() =
        runBlocking {
            val stepper = GattStepper()
            val ok = async { stepper.step(2_000) { true } }
            delay(50)
            stepper.done(true)
            assertTrue(ok.await())
        }

    @Test
    fun aCallbackThatComesBeforeStartReturnsStillCounts() =
        runBlocking {
            val stepper = GattStepper()
            assertTrue(stepper.step(2_000) { stepper.done(true).let { true } })
        }

    @Test
    fun aRefusedCallOrAFailedCallbackOrATimeoutIsAFailedStep() =
        runBlocking {
            val stepper = GattStepper()
            assertFalse(stepper.step(2_000) { false }, "the stack refused the call")
            assertFalse(stepper.step(2_000) { stepper.done(false).let { true } }, "the callback said it failed")
            assertFalse(stepper.step(50) { true }, "no callback in time")
        }

    @Test
    fun stepsRunOneAtATimeInTheOrderTheyWereIssued() =
        runBlocking {
            val stepper = GattStepper()
            val order = mutableListOf<String>()
            val a =
                async {
                    stepper.step(2_000) {
                        order += "a-start"
                        true
                    }
                }
            delay(30)
            val b =
                async {
                    stepper.step(2_000) {
                        order += "b-start"
                        true
                    }
                }
            delay(30)
            assertEquals(listOf("a-start"), order, "b waits for a")
            stepper.done(true)
            a.await()
            delay(30)
            stepper.done(true)
            b.await()
            assertEquals(listOf("a-start", "b-start"), order)
        }

    @Test
    fun nothingIsSubscribedWithoutItsConsent() {
        val features = listOf(SYNAPSE_FEATURE_CHARACTERISTIC_UUID, SYNAPSE_STATUS_CHARACTERISTIC_UUID)
        val raw = SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.values.toList()
        assertEquals(emptyList(), synapseNotifyPlan(SynapseConsents.NONE))
        // Stress alone writes nothing (the recorder needs signal_quality), so it subscribes to nothing either.
        assertEquals(emptyList(), synapseNotifyPlan(SynapseConsents(stressMonitoring = true)))
        assertEquals(features, synapseNotifyPlan(SynapseConsents(signalQuality = true)))
        assertEquals(raw, synapseNotifyPlan(SynapseConsents(rawSignals = true)))
        assertEquals(features + raw, synapseNotifyPlan(SynapseConsents(signalQuality = true, rawSignals = true)))
    }

    @Test
    fun aConnectionThatNeverAnswersIsAFailureNotAWaitForEver() =
        runBlocking {
            assertFalse(CompletableDeferred<Boolean>().awaitOrFalse(50))
            assertTrue(CompletableDeferred(true).awaitOrFalse(50))
            assertFalse(CompletableDeferred(false).awaitOrFalse(50))
        }
}
