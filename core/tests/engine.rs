//! The stateful facade, with an injected clock.

use launcher_core::{Clock, Core, Entry, Kind};

struct FixedClock(u64);

impl Clock for FixedClock {
    fn now_secs(&self) -> u64 {
        self.0
    }
}

fn app(id: &str, label: &str) -> Entry {
    Entry {
        id: id.to_owned(),
        label: label.to_owned(),
        package: "com.example".to_owned(),
        user: 0,
        kind: Kind::App,
    }
}

fn contact(id: &str, label: &str) -> Entry {
    Entry {
        id: id.to_owned(),
        label: label.to_owned(),
        package: String::new(),
        user: 0,
        kind: Kind::Contact,
    }
}

#[test]
fn launching_promotes_an_app_among_equal_labels() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000_000))).unwrap();
    core.set_entries(vec![app("a", "Notes"), app("b", "Notes")]);

    core.record_launch("b".to_owned());
    let hits = core.search("notes".to_owned(), 10);

    assert_eq!(hits[0].id, "b");
}

#[test]
fn flush_then_reopen_restores_entries_and_history() {
    let dir = tempfile::tempdir().unwrap();
    {
        let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
        core.set_entries(vec![app("a", "Alpha"), app("b", "Beta")]);
        core.record_launch("b".to_owned());
        core.flush().unwrap();
    }

    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    let hits = core.search(String::new(), 10);
    assert_eq!(hits.len(), 2);
    assert_eq!(hits[0].id, "b", "frecency should survive a restart");
}

#[test]
fn calculate_exposes_the_calculator_to_the_shell() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();

    assert_eq!(
        core.calculate("2 * (3 + 4)".to_owned()),
        Some("14".to_owned())
    );
    assert_eq!(core.calculate("not maths".to_owned()), None);
}

#[test]
fn favourites_survive_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    {
        let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
        core.set_entries(vec![app("a", "Alpha"), app("b", "Beta")]);
        core.set_favourite("b".to_owned(), true);
        core.flush().unwrap();
    }

    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    assert_eq!(core.favourites(), ["b"]);
}

#[test]
fn unpinning_removes_the_favourite() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    core.set_entries(vec![app("a", "Alpha")]);

    core.set_favourite("a".to_owned(), true);
    assert_eq!(core.favourites(), ["a"]);

    core.set_favourite("a".to_owned(), false);
    assert!(core.favourites().is_empty());
}

#[test]
fn pinning_appends_to_the_carousel_order() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    core.set_entries(vec![app("a", "Alpha"), app("b", "Beta"), app("c", "Gamma")]);

    for id in ["c", "a", "b"] {
        core.set_favourite(id.to_owned(), true);
    }

    assert_eq!(core.favourites(), ["c", "a", "b"]);
}

#[test]
fn reordered_favourites_survive_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    {
        let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
        core.set_entries(vec![app("a", "Alpha"), app("b", "Beta"), app("c", "Gamma")]);
        for id in ["a", "b", "c"] {
            core.set_favourite(id.to_owned(), true);
        }
        core.reorder_favourites(vec!["c".to_owned(), "a".to_owned(), "b".to_owned()]);
        core.flush().unwrap();
    }

    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    assert_eq!(core.favourites(), ["c", "a", "b"]);
}

#[test]
fn reordering_ignores_unknown_ids_and_keeps_omitted_pins() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    core.set_entries(vec![app("a", "Alpha"), app("b", "Beta")]);
    core.set_favourite("a".to_owned(), true);
    core.set_favourite("b".to_owned(), true);

    core.reorder_favourites(vec!["b".to_owned(), "missing".to_owned(), "b".to_owned()]);

    assert_eq!(core.favourites(), ["b", "a"]);
}

#[test]
fn contacts_cannot_be_pinned() {
    let dir = tempfile::tempdir().unwrap();
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    core.set_entries(vec![contact("contact/1", "Mom")]);

    core.set_favourite("contact/1".to_owned(), true);
    core.flush().unwrap();

    assert!(core.favourites().is_empty());
}

#[test]
fn contact_rows_are_never_written_to_the_store() {
    let dir = tempfile::tempdir().unwrap();
    {
        let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
        core.set_entries(vec![app("a", "Alpha"), contact("contact/1", "Mom")]);
        core.flush().unwrap();
    }

    // Reopening without a shell re-enumeration must not bring the contact back:
    // the provider is the only source of contact data.
    let core = Core::with_clock(dir.path(), Box::new(FixedClock(1_000))).unwrap();
    assert!(core.search("mom".to_owned(), 10).is_empty());
    assert_eq!(core.search("alpha".to_owned(), 10).len(), 1);
}
