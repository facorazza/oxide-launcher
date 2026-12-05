//! Frecency decay.

use launcher_core::{DECAY_PERIOD_SECS, History};

const T0: u64 = 1_700_000_000;

#[test]
fn counts_halve_every_period() {
    let mut history = History::default();
    for _ in 0..8 {
        history.record("app", T0);
    }

    assert_eq!(history.decayed("app", T0), 8);
    assert_eq!(history.decayed("app", T0 + DECAY_PERIOD_SECS), 4);
    assert_eq!(history.decayed("app", T0 + 2 * DECAY_PERIOD_SECS), 2);
    assert_eq!(history.decayed("app", T0 + 3 * DECAY_PERIOD_SECS), 1);
    assert_eq!(history.decayed("app", T0 + 4 * DECAY_PERIOD_SECS), 0);
}

#[test]
fn a_launch_after_decay_restarts_from_the_decayed_count() {
    let mut history = History::default();
    for _ in 0..4 {
        history.record("app", T0);
    }
    // One period later the count is 2; recording again makes it 3.
    history.record("app", T0 + DECAY_PERIOD_SECS);
    assert_eq!(history.decayed("app", T0 + DECAY_PERIOD_SECS), 3);
}

#[test]
fn time_travel_backwards_does_not_panic() {
    let mut history = History::default();
    history.record("app", T0);
    assert_eq!(history.decayed("app", T0 - 1_000), 1);
}
