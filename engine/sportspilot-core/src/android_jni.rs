//! Android JNI adapter. All domain validation and sizing remain in the Rust core.
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

#[no_mangle]
pub extern "system" fn Java_com_sportspilot_app_RustEngine_evaluate(
    mut env: JNIEnv,
    _class: JClass,
    request_json: JString,
) -> jstring {
    let input: String = match env.get_string(&request_json) {
        Ok(value) => value.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let output = crate::ffi::evaluate_json(&input);
    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
