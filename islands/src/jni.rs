//! The JNI exports of the islands: the only code that sees the Java side. They decide nothing. Each export passes its values to the
//! island function of the same name and returns the answer. The symbol is `Java_<package>_<class>_<method>` for a static native method
//! of `app.airvault.core.islands.Islands`, so the first two arguments are the JNI environment and the class. A `jboolean` is a `u8`.
//! A `u64` travels as the `Long` with the same bits, so a value above `Long.MAX_VALUE` is passed and returned as the same unsigned value.
//!
//! `keyScopeAllows`, `stepsCheck`, `coverageUncovered`, `approvalVerdict`, `acceptKeyRequest`, `acceptAddressRequest`, `acceptPathRequest`, `cborCheck`, `registryManifestRule`, `registrySharedRule`,
//! `routerReport`, `routerSumsTo` and `pairingNamesFit` are the exceptions to "the same name": each copies its arrays out of the JVM through the
//! JNI function table, and passes them to `scope::allows`, `steps::check`, `coverage::uncovered`, `approval::verdict`, `transport::accept_key_request`, `transport::accept_address_request`, `transport::accept_path_request`, `cbor::check`,
//! `registry::check_manifest`, `registry::check_shared`, `router::report_flat`, `router::sums_to_flat` and `pairing::names_fit`. The last two registry functions
//! also write their location into the `long[4]` they are given.
use core::ffi::c_void;

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_btcFeeWarnings(
    _env: *mut c_void,
    _class: *mut c_void,
    rate: i32,
    share: i32,
    fee: i64,
    paid: i64,
    vsize: i64,
) -> i32 {
    crate::fee::warnings(rate, share, fee, paid, vsize) as i32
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

/// The `acceptKeyRequest` export: `transport::accept_key_request` for a Solana or Algorand request. `keys` is a Java `byte[]` of the
/// stored keys, 32 bytes each; `named` a Java `byte[]`, or null when the request names no address. A null or unreadable `keys`, or an
/// unreadable `named`, knows no account and matches no address, and the wallet reason is kept.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_acceptKeyRequest(
    env: *mut c_void,
    _class: *mut c_void,
    wallet_matches: u8,
    account: i64,
    keys: *mut c_void,
    named: *mut c_void,
) -> i32 {
    let wallet_matches = wallet_matches != 0;
    let refused = crate::transport::accept_request(wallet_matches, false, false) as i32;
    let Some(keys) = copy_bytes(env, keys) else {
        return refused;
    };
    let Some(named) = copy_optional_bytes(env, named) else {
        return refused;
    };
    crate::transport::accept_key_request(wallet_matches, account, &keys, named.as_deref()) as i32
}

/// The `acceptAddressRequest` export: `transport::accept_address_request` for an Ethereum request. `address` and `named` are Java
/// `byte[]`s, or null for none. An unreadable array knows no account and matches no address, and the wallet reason is kept.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_acceptAddressRequest(
    env: *mut c_void,
    _class: *mut c_void,
    wallet_matches: u8,
    account: i64,
    account_count: i64,
    address: *mut c_void,
    named: *mut c_void,
) -> i32 {
    let wallet_matches = wallet_matches != 0;
    let refused = crate::transport::accept_request(wallet_matches, false, false) as i32;
    let Some(address) = copy_optional_bytes(env, address) else {
        return refused;
    };
    let Some(named) = copy_optional_bytes(env, named) else {
        return refused;
    };
    crate::transport::accept_address_request(wallet_matches, account, account_count, address.as_deref(), named.as_deref()) as i32
}

/// The `acceptPathRequest` export: `transport::accept_path_request` for a Bitcoin request. `fingerprint` is the Java `int` with the
/// fingerprint's 32 bits; `accounts` and `claims` are Java `int[]`s. A null or unreadable array sets every reason.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_acceptPathRequest(
    env: *mut c_void,
    _class: *mut c_void,
    fingerprint: i32,
    accounts: *mut c_void,
    claims: *mut c_void,
) -> i32 {
    let refused = crate::transport::accept_request(false, false, false) as i32;
    let Some(accounts) = copy_ints(env, accounts) else {
        return refused;
    };
    let Some(claims) = copy_ints(env, claims) else {
        return refused;
    };
    crate::transport::accept_path_request(fingerprint as u32, &accounts, &claims) as i32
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

/// The failure-delay exports. Each reads the packed input of `delay::from_longs` from a Java `long[]` of 13 entries (the layout is in
/// islands/src/delay.rs). A null or mis-sized array is refused in the direction that lengthens the wait: the wait is `i64::MAX`, the served
/// time `i64::MIN` (a clock set back, which locks the state) and the remaining wait `i64::MAX`, so no malformed input shortens a wait.
///
/// # Safety
///
/// The JVM calls these with a live JNI environment, a class reference and an array reference of the calling thread.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_failureWaitMs(
    env: *mut c_void,
    _class: *mut c_void,
    input: *mut c_void,
) -> i64 {
    match copy_longs(env, input).as_deref().and_then(crate::delay::from_longs) {
        Some(input) => crate::delay::wait_ms(&input),
        None => i64::MAX,
    }
}

/// See `failureWaitMs`: the served time, refused as `i64::MIN` when the array is malformed.
///
/// # Safety
///
/// As `failureWaitMs`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_failureElapsedMs(
    env: *mut c_void,
    _class: *mut c_void,
    input: *mut c_void,
) -> i64 {
    match copy_longs(env, input).as_deref().and_then(crate::delay::from_longs) {
        Some(input) => crate::delay::elapsed_ms(&input),
        None => i64::MIN,
    }
}

/// See `failureWaitMs`: the remaining wait, refused as `i64::MAX` when the array is malformed.
///
/// # Safety
///
/// As `failureWaitMs`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_failureRemainingMs(
    env: *mut c_void,
    _class: *mut c_void,
    input: *mut c_void,
) -> i64 {
    match copy_longs(env, input).as_deref().and_then(crate::delay::from_longs) {
        Some(input) => crate::delay::remaining_ms(&input),
        None => i64::MAX,
    }
}

