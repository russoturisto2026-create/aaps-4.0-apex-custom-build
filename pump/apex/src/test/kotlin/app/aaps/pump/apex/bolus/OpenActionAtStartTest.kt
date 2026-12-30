package app.aaps.pump.apex.bolus

import app.aaps.pump.apex.aaps.AapsWrite
import app.aaps.pump.apex.bolus.JournalBench.Companion.NOW_MS
import app.aaps.pump.apex.bolus.JournalBench.Companion.at
import app.aaps.pump.apex.bolus.JournalBench.Companion.ten
import app.aaps.pump.apex.protocol.ApexJournalAnswer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Our bolus is open, its kept day is gone, and the pump has new records over the old cells. */
class OpenActionAtStartTest {

    private val bench = JournalBench()

    /** The pump answered since the past: our one bolus on top of the records already kept. */
    private val answer = listOf(at(16, 7)) + ten()
    private val acceptedAt = NOW_MS + 60_000L
    private val nowMs = NOW_MS + 5 * 60_000L

    private fun prepared() {
        bench.past(ten(), dayRaw = 80)
        // The answer has one record more than the ten kept; this pump journal is not full in this case.
        bench.full = false
        bench.written.clear()
        bench.ours(acceptedAt, units = 0.175, deliveredUnits = 0.175)
        repeat(3) { bench.thenWhole(answer) }
    }

    /** The kept day is 3 November; this answer is of 4 November, so no bolus move can be held against it. */
    private fun daysWithoutKeptDay() = ApexJournalAnswer(listOf(JournalBench.day(bolusRaw = 7, dayOfMonth = 4, index = 0)), 1)

    @Test
    fun `records in old cells with no kept day - the whole journal is settled and the open bolus closes`() {
        prepared()
        assertTrue(bench.settleWith(answer, daysWithoutKeptDay(), nowMs = nowMs))
        assertTrue(bench.openCommands().isEmpty(), "the open bolus is still waiting")
        assertTrue(bench.traced().any { it == "bolus_open_action_journal_reset" })
        assertEquals(1, bench.wholeReads, "one whole read for the rare recovery")
        assertTrue(bench.store.cells(bench.serial).none { it.open })
    }

    @Test
    fun `the whole closed-day answer is reused and no second radio read happens`() {
        prepared()
        assertTrue(bench.settleWith(answer, daysWithoutKeptDay(), nowMs = nowMs, wholeJournal = true))
        assertTrue(bench.openCommands().isEmpty())
        assertTrue(bench.traced().any { it == "bolus_open_action_journal_reset" })
        assertEquals(0, bench.wholeReads, "the closed-day answer already held the whole journal")
    }

    @Test
    fun `a repeated empty answer in recovery goes to JournalFailure, not a silent wait`() {
        prepared()
        bench.dropQueued()
        repeat(3) { bench.thenWhole(emptyList(), recordCount = 0) }
        val settled = bench.settleWith(emptyList(), daysWithoutKeptDay(), nowMs = nowMs)
        assertTrue(settled, "upstream JournalFailure settles the failed journal and tells the user")
        assertTrue(bench.written.any { it is AapsWrite.JournalFailed }, "the empty journal must be told")
        assertFalse(bench.traced().any { it == "bolus_open_action_journal_reset" })
    }

    @Test
    fun `one empty flicker then records - the retry recovers without JournalFailure`() {
        prepared()
        bench.dropQueued()
        bench.thenWhole(emptyList(), recordCount = 0)
        bench.thenWhole(answer)
        assertTrue(bench.settleWith(answer, daysWithoutKeptDay(), nowMs = nowMs))
        assertTrue(bench.openCommands().isEmpty())
        assertEquals(2, bench.wholeReads, "one empty read is repeated, then the answer lays")
        assertFalse(bench.written.any { it is AapsWrite.JournalFailed })
    }

}
