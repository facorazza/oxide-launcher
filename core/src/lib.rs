//! Host-testable core for the launcher.
//!
//! The core owns the app index, fuzzy + frecency ranking and crash-safe
//! persistence. It has **no Android dependencies**, so the whole thing runs
//! under `cargo test` on a laptop; the thin Kotlin shell talks to it through
//! the UniFFI boundary described in `plan.md`.
//!
//! Layering:
//!
//! * [`entry`] — plain data the shell hands over.
//! * [`index`] — the set of launchables.
//! * [`history`] — launch counts and frecency decay.
//! * [`search`] — ranking over an index + history.
//! * [`calc`] — safe arithmetic evaluation for the calculator row.
//! * [`store`] — atomic, versioned persistence.
//! * [`engine`] — [`Core`], the stateful facade the shell keeps alive.

// Our code stays free of `unsafe`. The generated JNI scaffolding is the one
// exception; see `uniffi_scaffolding` below.
#![deny(unsafe_code)]

mod calc;
mod engine;
mod entry;
mod history;
mod index;
mod search;
mod store;

pub use engine::{Clock, Core, CoreError, SystemClock};
pub use entry::{Entry, Kind};
pub use history::{DECAY_PERIOD_SECS, History, HistoryEntry};
pub use index::Index;
pub use search::{Hit, search};
pub use store::{STORE_VERSION, Snapshot, decode, load, save};

/// The generated JNI scaffolding, produced by `build.rs`.
///
/// This is the only place `unsafe` is permitted: the code is machine-generated
/// by `uniffi-bindgen-kotlin-jni`, not written by us. Everything above stays
/// under `deny(unsafe_code)`.
///
/// `unsafe_op_in_unsafe_fn` is allowed because the generated scaffolding is
/// written edition-2021-style (raw-pointer operations inside `unsafe fn`
/// without an inner `unsafe` block), which edition 2024 otherwise rejects.
#[allow(unsafe_code)]
#[allow(unsafe_op_in_unsafe_fn)]
mod uniffi_scaffolding {
    include!(concat!(
        env!("OUT_DIR"),
        "/uniffi_bindgen_kotlin_jni.uniffi.rs"
    ));
}
