package ch.teamorg

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime

/**
 * material3 is compiled against kotlinx-datetime 0.7 and calls toLocalDateTime on
 * kotlin.time.Instant. If the forced kotlinx-datetime version drops that overload again,
 * this test stops compiling (and on iOS stops linking) instead of the app crashing at
 * runtime with IrLinkageError (Sentry TEAMORG-MOBILE-4).
 */
class DatetimeLinkageTest {

    @OptIn(ExperimentalTime::class)
    @Test
    fun test_toLocalDateTime_kotlinTimeInstant_convertsInUtc() {
        val instant = kotlin.time.Instant.fromEpochSeconds(0)

        assertEquals(LocalDateTime(1970, 1, 1, 0, 0), instant.toLocalDateTime(TimeZone.UTC))
    }

    @Test
    fun test_toLocalDateTime_legacyInstant_convertsInUtc() {
        val instant = kotlinx.datetime.Instant.fromEpochSeconds(0)

        assertEquals(LocalDateTime(1970, 1, 1, 0, 0), instant.toLocalDateTime(TimeZone.UTC))
    }
}
