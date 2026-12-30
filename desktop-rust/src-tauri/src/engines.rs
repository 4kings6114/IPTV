//! Real libmpv and libVLC engines loaded at runtime from DLLs shipped next
//! to the executable.
//!
//! Runtime loading (`LoadLibraryW` + `GetProcAddress`) is deliberate: the
//! Phase-0b spike needs no import libraries, no bindgen and no header
//! packages at build time, and the exact same DLL files the CI bundle ships
//! are the ones exercised on Windows. All entry points used here are stable
//! C ABI symbols that have existed unchanged for many years
//! (`mpv_create`, `libvlc_new`, ...).
//!
//! Both engines render into the same superseded child HWND. The supervisor
//! discipline from Phase 0 applies: stop the current engine before opening
//! another one, so the surface always has exactly one writer.

use crate::ffi;
use std::ffi::{c_char, c_void, CString};
use std::path::{Path, PathBuf};

pub fn exe_dir() -> PathBuf {
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(Path::to_path_buf))
        .unwrap_or_else(|| PathBuf::from("."))
}

fn load_library_any(candidates: &[PathBuf], fallback_name: &str) -> Result<*mut c_void, String> {
    let mut tried: Vec<String> = Vec::new();
    for cand in candidates {
        tried.push(cand.display().to_string());
        if cand.exists() {
            if let Ok(lib) = ffi::load_library(&cand.to_string_lossy()) {
                return Ok(lib);
            }
        }
    }
    tried.push(fallback_name.to_string());
    ffi::load_library(fallback_name)
        .map_err(|e| format!("{} (tried: {})", e, tried.join(", ")))
}

fn proc<T>(lib: *mut c_void, name: &str) -> Result<T, String> {
    let ptr = ffi::get_proc(lib, name)?;
    // SAFETY: callers only instantiate T with function-pointer types whose
    // size matches a data pointer on the target platform.
    Ok(unsafe { std::mem::transmute_copy::<*mut c_void, T>(&ptr) })
}

fn c_string(value: &str) -> Result<CString, String> {
    CString::new(value).map_err(|_| "string argument contains a NUL byte".to_string())
}

// ---------------------------------------------------------------------------
// libmpv
// ---------------------------------------------------------------------------

type MpCreate = unsafe extern "C" fn() -> *mut c_void;
type MpSetString = unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> i32;
type MpInit = unsafe extern "C" fn(*mut c_void) -> i32;
type MpCommand = unsafe extern "C" fn(*mut c_void, *const *const c_char) -> i32;
type MpDestroy = unsafe extern "C" fn(*mut c_void);

pub struct MpvEngine {
    ctx: *mut c_void,
    #[allow(dead_code)]
    lib: *mut c_void,
    command: MpCommand,
    set_property: MpSetString,
    destroy: MpDestroy,
}

// The engine is only ever touched through the AppState mutex.
unsafe impl Send for MpvEngine {}

impl MpvEngine {
    pub fn create(child_hwnd: isize) -> Result<MpvEngine, String> {
        let dir = exe_dir();
        let lib = load_library_any(
            &[dir.join("libmpv-2.dll"), PathBuf::from("libmpv-2.dll")],
            "libmpv-2.dll",
        )?;
        let create: MpCreate = proc(lib, "mpv_create")?;
        let set_option: MpSetString = proc(lib, "mpv_set_option_string")?;
        let initialize: MpInit = proc(lib, "mpv_initialize")?;
        let command: MpCommand = proc(lib, "mpv_command")?;
        let set_property: MpSetString = proc(lib, "mpv_set_property_string")?;
        let destroy: MpDestroy = proc(lib, "mpv_terminate_destroy")?;

        let ctx = unsafe { create() };
        if ctx.is_null() {
            return Err("mpv_create returned null".to_string());
        }
        let set_opt = |name: &str, value: &str| {
            if let (Ok(n), Ok(v)) = (c_string(name), c_string(value)) {
                unsafe {
                    set_option(ctx, n.as_ptr(), v.as_ptr());
                }
            }
        };
        // `wid` must be set before initialize; it is the child HWND handle
        // as a decimal integer, which is how libmpv parses it on Windows.
        set_opt("wid", &child_hwnd.to_string());
        set_opt("vo", "gpu");
        set_opt("hwdec", "auto-safe");
        set_opt("cache", "yes");
        set_opt("keep-open", "yes");

        let rc = unsafe { initialize(ctx) };
        if rc < 0 {
            unsafe { destroy(ctx) };
            return Err(format!("mpv_initialize failed (code {})", rc));
        }
        Ok(MpvEngine {
            ctx,
            lib,
            command,
            set_property,
            destroy,
        })
    }

    pub fn play(&mut self, url: &str) -> Result<(), String> {
        self.run_command(&["loadfile", url])?;
        if let (Ok(name), Ok(value)) = (c_string("pause"), c_string("no")) {
            unsafe {
                (self.set_property)(self.ctx, name.as_ptr(), value.as_ptr());
            }
        }
        Ok(())
    }

    pub fn stop(&mut self) {
        let _ = self.run_command(&["stop"]);
    }

    fn run_command(&mut self, args: &[&str]) -> Result<(), String> {
        let mut cargs: Vec<CString> = Vec::with_capacity(args.len());
        for arg in args {
            cargs.push(c_string(arg)?);
        }
        let mut argv: Vec<*const c_char> = cargs.iter().map(|c| c.as_ptr()).collect();
        argv.push(std::ptr::null());
        let rc = unsafe { (self.command)(self.ctx, argv.as_ptr()) };
        if rc < 0 {
            return Err(format!(
                "mpv command {:?} failed (code {})",
                args.first().unwrap_or(&""),
                rc
            ));
        }
        Ok(())
    }
}

