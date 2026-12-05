//! Kotlin bindings generator (UniFFI JNI backend).
//!
//! Regenerate with `just bindings`, which runs:
//!
//! ```text
//! cargo run -p bindgen -- bindings src:launcher_core core/generated
//! ```
fn main() {
    if let Err(err) = uniffi_bindgen_kotlin_jni::main() {
        eprintln!("bindgen failed: {err}");
        std::process::exit(1);
    }
}
