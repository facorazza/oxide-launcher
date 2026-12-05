//! The data the shell hands to the core and gets back.

use serde::{Deserialize, Serialize};

/// What kind of launchable a row is.
///
/// The shell produces [`Kind::App`] and, when the user opts in, [`Kind::Contact`].
/// [`Kind::Shortcut`] is reserved for later. Contact rows are never persisted:
/// [`crate::Core::flush`] drops them, and they are excluded from the empty-query
/// list so the home screen stays a list of apps.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
pub enum Kind {
    App,
    Shortcut,
    Contact,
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
