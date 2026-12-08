package dev.averyn.client

/**
 * The part of the day an activity started in, for the title shown when the owner wrote none (TDD-0019 F6). The app
 * builds the words in the viewer's language; nothing generated is stored.
 */
enum class DayPart {
    MORNING,
    AFTERNOON,
    EVENING,
    NIGHT,
    ;

    companion object {
        /** [localHour] is 0..23 in the viewer's time zone. */
        fun of(localHour: Int): DayPart =
            when (localHour) {
                in 5..11 -> MORNING
                in 12..17 -> AFTERNOON
                in 18..21 -> EVENING
                else -> NIGHT
            }
    }
}