impl Drop for MpvEngine {
    fn drop(&mut self) {
        if !self.ctx.is_null() {
            unsafe { (self.destroy)(self.ctx) };
            self.ctx = std::ptr::null_mut();
        }
    }
}

// ---------------------------------------------------------------------------
// libVLC
// ---------------------------------------------------------------------------

type VlcNew = unsafe extern "C" fn(i32, *const *const c_char) -> *mut c_void;
type VlcRelease = unsafe extern "C" fn(*mut c_void);
type VlcMediaNewLocation = unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_void;
type VlcMediaAddOption = unsafe extern "C" fn(*mut c_void, *const c_char, u32) -> i32;
type VlcPlayerFromMedia = unsafe extern "C" fn(*mut c_void) -> *mut c_void;
type VlcSetHwnd = unsafe extern "C" fn(*mut c_void, *mut c_void);
type VlcPlay = unsafe extern "C" fn(*mut c_void) -> i32;
type VlcStop = unsafe extern "C" fn(*mut c_void);

pub struct VlcEngine {
    inst: *mut c_void,
    player: *mut c_void,
    child_hwnd: isize,
    #[allow(dead_code)]
    lib: *mut c_void,
    media_new_location: VlcMediaNewLocation,
    media_add_option: VlcMediaAddOption,
    player_from_media: VlcPlayerFromMedia,
    set_hwnd: VlcSetHwnd,
    play_fn: VlcPlay,
    stop_fn: VlcStop,
    media_release: VlcRelease,
    player_release: VlcRelease,
    inst_release: VlcRelease,
}

// The engine is only ever touched through the AppState mutex.
unsafe impl Send for VlcEngine {}

impl VlcEngine {
    pub fn create(child_hwnd: isize) -> Result<VlcEngine, String> {
        let dir = exe_dir();
        let lib = load_library_any(
            &[dir.join("libvlc.dll"), PathBuf::from("libvlc.dll")],
            "libvlc.dll",
        )?;
        let new_fn: VlcNew = proc(lib, "libvlc_new")?;
        let media_new_location: VlcMediaNewLocation = proc(lib, "libvlc_media_new_location")?;
        let media_add_option: VlcMediaAddOption = proc(lib, "libvlc_media_add_option")?;
        let player_from_media: VlcPlayerFromMedia =
            proc(lib, "libvlc_media_player_new_from_media")?;
        let set_hwnd: VlcSetHwnd = proc(lib, "libvlc_media_player_set_hwnd")?;
        let play_fn: VlcPlay = proc(lib, "libvlc_media_player_play")?;
        let stop_fn: VlcStop = proc(lib, "libvlc_media_player_stop")?;
        let media_release: VlcRelease = proc(lib, "libvlc_media_release")?;
        let player_release: VlcRelease = proc(lib, "libvlc_media_player_release")?;
        let inst_release: VlcRelease = proc(lib, "libvlc_release")?;

        let plugin_arg = format!("--plugin-path={}", dir.join("plugins").display());
        let c_arg = c_string(&plugin_arg)?;
        let argv: [*const c_char; 2] = [c_arg.as_ptr(), std::ptr::null()];
        let inst = unsafe { new_fn(1, argv.as_ptr()) };
        if inst.is_null() {
            return Err(
                "libvlc_new failed - is the plugins/ folder next to the exe?".to_string(),
            );
        }
        Ok(VlcEngine {
            inst,
            player: std::ptr::null_mut(),
            child_hwnd,
            lib,
            media_new_location,
            media_add_option,
            player_from_media,
            set_hwnd,
            play_fn,
            stop_fn,
            media_release,
            player_release,
            inst_release,
        })
    }

    pub fn play(&mut self, url: &str) -> Result<(), String> {
        self.stop();
        let c_url = c_string(url)?;
        let media = unsafe { (self.media_new_location)(self.inst, c_url.as_ptr()) };
        if media.is_null() {
            return Err("libvlc_media_new_location returned null".to_string());
        }
        if let Ok(option) = c_string(":network-caching=2500") {
            unsafe {
                (self.media_add_option)(media, option.as_ptr(), 0);
            }
        }
        let player = unsafe { (self.player_from_media)(media) };
        unsafe { (self.media_release)(media) };
        if player.is_null() {
            return Err("libvlc_media_player_new_from_media returned null".to_string());
        }
        unsafe {
            (self.set_hwnd)(player, self.child_hwnd as *mut c_void);
        }
        let rc = unsafe { (self.play_fn)(player) };
        if rc != 0 {
            unsafe { (self.player_release)(player) };
            return Err(format!("libvlc_media_player_play failed (code {})", rc));
        }
        self.player = player;
        Ok(())
    }

    pub fn stop(&mut self) {
        if !self.player.is_null() {
            unsafe {
                (self.stop_fn)(self.player);
                (self.player_release)(self.player);
            }
            self.player = std::ptr::null_mut();
        }
    }
}

impl Drop for VlcEngine {
    fn drop(&mut self) {
        self.stop();
        if !self.inst.is_null() {
            unsafe { (self.inst_release)(self.inst) };
            self.inst = std::ptr::null_mut();
        }
    }
}
