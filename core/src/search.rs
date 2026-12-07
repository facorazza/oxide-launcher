//! Fuzzy + frecency ranking.

use crate::entry::{Entry, Kind};
use crate::history::History;
use crate::index::Index;
use nucleo_matcher::pattern::{AtomKind, CaseMatching, Normalization, Pattern};
use nucleo_matcher::{Config, Matcher, Utf32Str};
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

/// Saturating normaliser for nucleo's raw (unbounded) score. Bigger raw scores
/// approach 1.0, which keeps the frecency multiplier meaningful instead of
/// drowning in matcher magnitudes.
const SCORE_NORM: f64 = 100.0;

/// Fixed-point scale used to expose the `f64` score as the `u32` in [`Hit`].
const SCORE_SCALE: f64 = 1000.0;

/// A ranked result. `score` is informational and only meaningful for ordering
/// within one response; the shell renders hits in the returned order.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct Hit {
    pub id: String,
    pub score: u32,
}

/// Rank `index` for `query` at time `now`.
///
/// * Empty query: most-frecency first, then label (case-insensitive), then id.
/// * Otherwise: `normalize(fuzzy) * (1 + ln(1 + decayed_launches))`, descending.
pub fn search(index: &Index, history: &History, query: &str, limit: usize, now: u64) -> Vec<Hit> {
    let query = query.trim();
    if query.is_empty() {
        return top_by_frecency(index, history, limit, now);
    }

    let mut matcher = Matcher::new(Config::DEFAULT);
    // `Pattern::new`, not `Pattern::parse`: parse gives the query nucleo's
    // CLI syntax, so a leading `!` negates, `^` anchors and `$` matches
    // everything. A launcher must treat the typed text literally.
    let pattern = Pattern::new(
        query,
        CaseMatching::Smart,
        Normalization::Smart,
        AtomKind::Fuzzy,
    );
    let mut buffer = Vec::new();
    let mut scored: Vec<(u32, u32, &str, &str)> = Vec::new();

    for entry in index.iter() {
        let Some(raw) = pattern.score(Utf32Str::new(&entry.label, &mut buffer), &mut matcher)
        else {
            continue;
        };
        let frecency = history.decayed(&entry.id, now);
        let blended = normalize(raw) * (1.0 + (1.0 + frecency as f64).ln());
        scored.push((
            to_score(blended),
            raw,
            entry.label.as_str(),
            entry.id.as_str(),
        ));
    }

    // Score desc; break ties on the raw match, then label, then id.
    scored.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| b.1.cmp(&a.1))
            .then_with(|| label_cmp(a.2, b.2))
            .then_with(|| a.3.cmp(b.3))
    });

    scored
        .into_iter()
        .take(limit)
        .map(|(score, _, _, id)| Hit {
            id: id.to_owned(),
            score,
        })
        .collect()
}

/// Empty-query ranking: most-frecency first. Contacts answer a typed query
/// only; the home list stays a list of apps.
fn top_by_frecency(index: &Index, history: &History, limit: usize, now: u64) -> Vec<Hit> {
    let mut scored: Vec<(u32, &str, &str, &Entry)> = Vec::new();
    for entry in index.iter().filter(|entry| entry.kind != Kind::Contact) {
        let frecency = history.decayed(&entry.id, now);
        scored.push((frecency, entry.label.as_str(), entry.id.as_str(), entry));
    }
    scored.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| label_cmp(a.1, b.1))
            .then_with(|| a.2.cmp(b.2))
    });
    scored
        .into_iter()
        .take(limit)
        .map(|(score, _, id, _)| Hit {
            id: id.to_owned(),
            score,
        })
        .collect()
}

/// Alphabetical label order that ignores case, so `apricot` sorts with `Apple`
/// instead of after every uppercase name. The raw label breaks the remaining
/// ties, keeping the order deterministic.
fn label_cmp(a: &str, b: &str) -> Ordering {
    let folded = if a.is_ascii() && b.is_ascii() {
        ascii_cmp_ignore_case(a, b)
    } else {
        // Rare path: full Unicode case folding for labels outside ASCII.
        a.chars()
            .flat_map(char::to_lowercase)
            .cmp(b.chars().flat_map(char::to_lowercase))
    };
    folded.then_with(|| a.cmp(b))
}

/// Case-insensitive byte order for ASCII labels, without per-character
/// iterator overhead: the sort runs on every keystroke.
fn ascii_cmp_ignore_case(a: &str, b: &str) -> Ordering {
    let (a, b) = (a.as_bytes(), b.as_bytes());
    for (x, y) in a.iter().zip(b) {
        let (x, y) = (x.to_ascii_lowercase(), y.to_ascii_lowercase());
        if x != y {
            return x.cmp(&y);
        }
    }
    a.len().cmp(&b.len())
}

fn normalize(raw: u32) -> f64 {
    raw as f64 / (raw as f64 + SCORE_NORM)
}

fn to_score(score: f64) -> u32 {
    (score * SCORE_SCALE).round().clamp(0.0, u32::MAX as f64) as u32
}