/// The reboot latch that a save writes for the decision in the packed `input`, as `delay::reboot_latch` gives it. A null or mis-sized
/// array gives true, which keeps the full wait.
///
/// # Safety
///
/// As `failureWaitMs`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_failureRebootLatch(
    env: *mut c_void,
    _class: *mut c_void,
    input: *mut c_void,
) -> u8 {
    match copy_longs(env, input).as_deref().and_then(crate::delay::from_longs) {
        Some(input) => crate::delay::reboot_latch(&input) as u8,
        None => 1,
    }
}

/// The cap in force for a learning week flag and a configured cap, in milliseconds (`delay::cap_ms`).
#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_failureCapMs(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    learning_week: u8,
    configured_cap_ms: i64,
) -> i64 {
    crate::delay::cap_ms(learning_week != 0, configured_cap_ms)
}

/// The delay after `failures` wrong tries, in milliseconds (`delay::delay_for`).
#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_failureDelayFor(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    failures: i32,
    learning_week: u8,
    configured_cap_ms: i64,
) -> i64 {
    crate::delay::delay_for(failures, learning_week != 0, configured_cap_ms)
}

/// The `keyScopeAllows` export: whether some key scope on `curve` covers the path. `path` is a Java `int[]` of steps in BIP-32 form
/// (bit 31 set when hardened), and `scopes` a Java `long[]` in the flat form of `scope::allows`. A null array is refused.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment, a class reference and array references of the calling thread.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_keyScopeAllows(
    env: *mut c_void,
    _class: *mut c_void,
    curve: i32,
    path: *mut c_void,
    scopes: *mut c_void,
) -> u8 {
    let (Some(path), Some(scopes)) = (copy_ints(env, path), copy_longs(env, scopes)) else {
        return 0;
    };
    crate::scope::allows(curve as u32, &path, &scopes) as u8
}

/// The `cborCheck` export: the canonical check of the item that fills `bytes` (see `cbor::check`). `strict_key_order` is a `jboolean`.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment, a class reference and array references of the calling thread.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_cborCheck(
    env: *mut c_void,
    _class: *mut c_void,
    bytes: *mut c_void,
    max_depth: i32,
    max_items: i32,
    strict_key_order: u8,
) -> i32 {
    let (Ok(max_depth), Ok(max_items)) = (u32::try_from(max_depth), u32::try_from(max_items)) else {
        return crate::cbor::BAD_ARGUMENT as i32;
    };
    let input = copy_bytes(env, bytes).unwrap_or_default();
    crate::cbor::check(&input, max_depth, max_items, strict_key_order != 0) as i32
}

/// The `stepsCheck` export: the answer of `steps::check` for one call. `decoded`, `consumed` and `exempt` are Java `int[]`s of ledger ids,
/// `lineCount` and `warningCount` are the numbers of step lines and warnings, and `described` a Kotlin `Boolean`. A null or unreadable
/// array is refused as not described, so the call is shown as unreadable: the failed copy's exception is cleared, so Kotlin gets that
/// answer and no exception.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment, a class reference and array references of the calling thread.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_stepsCheck(
    env: *mut c_void,
    _class: *mut c_void,
    decoded: *mut c_void,
    consumed: *mut c_void,
    exempt: *mut c_void,
    line_count: i32,
    warning_count: i32,
    described: u8,
) -> i32 {
    // The copies run one after another and stop at the first failure, so no JNI function is called while an exception is pending.
    let copied = (|| Some((copy_ints(env, decoded)?, copy_ints(env, consumed)?, copy_ints(env, exempt)?)))();
    let Some((decoded, consumed, exempt)) = copied else {
        return crate::steps::check(&[], &[], &[], 0, 0, false) as i32;
    };
    crate::steps::check(&decoded, &consumed, &exempt, line_count as u32, warning_count as u32, described != 0) as i32
}

/// The slots of the JNI function table (JNINativeInterface) that the export calls, counted from 0 as the JNI specification numbers them.
const EXCEPTION_CLEAR: usize = 17;
const GET_ARRAY_LENGTH: usize = 171;
const GET_BYTE_ARRAY_REGION: usize = 200;
const GET_INT_ARRAY_REGION: usize = 203;
const GET_LONG_ARRAY_REGION: usize = 204;
const SET_LONG_ARRAY_REGION: usize = 212;
const EXCEPTION_CHECK: usize = 228;

type ArrayLengthFn = unsafe extern "system" fn(*mut c_void, *mut c_void) -> i32;
type ByteArrayRegionFn = unsafe extern "system" fn(*mut c_void, *mut c_void, i32, i32, *mut i8);
type IntArrayRegionFn = unsafe extern "system" fn(*mut c_void, *mut c_void, i32, i32, *mut i32);
type LongArrayRegionFn = unsafe extern "system" fn(*mut c_void, *mut c_void, i32, i32, *mut i64);
type SetLongArrayRegionFn = unsafe extern "system" fn(*mut c_void, *mut c_void, i32, i32, *const i64);
type ExceptionCheckFn = unsafe extern "system" fn(*mut c_void) -> u8;
type ExceptionClearFn = unsafe extern "system" fn(*mut c_void);

/// The function in slot `index` of the JNI function table of `env`, as the function type `F`.
///
/// # Safety
///
/// `env` is a live JNI environment, and slot `index` holds a function of the type `F`.
unsafe fn function<F: Copy>(env: *mut c_void, index: usize) -> F {
    let table = *(env as *const *const *const c_void);
    let slot = *table.add(index);
    std::mem::transmute_copy::<*const c_void, F>(&slot)
}

/// Whether the region copy just made left an exception pending. A pending exception means the copy is not trustworthy (a bad reference or
/// region), so the caller refuses the input. The exception is cleared first: otherwise the JVM would throw it when the export returns, and
/// Kotlin would get the exception instead of the export's refusal value.
///
/// # Safety
///
/// `env` is a live JNI environment of the calling thread.
unsafe fn copy_failed(env: *mut c_void) -> bool {
    if function::<ExceptionCheckFn>(env, EXCEPTION_CHECK)(env) == 0 {
        return false;
    }
    function::<ExceptionClearFn>(env, EXCEPTION_CLEAR)(env);
    true
}

