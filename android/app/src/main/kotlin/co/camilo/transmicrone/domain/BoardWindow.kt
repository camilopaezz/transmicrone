package co.camilo.transmicrone.domain

import java.time.LocalTime

/**
 * The time of day a board opens on its own, in the device's local time.
 *
 * [start] is included and [end] is not, so 6:00–9:00 and 9:00–12:00 do not overlap.
 * An [end] before [start] is on the next day; equal times cover the whole day.
 */
data class BoardWindow(val start: LocalTime, val end: LocalTime) {
    val allDay: Boolean get() = start == end
    val crossesMidnight: Boolean get() = end < start

    operator fun contains(time: LocalTime): Boolean = when {
        allDay -> true
        crossesMidnight -> time >= start || time < end
        else -> time >= start && time < end
    }
}

/** The board to open at [time]. When windows overlap, the first board in the rider's order wins. */
fun List<Board>.scheduledAt(time: LocalTime): Board? = firstOrNull { it.window?.contains(time) == true }
