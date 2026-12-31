package com.sportspilot.app

import kotlin.math.abs

data class PaperReconciliationReport(
    val consistent: Boolean,
    val expectedBalance: Double,
    val actualBalance: Double,
    val expectedExposure: Double,
    val actualExposure: Double,
    val issues: List<String>,
    val checkedAtMs: Long
)

internal object PaperLedgerReconciler {
    fun evaluate(
        account: PaperRuntimeAccountRecord,
        ledger: List<PaperLedgerEntryRecord>,
        decisions: List<PaperDecisionRecord>,
        settlements: List<PaperSettlementRecord>,
        exposures: List<PaperExposureRecord>,
        nowMs: Long
    ): PaperReconciliationReport {
        val issues = mutableListOf<String>()
        fun close(a: Double, b: Double): Boolean =
            a.isFinite() && b.isFinite() && abs(a - b) <= 1e-8 * maxOf(1.0, abs(a), abs(b))
        if (nowMs <= 0L || account.initialBankroll <= 0.0 || !account.initialBankroll.isFinite()) {
            issues += "invalid_account_baseline"
        }
        if (!account.bankrollBalance.isFinite() || account.bankrollBalance < 0.0 ||
            !account.totalExposure.isFinite() || account.totalExposure < 0.0
        ) issues += "invalid_account_values"

        var runningBalance = account.initialBankroll
        val ledgerByBet = ledger.groupBy { it.betId }
        if (ledger.map { it.idempotencyKey }.distinct().size != ledger.size) {
            issues += "duplicate_ledger_idempotency_key"
        }
        ledger.sortedWith(compareBy<PaperLedgerEntryRecord> { it.createdAtMs }.thenBy { it.entryId }).forEach { entry ->
            if (!entry.amount.isFinite() || entry.createdAtMs <= 0L) {
                issues += "invalid_ledger_entry:" + entry.entryId
                return@forEach
            }
            runningBalance += when (entry.kind) {
                "stake_debit" -> {
                    if (entry.amount <= 0.0) issues += "invalid_stake_debit:" + entry.entryId
                    -entry.amount
                }
                "settlement_return" -> {
                    if (entry.amount < 0.0) issues += "invalid_settlement_return:" + entry.entryId
                    entry.amount
                }
                else -> {
                    issues += "unknown_ledger_kind:" + entry.entryId
                    0.0
                }
            }
            if (!runningBalance.isFinite() || runningBalance < -1e-8) issues += "ledger_balance_below_zero"
            if (!close(entry.balanceAfter, runningBalance)) issues += "ledger_balance_after_mismatch:" + entry.entryId
        }
        if (!close(runningBalance, account.bankrollBalance)) issues += "account_balance_mismatch"

        val settlementByDecision = settlements.associateBy { it.decisionKey }
        if (settlementByDecision.size != settlements.size) issues += "duplicate_settlement_decision"
        val openDecisions = decisions.filter { it.status == "open" }
        val expectedExposure = openDecisions.sumOf { it.stake }
        if (!close(expectedExposure, account.totalExposure)) issues += "total_exposure_mismatch"

        val expectedScopes = mutableMapOf<Pair<String, String>, Double>()
        openDecisions.forEach { decision ->
            if (!decision.stake.isFinite() || decision.stake <= 0.0) {
                issues += "invalid_open_decision_stake:" + decision.idempotencyKey
            }
            listOf(
                "event" to decision.eventId, "sport" to decision.sportId, "market" to decision.marketId,
                "bookmaker" to decision.bookmakerId, "risk_group" to decision.riskGroupId
            ).forEach { (type, id) ->
                val key = type to id
                expectedScopes[key] = (expectedScopes[key] ?: 0.0) + decision.stake
            }
        }
        val actualScopes = exposures.associate { (it.scopeType to it.scopeId) to it.amount }
        (expectedScopes.keys + actualScopes.keys).forEach { key ->
            if (!close(expectedScopes[key] ?: 0.0, actualScopes[key] ?: 0.0)) {
                issues += "dimension_exposure_mismatch:" + key.first + ":" + key.second
            }
        }

        decisions.forEach { decision ->
            val entries = ledgerByBet[decision.idempotencyKey].orEmpty()
            val stakeEntries = entries.filter { it.kind == "stake_debit" }
            val returnEntries = entries.filter { it.kind == "settlement_return" }
            if (stakeEntries.size != 1 || !close(stakeEntries.singleOrNull()?.amount ?: Double.NaN, decision.stake)) {
                issues += "decision_stake_ledger_mismatch:" + decision.idempotencyKey
            }
            val settlement = settlementByDecision[decision.idempotencyKey]
            if (decision.status == "open") {
                if (settlement != null || returnEntries.isNotEmpty() || decision.settledAtMs != null) {
                    issues += "open_decision_has_settlement:" + decision.idempotencyKey
                }
            } else if (decision.status.startsWith("settled_")) {
                if (settlement == null || returnEntries.size != 1 ||
                    decision.settledAtMs != settlement.settledAtMs ||
                    !close(returnEntries.singleOrNull()?.amount ?: Double.NaN, settlement.grossReturn)
                ) {
                    issues += "settled_decision_missing_return:" + decision.idempotencyKey
                } else {
                    val expectedReturn = PaperSettlementPolicy.expectedGrossReturn(
                        settlement.outcome, decision.stake, decision.executableOdds
                    )
                    if (expectedReturn == null || !close(expectedReturn, settlement.grossReturn) ||
                        settlement.resultSourceId.isNullOrBlank()
                    ) issues += "settlement_evidence_invalid:" + decision.idempotencyKey
                }
            } else {
                issues += "unknown_decision_state:" + decision.idempotencyKey
            }
        }
        settlements.forEach { settlement ->
            if (decisions.none { it.idempotencyKey == settlement.decisionKey }) {
                issues += "orphan_settlement:" + settlement.idempotencyKey
            }
        }
        return PaperReconciliationReport(
            issues.isEmpty(), runningBalance, account.bankrollBalance, expectedExposure,
            account.totalExposure, issues.distinct(), nowMs
        )
    }
}

class PaperReconciliationRepository(
    private val dao: SportsPilotDao,
    private val errors: ErrorTraceRepository
) {
    suspend fun reconcile(nowMs: Long): PaperReconciliationReport? {
        val account = dao.paperAccount("primary") ?: return null
        val report = PaperLedgerReconciler.evaluate(
            account, dao.allPaperLedgerEntries(), dao.allPaperDecisions(),
            dao.allPaperSettlements(), dao.allPaperExposures(), nowMs
        )
        if (!report.consistent) {
            errors.record(
                component = "paper_reconciliation", operation = "reconcile",
                errorCode = "paper_ledger_invariant_violation", severity = "critical",
                retryable = false,
                safeMessage = "PAPER ledger, balance, settlement or exposure invariant failed.",
                nowMs = nowMs, correlationId = "paper-reconcile-" + nowMs,
                contextJson = """{"issueCount":${report.issues.size}}"""
            )
            dao.tripPaperCircuit("primary", "paper_reconciliation_mismatch", nowMs)
        }
        return report
    }
}
