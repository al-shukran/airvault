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
/// `lineCount` and `warningCount` are the numbers of step lines and warnings, and `described` a Kotlin `Boolean`. A null array is refused
/// as not described, so the call is shown as unreadable.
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
    let (Some(decoded), Some(consumed), Some(exempt)) = (copy_ints(env, decoded), copy_ints(env, consumed), copy_ints(env, exempt)) else {
        return crate::steps::check(&[], &[], &[], 0, 0, false) as i32;
    };
    crate::steps::check(&decoded, &consumed, &exempt, line_count as u32, warning_count as u32, described != 0) as i32
}

/// The slots of the JNI function table (JNINativeInterface) that the export calls, counted from 0 as the JNI specification numbers them.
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

/// The elements of a Java `int[]`, as bit patterns. None for a null reference.
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `int[]` reference of the calling thread.
unsafe fn copy_ints(env: *mut c_void, array: *mut c_void) -> Option<Vec<u32>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0i32; usize::try_from(length).ok()?];
    function::<IntArrayRegionFn>(env, GET_INT_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr());
    // A pending exception means the copy is not trustworthy (a bad reference or region), so the caller refuses the input.
    if function::<ExceptionCheckFn>(env, EXCEPTION_CHECK)(env) != 0 {
        return None;
    }
    Some(elements.into_iter().map(|element| element as u32).collect())
}

/// The elements of a Java `long[]`, as bit patterns. None for a null reference.
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `long[]` reference of the calling thread.
unsafe fn copy_longs(env: *mut c_void, array: *mut c_void) -> Option<Vec<u64>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0i64; usize::try_from(length).ok()?];
    function::<LongArrayRegionFn>(env, GET_LONG_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr());
    // A pending exception means the copy is not trustworthy (a bad reference or region), so the caller refuses the input.
    if function::<ExceptionCheckFn>(env, EXCEPTION_CHECK)(env) != 0 {
        return None;
    }
    Some(elements.into_iter().map(|element| element as u64).collect())
}

