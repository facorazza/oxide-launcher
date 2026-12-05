//! The data the shell hands to the core and gets back.

use serde::{Deserialize, Serialize};

/// What kind of launchable a row is.
///
/// Only [`Kind::App`] is produced today; the variant exists so shortcuts can be
/// added later without a storage/format change.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
pub enum Kind {
    App,
    Shortcut,
}

/// One launchable, as enumerated by the shell.
///
/// `id` is opaque to the core and must be stable across app updates. The shell
/// owns the scheme (for example `user/package/activity`); the core only
/// compares ids and echoes them back in [`crate::Hit`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct Entry {
    pub id: String,
    pub label: String,
    pub package: String,
    pub user: u32,
    pub kind: Kind,
}
