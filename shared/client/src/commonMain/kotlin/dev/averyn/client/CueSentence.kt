package dev.averyn.client

import dev.averyn.tracking.SplitCue
import kotlin.math.roundToLong

/** The languages the cues are said in: the ones of the app. */
enum class CueLanguage(
    val tag: String,
) {
    ENGLISH("en"),
    ITALIAN("it"),
    ;

    companion object {
        /** Italian for an Italian app, English for everything else, as the texts of the apps do. */
        fun of(languageTag: String): CueLanguage =
            if (languageTag == ITALIAN.tag || languageTag.startsWith("it-")) ITALIAN else ENGLISH
    }
}

/**
 * The sentence of a voice cue (TDD-0022 V2): the boundary, the moving time of the activity, the pace of the split and,
 * with a strap, its heart rate. The time of the split alone is not said: over a whole kilometre it is the pace.
 * Words and not `5:12`, which a voice may read as an hour of the day. It holds no place and no name.
 */
fun cueSentence(
    cue: SplitCue,
    language: CueLanguage,
): String {
    val miles = cue.unitM > 1_000
    val total = cue.totalMovingMs / 1_000
    val pace = (cue.splitMovingMs / 1_000.0).roundToLong()
    val parts =
        when (language) {
            CueLanguage.ENGLISH ->
                listOfNotNull(
                    "${if (miles) "Mile" else "Kilometre"} ${cue.index}",
                    "Time ${englishTime(total)}",
                    "Pace ${englishPace(pace)} per ${if (miles) "mile" else "kilometre"}",
                    cue.avgHrBpm?.let { "Heart rate $it" },
                )
            CueLanguage.ITALIAN ->
                listOfNotNull(
                    "${if (miles) "Miglio" else "Chilometro"} ${cue.index}",
                    "Tempo ${italianTime(total)}",
                    "Passo ${italianPace(pace)} al ${if (miles) "miglio" else "chilometro"}",
                    cue.avgHrBpm?.let { "Battito $it" },
                )
        }
    return parts.joinToString(separator = ". ", postfix = ".")
}

private fun count(
    value: Long,
    one: String,
    many: String,
) = "$value ${if (value == 1L) one else many}"

private fun englishTime(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    if (hours == 0L && minutes == 0L) return count(rest, "second", "seconds")
    return listOfNotNull(
        if (hours > 0) count(hours, "hour", "hours") else null,
        if (minutes > 0) count(minutes, "minute", "minutes") else null,
        // After the minutes the unit is understood; after the hours alone it is not.
        if (rest == 0L) {
            null
        } else if (minutes > 0) {
            "$rest"
        } else {
            count(rest, "second", "seconds")
        },
    ).joinToString(" ")
}

private fun italianTime(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    if (hours == 0L && minutes == 0L) return count(rest, "secondo", "secondi")
    return listOfNotNull(
        if (hours > 0) count(hours, "ora", "ore") else null,
        if (minutes > 0) count(minutes, "minuto", "minuti") else null,
        if (rest == 0L) {
            null
        } else if (minutes > 0) {
            "$rest"
        } else {
            count(rest, "secondo", "secondi")
        },
    ).joinToString(" e ")
}

private fun englishPace(seconds: Long): String {
    val rest = seconds % 60
    return when {
        seconds < 60 || rest == 0L -> englishTime(seconds)
        rest < 10 -> "${seconds / 60} oh $rest"
        else -> "${seconds / 60} $rest"
    }
}

private fun italianPace(seconds: Long): String {
    val rest = seconds % 60
    return if (seconds < 60 || rest == 0L) italianTime(seconds) else "${seconds / 60} e $rest"
}
