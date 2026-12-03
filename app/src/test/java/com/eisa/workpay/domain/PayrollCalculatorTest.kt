package com.eisa.workpay.domain

import com.eisa.workpay.data.ShiftEntity
import com.eisa.workpay.data.WageRateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PayrollCalculatorTest {
    @Test fun cycleStartsOnThe25thAndExcludesNext25th() {
        val start = LocalDate.parse("2027-01-25")
        assertEquals(start, PayrollCalculator.cycleStart(start))
        assertEquals(start, PayrollCalculator.cycleStart(LocalDate.parse("2027-02-24")))
        assertEquals(LocalDate.parse("2027-02-25"), PayrollCalculator.cycleStart(LocalDate.parse("2027-02-25")))
        assertEquals(LocalDate.parse("2027-02-25"), PayrollCalculator.cycleEndExclusive(start))
    }

    @Test fun cycleFilterDoesNotDoubleCountBoundaryDay() {
        val entries = listOf("2027-01-24", "2027-01-25", "2027-02-24", "2027-02-25").mapIndexed { i, d ->
            ShiftEntity(id = i.toLong() + 1, workDate = d, hours = 8.0)
        }
        val janCycle = PayrollCalculator.shiftsInCycle(entries, LocalDate.parse("2027-01-25"))
        assertEquals(listOf("2027-01-25", "2027-02-24"), janCycle.map { it.workDate })
        assertFalse(janCycle.any { it.workDate == "2027-02-25" })
    }

    @Test fun multipleShiftsAreSummedAndOvertimeAppliedOncePerDay() {
        val shifts = listOf(
            ShiftEntity(workDate = "2027-01-26", hours = 8.0),
            ShiftEntity(workDate = "2027-01-26", hours = 4.0)
        )
        val wages = listOf(WageRateEntity(effectiveFrom = "2027-01-01T00:00:00", hourlyRate = 100.0,
            currency = "ل.س", overtimeEnabled = true, overtimeMultiplier = 1.5))
        assertEquals(1400.0, PayrollCalculator.payFor(shifts, wages), 0.001)
        assertEquals(12.0, PayrollCalculator.dailyHours(shifts).getValue("2027-01-26"), 0.001)
    }

    @Test fun historicalRateIsSelectedByEffectiveDate() {
        val wages = listOf(
            WageRateEntity(id = 1, effectiveFrom = "2027-01-01T00:00:00", hourlyRate = 10.0, currency = "ل.س"),
            WageRateEntity(id = 2, effectiveFrom = "2027-02-01T00:00:00", hourlyRate = 20.0, currency = "ل.س")
        )
        assertEquals(10.0, PayrollCalculator.rateFor(LocalDate.parse("2027-01-31"), wages)!!.hourlyRate, 0.001)
        assertEquals(20.0, PayrollCalculator.rateFor(LocalDate.parse("2027-02-01"), wages)!!.hourlyRate, 0.001)
    }
    @Test fun wageChangeAppliesOnlyFromItsEffectiveDate() {
        val wages = listOf(
            WageRateEntity(id = 1, effectiveFrom = "2027-01-01T00:00:00", hourlyRate = 10.0, currency = "ل.س"),
            WageRateEntity(id = 2, effectiveFrom = "2027-02-01T00:00:00", hourlyRate = 25.0, currency = "ل.س")
        )
        val shifts = listOf(
            ShiftEntity(workDate = "2027-01-31", hours = 8.0),
            ShiftEntity(workDate = "2027-02-01", hours = 8.0)
        )
        assertEquals(280.0, PayrollCalculator.payFor(shifts, wages), 0.001)
    }

    @Test fun disabledOvertimePaysAllHoursAtBaseRate() {
        val shifts = listOf(ShiftEntity(workDate = "2027-03-03", hours = 12.0))
        val wages = listOf(WageRateEntity(effectiveFrom = "2027-01-01T00:00:00", hourlyRate = 50.0,
            currency = "ل.س", overtimeEnabled = false, overtimeMultiplier = 1.5))
        assertEquals(600.0, PayrollCalculator.payFor(shifts, wages), 0.001)
    }

    @Test fun dailyHoursAggregatesEachShiftWithoutDuplicatingDays() {
        val shifts = listOf(
            ShiftEntity(workDate = "2027-04-01", hours = 4.0),
            ShiftEntity(workDate = "2027-04-01", hours = 8.0),
            ShiftEntity(workDate = "2027-04-02", hours = 6.0)
        )
        val daily = PayrollCalculator.dailyHours(shifts)
        assertEquals(2, daily.size)
        assertEquals(12.0, daily.getValue("2027-04-01"), 0.001)
        assertEquals(6.0, daily.getValue("2027-04-02"), 0.001)
    }

    @Test fun payIsSeparatedWhenCurrencyChanges() {
        val shifts = listOf(
            ShiftEntity(workDate = "2027-01-31", hours = 8.0),
            ShiftEntity(workDate = "2027-02-01", hours = 8.0)
        )
        val wages = listOf(
            WageRateEntity(effectiveFrom = "2027-01-01T00:00:00", hourlyRate = 10.0, currency = "ل.س"),
            WageRateEntity(effectiveFrom = "2027-02-01T00:00:00", hourlyRate = 2.0, currency = "USD")
        )
        val result = PayrollCalculator.payByCurrency(shifts, wages)
        assertEquals(80.0, result.getValue("ل.س"), 0.001)
        assertEquals(16.0, result.getValue("USD"), 0.001)
        assertTrue(runCatching { PayrollCalculator.payFor(shifts, wages) }.isFailure)
    }

    @Test fun shiftOnTheTwentyFifthBelongsOnlyToNewCycle() {
        val shift = ShiftEntity(workDate = "2027-02-25", hours = 10.0)
        assertTrue(PayrollCalculator.shiftsInCycle(listOf(shift), LocalDate.parse("2027-01-25")).isEmpty())
        assertEquals(1, PayrollCalculator.shiftsInCycle(listOf(shift), LocalDate.parse("2027-02-25")).size)
    }

}
