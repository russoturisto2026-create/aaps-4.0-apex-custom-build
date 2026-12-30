package app.aaps.pump.apex.statistics

import app.aaps.pump.apex.protocol.ApexBolusRecord
import app.aaps.pump.apex.protocol.ApexDailyRecord
import app.aaps.pump.apex.protocol.ApexStamp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Firmware 6.27 answers the newest-days read with completed days only. The pump clock decides its day. */
class ClosedDayFallbackTest {

    private val today = 1_797_811_200L
    private val pumpClock = today + 20 * 3600L + 16 * 60L + 30L
    private fun day(key: Long, bolus: Double, basal: Double, tbr: Double) = ApexDailyRecord(0, bolus, basal, tbr, key)

    @Test
    fun `first record dated yesterday is closed days only`() {
        val yesterday = day(1_797_724_800L, 36.8, 0.05, 26.175)
        assertTrue(ClosedDayFallback.closedDaysOnly(listOf(yesterday), pumpClock))
    }

    @Test
    fun `first record of the current pump day is a normal partial day`() {
        val todayKey = ClosedDayFallback.todayKey(pumpClock)
        assertEquals(today, todayKey)
        assertFalse(ClosedDayFallback.closedDaysOnly(listOf(day(todayKey, 1.0, 0.2, 0.0)), pumpClock))
    }

    @Test
    fun `pump day follows pump wall clock not the phone time zone`() {
        // Phone in a far zone could already be on the next day while the pump is still on its last minutes.
        assertEquals(today, ClosedDayFallback.todayKey(today + 84_000L))
        assertFalse(ClosedDayFallback.closedDaysOnly(listOf(day(today, 2.0, 1.0, 0.0)), today + 84_000L))
    }

    @Test
    fun `today from the counter and journal splits into bolus and basal and adds up exactly`() {
        val synth = ClosedDayFallback.today(counterUnits = 38.35, bolusTodayUnits = 12.4, dayClockSeconds = today)
        assertEquals(38.35, synth.totalUnits, 1e-9)
        assertEquals(12.4, synth.bolusUnits, 1e-9)
        assertEquals(25.95, synth.basalUnits, 1e-9)
        assertEquals(0.0, synth.tbrUnits, 1e-9)
        assertTrue(synth.hasDate)
    }

    @Test
    fun `bolus today includes immediate and extended delivery of this pump day only`() {
        fun record(at: Long, deliveredRaw: Int, extendedRaw: Int = 0, broken: Boolean = false) =
            ApexBolusRecord(0, at, deliveredRaw, deliveredRaw, extendedRaw, extendedRaw, broken)
        val records = listOf(
            record(today + 20 * 3600, deliveredRaw = 400),
            record(today - 3600, deliveredRaw = 800),
            record(today + 21 * 3600, deliveredRaw = 100, extendedRaw = 200),
            record(today + 22 * 3600, deliveredRaw = 400, broken = true)
        )
        assertEquals(17.5, ClosedDayFallback.bolusOnDay(records, today), 1e-9)
    }

    @Test
    fun `synthetic today survives the frame format used by snapshots and consumers`() {
        val record = ClosedDayFallback.today(counterUnits = 48.675, bolusTodayUnits = 1.25, dayClockSeconds = today)
        val decoded = ClosedDayFallback.read(record).record
        assertEquals(today, decoded.dayClockSeconds)
        assertEquals(1.25, decoded.bolusUnits, 1e-9)
        assertEquals(47.425, decoded.basalUnits, 1e-9)
        assertEquals(0.0, decoded.tbrUnits, 1e-9)
        assertEquals(48.675, decoded.totalUnits, 1e-9)
        assertTrue(decoded.hasDate)
    }

    @Test
    fun `synthetic date is binary coded decimal when the pump link uses old stamps`() {
        val old = ApexStamp.digits
        try {
            ApexStamp.digits = true
            val key = LocalDate.of(2025, 5, 15).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
            val record = ClosedDayFallback.today(counterUnits = 3.0, bolusTodayUnits = 1.0, dayClockSeconds = key)
            val read = ClosedDayFallback.read(record)
            assertEquals(0x25, read.frame.raw[12].toInt() and 0xFF)
            assertEquals(key, read.record.dayClockSeconds)
            assertTrue(read.record.hasDate)
        } finally {
            ApexStamp.digits = old
        }
    }

    @Test
    fun `an empty journal gives zero bolus for the day`() {
        assertEquals(0.0, ClosedDayFallback.bolusOnDay(emptyList(), today), 1e-9)
    }

    @Test
    fun `journal ahead of the counter never gives a negative basal or more bolus than delivered today`() {
        val synth = ClosedDayFallback.today(counterUnits = 38.35, bolusTodayUnits = 99.0, dayClockSeconds = today)
        assertEquals(38.35, synth.bolusUnits, 1e-9)
        assertEquals(0.0, synth.basalUnits, 1e-9)
        assertEquals(38.35, synth.totalUnits, 1e-9)
    }
}
