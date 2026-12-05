//! Fuzz the persisted store decoder (plan.md section 8).
//!
//! Every byte string must decode to a snapshot or `None`; a panic is the
//! failure. The decoder also caps the input size before postcard sees it.

#![no_main]

use launcher_core::decode;
use libfuzzer_sys::fuzz_target;

fuzz_target!(|data: &[u8]| {
    let _ = decode(data);
});
