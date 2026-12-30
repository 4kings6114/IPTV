//! 4Kings TV Desktop (Rust) - Phase 1: Tauri shell, native libmpv/libVLC
//! surfaces, playlist library with Persian search and per-channel settings.
//!
//! A Tauri v2 shell whose video area is filled by a native Win32 child
//! window. Real libmpv / libVLC engines render straight into that window
//! with zero frame copies; the frontend only reports the placeholder
//! rectangle and issues playback commands.
//!
//! Anti-freeze discipline (same rules as Phase 0):
//! - the UI thread never calls into an engine for longer than the quick
//!   load/play/stop entry points themselves take;
//! - a dedicated sync thread re-asserts the child-window rectangle every
//!   200 ms so WebView2 resizes can never cover or misplace the video;
//! - switching engines always stops the current engine first, keeping the
//!   surface single-writer.

mod engines;
mod ffi;
mod geometry;
mod library;
mod settings;

use engines::{MpvEngine, VlcEngine};
use geometry::VideoRect;
use raw_window_handle::{HasWindowHandle, RawWindowHandle};
use std::sync::{Arc, Mutex, MutexGuard};
use tauri::Manager;

#[derive(Default)]
struct EnginePool {
    mpv: Option<MpvEngine>,
    vlc: Option<VlcEngine>,
}

#[derive(Default)]
struct CurrentPlay {
    engine: String,
    url: String,
    headers: Vec<(String, String)>,
}

struct Inner {
    child_hwnd: Mutex<isize>,
    rect: Mutex<VideoRect>,
    pool: Mutex<EnginePool>,
    current: Mutex<CurrentPlay>,
    library: Mutex<library::Library>,
    settings: Mutex<settings::Settings>,
    settings_path: std::path::PathBuf,
}

pub type AppState = Arc<Inner>;

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Reports the placeholder element's physical rectangle; the native child
/// window is moved/resized to cover it exactly.
#[tauri::command]
fn set_video_rect(
    state: tauri::State<'_, AppState>,
    x: i32,
    y: i32,
    width: i32,
    height: i32,
) -> Result<(), String> {
    let rect = VideoRect::new(x, y, width, height);
    *lock(&state.rect) = rect;
    let hwnd = *lock(&state.child_hwnd);
    ffi::set_window_rect(hwnd, rect.x, rect.y, rect.width, rect.height);
    Ok(())
}

/// Starts playback on the chosen engine (`auto` / `mpv` / `vlc`), stopping
/// the other engine first so the surface keeps a single writer.
#[tauri::command]
fn play_video(
    state: tauri::State<'_, AppState>,
    engine: String,
    url: String,
    headers: Vec<(String, String)>,
) -> Result<String, String> {
    let url = url.trim().to_string();
    if url.is_empty() {
        return Err("URL is empty".to_string());
    }
    let child = *lock(&state.child_hwnd);
    if child == 0 {
        return Err("video surface is not ready yet - wait a moment and retry".to_string());
    }
    ffi::show_window(child, true);
    let chosen = geometry::choose_engine(&url, &engine);
    let description = {
        let mut pool = lock(&state.pool);
        if chosen == "libvlc" {
            if let Some(mpv) = pool.mpv.as_mut() {
                mpv.stop();
            }
            if pool.vlc.is_none() {
                pool.vlc = Some(VlcEngine::create(child)?);
            }
            let engine = pool.vlc.as_mut().expect("vlc engine just created");
            engine.play(&url, &headers)?;
            "libVLC"
        } else {
            if let Some(vlc) = pool.vlc.as_mut() {
                vlc.stop();
            }
            if pool.mpv.is_none() {
                pool.mpv = Some(MpvEngine::create(child)?);
            }
            let engine = pool.mpv.as_mut().expect("mpv engine just created");
            engine.play(&url, &headers)?;
            "libmpv"
        }
    };
    {
        let mut current = lock(&state.current);
        current.engine = chosen.to_string();
        current.url = url.clone();
        current.headers = headers;
    }
    Ok(format!("playing on {}: {}", description, url))
}

/// Restarts the current URL on the other engine.
#[tauri::command]
fn switch_engine(state: tauri::State<'_, AppState>) -> Result<String, String> {
    let (engine, url, headers) = {
        let current = lock(&state.current);
        (
            current.engine.clone(),
            current.url.clone(),
            current.headers.clone(),
        )
    };
    if url.is_empty() {
        return Err("nothing to switch yet - press Play first".to_string());
    }
    let target = if engine == "libvlc" { "libmpv" } else { "libvlc" };
    play_video(state, target.to_string(), url, headers)
}

#[tauri::command]
fn stop_video(state: tauri::State<'_, AppState>) -> Result<(), String> {
    {
        let mut pool = lock(&state.pool);
        if let Some(mpv) = pool.mpv.as_mut() {
            mpv.stop();
        }
        if let Some(vlc) = pool.vlc.as_mut() {
            vlc.stop();
        }
    }
    let mut current = lock(&state.current);
    current.engine = "stopped".to_string();
    Ok(())
}

