//! The set of launchables.

use crate::entry::Entry;
use std::collections::HashMap;

/// An ordered, id-keyed set of [`Entry`] values.
///
/// Iteration order follows the order of the last [`Index::set`] call so that
/// ranking is deterministic when scores tie.
#[derive(Debug, Default, Clone)]
pub struct Index {
    order: Vec<String>,
    by_id: HashMap<String, Entry>,
}

impl Index {
    pub fn new() -> Self {
        Self::default()
    }

    /// Replace the whole index. A duplicate id keeps the last entry seen.
    pub fn set(&mut self, entries: Vec<Entry>) {
        self.order.clear();
        self.by_id.clear();
        self.by_id.reserve(entries.len());
        self.order.reserve(entries.len());
        for entry in entries {
            if !self.by_id.contains_key(&entry.id) {
                self.order.push(entry.id.clone());
            }
            self.by_id.insert(entry.id.clone(), entry);
        }
    }

    pub fn get(&self, id: &str) -> Option<&Entry> {
        self.by_id.get(id)
    }

    pub fn iter(&self) -> impl Iterator<Item = &Entry> {
        self.order.iter().filter_map(|id| self.by_id.get(id))
    }

    pub fn len(&self) -> usize {
        self.order.len()
    }

    pub fn is_empty(&self) -> bool {
        self.order.is_empty()
    }
}
