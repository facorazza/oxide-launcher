//! Launch history and frecency decay.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// A launch count halves every `DECAY_PERIOD_SECS`. Decay is applied lazily at
/// read time, so a stale file costs nothing until it is read.
pub const DECAY_PERIOD_SECS: u64 = 30 * 24 * 60 * 60;

/// Upper bound on persisted history records. See [`History::prune`].
pub const MAX_HISTORY_RECORDS: usize = 10_000;

/// One launchable's history.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub launches: u32,
    /// Unix seconds of the most recent launch.
    pub last_used: u64,
}

/// Launch counts keyed by [`crate::Entry`] id.
///
/// A `BTreeMap`, not a `HashMap`, so that serialising the store is
/// deterministic and two identical flushes produce identical bytes.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct History {
    records: BTreeMap<String, HistoryEntry>,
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

    /// Drop records that can no longer affect ranking, then cap the rest at
    /// `limit`, keeping the most frecency (ties: most recent, then id).
    ///
    /// A record whose decayed count is zero ranks nothing, and a later launch
    /// starts from one again, so dropping it loses no behaviour. This is what
    /// keeps the store from growing with every app the user has ever opened;
    /// the cap is the backstop.
    pub fn prune(&mut self, now: u64, limit: usize) {
        self.records
            .retain(|_, entry| decay(entry.launches, entry.last_used, now) > 0);
        if self.records.len() <= limit {
            return;
        }
        let mut ranked: Vec<(u32, u64, String)> = self
            .records
            .iter()
            .map(|(id, entry)| {
                (
                    decay(entry.launches, entry.last_used, now),
                    entry.last_used,
                    id.clone(),
                )
            })
            .collect();
        ranked.sort_by(|a, b| {
            b.0.cmp(&a.0)
                .then_with(|| b.1.cmp(&a.1))
                .then_with(|| a.2.cmp(&b.2))
        });
        ranked.truncate(limit);
        self.records = ranked
            .into_iter()
            .map(|(_, _, id)| {
                let entry = self.records[&id];
                (id, entry)
            })
            .collect();
    }

    pub(crate) fn as_map(&self) -> &BTreeMap<String, HistoryEntry> {
        &self.records
    }

    pub(crate) fn from_map(records: BTreeMap<String, HistoryEntry>) -> Self {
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

    #[test]
    fn prune_drops_records_that_can_no_longer_rank() {
        let mut h = History::default();
        h.record("fresh", 1_000);
        h.record("stale", 1_000);

        // Two decay periods later "stale" has decayed to zero; "fresh" was
        // launched again and still ranks.
        h.record("fresh", 1_000 + 2 * DECAY_PERIOD_SECS);
        h.prune(1_000 + 2 * DECAY_PERIOD_SECS, MAX_HISTORY_RECORDS);

        assert_eq!(h.len(), 1);
        assert_eq!(h.decayed("fresh", 1_000 + 2 * DECAY_PERIOD_SECS), 1);
        assert_eq!(h.decayed("stale", 1_000 + 2 * DECAY_PERIOD_SECS), 0);
    }

    #[test]
    fn prune_caps_to_the_most_used() {
        let mut h = History::default();
        for i in 0..10 {
            for _ in 0..=i {
                h.record(&format!("id{i}"), 1_000);
            }
        }

        h.prune(1_000, 3);

        assert_eq!(h.len(), 3);
        // Highest launch counts survive: 9, 8, 7.
        assert_eq!(h.decayed("id9", 1_000), 10);
        assert_eq!(h.decayed("id8", 1_000), 9);
        assert_eq!(h.decayed("id7", 1_000), 8);
        assert_eq!(h.decayed("id0", 1_000), 0);
    }

    #[test]
    fn prune_is_stable_under_identical_scores() {
        let mut h = History::default();
        for id in ["c", "b", "a"] {
            h.record(id, 1_000);
        }

        h.prune(1_000, 2);

        // Deterministic tie-break: equal counts and times keep the lowest ids.
        assert_eq!(h.len(), 2);
        assert_eq!(h.decayed("a", 1_000), 1);
        assert_eq!(h.decayed("b", 1_000), 1);
    }
}
