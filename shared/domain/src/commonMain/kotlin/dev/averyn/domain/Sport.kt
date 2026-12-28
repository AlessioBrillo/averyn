package dev.averyn.domain

/** Sports supported by MVP-0. See TDD-0001 §5.3. */
enum class Sport {
    RUN,
    RIDE,
    WALK,
    HIKE,

    /** Recorded from a sensor alone, with no location (ADR-0044): no distance, pace, track or GPS quality. */
    INDOOR,
    ;

    /** Whether an activity of this kind is made of positions. */
    val usesLocation: Boolean get() = this != INDOOR
}
