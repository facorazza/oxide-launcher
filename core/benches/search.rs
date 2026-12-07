//! Search latency on a 10k-entry catalogue (plan.md section 8).
//!
//! The budget is 10 ms per keystroke on a mid-range device; this measures the
//! host, where the release `.so` is built with `opt-level = "z"`. Run with
//! `cargo bench --bench search`.

use criterion::{Criterion, black_box, criterion_group, criterion_main};
use launcher_core::{Entry, History, Index, Kind, search};

const NOW: u64 = 1_000;

/// A deterministic catalogue: apps with distinct names plus launches on the
/// first hundred, so the frecency path is exercised too.
fn fixture(count: usize) -> (Index, History) {
    let mut entries = Vec::with_capacity(count);
    for i in 0..count {
        entries.push(Entry {
            id: format!("0/com.example.app{i}/.Main"),
            label: format!("Application {i}"),
            package: format!("com.example.app{i}"),
            user: 0,
            kind: Kind::App,
        });
    }
    let mut index = Index::new();
    index.set(entries);

    let mut history = History::default();
    for i in 0..100 {
        history.record(&format!("0/com.example.app{i}/.Main"), NOW);
    }
    (index, history)
}

fn bench_search(c: &mut Criterion) {
    let (index, history) = fixture(10_000);

    c.bench_function("search 10k, 3-letter query", |b| {
        b.iter(|| {
            search(
                black_box(&index),
                black_box(&history),
                black_box("app"),
                black_box(20),
                black_box(NOW),
            )
        })
    });

    c.bench_function("search 10k, empty query", |b| {
        b.iter(|| {
            search(
                black_box(&index),
                black_box(&history),
                black_box(""),
                black_box(20),
                black_box(NOW),
            )
        })
    });

    c.bench_function("search 10k, no match", |b| {
        b.iter(|| {
            search(
                black_box(&index),
                black_box(&history),
                black_box("zzzzzz"),
                black_box(20),
                black_box(NOW),
            )
        })
    });
}

criterion_group!(benches, bench_search);
criterion_main!(benches);
