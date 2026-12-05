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
//! * [`store`] — atomic, versioned persistence.
//! * [`engine`] — [`Core`], the stateful facade the shell keeps alive.

#![forbid(unsafe_code)]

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
pub use store::{STORE_VERSION, Snapshot, load, save};
