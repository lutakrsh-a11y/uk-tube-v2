use std::ffi::{CStr, CString};
use std::os::raw::c_char;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring, JNI_TRUE};
use jni::JNIEnv;

use crate::ffi::{
    uk_ai_change_pass, uk_ai_config_json, uk_ai_has_pass, uk_ai_next_candidate,
    uk_ai_report_status, uk_ai_reset_key_cooldowns, uk_ai_verify_or_set_pass, uk_all_cats_json,
    uk_classify_with_cat, uk_free_seconds_left, uk_free_string, uk_init, uk_is_setup_done,
    uk_locked_cats_json,
};

fn take_c_string(ptr: *mut c_char) -> String {
    if ptr.is_null() {
        return String::new();
    }
    let s = unsafe { CStr::from_ptr(ptr).to_string_lossy().into_owned() };
    uk_free_string(ptr);
    s
}

fn jstr_to_string(env: &mut JNIEnv, js: &JString) -> String {
    if js.is_null() {
        return String::new();
    }
    env.get_string(js)
        .map(|s| s.into())
        .unwrap_or_default()
}

fn string_to_jstr(env: &JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map(|js| js.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
    state_dir: JString,
) -> jint {
    let dir = jstr_to_string(&mut env, &state_dir);
    let Ok(cdir) = CString::new(dir) else {
        return -1;
    };
    uk_init(cdir.as_ptr())
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeClassify(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    yt_category: JString,
) -> jstring {
    let t = jstr_to_string(&mut env, &text).replace('\0', "");
    let c = jstr_to_string(&mut env, &yt_category).replace('\0', "");
    let ct = CString::new(t).unwrap_or_else(|_| CString::new("").unwrap());
    let cc = CString::new(c).unwrap_or_else(|_| CString::new("").unwrap());
    let json = take_c_string(uk_classify_with_cat(ct.as_ptr(), cc.as_ptr()));
    string_to_jstr(&env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeFreeSecondsLeft(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    uk_free_seconds_left()
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeIsSetupDone(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if uk_is_setup_done() != 0 {
        JNI_TRUE
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeLockedCatsJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let json = take_c_string(uk_locked_cats_json());
    string_to_jstr(&env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAllCatsJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let json = take_c_string(uk_all_cats_json());
    string_to_jstr(&env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiConfigJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let json = take_c_string(uk_ai_config_json());
    string_to_jstr(&env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiHasPass(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if uk_ai_has_pass() != 0 {
        JNI_TRUE
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiVerifyOrSetPass(
    mut env: JNIEnv,
    _class: JClass,
    pass: JString,
) -> jboolean {
    let p = jstr_to_string(&mut env, &pass).replace('\0', "");
    let Ok(cp) = CString::new(p) else {
        return 0;
    };
    if uk_ai_verify_or_set_pass(cp.as_ptr()) != 0 {
        JNI_TRUE
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiChangePass(
    mut env: JNIEnv,
    _class: JClass,
    old_pass: JString,
    new_pass: JString,
) -> jboolean {
    let op = jstr_to_string(&mut env, &old_pass).replace('\0', "");
    let np = jstr_to_string(&mut env, &new_pass).replace('\0', "");
    let (Ok(cop), Ok(cnp)) = (CString::new(op), CString::new(np)) else {
        return 0;
    };
    if uk_ai_change_pass(cop.as_ptr(), cnp.as_ptr()) != 0 {
        JNI_TRUE
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiNextCandidate(
    env: JNIEnv,
    _class: JClass,
    key_count: jint,
) -> jstring {
    let json = take_c_string(uk_ai_next_candidate(key_count));
    string_to_jstr(&env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiReportStatus(
    mut env: JNIEnv,
    _class: JClass,
    model: JString,
    key_index: jint,
    status_code: jint,
    key_count: jint,
) {
    let m = jstr_to_string(&mut env, &model).replace('\0', "");
    if let Ok(cm) = CString::new(m) {
        uk_ai_report_status(cm.as_ptr(), key_index, status_code, key_count);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uk_tube_v2_core_RustCore_nativeAiResetKeyCooldowns(
    _env: JNIEnv,
    _class: JClass,
) {
    uk_ai_reset_key_cooldowns();
}
