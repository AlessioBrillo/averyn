package dev.averyn.client

import dev.averyn.tracking.SplitCue
import kotlin.test.Test
import kotlin.test.assertEquals

class CueSentenceTest {
    private fun cue(
        index: Int,
        totalS: Long,
        splitS: Long,
        bpm: Int? = null,
        unitM: Double = 1_000.0,
    ) = SplitCue(index, totalS * 1_000, splitS * 1_000, unitM, bpm)

    @Test
    fun bothLanguagesSayTheBoundaryTheTimeThePaceAndTheHeartRate() {
        val third = cue(3, 940, 312, bpm = 148)
        assertEquals(
            "Kilometre 3. Time 15 minutes 40. Pace 5 12 per kilometre. Heart rate 148.",
            cueSentence(third, CueLanguage.ENGLISH),
        )
        assertEquals(
            "Chilometro 3. Tempo 15 minuti e 40. Passo 5 e 12 al chilometro. Battito 148.",
            cueSentence(third, CueLanguage.ITALIAN),
        )
    }

    @Test
    fun milesAndNoStrap() {
        val first = cue(1, 485, 485, unitM = METERS_PER_MILE)
        assertEquals("Mile 1. Time 8 minutes 5. Pace 8 oh 5 per mile.", cueSentence(first, CueLanguage.ENGLISH))
        assertEquals("Miglio 1. Tempo 8 minuti e 5. Passo 8 e 5 al miglio.", cueSentence(first, CueLanguage.ITALIAN))
    }

    @Test
    fun hoursWholeMinutesAndASplitUnderAMinute() {
        val fast = cue(40, 3_601, 59)
        assertEquals(
            "Kilometre 40. Time 1 hour 1 second. Pace 59 seconds per kilometre.",
            cueSentence(fast, CueLanguage.ENGLISH),
        )
        assertEquals(
            "Chilometro 40. Tempo 1 ora e 1 secondo. Passo 59 secondi al chilometro.",
            cueSentence(fast, CueLanguage.ITALIAN),
        )
        val slow = cue(2, 7_260, 3_600)
        assertEquals(
            "Kilometre 2. Time 2 hours 1 minute. Pace 1 hour per kilometre.",
            cueSentence(slow, CueLanguage.ENGLISH),
        )
        assertEquals(
            "Chilometro 2. Tempo 2 ore e 1 minuto. Passo 1 ora al chilometro.",
            cueSentence(slow, CueLanguage.ITALIAN),
        )
    }

    @Test
    fun theLanguageIsTheOneOfTheAppAndEnglishOtherwise() {
        assertEquals(CueLanguage.ITALIAN, CueLanguage.of("it-IT"))
        assertEquals(CueLanguage.ITALIAN, CueLanguage.of("it"))
        assertEquals(CueLanguage.ENGLISH, CueLanguage.of("de-DE"))
    }
}
