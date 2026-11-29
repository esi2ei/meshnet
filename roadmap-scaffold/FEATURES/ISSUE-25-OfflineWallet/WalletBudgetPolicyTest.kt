package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class WalletBudgetPolicyTest {
    @Test fun spendingCannotCrossDailyCap() {
        val budget = WalletBudget("primary", dailyCap = 10_000, spentToday = 9_000, alertPercent = 80)
        assertTrue(BudgetCapsAlertsAndRecovery.maySpend(budget, 1_000))
        assertFalse(BudgetCapsAlertsAndRecovery.maySpend(budget, 1_001))
    }

    @Test fun alertUsesConfiguredPercentageWithoutOverflow() {
        val budget = WalletBudget("primary", dailyCap = 9_000_000_000_000, spentToday = 8_100_000_000_000, alertPercent = 90)
        assertTrue(BudgetCapsAlertsAndRecovery.shouldAlert(budget))
    }

    @Test fun invalidBudgetAndNonPositiveSpendFailClosed() {
        assertFalse(BudgetCapsAlertsAndRecovery.maySpend(WalletBudget("primary", -1, 0, 80), 1))
        assertFalse(BudgetCapsAlertsAndRecovery.maySpend(WalletBudget("primary", 100, 0, 80), 0))
    }
}
