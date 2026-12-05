//! Launch history and frecency decay.

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// A launch count halves every `DECAY_PERIOD_SECS`. Decay is applied lazily at
/// read time, so a stale file costs nothing until it is read.
pub const DECAY_PERIOD_SECS: u64 = 30 * 24 * 60 * 60;

/// One launchable's history.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub launches: u32,
    /// Unix seconds of the most recent launch.
    pub last_used: u64,
}

/// Launch counts keyed by [`crate::Entry`] id.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct History {
    records: HashMap<String, HistoryEntry>,
}

impl History {
    /// Record a launch of `id` at time `now`.
    pub fn record(&mut self, id: &str, now: u64) {
        let entry = self.records.entry(id.to_owned()).or_insert(HistoryEntry {
            launches: 0,
            last_used: now,
        });
        let decayed = decay(entry.launches, entry.last_used, now);
        entry.launches = decayed.saturating_add(1);
        entry.last_used = now;
    }

    /// Decayed launch count for `id` at time `now`.
    pub fn decayed(&self, id: &str, now: u64) -> u32 {
        self.records
            .get(id)
            .map_or(0, |e| decay(e.launches, e.last_used, now))
    }

    pub fn forget(&mut self, id: &str) {
        self.records.remove(id);
    }

    pub fn len(&self) -> usize {
        self.records.len()
    }

    pub fn is_empty(&self) -> bool {
        self.records.is_empty()
    }

    pub(crate) fn as_map(&self) -> &HashMap<String, HistoryEntry> {
        &self.records
    }

    pub(crate) fn from_map(records: HashMap<String, HistoryEntry>) -> Self {
        Self { records }
    }
}

/// Halve `launches` once for every whole decay period between `last_used` and
/// `now`.
fn decay(launches: u32, last_used: u64, now: u64) -> u32 {
    if now <= last_used {
        return launches;
    }
    let shift = (now - last_used) / DECAY_PERIOD_SECS;
    if shift >= u32::BITS as u64 {
        0
    } else {
        launches >> shift
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn record_then_read_is_stable_within_a_period() {
        let mut h = History::default();
        h.record("a", 1_000);
        h.record("a", 1_001);
        assert_eq!(h.decayed("a", 1_001), 2);
        assert_eq!(h.decayed("a", 1_001 + DECAY_PERIOD_SECS - 1), 2);
    }

    #[test]
    fn never_recorded_id_is_zero() {
        assert_eq!(History::default().decayed("missing", 0), 0);
    }
}
