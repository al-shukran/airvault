//! The JNI export of the fee island: the only code that sees the Java side. It decides nothing. It passes the five inputs to
//! `fee::warnings` and returns the bits. The symbol is `Java_<package>_<class>_<method>` for the static native method
//! `app.airvault.core.islands.Islands.btcFeeWarnings`, so its first two arguments are the JNI environment and the class.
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
