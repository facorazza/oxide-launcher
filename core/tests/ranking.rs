//! Ranking behaviour, exercised through the public API.

use launcher_core::{Entry, History, Index, Kind, search};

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

fn index(entries: Vec<Entry>) -> Index {
    let mut index = Index::new();
    index.set(entries);
    index
}

#[test]
fn prefix_match_outranks_substring_match() {
    let idx = index(vec![app("chrome", "Chrome"), app("mono", "Monochrome")]);
    let hits = search(&idx, &History::default(), "chr", 10, 0);
    let ids: Vec<_> = hits.iter().map(|h| h.id.as_str()).collect();
    assert_eq!(ids, ["chrome", "mono"]);
}

#[test]
fn non_matching_entries_are_dropped() {
    let idx = index(vec![app("a", "Chrome"), app("b", "Camera")]);
    let hits = search(&idx, &History::default(), "chr", 10, 0);
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].id, "a");
}

#[test]
fn empty_query_returns_most_frequent_first() {
    let idx = index(vec![app("a", "Alpha"), app("b", "Beta")]);
    let mut history = History::default();
    for _ in 0..3 {
        history.record("b", 0);
    }
    history.record("a", 0);
    let hits = search(&idx, &history, "   ", 10, 0);
    assert_eq!(hits[0].id, "b");
}

#[test]
fn frecency_breaks_ties_on_equal_labels() {
    let idx = index(vec![app("a", "Notes"), app("b", "Notes")]);
    let mut history = History::default();
    for _ in 0..5 {
        history.record("b", 0);
    }
    let hits = search(&idx, &history, "notes", 10, 0);
    assert_eq!(hits[0].id, "b");
}

#[test]
fn empty_query_orders_labels_without_regard_to_case() {
    let idx = index(vec![
        app("banana", "banana"),
        app("apple", "Apple"),
        app("cherry", "Cherry"),
        app("apricot", "apricot"),
    ]);
    let hits = search(&idx, &History::default(), "", 10, 0);
    let ids: Vec<_> = hits.iter().map(|h| h.id.as_str()).collect();
    // Byte order would put `Cherry` before `apricot`; the alphabet must not.
    assert_eq!(ids, ["apple", "apricot", "banana", "cherry"]);
}

#[test]
fn limit_is_respected() {
    let idx = index(
        (0..20)
            .map(|i| app(&format!("id{i}"), &format!("App {i}")))
            .collect(),
    );
    let hits = search(&idx, &History::default(), "app", 5, 0);
    assert_eq!(hits.len(), 5);
}

#[test]
fn pattern_syntax_characters_are_literal() {
    let idx = index(vec![
        app("chrome", "Chrome"),
        app("bang", "!Bang"),
        app("price", "Price $"),
        app("quote", "Bob's Tool"),
    ]);

    // `$` on its own must not match everything; only the label containing it.
    let dollar = search(&idx, &History::default(), "$", 10, 0);
    let ids: Vec<_> = dollar.iter().map(|h| h.id.as_str()).collect();
    assert_eq!(ids, ["price"]);

    // A leading `!` is text, not negation.
    let bang = search(&idx, &History::default(), "!Bang", 10, 0);
    assert_eq!(bang.len(), 1);
    assert_eq!(bang[0].id, "bang");

    // A leading `^` is text, not an anchor.
    assert!(search(&idx, &History::default(), "^Chrome", 10, 0).is_empty());

    // An apostrophe is text.
    let quote = search(&idx, &History::default(), "Bob's", 10, 0);
    assert_eq!(quote[0].id, "quote");
}

#[test]
fn unicode_and_rtl_labels_match() {
    let idx = index(vec![app("a", "музыка"), app("b", "متصفح")]);
    let cyrillic = search(&idx, &History::default(), "муз", 10, 0);
    assert_eq!(cyrillic.len(), 1);
    assert_eq!(cyrillic[0].id, "a");

    let arabic = search(&idx, &History::default(), "متصفح", 10, 0);
    assert_eq!(arabic[0].id, "b");
}

#[test]
fn contacts_answer_a_query_but_not_the_empty_list() {
    let idx = index(vec![app("a", "Messages"), contact("contact/1", "Mom")]);

    let typed = search(&idx, &History::default(), "mom", 10, 0);
    assert_eq!(typed.len(), 1);
    assert_eq!(typed[0].id, "contact/1");

    let home_hits = search(&idx, &History::default(), "", 10, 0);
    let home: Vec<_> = home_hits.iter().map(|hit| hit.id.as_str()).collect();
    assert_eq!(home, ["a"], "contacts must not clutter the home list");
}

#[test]
fn golden_fixture_ranks_expected_hit() {
    let labels = include_str!("fixtures/labels.txt");
    let entries = labels
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .enumerate()
        .map(|(i, label)| app(&format!("id{i}"), label))
        .collect::<Vec<_>>();
    let idx = index(entries);
    assert!(
        idx.len() > 15,
        "fixture should have a decent spread of labels"
    );

    // Never panics on any of these, including a non-matching ASCII query.
    for query in [
        "music",
        "музыка",
        "متصفح",
        "音符",
        "long application",
        "zzz",
    ] {
        let _ = search(&idx, &History::default(), query, 10, 0);
    }

    let hits = search(&idx, &History::default(), "music", 10, 0);
    let top = idx.get(&hits[0].id).unwrap();
    assert!(
        top.label.to_lowercase().contains("music"),
        "got {}",
        top.label
    );
}
