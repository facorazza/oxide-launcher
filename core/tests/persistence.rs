//! `store` round-trips and recovery from bad input.

use launcher_core::{Entry, Kind, STORE_VERSION, Snapshot, load, save};
use std::collections::BTreeMap;

fn snapshot() -> Snapshot {
    Snapshot {
        version: STORE_VERSION,
        entries: vec![Entry {
            id: "a".to_owned(),
            label: "Chrome".to_owned(),
            package: "com.example".to_owned(),
            user: 0,
            kind: Kind::App,
        }],
        history: BTreeMap::new(),
        favourites: Vec::new(),
    }
}

#[test]
fn round_trips_through_a_nested_path() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("nested").join("launcher.store");

    save(&path, &snapshot()).unwrap();
    let loaded = load(&path).unwrap();

    assert_eq!(loaded.version, STORE_VERSION);
    assert_eq!(loaded.entries.len(), 1);
    assert_eq!(loaded.entries[0].label, "Chrome");
}

#[test]
fn favourites_round_trip() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("launcher.store");
    let mut snap = snapshot();
    snap.favourites = vec!["a".to_owned()];

    save(&path, &snap).unwrap();

    assert_eq!(load(&path).unwrap().favourites, ["a"]);
}

#[test]
fn missing_file_is_none() {
    let dir = tempfile::tempdir().unwrap();
    assert!(load(&dir.path().join("does-not-exist")).is_none());
}

#[test]
fn corrupt_file_is_none_not_a_crash() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("launcher.store");
    std::fs::write(&path, b"definitely not a postcard snapshot").unwrap();
    assert!(load(&path).is_none());
}

#[test]
fn version_mismatch_is_treated_as_no_data() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("launcher.store");
    let mut snap = snapshot();
    snap.version = STORE_VERSION.wrapping_add(1);
    save(&path, &snap).unwrap();
    assert!(load(&path).is_none());
}
