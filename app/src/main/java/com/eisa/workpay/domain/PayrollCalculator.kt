package com.eisa.workpay.domain

import com.eisa.workpay.data.ShiftEntity
import com.eisa.workpay.data.WageRateEntity
import java.time.LocalDate

/**
 * Pure payroll rules. A pay cycle is [25th, 25th): the first day is included
 * and the next month's 25th is excluded.
 */
object PayrollCalculator {
    fun cycleStart(date: LocalDate): LocalDate =
        if (date.dayOfMonth >= 25) date.withDayOfMonth(25)
        else date.minusMonths(1).withDayOfMonth(25)

    fun cycleEndExclusive(start: LocalDate): LocalDate =
        start.plusMonths(1).withDayOfMonth(25)

    fun shiftsInCycle(shifts: List<ShiftEntity>, start: LocalDate): List<ShiftEntity> {
        val end = cycleEndExclusive(start)
        return shifts.filter {
            val date = LocalDate.parse(it.workDate)
            !date.isBefore(start) && date.isBefore(end)
        }
    }

    fun rateFor(date: LocalDate, wages: List<WageRateEntity>): WageRateEntity? =
        wages.asSequence()
            .filter { !LocalDate.parse(it.effectiveFrom.take(10)).isAfter(date) }
            .maxByOrNull { it.effectiveFrom }

    /**
     * Overtime is calculated once per calendar day, after the first 8 hours.
     * Since shifts have no start/end times, overtime is allocated proportionally
     * across that day's shifts. This avoids depending on insertion order.
     */
    fun payByCurrency(
        shifts: List<ShiftEntity>,
        wages: List<WageRateEntity>,
        dailyRegularLimit: Double = 8.0
    ): Map<String, Double> {
        require(dailyRegularLimit.isFinite() && dailyRegularLimit >= 0.0)
        val totals = linkedMapOf<String, Double>()
        shifts.groupBy { it.workDate }.values.forEach { dayShifts ->
            val day = LocalDate.parse(dayShifts.first().workDate)
            val rate = rateFor(day, wages) ?: return@forEach
            val totalHours = dayShifts.sumOf { it.hours }
            val overtimeHours = if (rate.overtimeEnabled) (totalHours - dailyRegularLimit).coerceAtLeast(0.0) else 0.0
            val regularHours = totalHours - overtimeHours
            val earned = regularHours * rate.hourlyRate +
                overtimeHours * rate.hourlyRate * if (rate.overtimeEnabled) rate.overtimeMultiplier else 1.0
            totals[rate.currency] = (totals[rate.currency] ?: 0.0) + earned
        }
        return totals
    }

    /** Convenience for callers that know all entries use one currency. */
    fun payFor(shifts: List<ShiftEntity>, wages: List<WageRateEntity>, dailyRegularLimit: Double = 8.0): Double {
        val breakdown = payByCurrency(shifts, wages, dailyRegularLimit)
        require(breakdown.keys.size <= 1) { "لا يمكن جمع مستحقات بعملات مختلفة" }
        return breakdown.values.sum()
    }

    fun dailyHours(shifts: List<ShiftEntity>): Map<String, Double> =
        shifts.groupBy { it.workDate }.mapValues { (_, entries) -> entries.sumOf { it.hours } }
}
