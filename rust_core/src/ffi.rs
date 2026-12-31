use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::path::Path;
use std::sync::{Mutex, OnceLock};

use crate::adblock::content_rules_json;
use crate::classifier::{classify, classify_with_cat};
use crate::ledger::Ledger;
use crate::ukai::UkAiRouter;

struct CoreState {
    ledger: Ledger,
    ai: UkAiRouter,
}

impl Default for CoreState {
    fn default() -> Self {
        Self {
            ledger: Ledger::default(),
            ai: UkAiRouter::default(),
        }
    }
}

fn core() -> &'static Mutex<CoreState> {
    static CORE: OnceLock<Mutex<CoreState>> = OnceLock::new();
    CORE.get_or_init(|| Mutex::new(CoreState::default()))
}

unsafe fn cstr_to_str<'a>(ptr: *const c_char) -> Option<&'a str> {
    if ptr.is_null() {
        return None;
    }
    CStr::from_ptr(ptr).to_str().ok()
}

fn into_c_string(s: String) -> *mut c_char {
    // Strip interior NULs if any so CString creation never fails.
    let safe = if s.as_bytes().contains(&0) {
        s.replace('\0', "")
    } else {
        s
    };
    match CString::new(safe) {
        Ok(cs) => cs.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "C" fn uk_init(state_dir_utf8: *const c_char) -> i32 {
    let Some(dir_str) = (unsafe { cstr_to_str(state_dir_utf8) }) else {
        return -1;
    };
    if dir_str.trim().is_empty() {
        return -1;
    }
    let Ok(mut guard) = core().lock() else {
        return -1;
    };
    match guard.ledger.init(Path::new(dir_str)) {
        Ok(()) => 0,
        Err(_) => -1,
    }
}

#[no_mangle]
pub extern "C" fn uk_classify(text_utf8: *const c_char) -> *mut c_char {
    let text = unsafe { cstr_to_str(text_utf8) }.unwrap_or("");
    let res = match core().lock() {
        Ok(mut guard) => {
            let free_left = guard.ledger.free_seconds_left();
            let locked = guard.ledger.locked_cats();
            classify(text, locked, free_left)
        }
        Err(_) => classify(text, &[], 0),
    };
    into_c_string(serde_json::to_string(&res).unwrap_or_else(|_| "{}".to_string()))
}

#[no_mangle]
pub extern "C" fn uk_classify_with_cat(
    text_utf8: *const c_char,
    yt_category_utf8: *const c_char,
) -> *mut c_char {
    let text = unsafe { cstr_to_str(text_utf8) }.unwrap_or("");
    let cat = unsafe { cstr_to_str(yt_category_utf8) }.unwrap_or("");
    let res = match core().lock() {
        Ok(mut guard) => {
            let free_left = guard.ledger.free_seconds_left();
            let locked = guard.ledger.locked_cats();
            classify_with_cat(text, cat, locked, free_left)
        }
        Err(_) => classify_with_cat(text, cat, &[], 0),
    };
    into_c_string(serde_json::to_string(&res).unwrap_or_else(|_| "{}".to_string()))
}

#[no_mangle]
pub extern "C" fn uk_free_seconds_left() -> i32 {
    core()
        .lock()
        .map(|mut g| g.ledger.free_seconds_left())
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_free_seconds_total() -> i32 {
    core()
        .lock()
        .map(|g| g.ledger.free_seconds_total())
        .unwrap_or(crate::ledger::FREE_SECONDS_TOTAL)
}

#[no_mangle]
pub extern "C" fn uk_tick_free_time(seconds: i32) -> i32 {
    core()
        .lock()
        .map(|mut g| g.ledger.tick_free_time(seconds))
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_locked_cats_json() -> *mut c_char {
    let json = core()
        .lock()
        .map(|g| serde_json::to_string(g.ledger.locked_cats()).unwrap_or_else(|_| "[]".to_string()))
        .unwrap_or_else(|_| "[]".to_string());
    into_c_string(json)
}

#[no_mangle]
pub extern "C" fn uk_all_cats_json() -> *mut c_char {
    let json = core()
        .lock()
        .map(|g| serde_json::to_string(&g.ledger.all_cats_info()).unwrap_or_else(|_| "[]".to_string()))
        .unwrap_or_else(|_| "[]".to_string());
    into_c_string(json)
}

#[no_mangle]
pub extern "C" fn uk_lock_cats_csv(csv_utf8: *const c_char) -> i32 {
    let Some(csv) = (unsafe { cstr_to_str(csv_utf8) }) else {
        return -1;
    };
    core()
        .lock()
        .map(|mut g| g.ledger.lock_cats_csv(csv))
        .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn uk_is_setup_done() -> i32 {
    core()
        .lock()
        .map(|g| if g.ledger.is_setup_done() { 1 } else { 0 })
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_mark_setup_done() {
    if let Ok(mut g) = core().lock() {
        g.ledger.mark_setup_done();
    }
}

#[no_mangle]
pub extern "C" fn uk_content_rules_json() -> *mut c_char {
    into_c_string(content_rules_json())
}

#[no_mangle]
pub extern "C" fn uk_ai_config_json() -> *mut c_char {
    into_c_string(UkAiRouter::config_json())
}

#[no_mangle]
pub extern "C" fn uk_ai_has_pass() -> i32 {
    core()
        .lock()
        .map(|g| if g.ledger.has_pass() { 1 } else { 0 })
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_ai_verify_or_set_pass(pass_utf8: *const c_char) -> i32 {
    let Some(pass) = (unsafe { cstr_to_str(pass_utf8) }) else {
        return 0;
    };
    core()
        .lock()
        .map(|mut g| if g.ledger.verify_or_set_pass(pass) { 1 } else { 0 })
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_ai_change_pass(
    old_pass_utf8: *const c_char,
    new_pass_utf8: *const c_char,
) -> i32 {
    let Some(old_p) = (unsafe { cstr_to_str(old_pass_utf8) }) else {
        return 0;
    };
    let Some(new_p) = (unsafe { cstr_to_str(new_pass_utf8) }) else {
        return 0;
    };
    core()
        .lock()
        .map(|mut g| if g.ledger.change_pass(old_p, new_p) { 1 } else { 0 })
        .unwrap_or(0)
}

#[no_mangle]
pub extern "C" fn uk_ai_next_candidate(key_count: i32) -> *mut c_char {
    let json = core()
        .lock()
        .map(|mut g| {
            serde_json::to_string(&g.ai.next_candidate(key_count))
                .unwrap_or_else(|_| r#"{"model":"","key_index":0,"exhausted":true}"#.to_string())
        })
        .unwrap_or_else(|_| r#"{"model":"","key_index":0,"exhausted":true}"#.to_string());
    into_c_string(json)
}

#[no_mangle]
pub extern "C" fn uk_ai_report_status(
    model_utf8: *const c_char,
    key_index: i32,
    status_code: i32,
    key_count: i32,
) {
    let model = unsafe { cstr_to_str(model_utf8) }.unwrap_or("");
    if let Ok(mut g) = core().lock() {
        g.ai.report_status(model, key_index, status_code, key_count);
    }
}

#[no_mangle]
pub extern "C" fn uk_ai_reset_key_cooldowns() {
    if let Ok(mut g) = core().lock() {
        g.ai.reset_key_cooldowns();
    }
}

#[no_mangle]
pub extern "C" fn uk_free_string(s: *mut c_char) {
    if !s.is_null() {
        unsafe {
            let _ = CString::from_raw(s);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::CString;

    unsafe fn take_str(p: *mut c_char) -> String {
        assert!(!p.is_null());
        let s = CStr::from_ptr(p).to_string_lossy().into_owned();
        uk_free_string(p);
        s
    }

    #[test]
    fn ffi_roundtrip_smoke() {
        let dir = std::env::temp_dir().join(format!(
            "uktube_ffi_test_{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let cdir = CString::new(dir.to_str().unwrap()).unwrap();
        assert_eq!(uk_init(cdir.as_ptr()), 0);
        assert_eq!(uk_free_seconds_total(), 0);
        assert_eq!(uk_free_seconds_left(), 0);
        assert_eq!(uk_is_setup_done(), 1);

        let csv = CString::new("songs,movies").unwrap();
        assert_eq!(uk_lock_cats_csv(csv.as_ptr()), 10);
        uk_mark_setup_done();
        assert_eq!(uk_is_setup_done(), 1);

        let txt = CString::new("New song release").unwrap();
        let res = unsafe { take_str(uk_classify(txt.as_ptr())) };
        let v: serde_json::Value = serde_json::from_str(&res).unwrap();
        assert_eq!(v["kind"], "soft");
        assert_eq!(v["category"], "songs");
        assert_eq!(v["blocked"], true);

        let unv = CString::new("Random cafe vlogless chatter").unwrap();
        let vr: serde_json::Value =
            serde_json::from_str(unsafe { &take_str(uk_classify(unv.as_ptr())) }).unwrap();
        assert_eq!(vr["kind"], "unverified");
        assert_eq!(vr["blocked"], true);

        let st = CString::new("JEE/NEET Physics Electrostatics Class 12 One Shot").unwrap();
        let vs: serde_json::Value =
            serde_json::from_str(unsafe { &take_str(uk_classify(st.as_ptr())) }).unwrap();
        assert_eq!(vs["kind"], "study");
        assert_eq!(vs["blocked"], false);

        assert_eq!(uk_tick_free_time(1200), 0);
        let res2 = unsafe { take_str(uk_classify(txt.as_ptr())) };
        let v2: serde_json::Value = serde_json::from_str(&res2).unwrap();
        assert_eq!(v2["blocked"], true);

        let locked = unsafe { take_str(uk_locked_cats_json()) };
        assert!(locked.contains("songs") && locked.contains("movies"));

        let all = unsafe { take_str(uk_all_cats_json()) };
        let arr: serde_json::Value = serde_json::from_str(&all).unwrap();
        assert_eq!(arr.as_array().unwrap().len(), 10);

        let rules = unsafe { take_str(uk_content_rules_json()) };
        assert!(rules.contains("doubleclick"));

        let cfg = unsafe { take_str(uk_ai_config_json()) };
        assert!(cfg.contains("gemini-3.8-flash"));

        let cand = unsafe { take_str(uk_ai_next_candidate(2)) };
        let cv: serde_json::Value = serde_json::from_str(&cand).unwrap();
        assert_eq!(cv["exhausted"], false);

        let m = CString::new("gemini-3.8-flash").unwrap();
        uk_ai_report_status(m.as_ptr(), 0, 200, 2);
        uk_ai_reset_key_cooldowns();

        // Null-safe free.
        uk_free_string(std::ptr::null_mut());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