#[tauri::command]
fn engine_status(state: tauri::State<'_, AppState>) -> Result<String, String> {
    let current = lock(&state.current);
    if current.url.is_empty() {
        return Ok("idle".to_string());
    }
    Ok(format!("{}: {}", current.engine, current.url))
}

fn init_surface<R: tauri::Runtime>(app: &tauri::App<R>, state: &AppState) {
    let window = match app.get_webview_window("main") {
        Some(window) => window,
        None => {
            eprintln!("[phase0b] main window not found during setup");
            return;
        }
    };
    let main_hwnd: isize = match window.window_handle() {
        Ok(handle) => match handle.as_raw() {
            RawWindowHandle::Win32(w) => w.hwnd.get() as isize,
            _ => 0,
        },
        Err(_) => 0,
    };
    if main_hwnd == 0 {
        eprintln!("[phase0b] could not obtain the main window HWND");
        return;
    }
    let scale = window.scale_factor().unwrap_or(1.0);
    let size = window
        .inner_size()
        .unwrap_or(tauri::PhysicalSize { width: 1180, height: 760 });
    let rect = geometry::default_rect(size.width as i32, size.height as i32, scale);
    match ffi::create_child_window(main_hwnd, rect.x, rect.y, rect.width, rect.height) {
        Ok(child) => {
            *lock(&state.child_hwnd) = child;
            *lock(&state.rect) = rect;
            eprintln!("[phase0b] video surface created: hwnd={} rect={:?}", child, rect);
        }
        Err(error) => eprintln!("[phase0b] failed to create video surface: {}", error),
    }
}

/// Re-asserts the child-window rectangle periodically: cheap Win32 calls on
/// a side thread, never on the UI path, and immune to WebView2 raising
/// itself above the video surface during resizes.
fn spawn_sync_thread(state: AppState) {
    std::thread::spawn(move || loop {
        std::thread::sleep(std::time::Duration::from_millis(200));
        let hwnd = *lock(&state.child_hwnd);
        if hwnd == 0 {
            continue;
        }
        let rect = *lock(&state.rect);
        ffi::set_window_rect(hwnd, rect.x, rect.y, rect.width, rect.height);
    });
}

#[derive(serde::Serialize)]
struct PlaylistSummary {
    source: String,
    total: usize,
    groups: Vec<(String, usize)>,
}

/// Downloads a remote playlist with a hard size cap (streamed chunk by
/// chunk, aborted as soon as the cap is exceeded) and a fixed timeout.
/// Runs on the async runtime - the UI thread is never blocked by network.
async fn fetch_url_text(url: &str) -> Result<String, String> {
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(library::FETCH_TIMEOUT_SECS))
        .user_agent("4KingsTV/0.3 (Tauri/Rust)")
        .build()
        .map_err(|e| format!("http client: {e}"))?;
    let mut resp = client
        .get(url)
        .send()
        .await
        .map_err(|e| format!("fetch {url}: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("fetch {url}: HTTP {}", resp.status()));
    }
    let mut body: Vec<u8> = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| format!("read {url}: {e}"))?
    {
        body.extend_from_slice(&chunk);
        if body.len() as u64 > library::MAX_PLAYLIST_BYTES {
            return Err(format!(
                "playlist response exceeds {} MiB limit",
                library::MAX_PLAYLIST_BYTES / (1024 * 1024)
            ));
        }
    }
    Ok(String::from_utf8_lossy(&body).into_owned())
}

/// Loads a playlist from an http(s) URL, a `file://` URL or a plain path,
/// caches it in memory, remembers it as the last source, and returns a
/// summary (total channels + per-group counts) for the frontend.
#[tauri::command]
async fn load_playlist(
    state: tauri::State<'_, AppState>,
    source: String,
) -> Result<PlaylistSummary, String> {
    let kind = library::classify_source(&source)?;
    let text = match &kind {
        library::SourceKind::Url(url) => fetch_url_text(url).await?,
        library::SourceKind::File(path) => library::read_local_text(path)?,
    };
    let summary = {
        let mut lib = lock(&state.library);
        lib.load(&text, &source);
        PlaylistSummary {
            source: lib.source().to_string(),
            total: lib.len(),
            groups: lib.groups().to_vec(),
        }
    };
    {
        let mut settings = lock(&state.settings);
        settings.set_last_source(source.trim());
        // Persistence is best-effort: a read-only install folder must not
        // fail the load itself.
        let _ = settings.save(&state.settings_path);
    }
    Ok(summary)
}

/// Filtered channel rows for the library panel (`group`: "" = all groups;
/// `query`: Persian-aware ranked search, capped server-side).
#[tauri::command]
fn list_channels(
    state: tauri::State<'_, AppState>,
    group: String,
    query: String,
) -> Result<Vec<library::ChannelDto>, String> {
    Ok(lock(&state.library).list(&group, &query))
}

#[derive(serde::Serialize)]
struct SettingsView {
    last_source: String,
}

