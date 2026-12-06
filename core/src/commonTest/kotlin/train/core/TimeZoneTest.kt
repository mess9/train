package train.core

import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Одинаковые правила именованных зон на JVM и в браузере, включая прошлые смещения и DST. */
class TimeZoneTest {
    @Test
    fun namedZonesKeepLocalDayAndFractionalOffsets() {
        val at = Instant.parse("2026-11-30T22:15:00Z")
        for ((id, local) in listOf(
            "Asia/Yerevan" to "2026-12-01T02:15",
            "Asia/Kathmandu" to "2026-12-01T04:00",
            "America/New_York" to "2026-11-30T17:15",
            "Pacific/Kiritimati" to "2026-12-01T12:15",
        )) {
            assertEquals(local, at.toLocalDateTime(TimeZone.of(id)).toString(), id)
            assertTrue(id in TimeZone.availableZoneIds, id)
        }
    }

    @Test
    fun regionUsesOffsetAtInstantRatherThanCurrentOffset() {
        val zone = TimeZone.of("Europe/Berlin")
        assertEquals(3600, zone.offsetAt(Instant.parse("2026-01-15T12:00:00Z")).totalSeconds)
        assertEquals(7200, zone.offsetAt(Instant.parse("2026-07-15T12:00:00Z")).totalSeconds)
        assertEquals("2026-03-29T01:59", Instant.parse("2026-03-29T00:59:00Z").toLocalDateTime(zone).toString())
        assertEquals("2026-03-29T03:00", Instant.parse("2026-03-29T01:00:00Z").toLocalDateTime(zone).toString())
    }
}
