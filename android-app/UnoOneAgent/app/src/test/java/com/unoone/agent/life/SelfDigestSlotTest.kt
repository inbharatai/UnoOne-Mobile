package com.unoone.agent.life

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDigestSlotTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private fun expect(y: Int, mo: Int, d: Int, h: Int) = at(y, mo, d, h, 0)

    @Test fun `before the morning slot goes to 08_00 today`() {
        assertEquals("morning", expect(2026, 12, 27, 8), SelfDigestWorker.nextSlot(at(2026, 12, 27, 6, 30), zone))
    }

    @Test fun `between the slots goes to 20_00`() {
        assertEquals(expect(2026, 12, 27, 20), SelfDigestWorker.nextSlot(at(2026, 12, 27, 9, 15), zone))
    }

    @Test fun `after the evening slot goes to tomorrow 08_00`() {
        assertEquals(expect(2026, 12, 28, 8), SelfDigestWorker.nextSlot(at(2026, 12, 27, 21, 5), zone))
    }

    @Test fun `a slot exactly now rolls to the next one`() {
        assertEquals(expect(2026, 12, 27, 20), SelfDigestWorker.nextSlot(at(2026, 12, 27, 8, 0), zone))
        assertEquals(expect(2026, 12, 28, 8), SelfDigestWorker.nextSlot(at(2026, 12, 27, 20, 0), zone))
    }

    @Test fun `the evening boundary is included from one minute before`() {
        assertEquals(expect(2026, 12, 27, 20), SelfDigestWorker.nextSlot(at(2026, 12, 27, 19, 59), zone))
    }
    @Test fun coldStartAndWorkerChooseOneSuccessorWithoutReplacingCurrentSlot() {
        val morning = at(2026, 12, 27, 8, 0)
        val evening = at(2026, 12, 27, 20, 0)
        val next = SelfDigestWorker.slotName(SelfDigestWorker.nextSlot(morning, zone))
        assertEquals(SelfDigestWorker.slotName(evening), next)
        org.junit.Assert.assertNotEquals(SelfDigestWorker.slotName(morning), next)
        assertEquals(next, SelfDigestWorker.slotName(SelfDigestWorker.nextSlot(morning + 1000, zone)))
    }

    @Test fun staleJobsCannotSendInAnotherWindowOrAfterAZoneChange() {
        val morning = at(2026, 12, 27, 8, 0)
        val evening = at(2026, 12, 27, 20, 0)
        org.junit.Assert.assertFalse(SelfDigestWorker.currentSlot(-1, morning, zone))
        org.junit.Assert.assertFalse(SelfDigestWorker.currentSlot(morning, morning - 1, zone))
        org.junit.Assert.assertTrue(SelfDigestWorker.currentSlot(morning, morning, zone))
        org.junit.Assert.assertTrue(SelfDigestWorker.currentSlot(morning, evening - 1, zone))
        org.junit.Assert.assertFalse(SelfDigestWorker.currentSlot(morning, evening, zone))
        org.junit.Assert.assertFalse(SelfDigestWorker.currentSlot(morning, morning, java.time.ZoneId.of("Europe/Paris")))
    }

    @Test fun eachCalendarDayHasTwoLocalSlotsEvenAsUtcOffsetsChange() {
        for (name in listOf("Asia/Kolkata", "America/New_York", "Europe/Berlin", "Australia/Lord_Howe", "Asia/Kathmandu")) {
            val location = ZoneId.of(name)
            val start = java.time.LocalDate.of(2027, 1, 1)
            var previous = start.atStartOfDay(location).toInstant().toEpochMilli()
            repeat(365) { offset ->
                for (hour in listOf(8, 20)) {
                    val expected = start.plusDays(offset.toLong()).atTime(hour, 0).atZone(location).toInstant().toEpochMilli()
                    val next = SelfDigestWorker.nextSlot(previous, location)
                    assertEquals(name, expected, next)
                    org.junit.Assert.assertTrue(SelfDigestWorker.currentSlot(next, next, location))
                    org.junit.Assert.assertFalse(SelfDigestWorker.currentSlot(previous, next, location))
                    previous = next
                }
            }
        }
    }

    @Test fun onlyContentionBeforeOpeningTheDraftCanRetryOnce() {
        val busy = com.unoone.agent.safety.SelfSendLane.BUSY
        org.junit.Assert.assertTrue(SelfDigestWorker.canRetry(busy, false))
        org.junit.Assert.assertFalse(SelfDigestWorker.canRetry(busy, true))
        for (reason in com.unoone.agent.phonecontrol.ScreenAccess.messages + "Unexpected draft. Review WhatsApp manually.") {
            org.junit.Assert.assertFalse(SelfDigestWorker.canRetry(reason, false))
        }
    }

    @Test fun noCalendarDataIsDifferentFromAnEmptyTwelveHourWindow() {
        assertEquals("• I couldn't read your calendar.", SelfDigestWorker.calendarNotice(null))
        assertEquals("• Nothing on the calendar in the next 12 hours.", SelfDigestWorker.calendarNotice(0))
        org.junit.Assert.assertNull(SelfDigestWorker.calendarNotice(1))
    }
}
