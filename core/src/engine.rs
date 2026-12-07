//! [`Core`], the stateful facade the shell keeps alive.
//!
//! The struct, its FFI-facing methods and [`CoreError`] are exported to Kotlin
//! through UniFFI. The clock is injected so tests are deterministic; the FFI
//! constructor simply supplies [`SystemClock`].

use crate::entry::{Entry, Kind};
use crate::history::{History, MAX_HISTORY_RECORDS};
use crate::index::Index;
use crate::search::{self, Hit};
use crate::store::{self, Snapshot};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

/// The store file name inside the shell-provided data directory.
const STORE_FILE: &str = "launcher.store";

/// A source of wall-clock time, injected so tests are deterministic and core
/// logic never touches [`SystemTime`] directly.
pub trait Clock: Send + Sync {
    /// Unix time in seconds.
    fn now_secs(&self) -> u64;
}

/// The real clock. The only place the core reads the system time.
#[derive(Debug, Default, Clone, Copy)]
pub struct SystemClock;

impl Clock for SystemClock {
    fn now_secs(&self) -> u64 {
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0)
    }
}

/// Errors surfaced to the shell.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    // The field is `reason`, not `message`: the JNI Kotlin backend renders a
    // field named `message` as `val message: String` on an `Exception`
    // subclass, which collides with `Throwable.message` and does not compile.
    #[error("io error: {reason}")]
    Io { reason: String },
}

impl From<std::io::Error> for CoreError {
    fn from(error: std::io::Error) -> Self {
        Self::Io {
            reason: error.to_string(),
        }
    }
}

struct Inner {
    index: Index,
    history: History,
    /// App ids pinned above the search box, in the order the carousel shows
    /// them. Pinning appends; the shell may reorder the list afterwards.
    favourites: Vec<String>,
}

/// The launcher's state: an app index plus launch history, backed by a file.
#[derive(uniffi::Object)]
pub struct Core {
    inner: Mutex<Inner>,
    clock: Box<dyn Clock>,
    path: PathBuf,
}

impl Core {
    /// Build a core with an injected clock. Used by tests and by the FFI
    /// constructor; not exported itself.
    pub fn with_clock(
        data_dir: impl AsRef<Path>,
        clock: Box<dyn Clock>,
    ) -> Result<Self, CoreError> {
        let path = data_dir.as_ref().join(STORE_FILE);
        let snapshot = store::load(&path).unwrap_or_default();
        let history = snapshot.history();
        let favourites = snapshot.favourites;
        let mut index = Index::new();
        index.set(snapshot.entries);
        Ok(Self {
            inner: Mutex::new(Inner {
                index,
                history,
                favourites,
            }),
            clock,
            path,
        })
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }
}

/// The surface exposed to Kotlin over UniFFI.
#[uniffi::export]
impl Core {
    /// Open (or create) the store inside `data_dir`.
    #[uniffi::constructor]
    pub fn open(data_dir: String) -> Result<Arc<Self>, CoreError> {
        Ok(Arc::new(Self::with_clock(data_dir, Box::new(SystemClock))?))
    }

    /// Replace the set of launchables. History is kept, so reinstalling an app
    /// restores its frecency.
    pub fn set_entries(&self, entries: Vec<Entry>) {
        self.lock().index.set(entries);
    }

    /// Rank launchables for `query`.
    pub fn search(&self, query: String, limit: u32) -> Vec<Hit> {
        let now = self.clock.now_secs();
        let inner = self.lock();
        search::search(&inner.index, &inner.history, &query, limit as usize, now)
    }

    /// Evaluate an arithmetic `query` (for example `2 * (3 + 4)`) for the
    /// calculator row, returning the formatted result.
    ///
    /// Stateless and cheap: the shell calls it on every keystroke. `None` means
    /// the text is not a complete arithmetic expression.
    pub fn calculate(&self, query: String) -> Option<String> {
        crate::calc::evaluate(&query)
    }

    /// Record that `id` was launched.
    pub fn record_launch(&self, id: String) {
        let now = self.clock.now_secs();
        self.lock().history.record(&id, now);
    }

    /// Ids of the apps pinned above the search box, in display order.
    pub fn favourites(&self) -> Vec<String> {
        self.lock().favourites.clone()
    }

    /// Pin or unpin an app. A new pin goes to the end of the carousel; pinning
    /// twice is a no-op. Contacts cannot be pinned: their ids must never reach
    /// the store (plan.md section 4).
    pub fn set_favourite(&self, id: String, favourite: bool) {
        let mut inner = self.lock();
        if favourite {
            if !inner.favourites.contains(&id)
                && inner
                    .index
                    .get(&id)
                    .is_some_and(|entry| entry.kind != Kind::Contact)
            {
                inner.favourites.push(id);
            }
        } else {
            inner.favourites.retain(|pinned| pinned != &id);
        }
    }

    /// Replace the carousel order with `ids`.
    ///
    /// Unknown and duplicate ids are ignored, and anything currently pinned
    /// that `ids` omits keeps its old slot at the end: the shell can never
    /// lose a pin through a stale list.
    pub fn reorder_favourites(&self, ids: Vec<String>) {
        let mut inner = self.lock();
        let mut reordered: Vec<String> = Vec::with_capacity(inner.favourites.len());
        for id in ids {
            if inner.favourites.contains(&id) && !reordered.contains(&id) {
                reordered.push(id);
            }
        }
        for id in &inner.favourites {
            if !reordered.contains(id) {
                reordered.push(id.clone());
            }
        }
        inner.favourites = reordered;
    }

    /// Write the current state to disk atomically.
    ///
    /// History is pruned first, so a long-lived install cannot grow the store
    /// until it exceeds the size guard and stops persisting altogether. Contact
    /// rows are excluded: they are re-read from the provider on every start and
    /// must not be copied into the launcher's own file.
    pub fn flush(&self) -> Result<(), CoreError> {
        let now = self.clock.now_secs();
        let snapshot = {
            let mut inner = self.lock();
            inner.history.prune(now, MAX_HISTORY_RECORDS);
            let entries = inner
                .index
                .iter()
                .filter(|entry| entry.kind != Kind::Contact)
                .cloned()
                .collect();
            let favourites = inner.favourites.clone();
            Snapshot::from_parts(entries, &inner.history, favourites)
        };
        store::save(&self.path, &snapshot).map_err(CoreError::from)
    }
}
