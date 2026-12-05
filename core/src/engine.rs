//! [`Core`], the stateful facade the shell keeps alive.

use crate::entry::Entry;
use crate::history::History;
use crate::index::Index;
use crate::search::{self, Hit};
use crate::store::{self, Snapshot};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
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

#[derive(Debug, thiserror::Error)]
pub enum CoreError {
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
}

struct Inner {
    index: Index,
    history: History,
}

/// The launcher's state: an app index plus launch history, backed by a file.
pub struct Core {
    inner: Mutex<Inner>,
    clock: Box<dyn Clock>,
    path: PathBuf,
}

impl Core {
    /// Open (or create) the store inside `data_dir` using the real clock.
    pub fn open(data_dir: impl AsRef<Path>) -> Result<Self, CoreError> {
        Self::with_clock(data_dir, Box::new(SystemClock))
    }

    /// Like [`Core::open`] but with an injected clock. Used by tests.
    pub fn with_clock(
        data_dir: impl AsRef<Path>,
        clock: Box<dyn Clock>,
    ) -> Result<Self, CoreError> {
        let path = data_dir.as_ref().join(STORE_FILE);
        let snapshot = store::load(&path).unwrap_or_default();
        let history = snapshot.history();
        let mut index = Index::new();
        index.set(snapshot.entries);
        Ok(Self {
            inner: Mutex::new(Inner { index, history }),
            clock,
            path,
        })
    }

    /// Replace the set of launchables. History is kept, so reinstalling an app
    /// restores its frecency.
    pub fn set_entries(&self, entries: Vec<Entry>) {
        let mut inner = self.lock();
        inner.index.set(entries);
    }

    /// Rank launchables for `query`.
    pub fn search(&self, query: &str, limit: usize) -> Vec<Hit> {
        let now = self.clock.now_secs();
        let inner = self.lock();
        search::search(&inner.index, &inner.history, query, limit, now)
    }

    /// Record that `id` was launched.
    pub fn record_launch(&self, id: &str) {
        let now = self.clock.now_secs();
        let mut inner = self.lock();
        inner.history.record(id, now);
    }

    /// Write the current state to disk atomically.
    pub fn flush(&self) -> Result<(), CoreError> {
        let snapshot = {
            let inner = self.lock();
            Snapshot::from_parts(inner.index.iter().cloned().collect(), &inner.history)
        };
        store::save(&self.path, &snapshot).map_err(CoreError::from)
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }
}
