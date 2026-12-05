//! Fuzz the calculator parser (plan.md section 8).
//!
//! [`Core::calculate`] is total by construction: any input yields `Some` for a
//! complete expression or `None`. A panic or a non-terminating parse is the
//! failure.

#![no_main]

use launcher_core::{Clock, Core};
use libfuzzer_sys::fuzz_target;
use std::sync::OnceLock;

struct Fixed;

impl Clock for Fixed {
    fn now_secs(&self) -> u64 {
        1_000
    }
}

fn core() -> &'static Core {
    static CORE: OnceLock<Core> = OnceLock::new();
    CORE.get_or_init(|| {
        let dir = std::env::temp_dir().join("oxide-launcher-fuzz-calc");
        Core::with_clock(dir, Box::new(Fixed)).expect("in-memory core")
    })
}

fuzz_target!(|data: &[u8]| {
    let Ok(text) = std::str::from_utf8(data) else {
        return;
    };
    let _ = core().calculate(text.to_owned());
});
