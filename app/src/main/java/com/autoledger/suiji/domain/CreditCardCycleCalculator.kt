package com.autoledger.suiji.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class BillingCycleWindow(
    val startDate: LocalDate,
    val endDateInclusive: LocalDate,
    val startMillis: Long,
    val endMillisExclusive: Long,
    val nextRepaymentDate: LocalDate
) {
    private val fmt = DateTimeFormatter.ofPattern("MM/dd")
    val displayRange: String
        get() = "${startDate.format(fmt)} - ${endDateInclusive.format(fmt)}"
}

object CreditCardCycleCalculator {

    fun currentCycle(
        billingDay: Int,
        repaymentDay: Int,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): BillingCycleWindow {
        val safeBillingDay = billingDay.coerceIn(1, 28)
        val safeRepayDay = repaymentDay.coerceIn(1, 28)

        val currentYm = YearMonth.from(today)
        val thisMonthBillDate = currentYm.atDay(minOf(safeBillingDay, currentYm.lengthOfMonth()))

        val endDateInclusive: LocalDate
        val startDate: LocalDate

        if (!today.isAfter(thisMonthBillDate)) {
            // Today <= this month's billing day -> cycle is (prevBill + 1 day) .. thisMonthBillDate
            val prevYm = currentYm.minusMonths(1)
            val prevBillDate = prevYm.atDay(minOf(safeBillingDay, prevYm.lengthOfMonth()))
            startDate = prevBillDate.plusDays(1)
            endDateInclusive = thisMonthBillDate
        } else {
            // Today > this month's billing day -> cycle is (thisMonthBill + 1 day) .. nextMonthBillDate
            val nextYm = currentYm.plusMonths(1)
            val nextBillDate = nextYm.atDay(minOf(safeBillingDay, nextYm.lengthOfMonth()))
            startDate = thisMonthBillDate.plusDays(1)
            endDateInclusive = nextBillDate
        }

        val repayYm = if (safeRepayDay > safeBillingDay) {
            YearMonth.from(endDateInclusive)
        } else {
            YearMonth.from(endDateInclusive).plusMonths(1)
        }
        val nextRepaymentDate = repayYm.atDay(minOf(safeRepayDay, repayYm.lengthOfMonth()))

        val startMillis = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMillisExclusive = endDateInclusive.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        return BillingCycleWindow(
            startDate = startDate,
            endDateInclusive = endDateInclusive,
            startMillis = startMillis,
            endMillisExclusive = endMillisExclusive,
            nextRepaymentDate = nextRepaymentDate
        )
    }
}
