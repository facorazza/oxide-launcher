//! Fuzz the fuzzy matcher with arbitrary query text (plan.md section 8).
//!
//! The catalogue is fixed and includes contacts, so both the typed-query and
//! the sorts' tie-break paths run. The target asserts nothing: a panic, an
//! out-of-bounds slice or a hang is the failure.

#![no_main]

use launcher_core::{Entry, History, Index, Kind, search};
use libfuzzer_sys::fuzz_target;
use std::sync::OnceLock;

fn index() -> &'static Index {
    static INDEX: OnceLock<Index> = OnceLock::new();
    INDEX.get_or_init(|| {
        let mut entries: Vec<Entry> = (0..64)
            .map(|i| Entry {
                id: format!("0/com.example.app{i}/.Main"),
                label: format!("Application {i}"),
                package: format!("com.example.app{i}"),
                user: 0,
                kind: Kind::App,
            })
            .collect();
        entries.push(Entry {
            id: "contact/1".to_owned(),
            label: "Ada Lovelace".to_owned(),
            package: String::new(),
            user: 0,
            kind: Kind::Contact,
        });
        let mut index = Index::new();
        index.set(entries);
        index
    })
}

fuzz_target!(|data: &[u8]| {
    let Ok(text) = std::str::from_utf8(data) else {
        return;
    };
    // Bound the per-input work; the calculator does the same.
    let query: String = text.chars().take(256).collect();
    let _ = search(index(), &History::default(), &query, 20, 1_000);
});
