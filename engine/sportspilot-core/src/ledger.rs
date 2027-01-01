use crate::{EngineError, EngineResult};
use std::collections::{BTreeMap, BTreeSet};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LedgerEntryKind {
    InitialBankroll,
    StakeDebit,
    SettlementReturn,
    Adjustment,
}

#[derive(Debug, Clone, PartialEq)]
pub struct LedgerEntry {
    pub idempotency_key: String,
    pub bet_id: Option<String>,
    pub kind: LedgerEntryKind,
    /// Positive debit/return; adjustments may be signed.
    pub amount: f64,
}

#[derive(Debug, Clone)]
pub struct Ledger {
    pub initial_bankroll: f64,
    entries: Vec<LedgerEntry>,
    keys: BTreeSet<String>,
    open_stakes: BTreeMap<String, f64>,
    settled_bets: BTreeSet<String>,
    balance: f64,
}

impl Ledger {
    pub fn new(initial: f64) -> EngineResult<Self> {
        if !initial.is_finite() || initial <= 0.0 {
            return Err(EngineError::InvalidBankroll);
        }
        Ok(Self {
            initial_bankroll: initial,
            entries: Vec::new(),
            keys: BTreeSet::new(),
            open_stakes: BTreeMap::new(),
            settled_bets: BTreeSet::new(),
            balance: initial,
        })
    }

    /// Validates the complete transition before mutating any ledger state.
    /// Durable atomicity is supplied by the future persistence transaction layer.
    pub fn append(&mut self, entry: LedgerEntry) -> EngineResult<()> {
        if entry.idempotency_key.trim().is_empty() || !entry.amount.is_finite() {
            return Err(EngineError::InvalidStake);
        }
        if self.keys.contains(&entry.idempotency_key) {
            return Err(EngineError::DuplicateDecision);
        }

        let bet_id = entry.bet_id.as_deref().map(str::trim);
        let next_balance = match entry.kind {
            LedgerEntryKind::InitialBankroll => return Err(EngineError::InvalidBankroll),
            LedgerEntryKind::StakeDebit => {
                let id = bet_id.filter(|id| !id.is_empty()).ok_or(EngineError::InvalidStake)?;
                if entry.amount <= 0.0 || self.open_stakes.contains_key(id) || self.settled_bets.contains(id) {
                    return Err(EngineError::InvalidStake);
                }
                if entry.amount > self.balance {
                    return Err(EngineError::InsufficientBankroll);
                }
                self.balance - entry.amount
            }
            LedgerEntryKind::SettlementReturn => {
                let id = bet_id.filter(|id| !id.is_empty()).ok_or(EngineError::InvalidStake)?;
                if entry.amount < 0.0 || !self.open_stakes.contains_key(id) || self.settled_bets.contains(id) {
                    return Err(EngineError::InvalidStake);
                }
                self.balance + entry.amount
            }
            LedgerEntryKind::Adjustment => self.balance + entry.amount,
        };
        if !next_balance.is_finite() || next_balance < 0.0 {
            return Err(EngineError::InvalidBankroll);
        }

        match entry.kind {
            LedgerEntryKind::StakeDebit => {
                self.open_stakes.insert(bet_id.expect("validated bet id").to_owned(), entry.amount);
            }
            LedgerEntryKind::SettlementReturn => {
                let id = bet_id.expect("validated bet id").to_owned();
                self.open_stakes.remove(&id);
                self.settled_bets.insert(id);
            }
            LedgerEntryKind::InitialBankroll | LedgerEntryKind::Adjustment => {}
        }
        self.balance = next_balance;
        self.keys.insert(entry.idempotency_key.clone());
        self.entries.push(entry);
        Ok(())
    }

    pub fn balance(&self) -> f64 {
        self.balance
    }

    pub fn open_stake(&self, bet_id: &str) -> Option<f64> {
        self.open_stakes.get(bet_id).copied()
    }

    pub fn is_settled(&self, bet_id: &str) -> bool {
        self.settled_bets.contains(bet_id)
    }

    pub fn entries(&self) -> &[LedgerEntry] {
        &self.entries
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn debit(key: &str, bet: &str, amount: f64) -> LedgerEntry {
        LedgerEntry {
            idempotency_key: key.to_owned(),
            bet_id: Some(bet.to_owned()),
            kind: LedgerEntryKind::StakeDebit,
            amount,
        }
    }

    fn settlement(key: &str, bet: &str, amount: f64) -> LedgerEntry {
        LedgerEntry {
            idempotency_key: key.to_owned(),
            bet_id: Some(bet.to_owned()),
            kind: LedgerEntryKind::SettlementReturn,
            amount,
        }
    }

    #[test]
    fn stake_and_settlement_update_balance_and_close_bet() {
        let mut ledger = Ledger::new(100.0).unwrap();
        ledger.append(debit("stake-1", "bet-1", 10.0)).unwrap();
        assert_eq!(ledger.balance(), 90.0);
        assert_eq!(ledger.open_stake("bet-1"), Some(10.0));
        ledger.append(settlement("settle-1", "bet-1", 18.0)).unwrap();
        assert_eq!(ledger.balance(), 108.0);
        assert_eq!(ledger.open_stake("bet-1"), None);
        assert!(ledger.is_settled("bet-1"));
    }

    #[test]
    fn rejects_duplicate_keys_and_second_settlement_atomically() {
        let mut ledger = Ledger::new(100.0).unwrap();
        ledger.append(debit("stake-1", "bet-1", 10.0)).unwrap();
        let before = ledger.balance();
        assert_eq!(ledger.append(debit("stake-1", "bet-2", 5.0)), Err(EngineError::DuplicateDecision));
        assert_eq!(ledger.balance(), before);
        assert_eq!(ledger.open_stake("bet-2"), None);
        ledger.append(settlement("settle-1", "bet-1", 0.0)).unwrap();
        let before_settlement = ledger.balance();
        assert_eq!(ledger.append(settlement("settle-2", "bet-1", 20.0)), Err(EngineError::InvalidStake));
        assert_eq!(ledger.balance(), before_settlement);
    }

    #[test]
    fn rejects_unfunded_or_unlinked_stakes_without_mutation() {
        let mut ledger = Ledger::new(10.0).unwrap();
        let before = ledger.balance();
        assert_eq!(ledger.append(debit("stake-1", "bet-1", 11.0)), Err(EngineError::InsufficientBankroll));
        assert_eq!(ledger.append(LedgerEntry {
            idempotency_key: "stake-2".into(), bet_id: None,
            kind: LedgerEntryKind::StakeDebit, amount: 1.0,
        }), Err(EngineError::InvalidStake));
        assert_eq!(ledger.balance(), before);
        assert!(ledger.entries().is_empty());
    }

    #[test]
    fn rejects_adjustment_that_would_make_balance_negative() {
        let mut ledger = Ledger::new(10.0).unwrap();
        assert_eq!(ledger.append(LedgerEntry {
            idempotency_key: "adjust-1".into(), bet_id: None,
            kind: LedgerEntryKind::Adjustment, amount: -11.0,
        }), Err(EngineError::InvalidBankroll));
        assert_eq!(ledger.balance(), 10.0);
    }
}
