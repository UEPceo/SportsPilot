//! Android JNI adapter. All domain validation and sizing remain in the Rust core.
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_sportspilot_app_RustEngine_evaluate(
    mut env: JNIEnv, _class: JClass, request_json: JString,
) -> jstring {
    let input: String = match env.get_string(&request_json) {
        Ok(value) => value.into(), Err(_) => return std::ptr::null_mut(),
    };
    let output = crate::ffi::evaluate_json(&input);
    match env.new_string(output) { Ok(value) => value.into_raw(), Err(_) => std::ptr::null_mut() }
}

#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_sportspilot_app_RustEngine_evaluateInPlay(
    mut env: JNIEnv, _class: JClass, request_json: JString,
) -> jstring {
    let input: String = match env.get_string(&request_json) {
        Ok(value) => value.into(), Err(_) => return std::ptr::null_mut(),
    };
    let output = crate::ffi::evaluate_in_play_json(&input);
    match env.new_string(output) { Ok(value) => value.into_raw(), Err(_) => std::ptr::null_mut() }
}

#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_sportspilot_app_RustEngine_analyzeRoulette(
    mut env: JNIEnv, _class: JClass, request_json: JString,
) -> jstring {
    let input: String = match env.get_string(&request_json) {
        Ok(value) => value.into(), Err(_) => return std::ptr::null_mut(),
    };
    let output = match serde_json::from_str::<Vec<crate::roulette::Spin>>(&input) {
        Ok(spins) => match crate::roulette::analyze(&spins) {
            Ok(report) => serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string()),
            Err(code) => serde_json::json!({"error":code}).to_string(),
        },
        Err(_) => serde_json::json!({"error":"invalid_input"}).to_string(),
    };
    match env.new_string(output) { Ok(value) => value.into_raw(), Err(_) => std::ptr::null_mut() }
}


#[allow(unsafe_code)]
#[no_mangle]
pub extern "system" fn Java_com_sportspilot_app_RustEngine_simulateRoulette(
    mut env: JNIEnv, _class: JClass, request_json: JString,
) -> jstring {
    let input: String = match env.get_string(&request_json) {
        Ok(value) => value.into(), Err(_) => return std::ptr::null_mut(),
    };
    let output = match serde_json::from_str::<crate::roulette::SimulationConfig>(&input) {
        Ok(config) => match crate::roulette::simulate(&config) {
            Ok(report) => serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string()),
            Err(code) => serde_json::json!({"error":code}).to_string(),
        },
        Err(_) => serde_json::json!({"error":"invalid_input"}).to_string(),
    };
    match env.new_string(output) { Ok(value) => value.into_raw(), Err(_) => std::ptr::null_mut() }
}
