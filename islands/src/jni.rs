//! The JNI exports of the islands: the only code that sees the Java side. They decide nothing. Each export passes its values to the
//! island function of the same name and returns the answer. The symbol is `Java_<package>_<class>_<method>` for a static native method
//! of `app.airvault.core.islands.Islands`, so the first two arguments are the JNI environment and the class. A `jboolean` is a `u8`.
#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_btcFeeWarnings(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    rate: i32,
    share: i32,
    fee: i64,
    paid: i64,
    vsize: i64,
) -> i32 {
    crate::fee::warnings(rate, share, fee, paid, vsize) as i32
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_acceptRequest(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    wallet_matches: u8,
    account_known: u8,
    address_matches: u8,
) -> i32 {
    crate::transport::accept_request(
        wallet_matches != 0,
        account_known != 0,
        address_matches != 0,
    ) as i32
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_acceptResponse(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    answers_this_request: u8,
    signature_verifies: u8,
    signer_is_paired_account: u8,
) -> i32 {
    crate::transport::accept_response(
        answers_this_request != 0,
        signature_verifies != 0,
        signer_is_paired_account != 0,
    ) as i32
}

/// A Kotlin `Boolean` crosses as a `jboolean`, an unsigned byte that is 0 or 1.
#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_beforePassword(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    header_verified: u8,
    key_file_verified: u8,
    failures: i32,
) -> i32 {
    crate::vault::before_password(header_verified != 0, key_file_verified != 0, failures as u32) as i32
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_afterWrongTry(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    failures: i32,
    wipe_after: i32,
) -> i32 {
    crate::vault::after_wrong_try(failures as u32, wipe_after as u32) as i32
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_nextFailures(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    previous: i32,
) -> i32 {
    crate::vault::next_failures(previous as u32) as i32
}
