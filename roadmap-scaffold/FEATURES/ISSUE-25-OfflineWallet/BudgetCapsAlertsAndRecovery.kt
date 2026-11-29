package com.meshnet.app.roadmap


data class WalletBudget(val walletId: String, val dailyCap: Long, val spentToday: Long, val alertPercent: Int)
object BudgetCapsAlertsAndRecovery {
    fun maySpend(budget: WalletBudget, amount: Long): Boolean = RoadmapPrimitives.isIdentifier(budget.walletId,96) && budget.dailyCap >= 0 && budget.spentToday >= 0 && amount > 0 && amount <= budget.dailyCap - budget.spentToday
    fun shouldAlert(budget: WalletBudget): Boolean {
        if (budget.alertPercent !in 1..100 || budget.dailyCap <= 0 || budget.spentToday < 0) return false
        return java.math.BigInteger.valueOf(budget.spentToday).multiply(java.math.BigInteger.valueOf(100)) >=
            java.math.BigInteger.valueOf(budget.dailyCap).multiply(java.math.BigInteger.valueOf(budget.alertPercent.toLong()))
    }
}
