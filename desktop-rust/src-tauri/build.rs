fn main() {
    // Fail fast instead of shipping a silently broken binary.
    //
    // A release build without the `custom-protocol` feature is treated by
    // Tauri as a *dev* build (dev = !custom_protocol): the window then
    // navigates to build.devUrl (a localhost dev server end users do not
    // have) instead of serving the embedded frontendDist assets, which is
    // exactly the Phase 0b "localhost refused to connect" blank window.
    // Plain `cargo build --release` - what CI runs - does not enable that
    // feature by itself (only the Tauri CLI does), so it is a default
    // feature of this package and this guard catches its accidental
    // removal before a broken executable can ship.
    let profile = std::env::var("PROFILE").unwrap_or_default();
    let custom_protocol = std::env::var_os("CARGO_FEATURE_CUSTOM_PROTOCOL").is_some();
    assert!(
        profile != "release" || custom_protocol,
        "release build of fourkings-tv-rust requires the `custom-protocol` \
         feature (see [features] in Cargo.toml); without it the window \
         would load http://localhost:1420 instead of the embedded web/ assets"
    );

    // The embedded frontend must exist at build time; tauri-build would
    // otherwise embed an empty asset set.
    let manifest_dir =
        std::env::var("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR is set by cargo");
    let index_html = std::path::Path::new(&manifest_dir).join("../web/index.html");
    assert!(
        index_html.is_file(),
        "embedded frontend missing: {} (frontendDist = \"../web\" in tauri.conf.json)",
        index_html.display()
    );

    tauri_build::build()
}
