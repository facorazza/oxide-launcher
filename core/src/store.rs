//! Atomic, versioned persistence of the index + history.
//!
//! Writes go to a temporary file that is `fsync`ed and then `rename`d over the
//! target, so a crash mid-write leaves the previous file intact. Reads are
//! total: a missing, truncated, wrong-version or otherwise corrupt file yields
//! `None` and the caller starts clean rather than crashing.

use crate::entry::Entry;
use crate::history::{History, HistoryEntry};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::io::{self, Write};
use std::path::Path;

/// On-disk format version. Bump whenever the payload shape changes; a mismatch
/// is treated as "no data" instead of a hard error.
pub const STORE_VERSION: u8 = 1;

/// Maximum accepted file size, a guard against a corrupt or hostile file.
const MAX_FILE_BYTES: u64 = 8 * 1024 * 1024;

/// The persisted state.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Snapshot {
    pub version: u8,
    pub entries: Vec<Entry>,
    pub history: BTreeMap<String, HistoryEntry>,
}

impl Default for Snapshot {
    fn default() -> Self {
        Self {
            version: STORE_VERSION,
            entries: Vec::new(),
            history: BTreeMap::new(),
        }
    }
}

impl Snapshot {
    pub fn from_parts(entries: Vec<Entry>, history: &History) -> Self {
        Self {
            version: STORE_VERSION,
            entries,
            history: history.as_map().clone(),
        }
    }

    pub fn history(&self) -> History {
        History::from_map(self.history.clone())
    }
}

/// Load a snapshot, or `None` when there is nothing usable.
pub fn load(path: &Path) -> Option<Snapshot> {
    let meta = fs::metadata(path).ok()?;
    if meta.len() > MAX_FILE_BYTES {
        return None;
    }
    let bytes = fs::read(path).ok()?;
    decode(&bytes)
}

/// Decode a stored snapshot, accepting only the current version and a sane
/// size. Kept public so the fuzzer can drive it without touching the disk.
pub fn decode(bytes: &[u8]) -> Option<Snapshot> {
    if bytes.len() as u64 > MAX_FILE_BYTES {
        return None;
    }
    let snapshot: Snapshot = postcard::from_bytes(bytes).ok()?;
    (snapshot.version == STORE_VERSION).then_some(snapshot)
}

/// Persist `snapshot` atomically. Creates the parent directory if needed.
pub fn save(path: &Path, snapshot: &Snapshot) -> io::Result<()> {
    let bytes = postcard::to_allocvec(snapshot)
        .map_err(|e| io::Error::new(io::ErrorKind::InvalidData, e))?;
    if bytes.len() as u64 > MAX_FILE_BYTES {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "snapshot too large",
        ));
    }

    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }

    let tmp = path.with_extension("tmp");
    {
        let mut file = fs::File::create(&tmp)?;
        file.write_all(&bytes)?;
        file.sync_all()?;
    }
    fs::rename(&tmp, path)?;
    sync_parent(path);
    Ok(())
}

/// Best-effort `fsync` of the directory, so the rename itself survives a power
/// loss. Failing to open or sync the directory is not fatal: the data is
/// already in place.
fn sync_parent(path: &Path) {
    let Some(dir) = path.parent() else {
        return;
    };
    if let Ok(dir) = fs::File::open(dir) {
        let _ = dir.sync_all();
    }
}
