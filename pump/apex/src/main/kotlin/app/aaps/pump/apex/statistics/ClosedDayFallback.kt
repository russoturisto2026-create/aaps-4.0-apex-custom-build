package app.aaps.pump.apex.statistics

import app.aaps.pump.apex.protocol.ApexBolusRecord
import app.aaps.pump.apex.protocol.ApexDailyRecord
import app.aaps.pump.apex.protocol.ApexProtocol
import app.aaps.pump.apex.protocol.ApexRead
import app.aaps.pump.apex.protocol.ApexResponseFrame
import app.aaps.pump.apex.protocol.ApexStamp
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Firmware 6.27 answers the newest-days read with closed days only. Its first record is dated before
 * the pump's current day and already holds a whole day. v4 counted that record as today and compared it
 * with the Status V1 counter of today. This object describes the current day for that firmware without
 * changing the closed days kept for the daily totals.
 */
object ClosedDayFallback {

    /** True when the first dated daily record belongs to an earlier pump day than the pump clock [pumpClockSeconds]. */
    fun closedDaysOnly(days: List<ApexDailyRecord>, pumpClockSeconds: Long): Boolean {
        val newest = days.firstOrNull()?.takeIf { it.hasDate } ?: return false
        return newest.dayClockSeconds < todayKey(pumpClockSeconds)
    }

    /**
     * The current pump day key from the pump wall clock. The phone time and time zone must not choose
     * the day: the pump counts deliveredTodayUnits by its own clock, and a phone changed to another
     * zone would make a normal partial day look like a closed day near midnight.
     */
    fun todayKey(pumpClockSeconds: Long): Long = Math.floorDiv(pumpClockSeconds, SECONDS_PER_DAY) * SECONDS_PER_DAY

    /**
     * Delivered boluses of the pump day [dayKey], U: the records of that pump wall day only, immediate
     * and extended parts together. A record without a date cannot be placed and is left out. Records
     * crossed at midnight stay on the date the pump stamped. The caller passes the records read
     * whole on start, or keeps the delta of the next journal read.
     */
    fun bolusOnDay(records: List<ApexBolusRecord>, dayKey: Long): Double {
        val sum = records.asSequence()
            .filter { !it.dateBroken }
            .filter { Math.floorDiv(it.clockSeconds, SECONDS_PER_DAY) * SECONDS_PER_DAY == dayKey }
            .sumOf { it.totalDeliveredUnits }
        return ApexProtocol.onStep(sum)
    }

    private const val SECONDS_PER_DAY = 86_400L

    /**
     * A daily record as the read answer would carry it, for the current day this firmware does not send.
     * The frame is marked as synthetic only by its origin, not by its bytes; every consumer decodes it as
     * a usual latest-daily record. The fields are whole pump steps. The read answer must never be saved
     * as a pump frame for a closed historical day without this origin being known.
     */
    fun read(record: ApexDailyRecord): ApexRead<ApexDailyRecord> {
        val raw = ByteArray(ApexDailyRecord.RECORD_SIZE)
        raw[0] = ApexResponseFrame.MARKER
        raw[4] = ApexProtocol.HistoryOpcode.LATEST_DAILY_STATS
        raw[5] = record.index.toByte()
        fun put16(at: Int, units: Double) {
            val value = (units / ApexProtocol.DOSE_SCALE).roundToInt().coerceIn(0, 0xFFFF)
            raw[at] = (value and 0xFF).toByte()
            raw[at + 1] = (value shr 8).toByte()
        }
        put16(6, record.bolusUnits)
        put16(8, record.basalUnits)
        put16(10, record.tbrUnits)
        val date = Instant.ofEpochSecond(record.dayClockSeconds).atOffset(ZoneOffset.UTC)
        // Old protocol pumps read dates as binary coded decimal. Encode in the form the link decodes.
        fun stamp(plain: Int): Byte = if (ApexStamp.digits) ((plain / 10) shl 4 or (plain % 10)).toByte() else plain.toByte()
        raw[12] = stamp(date.year - 2000)
        raw[13] = stamp(date.monthValue)
        raw[14] = stamp(date.dayOfMonth)
        val frame = ApexResponseFrame(raw)
        return ApexRead(frame, ApexDailyRecord.decode(frame) ?: error("a synthetic daily record must decode"))
    }

    /**
     * The current day as far as the pump can tell it on this firmware: the trusted Status V1 counter is
     * the total. Boluses are what the pump journal says went in today; the rest is basal. No delivery is
     * put under temporary basal here: v4 uses the sum of basal and temporary basal for its periods, and
     * the pump counter alone cannot split the two. [bolusTodayUnits] is limited to the counter so a
     * journal read ahead of the counter can never make a negative basal.
     *
     * The basal part is not monotonic while a bolus runs: its record is written only when it ends, so
     * the counter grows before the bolus sum does. The basal part then falls on the completed record.
     * The kept day fails its holds check, so the gates may read again and the copy is replaced whole.
     * This direction is safe: the final sums still add up to the counter. The separate temporary basal
     * column is approximate for the same reason; only the sum of the two basal parts is relied on.
     */
    fun today(counterUnits: Double, bolusTodayUnits: Double, dayClockSeconds: Long): ApexDailyRecord {
        val total = ApexProtocol.onStep(counterUnits.coerceAtLeast(0.0))
        val bolus = ApexProtocol.onStep(min(bolusTodayUnits.coerceAtLeast(0.0), total))
        val basal = ApexProtocol.onStep((total - bolus).coerceAtLeast(0.0))
        return ApexDailyRecord(index = 0, bolusUnits = bolus, basalUnits = basal, tbrUnits = 0.0, dayClockSeconds = dayClockSeconds)
    }
}