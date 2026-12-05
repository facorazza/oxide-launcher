//! Generates the JNI scaffolding that `src/lib.rs` includes.
//!
//! `uniffi-bindgen-kotlin-jni` uses source parsing (`uniffi_parse_rs`) rather
//! than the macro-generated scaffolding, so this runs on every build and the
//! result is pulled in with `include!`.
fn main() {
    uniffi_bindgen_kotlin_jni::generate_scaffolding();
}