/// The elements of a Java `byte[]`, as bit patterns. None for a null reference.
///
/// # Safety
///
/// `env` is a live JNI environment, and `array` is null or a live `byte[]` reference of the calling thread.
unsafe fn copy_bytes(env: *mut c_void, array: *mut c_void) -> Option<Vec<u8>> {
    if array.is_null() {
        return None;
    }
    let length = function::<ArrayLengthFn>(env, GET_ARRAY_LENGTH)(env, array);
    let mut elements = vec![0i8; usize::try_from(length).ok()?];
    function::<ByteArrayRegionFn>(env, GET_BYTE_ARRAY_REGION)(env, array, 0, length, elements.as_mut_ptr());
    // A pending exception means the copy is not trustworthy (a bad reference or region), so the caller refuses the input.
    if function::<ExceptionCheckFn>(env, EXCEPTION_CHECK)(env) != 0 {
        return None;
    }
    Some(elements.into_iter().map(|element| element as u8).collect())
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
/// `total` (`router::sums_to_flat`). A null or unreadable array is not equal, so the batch is refused.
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

    #[test]
    fn copy_ints_refuses_when_the_region_copy_leaves_an_exception_pending() {
        let mut table = vec![std::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = length_of_two as *const c_void;
        table[GET_INT_ARRAY_REGION] = region_copy as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        RAISE.with(|raise| raise.set(false));
        assert_eq!(unsafe { copy_ints(env, array) }, Some(vec![7, 9]));

        RAISE.with(|raise| raise.set(true));
        assert_eq!(unsafe { copy_ints(env, array) }, None);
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
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        RAISE.with(|raise| raise.set(false));
        assert_eq!(unsafe { copy_bytes(env, array) }, Some(vec![7, 255]));

        RAISE.with(|raise| raise.set(true));
        assert_eq!(unsafe { copy_bytes(env, array) }, None);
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

/// FS-656 P1: the JNI reads pass a Java `int[]` to the island unchanged. The harnesses build a JNI environment whose function table holds,
/// at the jni.h slots the exports use, functions that behave as the JNI specification states, and call the production code unchanged.
#[cfg(kani)]
mod proofs {
    use super::*;

    /// The longest array the harnesses model. Every element is read by the same loop body, so longer arrays run the same code.
    const MAX: usize = 4;

    /// A Java `int[]` as the modelled JVM holds it.
    struct JavaInts {
        length: i32,
        elements: [i32; MAX],
    }

    /// Whether an exception is pending in the modelled JVM.
    static mut PENDING: u8 = 0;

    /// GetArrayLength: the array's length.
    unsafe extern "system" fn array_length(_env: *mut c_void, array: *mut c_void) -> i32 {
        (*(array as *const JavaInts)).length
    }

    /// GetIntArrayRegion: copies `len` elements from `start`, or copies nothing and raises ArrayIndexOutOfBoundsException when the region
    /// is not inside the array.
    unsafe extern "system" fn int_array_region(_env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *mut i32) {
        let array = &*(array as *const JavaInts);
        if start < 0 || len < 0 || start > array.length - len {
            PENDING = 1;
            return;
        }
        let mut i = 0;
        while i < len as usize {
            *buffer.add(i) = array.elements[start as usize + i];
            i += 1;
        }
    }

    /// GetIntArrayRegion of a JVM that may leave any exception pending after the copy (an error of the JVM itself).
    unsafe extern "system" fn int_array_region_may_raise(env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *mut i32) {
        int_array_region(env, array, start, len, buffer);
        if kani::any() {
            PENDING = 1;
        }
    }

    /// ExceptionCheck.
    unsafe extern "system" fn exception_check(_env: *mut c_void) -> u8 {
        PENDING
    }

    /// A function table with `region` in the GetIntArrayRegion slot. The environment is a pointer to a pointer to it, as jni.h lays it out.
    fn table(region: *const c_void) -> [*const c_void; EXCEPTION_CHECK + 1] {
        let mut table = [core::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = array_length as *const c_void;
        table[GET_INT_ARRAY_REGION] = region;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table
    }

    /// Any Java `int[]` of at most `MAX` elements.
    fn any_java_ints() -> JavaInts {
        let length: i32 = kani::any();
        kani::assume(0 <= length && length as usize <= MAX);
        JavaInts { length, elements: kani::any() }
    }

    /// True when `copied` holds exactly the elements of `array`, compared by index (a slice `==` would unroll a byte memcmp).
    fn holds_exactly(copied: &[u32], array: &JavaInts) -> bool {
        if copied.len() != array.length as usize {
            return false;
        }
        let mut i = 0;
        while i < copied.len() {
            if copied[i] != array.elements[i] as u32 {
                return false;
            }
            i += 1;
        }
        true
    }

    #[kani::proof]
    #[kani::unwind(6)]
    fn copy_ints_returns_exactly_the_java_array() {
        let array = any_java_ints();
        let table = table(int_array_region as *const c_void);
        let table_ptr = table.as_ptr();
        let env = core::ptr::addr_of!(table_ptr) as *mut c_void;
        unsafe { PENDING = 0 };
        let copied = unsafe { copy_ints(env, core::ptr::addr_of!(array) as *mut c_void) };
        assert!(holds_exactly(&copied.expect("a readable array is copied"), &array));
    }

    #[kani::proof]
    #[kani::unwind(6)]
    fn copy_ints_refuses_when_an_exception_is_pending() {
        let array = any_java_ints();
        let table = table(int_array_region_may_raise as *const c_void);
        let table_ptr = table.as_ptr();
        let env = core::ptr::addr_of!(table_ptr) as *mut c_void;
        unsafe { PENDING = 0 };
        let copied = unsafe { copy_ints(env, core::ptr::addr_of!(array) as *mut c_void) };
        if unsafe { PENDING } != 0 {
            assert!(copied.is_none());
        } else {
            assert!(holds_exactly(&copied.expect("a readable array is copied"), &array));
        }
    }

    /// The three arrays the export must pass on, and the count the island answers.
    static mut EXPECTED: [*const JavaInts; 3] = [core::ptr::null(); 3];
    static mut ANSWER: u32 = 0;

    /// Stands in for `coverage::uncovered`, whose count FS-656-P1 proves on its own: it checks that it receives exactly the Java arrays,
    /// in order, and answers any count.
    fn uncovered_spy(decoded: &[u32], shown: &[u32], excluded: &[u32]) -> u32 {
        unsafe {
            assert!(holds_exactly(decoded, &*EXPECTED[0]));
            assert!(holds_exactly(shown, &*EXPECTED[1]));
            assert!(holds_exactly(excluded, &*EXPECTED[2]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::coverage::uncovered, uncovered_spy)]
    #[kani::unwind(6)]
    fn coverage_export_passes_the_three_arrays_unchanged() {
        let decoded = any_java_ints();
        let shown = any_java_ints();
        let excluded = any_java_ints();
        let table = table(int_array_region as *const c_void);
        let table_ptr = table.as_ptr();
        let env = core::ptr::addr_of!(table_ptr) as *mut c_void;
        unsafe {
            PENDING = 0;
            EXPECTED = [core::ptr::addr_of!(decoded), core::ptr::addr_of!(shown), core::ptr::addr_of!(excluded)];
            ANSWER = kani::any();
        }
        let count = unsafe {
            Java_app_airvault_core_islands_Islands_coverageUncovered(
                env,
                core::ptr::null_mut(),
                core::ptr::addr_of!(decoded) as *mut c_void,
                core::ptr::addr_of!(shown) as *mut c_void,
                core::ptr::addr_of!(excluded) as *mut c_void,
            )
        };
        assert_eq!(count, unsafe { ANSWER }.min(i32::MAX as u32) as i32);
    }

    /// Stands in for `coverage::uncovered` where the export must not call it.
    fn never_counted(_decoded: &[u32], _shown: &[u32], _excluded: &[u32]) -> u32 {
        panic!("an export with a null array counts nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::coverage::uncovered, never_counted)]
    #[kani::unwind(6)]
    fn coverage_export_blocks_a_null_array() {
        let array = any_java_ints();
        let table = table(int_array_region as *const c_void);
        let table_ptr = table.as_ptr();
        let env = core::ptr::addr_of!(table_ptr) as *mut c_void;
        unsafe { PENDING = 0 };
        let present = core::ptr::addr_of!(array) as *mut c_void;
        let null = core::ptr::null_mut::<c_void>();
        let which: u8 = kani::any();
        kani::assume(which < 3);
        let (decoded, shown, excluded) = match which {
            0 => (null, present, present),
            1 => (present, null, present),
            _ => (present, present, null),
        };
        let count = unsafe { Java_app_airvault_core_islands_Islands_coverageUncovered(env, null, decoded, shown, excluded) };
        assert_eq!(count, i32::MAX);
    }
}