/// The elements of a Java `int[]`, as bit patterns. None for a null reference, or for a copy that leaves an exception pending, which is
/// cleared (`copy_failed`).
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `int[]` reference of the calling thread.
unsafe fn copy_ints(env: *mut c_void, array: *mut c_void) -> Option<Vec<u32>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0u32; usize::try_from(length).ok()?];
    // A `u32` has the size and alignment of the Java element type `i32`, so the JVM writes each element's bits in place.
    function::<IntArrayRegionFn>(env, GET_INT_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr().cast());
    if copy_failed(env) {
        return None;
    }
    Some(elements)
}

/// The elements of a Java `long[]`, as bit patterns. None for a null reference, or for a copy that leaves an exception pending, which is
/// cleared (`copy_failed`).
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `long[]` reference of the calling thread.
unsafe fn copy_longs(env: *mut c_void, array: *mut c_void) -> Option<Vec<u64>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0u64; usize::try_from(length).ok()?];
    // A `u64` has the size and alignment of the Java element type `i64`, so the JVM writes each element's bits in place.
    function::<LongArrayRegionFn>(env, GET_LONG_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr().cast());
    if copy_failed(env) {
        return None;
    }
    Some(elements)
}

/// The elements of a Java `byte[]`, as bit patterns. None for a null reference, or for a copy that leaves an exception pending, which is
/// cleared (`copy_failed`).
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `byte[]` reference of the calling thread.
unsafe fn copy_bytes(env: *mut c_void, array: *mut c_void) -> Option<Vec<u8>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0u8; usize::try_from(length).ok()?];
    // A `u8` has the size and alignment of the Java element type `i8`, so the JVM writes each element's bits in place.
    function::<ByteArrayRegionFn>(env, GET_BYTE_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr().cast());
    if copy_failed(env) {
        return None;
    }
    Some(elements)
}

/// A Java `byte[]` that may be null: Some(None) for null, Some(Some(elements)) for a readable array, and None for an unreadable one.
///
/// # Safety
///
/// As for `copy_bytes`.
unsafe fn copy_optional_bytes(env: *mut c_void, array: *mut c_void) -> Option<Option<Vec<u8>>> {
    if array.is_null() {
        return Some(None);
    }
    copy_bytes(env, array).map(Some)
}

/// Writes `values` into the first elements of a Java `long[]`. A null reference is skipped, so the caller gets no answer for it.
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `long[]` reference of the calling thread with room for `values`.
unsafe fn set_longs(env: *mut c_void, array: *mut c_void, values: &[i64]) {
    if array.is_null() {
        return;
    }
    let Ok(length) = i32::try_from(values.len()) else {
        return;
    };
    function::<SetLongArrayRegionFn>(env, SET_LONG_ARRAY_REGION)(env, array, 0, length, values.as_ptr());
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_feeRateTenths(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    fee: i64,
    vsize: i64,
) -> i64 {
    crate::fee::fee_rate_tenths(fee, vsize)
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_feeShareTenths(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    fee: i64,
    paid: i64,
) -> i64 {
    crate::fee::fee_share_tenths(fee, paid)
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_solanaBaseFee(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    signatures: i64,
    lamports_per_signature: i64,
) -> i64 {
    crate::solana_fee::base_fee(signatures as u64, lamports_per_signature as u64) as i64
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_solanaPriorityFee(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    units: i64,
    micro_lamports_per_unit: i64,
) -> i64 {
    crate::solana_fee::priority_fee(units as u64, micro_lamports_per_unit as u64) as i64
}

#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_solanaMaxFee(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    signatures: i64,
    lamports_per_signature: i64,
    units: i64,
    micro_lamports_per_unit: i64,
) -> i64 {
    crate::solana_fee::max_fee(
        signatures as u64,
        lamports_per_signature as u64,
        units as u64,
        micro_lamports_per_unit as u64,
    ) as i64
}

/// The `solanaOffchainSigners` export: `solana_offchain::offchain_signers`. `account` is a Java `byte[]` of this account's public key;
/// `signers` a Java `byte[]` of the message's signer keys, 32 bytes each, back to back. A null or unreadable array names no signer and has
/// no first signer, so the message is refused.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_solanaOffchainSigners(
    env: *mut c_void,
    _class: *mut c_void,
    account: *mut c_void,
    signers: *mut c_void,
) -> i32 {
    use crate::solana_offchain::{offchain_signers, NOT_FIRST, NOT_NAMED};
    let (Some(account), Some(signers)) = (copy_bytes(env, account), copy_bytes(env, signers)) else {
        return (NOT_FIRST | NOT_NAMED) as i32;
    };
    offchain_signers(&account, &signers) as i32
}

/// The number of fields a review leaves unaccounted for (islands/src/coverage.rs). Each array is a Java `int[]` of field numbers.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_coverageUncovered(
    env: *mut c_void,
    _class: *mut c_void,
    decoded: *mut c_void,
    shown: *mut c_void,
    excluded: *mut c_void,
) -> i32 {
    // A null array cannot be checked, so nothing is accounted for: the review is blocked, never signed.
    let (Some(decoded), Some(shown), Some(excluded)) = (copy_ints(env, decoded), copy_ints(env, shown), copy_ints(env, excluded)) else {
        return i32::MAX;
    };
    crate::coverage::uncovered(&decoded, &shown, &excluded).min(i32::MAX as u32) as i32
}

/// The sign-time approval check (islands/src/approval.rs, FS-656 P3). Each argument is a Java `byte[]` digest. A null array is refused.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_approvalVerdict(
    env: *mut c_void,
    _class: *mut c_void,
    approved: *mut c_void,
    requested: *mut c_void,
) -> i32 {
    // A null digest cannot be checked, so the request is refused and nothing is signed.
    let (Some(approved), Some(requested)) = (copy_bytes(env, approved), copy_bytes(env, requested)) else {
        return crate::approval::NOT_APPROVED_REQUEST as i32;
    };
    crate::approval::verdict(&approved, &requested) as i32
}

