package com.autoledger.suiji

import com.autoledger.suiji.domain.CreditCardCycleCalculator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CreditCardCycleCalculatorTest {

    @Test
    fun cycleAfterBillingDaySpansIntoNextMonth() {
        val cycle = CreditCardCycleCalculator.currentCycle(
            billingDay = 10,
            repaymentDay = 28,
            today = LocalDate.of(2026, 12, 25)
        )
        assertEquals(LocalDate.of(2026, 12, 11), cycle.startDate)
        assertEquals(LocalDate.of(2027, 1, 10), cycle.endDateInclusive)
        assertEquals(LocalDate.of(2027, 1, 28), cycle.nextRepaymentDate)
    }

    @Test
    fun cycleOnOrBeforeBillingDayEndsThisMonth() {
        val cycle = CreditCardCycleCalculator.currentCycle(
            billingDay = 10,
            repaymentDay = 5,
            today = LocalDate.of(2026, 12, 10)
        )
        assertEquals(LocalDate.of(2026, 11, 11), cycle.startDate)
        assertEquals(LocalDate.of(2026, 12, 10), cycle.endDateInclusive)
        assertEquals(LocalDate.of(2027, 1, 5), cycle.nextRepaymentDate)
    }
}
