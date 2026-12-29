package dev.averyn.sensors

/** The two characteristics of what `signal_quality` covers. */
val synapseFeatureCharacteristics: List<String> =
    listOf(SYNAPSE_FEATURE_CHARACTERISTIC_UUID, SYNAPSE_STATUS_CHARACTERISTIC_UUID)

/** Whether a consent covers something only a band sends, which needs an encrypted link (contract 2.6). */
val SynapseConsents.anyOfTheBand: Boolean get() = signalQuality || rawSignals

/**
 * The characteristics to subscribe to after connecting, in order. Nothing without its grant (ADR-0026): the feature
 * and status notifications under `signal_quality` (the only scope under which the recorder writes them), the raw
 * research streams under `raw_signals`. The standard heart rate needs no consent and is not in this plan.
 */
fun synapseNotifyPlan(consents: SynapseConsents): List<String> =
    buildList {
        if (consents.signalQuality) addAll(synapseFeatureCharacteristics)
        if (consents.rawSignals) addAll(SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.values)
    }