/// Minimal settings snapshot for startup restore.
#[tauri::command]
fn settings_view(state: tauri::State<'_, AppState>) -> Result<SettingsView, String> {
    Ok(SettingsView {
        last_source: lock(&state.settings).last_source().to_string(),
    })
}

/// Remembered engine preference for a channel URL (`""` when none stored;
/// the frontend then falls through to its own auto/manual choice).
#[tauri::command]
fn channel_engine(state: tauri::State<'_, AppState>, url: String) -> Result<String, String> {
    Ok(lock(&state.settings)
        .engine_for(&url)
        .map(|p| p.as_str().to_string())
        .unwrap_or_default())
}

/// Remembers an explicit (non-auto) engine choice for a channel URL and
/// persists it. Auto/bogus values are ignored by design.
#[tauri::command]
fn channel_engine_remember(
    state: tauri::State<'_, AppState>,
    url: String,
    engine: String,
) -> Result<(), String> {
    use fourkings_core::policy::EnginePreference;
    if let Some(pref) = EnginePreference::parse_exact(&engine)
        .filter(|p| *p != EnginePreference::Auto)
    {
        let mut settings = lock(&state.settings);
        settings.remember_engine(&url, pref);
        settings.save(&state.settings_path)?;
    }
    Ok(())
}

pub fn run() {
    let settings_path = settings::default_path();
    let shared: AppState = Arc::new(Inner {
        child_hwnd: Mutex::new(0),
        rect: Mutex::new(VideoRect::default()),
        pool: Mutex::new(EnginePool::default()),
        current: Mutex::new(CurrentPlay::default()),
        library: Mutex::new(library::Library::default()),
        settings: Mutex::new(settings::Settings::load(&settings_path)),
        settings_path,
    });
    let setup_state = shared.clone();
    tauri::Builder::default()
        .on_page_load(|_window, payload| {
            // Diagnostic hook: CI sets FOURKINGS_PAGELOAD_LOG to prove the
            // window loads the embedded frontend (tauri.localhost/index.html)
            // rather than a dev server. Inert in production: one env lookup
            // per page load, and no file is written unless the variable is
            // set. (Tauri does not fire this hook for external dev-server
            // URLs, so a dev-mode binary leaves the log empty and CI fails.)
            if let Ok(path) = std::env::var("FOURKINGS_PAGELOAD_LOG") {
                use std::io::Write;
                if let Ok(mut file) =
                    std::fs::OpenOptions::new().create(true).append(true).open(&path)
                {
                    let _ = writeln!(file, "{:?} {}", payload.event(), payload.url());
                }
            }
        })
        .manage(shared)
        .setup(move |app| {
            init_surface(app, &setup_state);
            spawn_sync_thread(setup_state.clone());
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            set_video_rect,
            play_video,
            switch_engine,
            stop_video,
            engine_status,
            load_playlist,
            list_channels,
            settings_view,
            channel_engine,
            channel_engine_remember
        ])
        .run(tauri::generate_context!())
        .expect("error while running 4Kings TV Desktop (Rust) Phase 0b");
}

#[cfg(test)]
mod shipped_config_tests {
    //! Regression guard for the Phase 0b blank-window bug: a plain-cargo
    //! release build without the `custom-protocol` feature ships a binary
    //! whose window navigates to the localhost dev server
    //! (ERR_CONNECTION_REFUSED) instead of the embedded web/ assets.
    //! These tests pin the facts that keep the assets embedded:
    //! 1. tauri.conf.json references no dev-server URL,
    //! 2. frontendDist still points at ../web,
    //! 3. Cargo.toml keeps `custom-protocol` as a default feature
    //!    (plain cargo, unlike the Tauri CLI, never enables it implicitly).
    use std::path::Path;

    fn read_repo_file(name: &str) -> String {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join(name);
        std::fs::read_to_string(&path)
            .unwrap_or_else(|e| panic!("cannot read {}: {}", path.display(), e))
    }

    #[test]
    fn tauri_config_has_no_dev_server_url() {
        let conf = read_repo_file("tauri.conf.json");
        assert!(
            !conf.contains("localhost"),
            "shipped tauri.conf.json must not reference a dev server \
             (blank-window bug); found:\n{conf}"
        );
        assert!(
            conf.contains("\"frontendDist\": \"../web\""),
            "frontendDist must keep pointing at the embedded web/ folder; \
             found:\n{conf}"
        );
    }

    #[test]
    fn custom_protocol_stays_a_default_feature() {
        let cargo_toml = read_repo_file("Cargo.toml");
        assert!(
            cargo_toml.contains("default = [\"custom-protocol\"]"),
            "custom-protocol must remain a default feature or plain cargo \
             release builds ship a dev-mode binary; found:\n{cargo_toml}"
        );
        assert!(
            cargo_toml.contains("custom-protocol = [\"tauri/custom-protocol\"]"),
            "custom-protocol feature must forward to tauri/custom-protocol; \
             found:\n{cargo_toml}"
        );
    }
}
