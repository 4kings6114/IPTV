//! Minimal, self-declared Win32 FFI surface.
//!
//! We deliberately declare only the handful of stable Win32 entry points the
//! Phase-0b spike needs (child-window creation/placement and DLL loading)
//! instead of pulling in a large generated binding crate. Signatures are the
//! documented x64 calling-convention layouts; constants are the documented
//! Win32 values. Everything is exercised on `windows-latest` CI.

#![allow(dead_code)]

use std::ffi::c_void;

pub const WS_CHILD: u32 = 0x4000_0000;
pub const WS_VISIBLE: u32 = 0x1000_0000;
pub const WS_CLIPSIBLINGS: u32 = 0x0400_0000;
pub const SWP_NOACTIVATE: u32 = 0x0010;
pub const SWP_SHOWWINDOW: u32 = 0x0040;

#[cfg(windows)]
extern "system" {
    fn CreateWindowExW(
        ex_style: u32,
        class_name: *const u16,
        window_name: *const u16,
        style: u32,
        x: i32,
        y: i32,
        width: i32,
        height: i32,
        parent: *mut c_void,
        menu: *mut c_void,
        instance: *mut c_void,
        param: *mut c_void,
    ) -> *mut c_void;
    fn SetWindowPos(
        hwnd: *mut c_void,
        insert_after: *mut c_void,
        x: i32,
        y: i32,
        cx: i32,
        cy: i32,
        flags: u32,
    ) -> i32;
    fn GetModuleHandleW(module_name: *const u16) -> *mut c_void;
    fn LoadLibraryW(file_name: *const u16) -> *mut c_void;
    fn GetProcAddress(module: *mut c_void, proc_name: *const u8) -> *mut c_void;
    fn GetLastError() -> u32;
    fn DestroyWindow(hwnd: *mut c_void) -> i32;
    fn ShowWindow(hwnd: *mut c_void, cmd_show: i32) -> i32;
}

pub fn wide(value: &str) -> Vec<u16> {
    value.encode_utf16().chain(std::iter::once(0)).collect()
}

/// Creates a visible child window (STATIC class) inside `parent` (the Tauri
/// main window handle as a raw pointer integer) and returns its handle.
#[cfg(windows)]
pub fn create_child_window(
    parent: isize,
    x: i32,
    y: i32,
    width: i32,
    height: i32,
) -> Result<isize, String> {
    if parent == 0 {
        return Err("parent window handle is null".to_string());
    }
    let class_name = wide("STATIC");
    let window_name = wide("");
    let instance = unsafe { GetModuleHandleW(std::ptr::null()) };
    let hwnd = unsafe {
        CreateWindowExW(
            0,
            class_name.as_ptr(),
            window_name.as_ptr(),
            WS_CHILD | WS_CLIPSIBLINGS,
            x,
            y,
            width.max(1),
            height.max(1),
            parent as *mut c_void,
            std::ptr::null_mut(),
            instance,
            std::ptr::null_mut(),
        )
    };
    if hwnd.is_null() {
        let code = unsafe { GetLastError() };
        return Err(format!("CreateWindowExW failed (Win32 error {})", code));
    }
    Ok(hwnd as isize)
}

#[cfg(not(windows))]
pub fn create_child_window(
    _parent: isize,
    _x: i32,
    _y: i32,
    _width: i32,
    _height: i32,
) -> Result<isize, String> {
    Err("native video surface is Windows-only in Phase 0b".to_string())
}

/// Moves/resizes a child window and raises it above siblings (HWND_TOP is a
/// null insert-after handle) without activating it.
#[cfg(windows)]
pub fn set_window_rect(hwnd: isize, x: i32, y: i32, width: i32, height: i32) {
    if hwnd == 0 || width <= 0 || height <= 0 {
        return;
    }
    unsafe {
        SetWindowPos(
            hwnd as *mut c_void,
            std::ptr::null_mut(),
            x,
            y,
            width,
            height,
            SWP_NOACTIVATE,
        );
    }
}

#[cfg(not(windows))]
pub fn set_window_rect(_hwnd: isize, _x: i32, _y: i32, _width: i32, _height: i32) {}

#[cfg(windows)]
pub fn load_library(path: &str) -> Result<*mut c_void, String> {
    let wide_path = wide(path);
    let handle = unsafe { LoadLibraryW(wide_path.as_ptr()) };
    if handle.is_null() {
        let code = unsafe { GetLastError() };
        return Err(format!(
            "failed to load \"{}\" (Win32 error {})",
            path, code
        ));
    }
    Ok(handle)
}

#[cfg(not(windows))]
pub fn load_library(path: &str) -> Result<*mut c_void, String> {
    Err(format!("cannot load {} on this platform", path))
}

#[cfg(windows)]
pub fn get_proc(module: *mut c_void, name: &str) -> Result<*mut c_void, String> {
    let c_name = std::ffi::CString::new(name)
        .map_err(|_| format!("proc name {} contains NUL", name))?;
    let proc_ptr = unsafe { GetProcAddress(module, c_name.as_ptr() as *const u8) };
    if proc_ptr.is_null() {
        return Err(format!("export not found: {}", name));
    }
    Ok(proc_ptr)
}

#[cfg(not(windows))]
pub fn get_proc(_module: *mut c_void, name: &str) -> Result<*mut c_void, String> {
    Err(format!("cannot resolve {} on this platform", name))
}

#[cfg(windows)]
pub fn destroy_window(hwnd: isize) {
    if hwnd != 0 {
        unsafe {
            DestroyWindow(hwnd as *mut c_void);
        }
    }
}

#[cfg(not(windows))]
pub fn destroy_window(_hwnd: isize) {}


pub const SW_SHOW: i32 = 5;
pub const SW_HIDE: i32 = 0;

/// Shows or hides a window. The video surface stays hidden until the first
/// playback starts, so the placeholder hint remains visible beforehand.
#[cfg(windows)]
pub fn show_window(hwnd: isize, visible: bool) {
    if hwnd == 0 {
        return;
    }
    unsafe {
        ShowWindow(hwnd as *mut c_void, if visible { SW_SHOW } else { SW_HIDE });
    }
}

#[cfg(not(windows))]
pub fn show_window(_hwnd: isize, _visible: bool) {}
