use crate::{EngineError, EngineResult};
use std::collections::BTreeSet;

#[derive(Debug, Clone, Copy, PartialEq)]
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
    pub amount: f64,
}

#[derive(Debug, Clone)]
pub struct Ledger {
    pub initial_bankroll: f64,
    entries: Vec<LedgerEntry>,
    keys: BTreeSet<String>,
}

impl Ledger {
    pub fn new(initial: f64) -> EngineResult<Self> {
        if !initial.is_finite() || initial <= 0.0 {
            return Err(EngineError::InvalidBankroll);
        }
        Ok(Self { initial_bankroll: initial, entries: Vec::new(), keys: BTreeSet::new() })
    }

    pub fn append(&mut self, entry: LedgerEntry) -> EngineResult<()> {
        if entry.idempotency_key.is_empty() || !entry.amount.is_finite()
            || (entry.kind != LedgerEntryKind::Adjustment && entry.amount < 0.0) {
            return Err(EngineError::InvalidStake);
        }
        if self.keys.contains(&entry.idempotency_key) {
            return Err(EngineError::DuplicateDecision);
        }
        if entry.kind == LedgerEntryKind::StakeDebit && entry.amount > self.balance() {
            return Err(EngineError::InsufficientBankroll);
        }
        self.keys.insert(entry.idempotency_key.clone());
        self.entries.push(entry);
        Ok(())
    }

    pub fn balance(&self) -> f64 {
        self.initial_bankroll + self.entries.iter().map(|entry| match entry.kind {
            LedgerEntryKind::StakeDebit => -entry.amount,
            LedgerEntryKind::SettlementReturn | LedgerEntryKind::Adjustment => entry.amount,
            LedgerEntryKind::InitialBankroll => 0.0,
        }).sum::<f64>()
    }

    pub fn entries(&self) -> &[LedgerEntry] { &self.entries }
}
