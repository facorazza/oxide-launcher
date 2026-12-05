//! Property tests: the ranker never panics and always returns a sorted,
//! well-formed subset of the index.

use launcher_core::{Entry, History, Index, Kind, search};
use proptest::prelude::*;

fn index_of(labels: Vec<String>) -> Index {
    let mut index = Index::new();
    index.set(
        labels
            .into_iter()
            .enumerate()
            .map(|(i, label)| Entry {
                id: format!("id{i}"),
                label,
                package: "p".to_owned(),
                user: 0,
                kind: Kind::App,
            })
            .collect(),
    );
    index
}

proptest! {
    #[test]
    fn arbitrary_queries_return_known_ids(
        query in "\\PC{0,64}",
        labels in prop::collection::vec("\\PC{0,32}", 0..40),
    ) {
        let index = index_of(labels);
        let hits = search(&index, &History::default(), &query, 10, 0);
        prop_assert!(hits.len() <= 10);
        for hit in &hits {
            prop_assert!(index.get(&hit.id).is_some());
        }
    }

    #[test]
    fn results_are_sorted_descending(
        query in "\\PC{1,32}",
        labels in prop::collection::vec("\\PC{1,24}", 1..40),
    ) {
        let index = index_of(labels);
        let hits = search(&index, &History::default(), &query, 50, 0);
        prop_assert!(hits.windows(2).all(|w| w[0].score >= w[1].score));
    }
}