/// The `registryManifestRule` export: the first rule of spec 2.2 that one app breaks, among rules 1 to 4, 7 and 8, or 0 when none does
/// (`registry::check_manifest`). `words` is the app's encoding as a Java `long[]`. `at` is a Java `long[4]` that receives where the rule
/// breaks, with -1 for a part that does not apply. A null array is refused as malformed.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_registryManifestRule(
    env: *mut c_void,
    _class: *mut c_void,
    words: *mut c_void,
    at: *mut c_void,
) -> i32 {
    let Some(words) = copy_longs(env, words) else {
        return crate::registry::MALFORMED as i32;
    };
    let verdict = crate::registry::check_manifest(&words);
    set_longs(env, at, &verdict.at.map(|location| location as i64));
    verdict.rule as i32
}

/// The `registrySharedRule` export: the first overlap of two apps that do not link their keys (spec 2.2 rule 5), or 0 when there is none
/// (`registry::check_shared`). `words` is the set's encoding as a Java `long[]`, and `at` a Java `long[4]` that receives the two apps and
/// the global indexes of the two overlapping prefixes. A null array is refused as malformed.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_registrySharedRule(
    env: *mut c_void,
    _class: *mut c_void,
    words: *mut c_void,
    at: *mut c_void,
) -> i32 {
    let Some(words) = copy_longs(env, words) else {
        return crate::registry::MALFORMED as i32;
    };
    let verdict = crate::registry::check_shared(&words);
    set_longs(env, at, &verdict.at.map(|location| location as i64));
    verdict.rule as i32
}

/// The `routerReport` export: the report of the router ledger for one call (`router::report_flat`). `kinds`, `tokens` and `flags` are Java
/// `int[]`s with one entry per op (`flags` holds 0 or 1), `amounts` is a `byte[]` of the ops' 32-byte big-endian amounts one after
/// another, and `query_amount` is a 32-byte `byte[]`. The copies run one after another and stop at the first failure, so the island is
/// given no array it could not read: it refuses that as malformed.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment, a class reference and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_routerReport(
    env: *mut c_void,
    _class: *mut c_void,
    native: i32,
    kinds: *mut c_void,
    tokens: *mut c_void,
    flags: *mut c_void,
    amounts: *mut c_void,
    query_token: i32,
    query_amount: *mut c_void,
) -> i32 {
    let copied = (|| {
        Some((
            copy_ints(env, kinds)?,
            copy_ints(env, tokens)?,
            copy_ints(env, flags)?,
            copy_bytes(env, amounts)?,
            copy_bytes(env, query_amount)?,
        ))
    })();
    let Some((kinds, tokens, flags, amounts, query_amount)) = copied else {
        return crate::router::report_flat(0, &[], &[], &[], &[], 0, &[]) as i32;
    };
    crate::router::report_flat(native as u32, &kinds, &tokens, &flags, &amounts, query_token as u32, &query_amount) as i32
}

/// The `routerSumsTo` export: whether the 32-byte big-endian amounts in `values` (a `byte[]`, one after another) sum exactly to the 32-byte
/// `total` (`router::sums_to_flat`). A null or unreadable array is not equal, so the batch is refused: the failed copy's exception is
/// cleared, so Kotlin gets that answer and no exception.
///
/// # Safety
///
/// As `routerReport`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_routerSumsTo(
    env: *mut c_void,
    _class: *mut c_void,
    values: *mut c_void,
    total: *mut c_void,
) -> u8 {
    let copied = (|| Some((copy_bytes(env, values)?, copy_bytes(env, total)?)))();
    let Some((values, total)) = copied else {
        return crate::router::sums_to_flat(&[], &[]) as u8;
    };
    crate::router::sums_to_flat(&values, &total) as u8
}

/// The `continuesRun` export: whether `next` continues the run that starts at `head` (`pairing::continues_run`). `head` and `next` are Java
/// `long[9]`s of the fields the island compares, and `runLen` is the number of accounts in the run so far. A null array, or one that does
/// not hold nine entries, is refused.
///
/// # Safety
///
/// The JVM calls this with a live JNI environment, a class reference and array references of the calling thread, as for `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_continuesRun(
    env: *mut c_void,
    _class: *mut c_void,
    head: *mut c_void,
    run_len: i64,
    next: *mut c_void,
) -> u8 {
    let (Some(head), Some(next)) = (copy_longs(env, head), copy_longs(env, next)) else {
        return 0;
    };
    let (Ok(head), Ok(next)) = (<[u64; 9]>::try_from(head), <[u64; 9]>::try_from(next)) else {
        return 0;
    };
    crate::pairing::continues_run(&head, run_len as u64, &next) as u8
}

/// The `runFits` export: whether a run of `count` accounts from index `first` fits the codec's range (`pairing::run_fits`). Both are Java
/// `long`s, read as unsigned, so a negative `first` or `count` does not fit.
#[no_mangle]
pub extern "system" fn Java_app_airvault_core_islands_Islands_runFits(
    _env: *mut core::ffi::c_void,
    _class: *mut core::ffi::c_void,
    first: i64,
    count: i64,
) -> u8 {
    crate::pairing::run_fits(first as u64, count as u64) as u8
}

/// The `isCanonicalUuid` export: whether `text`, a Java `byte[]` of an id's UTF-8 bytes, is a lower-case UUID in its 36-character form
/// (`pairing::is_canonical_uuid`). A null array is refused, so the id stays text.
///
/// # Safety
///
/// As `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_isCanonicalUuid(
    env: *mut c_void,
    _class: *mut c_void,
    text: *mut c_void,
) -> u8 {
    let Some(text) = copy_bytes(env, text) else {
        return 0;
    };
    crate::pairing::is_canonical_uuid(&text) as u8
}

/// The `pairingNamesFit` export: whether Lumio's wallet record holds a pairing's names (`pairing::names_fit`). `names` is a Java `int[]` of
/// UTF-8 lengths. A negative int reads as a length above any name, and a null or unreadable array does not fit, so the code is refused.
///
/// # Safety
///
/// As `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_pairingNamesFit(
    env: *mut c_void,
    _class: *mut c_void,
    wallet_name: i32,
    base: i32,
    names: *mut c_void,
) -> u8 {
    let Some(names) = copy_ints(env, names) else {
        return 0;
    };
    crate::pairing::names_fit(wallet_name as u32, base as u32, &names) as u8
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;

    thread_local! {
        /// Whether the next region copy of the fake JVM raises an exception.
        static RAISE: Cell<bool> = const { Cell::new(false) };
        /// Whether an exception is pending in the fake JVM.
        static PENDING: Cell<bool> = const { Cell::new(false) };
    }

    unsafe extern "system" fn length_of_two(_env: *mut c_void, _array: *mut c_void) -> i32 {
        2
    }

    /// Fills the buffer, then leaves an exception pending when `RAISE` is set, as a failing JVM copy does.
    unsafe extern "system" fn region_copy(_env: *mut c_void, _array: *mut c_void, _start: i32, _len: i32, buffer: *mut i32) {
        *buffer = 7;
        *buffer.add(1) = 9;
        let raise = RAISE.with(|raise| raise.get());
        PENDING.with(|pending| pending.set(raise));
    }

    unsafe extern "system" fn exception_check(_env: *mut c_void) -> u8 {
        PENDING.with(|pending| pending.get()) as u8
    }

    unsafe extern "system" fn exception_clear(_env: *mut c_void) {
        PENDING.with(|pending| pending.set(false));
    }

    #[test]
    fn copy_ints_refuses_when_the_region_copy_leaves_an_exception_pending() {
        let mut table = vec![std::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = length_of_two as *const c_void;
        table[GET_INT_ARRAY_REGION] = region_copy as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table[EXCEPTION_CLEAR] = exception_clear as *const c_void;
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        RAISE.with(|raise| raise.set(false));
        assert_eq!(unsafe { copy_ints(env, array) }, Some(vec![7, 9]));

        RAISE.with(|raise| raise.set(true));
        assert_eq!(unsafe { copy_ints(env, array) }, None);
        assert!(!PENDING.with(|pending| pending.get()), "the refused copy leaves its exception pending");
    }

    /// Fills the byte buffer, then leaves an exception pending when `RAISE` is set, as a failing JVM copy does.
    unsafe extern "system" fn byte_region_copy(_env: *mut c_void, _array: *mut c_void, _start: i32, _len: i32, buffer: *mut i8) {
        *buffer = 7;
        *buffer.add(1) = -1;
        let raise = RAISE.with(|raise| raise.get());
        PENDING.with(|pending| pending.set(raise));
    }

    #[test]
    fn copy_bytes_refuses_when_the_region_copy_leaves_an_exception_pending() {
        let mut table = vec![std::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = length_of_two as *const c_void;
        table[GET_BYTE_ARRAY_REGION] = byte_region_copy as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table[EXCEPTION_CLEAR] = exception_clear as *const c_void;
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        RAISE.with(|raise| raise.set(false));
        assert_eq!(unsafe { copy_bytes(env, array) }, Some(vec![7, 255]));

        RAISE.with(|raise| raise.set(true));
        assert_eq!(unsafe { copy_bytes(env, array) }, None);
        assert!(!PENDING.with(|pending| pending.get()), "the refused copy leaves its exception pending");
    }

    #[test]
    fn solana_offchain_signers_export_refuses_null_arrays() {
        use crate::solana_offchain::{NOT_FIRST, NOT_NAMED};
        // A null array is refused before the environment is touched, so a null environment is safe here.
        let null = std::ptr::null_mut::<c_void>();
        let refused = unsafe { Java_app_airvault_core_islands_Islands_solanaOffchainSigners(null, null, null, null) };
        assert_eq!(refused, (NOT_FIRST | NOT_NAMED) as i32);
    }

    #[test]
    fn accept_key_request_export_refuses_a_null_keys_array() {
        use crate::transport::{ADDRESS_MISMATCH, DIFFERENT_WALLET, UNKNOWN_ACCOUNT};
        // A null array is refused before the environment is touched, so a null environment is safe here.
        let null = std::ptr::null_mut::<c_void>();
        let kept = unsafe { Java_app_airvault_core_islands_Islands_acceptKeyRequest(null, null, 1, 0, null, null) };
        assert_eq!(kept, (UNKNOWN_ACCOUNT | ADDRESS_MISMATCH) as i32);
        let refused = unsafe { Java_app_airvault_core_islands_Islands_acceptKeyRequest(null, null, 0, 0, null, null) };
        assert_eq!(refused, (DIFFERENT_WALLET | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH) as i32);
    }

    #[test]
    fn accept_address_request_export_reads_null_as_none() {
        use crate::transport::{ACCEPT, UNKNOWN_ACCOUNT};
        // Null arrays are read as none before the environment is touched, so a null environment is safe here.
        let null = std::ptr::null_mut::<c_void>();
        let accepted = unsafe { Java_app_airvault_core_islands_Islands_acceptAddressRequest(null, null, 1, 0, 1, null, null) };
        assert_eq!(accepted, ACCEPT as i32);
        let unknown = unsafe { Java_app_airvault_core_islands_Islands_acceptAddressRequest(null, null, 1, 1, 1, null, null) };
        assert_eq!(unknown, UNKNOWN_ACCOUNT as i32);
    }

    #[test]
    fn accept_path_request_export_refuses_null_arrays() {
        use crate::transport::{ADDRESS_MISMATCH, DIFFERENT_WALLET, UNKNOWN_ACCOUNT};
        let null = std::ptr::null_mut::<c_void>();
        let refused = unsafe { Java_app_airvault_core_islands_Islands_acceptPathRequest(null, null, 7, null, null) };
        assert_eq!(refused, (DIFFERENT_WALLET | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH) as i32);
    }
}

/// FS-656 P1 and FS-660: the JNI reads pass each Java array to the island unchanged, and an array that is null or cannot be read reaches
/// the island only as the input it refuses. The harnesses build a JNI environment whose function table holds, at the jni.h slots the
/// exports use, functions that behave as the JNI specification states, and call the production code unchanged. The arrays have any length
/// a Java array can have (up to `i32::MAX`) and any elements; each copy is checked at any index, so at every index. No exception is
/// left pending when an export returns, so Kotlin gets the export's answer and not an exception.
#[cfg(kani)]
mod proofs {
    use super::*;
    use core::ptr::{addr_of, null, null_mut};

    /// A Java `int[]`, `long[]` or `byte[]` as the modelled JVM holds it. When `raises` is set, its region copy leaves an exception
    /// pending after it copies, an error of the JVM itself that the exports must still refuse.
    struct JavaArray {
        length: i32,
        ints: *const i32,
        longs: *const i64,
        bytes: *const i8,
        raises: bool,
    }

    /// Whether an exception is pending in the modelled JVM.
    static mut PENDING: bool = false;

    /// Any list a Java array can hold: any length up to `i32::MAX`, and any elements.
    fn any_jni_list<T: kani::Arbitrary>() -> &'static [T] {
        let list = kani::arbitrary::any_slice_ref_unbounded::<T>();
        kani::assume(list.len() <= i32::MAX as usize);
        list
    }

    fn any_java_ints() -> JavaArray {
        let ints = any_jni_list::<i32>();
        JavaArray { length: ints.len() as i32, ints: ints.as_ptr(), longs: null(), bytes: null(), raises: false }
    }

    fn any_java_longs() -> JavaArray {
        let longs = any_jni_list::<i64>();
        JavaArray { length: longs.len() as i32, ints: null(), longs: longs.as_ptr(), bytes: null(), raises: false }
    }

    fn any_java_bytes() -> JavaArray {
        let bytes = any_jni_list::<i8>();
        JavaArray { length: bytes.len() as i32, ints: null(), longs: null(), bytes: bytes.as_ptr(), raises: false }
    }

    /// The reference the JVM passes for `array`, or null.
    fn reference(array: &JavaArray, is_null: bool) -> *mut c_void {
        if is_null {
            null_mut()
        } else {
            addr_of!(*array) as *mut c_void
        }
    }

    /// The JNI specification allows no function the exports call, other than ExceptionCheck and ExceptionClear, while an exception is
    /// pending.
    unsafe fn no_exception_pending() {
        assert!(!PENDING, "a JNI function is called while an exception is pending");
    }

    /// GetArrayLength: the array's length.
    unsafe extern "system" fn array_length(_env: *mut c_void, array: *mut c_void) -> i32 {
        no_exception_pending();
        (*(array as *const JavaArray)).length
    }

    /// The start of the region of `len` elements from `start`, or None after raising ArrayIndexOutOfBoundsException when the region is
    /// not inside the array.
    unsafe fn region_start(array: &JavaArray, start: i32, len: i32) -> Option<usize> {
        no_exception_pending();
        if start < 0 || len < 0 || start > array.length - len {
            PENDING = true;
            return None;
        }
        Some(start as usize)
    }

    /// GetIntArrayRegion: copies `len` elements from `start`.
    unsafe extern "system" fn int_array_region(_env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *mut i32) {
        let array = &*(array as *const JavaArray);
        if let Some(start) = region_start(array, start, len) {
            core::ptr::copy_nonoverlapping(array.ints.add(start), buffer, len as usize);
            PENDING = array.raises;
        }
    }

    /// GetLongArrayRegion: copies `len` elements from `start`.
    unsafe extern "system" fn long_array_region(_env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *mut i64) {
        let array = &*(array as *const JavaArray);
        if let Some(start) = region_start(array, start, len) {
            core::ptr::copy_nonoverlapping(array.longs.add(start), buffer, len as usize);
            PENDING = array.raises;
        }
    }

    /// GetByteArrayRegion: copies `len` elements from `start`.
    unsafe extern "system" fn byte_array_region(_env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *mut i8) {
        let array = &*(array as *const JavaArray);
        if let Some(start) = region_start(array, start, len) {
            core::ptr::copy_nonoverlapping(array.bytes.add(start), buffer, len as usize);
            PENDING = array.raises;
        }
    }

    /// ExceptionCheck.
    unsafe extern "system" fn exception_check(_env: *mut c_void) -> u8 {
        PENDING as u8
    }

    /// ExceptionClear.
    unsafe extern "system" fn exception_clear(_env: *mut c_void) {
        PENDING = false;
    }

    /// Runs `f` with a JNI environment of the modelled JVM and no exception pending, and checks that no exception is pending when `f`
    /// returns: the JVM would throw a pending exception as the export returns, so Kotlin would get it instead of the export's answer. The
    /// environment is a pointer to a pointer to the function table, as jni.h lays it out.
    fn with_env<R>(f: impl FnOnce(*mut c_void) -> R) -> R {
        let mut table = [null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = array_length as *const c_void;
        table[GET_BYTE_ARRAY_REGION] = byte_array_region as *const c_void;
        table[GET_INT_ARRAY_REGION] = int_array_region as *const c_void;
        table[GET_LONG_ARRAY_REGION] = long_array_region as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table[EXCEPTION_CLEAR] = exception_clear as *const c_void;
        let table_ptr = table.as_ptr();
        unsafe { PENDING = false };
        let answer = f(addr_of!(table_ptr) as *mut c_void);
        assert!(!unsafe { PENDING }, "an exception is pending when the export returns");
        answer
    }

    /// Whether `copied` holds exactly the elements of the Java `int[]`, as bit patterns: the same length, and the same element at any
    /// index (`kani::any`), so at every index.
    unsafe fn holds_ints(copied: &[u32], array: *const JavaArray) -> bool {
        let array = &*array;
        let i: usize = kani::any();
        copied.len() == array.length as usize && (i >= copied.len() || copied[i] == *array.ints.add(i) as u32)
    }

    /// As [holds_ints], for a Java `long[]`.
    unsafe fn holds_longs(copied: &[u64], array: *const JavaArray) -> bool {
        let array = &*array;
        let i: usize = kani::any();
        copied.len() == array.length as usize && (i >= copied.len() || copied[i] == *array.longs.add(i) as u64)
    }

    /// As [holds_ints], for a Java `byte[]`.
    unsafe fn holds_bytes(copied: &[u8], array: *const JavaArray) -> bool {
        let array = &*array;
        let i: usize = kani::any();
        copied.len() == array.length as usize && (i >= copied.len() || copied[i] == *array.bytes.add(i) as u8)
    }

    #[kani::proof]
    fn copy_ints_returns_exactly_the_java_array() {
        let array = any_java_ints();
        let copied = with_env(|env| unsafe { copy_ints(env, reference(&array, false)) });
        assert!(unsafe { holds_ints(&copied.expect("a readable array is copied"), &array) });
    }

    #[kani::proof]
    fn copy_ints_refuses_when_an_exception_is_pending() {
        let mut array = any_java_ints();
        array.raises = kani::any();
        let copied = with_env(|env| unsafe { copy_ints(env, reference(&array, false)) });
        if array.raises {
            assert!(copied.is_none());
        } else {
            assert!(unsafe { holds_ints(&copied.expect("a readable array is copied"), &array) });
        }
    }

    #[kani::proof]
    fn copy_longs_returns_exactly_the_java_array() {
        let array = any_java_longs();
        let copied = with_env(|env| unsafe { copy_longs(env, reference(&array, false)) });
        assert!(unsafe { holds_longs(&copied.expect("a readable array is copied"), &array) });
    }

    #[kani::proof]
    fn copy_longs_refuses_when_an_exception_is_pending() {
        let mut array = any_java_longs();
        array.raises = kani::any();
        let copied = with_env(|env| unsafe { copy_longs(env, reference(&array, false)) });
        if array.raises {
            assert!(copied.is_none());
        } else {
            assert!(unsafe { holds_longs(&copied.expect("a readable array is copied"), &array) });
        }
    }

    #[kani::proof]
    fn copy_bytes_returns_exactly_the_java_array() {
        let array = any_java_bytes();
        let copied = with_env(|env| unsafe { copy_bytes(env, reference(&array, false)) });
        assert!(unsafe { holds_bytes(&copied.expect("a readable array is copied"), &array) });
    }

    #[kani::proof]
    fn copy_bytes_refuses_when_an_exception_is_pending() {
        let mut array = any_java_bytes();
        array.raises = kani::any();
        let copied = with_env(|env| unsafe { copy_bytes(env, reference(&array, false)) });
        if array.raises {
            assert!(copied.is_none());
        } else {
            assert!(unsafe { holds_bytes(&copied.expect("a readable array is copied"), &array) });
        }
    }

    /// The Java arrays and the other arguments an export must pass on, and the answer the stubbed island gives.
    static mut ARRAYS: [*const JavaArray; 5] = [null(); 5];
    static mut SCALARS: [u32; 3] = [0; 3];
    static mut ANSWER: u32 = 0;

    /// Makes each array null or unreadable as `failures` says (bit 2i: array i is null, bit 2i+1: its copy raises), and assumes that at
    /// least one is.
    fn fail_some(arrays: &mut [JavaArray], failures: u16) -> [bool; 5] {
        kani::assume(failures != 0 && failures >> (2 * arrays.len()) == 0);
        let mut nulls = [false; 5];
        for (i, array) in arrays.iter_mut().enumerate() {
            nulls[i] = failures >> (2 * i) & 1 != 0;
            array.raises = failures >> (2 * i + 1) & 1 != 0;
        }
        nulls
    }

    /// Stands in for `steps::check`, whose answer FS-660 POST-1 to POST-4 prove on their own: it checks that it receives exactly the
    /// export's arguments, and answers any reasons.
    fn check_spy(decoded: &[u32], consumed: &[u32], exempt: &[u32], line_count: u32, warning_count: u32, described: bool) -> u32 {
        unsafe {
            assert!(holds_ints(decoded, ARRAYS[0]) && holds_ints(consumed, ARRAYS[1]) && holds_ints(exempt, ARRAYS[2]));
            assert!(line_count == SCALARS[0] && warning_count == SCALARS[1] && described == (SCALARS[2] != 0));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::steps::check, check_spy)]
    fn steps_export_passes_its_arguments_unchanged() {
        let (decoded, consumed, exempt) = (any_java_ints(), any_java_ints(), any_java_ints());
        let (line_count, warning_count, described): (i32, i32, u8) = (kani::any(), kani::any(), kani::any());
        unsafe {
            ARRAYS = [addr_of!(decoded), addr_of!(consumed), addr_of!(exempt), null(), null()];
            SCALARS = [line_count as u32, warning_count as u32, described as u32];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_stepsCheck(
                env,
                null_mut(),
                reference(&decoded, false),
                reference(&consumed, false),
                reference(&exempt, false),
                line_count,
                warning_count,
                described,
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `steps::check` where an array is null or unreadable: it checks that the export passes no ids, no lines, no warnings
    /// and not described, which POST-3 proves is never 0 (`steps_that_no_describer_produced_are_never_ok`), and answers any reasons.
    fn check_of_nothing(decoded: &[u32], consumed: &[u32], exempt: &[u32], line_count: u32, warning_count: u32, described: bool) -> u32 {
        assert!(decoded.is_empty() && consumed.is_empty() && exempt.is_empty());
        assert!(line_count == 0 && warning_count == 0 && !described);
        unsafe { ANSWER }
    }

    #[kani::proof]
    #[kani::stub(crate::steps::check, check_of_nothing)]
    fn steps_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_ints(), any_java_ints(), any_java_ints()];
        let nulls = fail_some(&mut arrays, kani::any());
        unsafe { ANSWER = kani::any() };
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_stepsCheck(
                env,
                null_mut(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
                reference(&arrays[2], nulls[2]),
                kani::any(),
                kani::any(),
                kani::any(),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `router::report_flat`, whose answer FS-660 POST-5 and POST-6 prove on their own: it checks that it receives exactly
    /// the export's arguments, and answers any bits.
    fn report_flat_spy(
        native: u32,
        kinds: &[u32],
        tokens: &[u32],
        flags: &[u32],
        amounts: &[u8],
        query_token: u32,
        query_amount: &[u8],
    ) -> u32 {
        unsafe {
            assert!(holds_ints(kinds, ARRAYS[0]) && holds_ints(tokens, ARRAYS[1]) && holds_ints(flags, ARRAYS[2]));
            assert!(holds_bytes(amounts, ARRAYS[3]) && holds_bytes(query_amount, ARRAYS[4]));
            assert!(native == SCALARS[0] && query_token == SCALARS[1]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::router::report_flat, report_flat_spy)]
    fn router_report_export_passes_its_arguments_unchanged() {
        let (kinds, tokens, flags) = (any_java_ints(), any_java_ints(), any_java_ints());
        let (amounts, query_amount) = (any_java_bytes(), any_java_bytes());
        let (native, query_token): (i32, i32) = (kani::any(), kani::any());
        unsafe {
            ARRAYS = [addr_of!(kinds), addr_of!(tokens), addr_of!(flags), addr_of!(amounts), addr_of!(query_amount)];
            SCALARS = [native as u32, query_token as u32, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_routerReport(
                env,
                null_mut(),
                native,
                reference(&kinds, false),
                reference(&tokens, false),
                reference(&flags, false),
                reference(&amounts, false),
                query_token,
                reference(&query_amount, false),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `router::report_flat` where an array is null or unreadable: it checks that the export passes empty arrays, whose
    /// query amount is not 32 bytes, which `report_flat_refuses_every_malformed_shape` proves is refused (MALFORMED with LEFTOVER).
    fn report_flat_of_nothing(
        native: u32,
        kinds: &[u32],
        tokens: &[u32],
        flags: &[u32],
        amounts: &[u8],
        query_token: u32,
        query_amount: &[u8],
    ) -> u32 {
        assert!(kinds.is_empty() && tokens.is_empty() && flags.is_empty() && amounts.is_empty() && query_amount.is_empty());
        assert!(native == 0 && query_token == 0);
        unsafe { ANSWER }
    }

    #[kani::proof]
    #[kani::stub(crate::router::report_flat, report_flat_of_nothing)]
    fn router_report_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_ints(), any_java_ints(), any_java_ints(), any_java_bytes(), any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        unsafe { ANSWER = kani::any() };
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_routerReport(
                env,
                null_mut(),
                kani::any(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
                reference(&arrays[2], nulls[2]),
                reference(&arrays[3], nulls[3]),
                kani::any(),
                reference(&arrays[4], nulls[4]),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `router::sums_to_flat`, whose answer FS-660 proves on its own (`sums_to_is_exact`): it checks that it receives
    /// exactly the two Java arrays, and answers either way.
    fn sums_to_flat_spy(values: &[u8], total: &[u8]) -> bool {
        unsafe {
            assert!(holds_bytes(values, ARRAYS[0]) && holds_bytes(total, ARRAYS[1]));
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::router::sums_to_flat, sums_to_flat_spy)]
    fn router_sums_to_export_passes_its_arguments_unchanged() {
        let (values, total) = (any_java_bytes(), any_java_bytes());
        unsafe {
            ARRAYS = [addr_of!(values), addr_of!(total), null(), null(), null()];
            ANSWER = kani::any();
        }
        let equal = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_routerSumsTo(env, null_mut(), reference(&values, false), reference(&total, false))
        });
        assert_eq!(equal, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `router::sums_to_flat` where an array is null or unreadable: it checks that the export passes two empty arrays,
    /// whose total is not 32 bytes, which `sums_to_flat_refuses_every_malformed_shape` proves is not equal.
    fn sums_to_flat_of_nothing(values: &[u8], total: &[u8]) -> bool {
        assert!(values.is_empty() && total.is_empty());
        unsafe { ANSWER != 0 }
    }

    #[kani::proof]
    #[kani::stub(crate::router::sums_to_flat, sums_to_flat_of_nothing)]
    fn router_sums_to_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_bytes(), any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        unsafe { ANSWER = kani::any() };
        let equal = with_env(|env| unsafe {
            let (values, total) = (reference(&arrays[0], nulls[0]), reference(&arrays[1], nulls[1]));
            Java_app_airvault_core_islands_Islands_routerSumsTo(env, null_mut(), values, total)
        });
        assert_eq!(equal, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `coverage::uncovered`, whose count FS-656-P1 proves on its own: it checks that it receives exactly the Java arrays,
    /// in order, and answers any count.
    fn uncovered_spy(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32 {
        unsafe {
            assert!(holds_ints(decoded, ARRAYS[0]) && holds_ints(shown, ARRAYS[1]) && holds_ints(excluded, ARRAYS[2]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::coverage::uncovered, uncovered_spy)]
    fn coverage_export_passes_the_three_arrays_unchanged() {
        let (decoded, shown, excluded) = (any_java_ints(), any_java_ints(), any_java_ints());
        unsafe {
            ARRAYS = [addr_of!(decoded), addr_of!(shown), addr_of!(excluded), null(), null()];
            ANSWER = kani::any();
        }
        let count = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_coverageUncovered(
                env,
                null_mut(),
                reference(&decoded, false),
                reference(&shown, false),
                reference(&excluded, false),
            )
        });
        assert_eq!(count, unsafe { ANSWER }.min(i32::MAX as u32) as i32);
    }

    /// Stands in for `coverage::uncovered` where the export must not call it.
    fn never_counted(_decoded: &[u32], _shown: &[u32], _excluded: &[u32]) -> u32 {
        panic!("an export with a null array counts nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::coverage::uncovered, never_counted)]
    fn coverage_export_blocks_a_null_array() {
        let array = any_java_ints();
        let which: u8 = kani::any();
        kani::assume(which < 3);
        let count = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_coverageUncovered(
                env,
                null_mut(),
                reference(&array, which == 0),
                reference(&array, which == 1),
                reference(&array, which == 2),
            )
        });
        assert_eq!(count, i32::MAX);
    }
}
