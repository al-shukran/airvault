//! The JNI exports of the islands: the only code that sees the Java side. They decide nothing. Each export passes its values to the
//! island function of the same name and returns the answer. The symbol is `Java_<package>_<class>_<method>` for a static native method
//! of `app.airvault.core.islands.Islands`, so the first two arguments are the JNI environment and the class. A `jboolean` is a `u8`.
//! A `u64` travels as the `Long` with the same bits, so a value above `Long.MAX_VALUE` is passed and returned as the same unsigned value.
//!
//! `keyScopeAllows`, `stepsCheck`, `coverageUncovered`, `approvalVerdict`, `acceptKeyRequest`, `acceptAddressRequest`, `acceptPathRequest`, `cborCheck`, `registryManifestRule`, `registrySharedRule`,
//! `routerSumsTo` and `pairingNamesFit` are the exceptions to "the same name": each copies its arrays out of the JVM through the
//! JNI function table, and passes them to `scope::allows`, `steps::check`, `coverage::uncovered`, `approval::verdict`, `transport::accept_key_request`, `transport::accept_address_request`, `transport::accept_path_request`, `cbor::check`,
//! `registry::check_manifest`, `registry::check_shared`, `batch_sum::sums_to_flat` and `pairing::names_fit`. The last two registry functions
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
    let copied = (|| Some((copy_ints(env, path)?, copy_longs(env, scopes)?)))();
    let Some((path, scopes)) = copied else {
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
    let copied = (|| Some((copy_bytes(env, account)?, copy_bytes(env, signers)?)))();
    let Some((account, signers)) = copied else {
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
    let copied = (|| Some((copy_ints(env, decoded)?, copy_ints(env, shown)?, copy_ints(env, excluded)?)))();
    let Some((decoded, shown, excluded)) = copied else {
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
    let copied = (|| Some((copy_bytes(env, approved)?, copy_bytes(env, requested)?)))();
    let Some((approved, requested)) = copied else {
        return crate::approval::NOT_APPROVED_REQUEST as i32;
    };
    crate::approval::verdict(&approved, &requested) as i32
}

/// The `registryManifestRule` export: the first rule of spec 2.2 that one app breaks, among rules 9, 1 to 4, 7 and 8, or 0 when none does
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

/// The `routerSumsTo` export: whether the 32-byte big-endian amounts in `values` (a `byte[]`, one after another) sum exactly to the 32-byte
/// `total` (`batch_sum::sums_to_flat`). A null or unreadable array is not equal, so the batch is refused: the failed copy's exception is
/// cleared, so Kotlin gets that answer and no exception.
///
/// # Safety
///
/// As `keyScopeAllows`.
#[no_mangle]
pub unsafe extern "system" fn Java_app_airvault_core_islands_Islands_routerSumsTo(
    env: *mut c_void,
    _class: *mut c_void,
    values: *mut c_void,
    total: *mut c_void,
) -> u8 {
    let copied = (|| Some((copy_bytes(env, values)?, copy_bytes(env, total)?)))();
    let Some((values, total)) = copied else {
        return crate::batch_sum::sums_to_flat(&[], &[]) as u8;
    };
    crate::batch_sum::sums_to_flat(&values, &total) as u8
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
    let copied = (|| Some((copy_longs(env, head)?, copy_longs(env, next)?)))();
    let Some((head, next)) = copied else {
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
        /// The array JNI calls (length and region copies) that the fake JVM has answered.
        static CALLS: Cell<u32> = const { Cell::new(0) };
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

    /// Counts the call and answers an array of two elements.
    unsafe extern "system" fn counted_length(_env: *mut c_void, _array: *mut c_void) -> i32 {
        CALLS.with(|calls| calls.set(calls.get() + 1));
        2
    }

    /// Counts the call. Leaves an exception pending when `RAISE` is set, whatever the element type (only the pointer is used).
    unsafe extern "system" fn counted_region_copy(_env: *mut c_void, _array: *mut c_void, _start: i32, _len: i32, _buffer: *mut c_void) {
        CALLS.with(|calls| calls.set(calls.get() + 1));
        let raise = RAISE.with(|raise| raise.get());
        PENDING.with(|pending| pending.set(raise));
    }

    /// Runs `export` in a fake JVM whose array copies all raise an exception. Returns the export's answer and the JNI array calls it made.
    fn run_with_raising_copies<R>(export: impl FnOnce(*mut c_void) -> R) -> (R, u32) {
        let mut table = vec![std::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = counted_length as *const c_void;
        table[GET_BYTE_ARRAY_REGION] = counted_region_copy as *const c_void;
        table[GET_INT_ARRAY_REGION] = counted_region_copy as *const c_void;
        table[GET_LONG_ARRAY_REGION] = counted_region_copy as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table[EXCEPTION_CLEAR] = exception_clear as *const c_void;
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        CALLS.with(|calls| calls.set(0));
        RAISE.with(|raise| raise.set(true));
        let answer = export(env);
        RAISE.with(|raise| raise.set(false));
        assert!(!PENDING.with(|pending| pending.get()), "an exception is pending when the export returns");
        (answer, CALLS.with(|calls| calls.get()))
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

    /// Fills the long buffer, then leaves an exception pending when `RAISE` is set, as a failing JVM copy does.
    unsafe extern "system" fn long_region_copy(
        _env: *mut c_void,
        _array: *mut c_void,
        _start: i32,
        _len: i32,
        buffer: *mut i64,
    ) {
        *buffer = 7;
        *buffer.add(1) = -1;
        let raise = RAISE.with(|raise| raise.get());
        PENDING.with(|pending| pending.set(raise));
    }

    #[test]
    fn copy_longs_refuses_when_the_region_copy_leaves_an_exception_pending() {
        let mut table = vec![std::ptr::null::<c_void>(); EXCEPTION_CHECK + 1];
        table[GET_ARRAY_LENGTH] = length_of_two as *const c_void;
        table[GET_LONG_ARRAY_REGION] = long_region_copy as *const c_void;
        table[EXCEPTION_CHECK] = exception_check as *const c_void;
        table[EXCEPTION_CLEAR] = exception_clear as *const c_void;
        let table_ptr = table.as_ptr();
        let env = std::ptr::addr_of!(table_ptr) as *mut c_void;
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        RAISE.with(|raise| raise.set(false));
        assert_eq!(unsafe { copy_longs(env, array) }, Some(vec![7, u64::MAX]));

        RAISE.with(|raise| raise.set(true));
        assert_eq!(unsafe { copy_longs(env, array) }, None);
        assert!(
            !PENDING.with(|pending| pending.get()),
            "the refused copy leaves its exception pending"
        );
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

    /// A failed copy stops its export at once, so the other arrays are not copied. Each call below fails its first copy, which is one
    /// length call and one region call: exactly two JNI array calls are made, and the answer is the refusal.
    #[test]
    fn exports_stop_at_the_first_failed_copy() {
        use crate::approval::NOT_APPROVED_REQUEST;
        use crate::solana_offchain::{NOT_FIRST, NOT_NAMED};
        let null = std::ptr::null_mut::<c_void>();
        let array = std::ptr::NonNull::<c_void>::dangling().as_ptr();

        let (answer, calls) = run_with_raising_copies(|env| unsafe {
            Java_app_airvault_core_islands_Islands_keyScopeAllows(env, null, 0, array, array)
        });
        assert_eq!((answer, calls), (0, 2), "keyScopeAllows");

        let (answer, calls) = run_with_raising_copies(|env| unsafe {
            Java_app_airvault_core_islands_Islands_solanaOffchainSigners(env, null, array, array)
        });
        assert_eq!((answer, calls), ((NOT_FIRST | NOT_NAMED) as i32, 2), "solanaOffchainSigners");

        let (answer, calls) = run_with_raising_copies(|env| unsafe {
            Java_app_airvault_core_islands_Islands_coverageUncovered(env, null, array, array, array)
        });
        assert_eq!((answer, calls), (i32::MAX, 2), "coverageUncovered");

        let (answer, calls) = run_with_raising_copies(|env| unsafe {
            Java_app_airvault_core_islands_Islands_approvalVerdict(env, null, array, array)
        });
        assert_eq!((answer, calls), (NOT_APPROVED_REQUEST as i32, 2), "approvalVerdict");

        let (answer, calls) = run_with_raising_copies(|env| unsafe {
            Java_app_airvault_core_islands_Islands_continuesRun(env, null, array, 1, array)
        });
        assert_eq!((answer, calls), (0, 2), "continuesRun");
    }
}

/// FS-655 to FS-661: the exports pass their values and each Java array to the island unchanged and return its answer, and an array that is
/// null or cannot be read is refused, or reaches the island only as the input it refuses. The harnesses build a JNI environment whose function table holds, at the jni.h slots the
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

    /// SetLongArrayRegion: writes `len` elements from `start`. Only arrays of [any_location] are written.
    unsafe extern "system" fn set_long_array_region(_env: *mut c_void, array: *mut c_void, start: i32, len: i32, buffer: *const i64) {
        let array = &*(array as *const JavaArray);
        if let Some(start) = region_start(array, start, len) {
            core::ptr::copy_nonoverlapping(buffer, array.longs.add(start).cast_mut(), len as usize);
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
        table[SET_LONG_ARRAY_REGION] = set_long_array_region as *const c_void;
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

    /// As [SCALARS] and [ANSWER], for the 64-bit arguments and answers.
    static mut LONGS: [i64; 4] = [0; 4];
    static mut LONG_ANSWER: i64 = 0;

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

    /// Stands in for `batch_sum::sums_to_flat`, whose answer FS-660 proves on its own (`sums_to_is_exact`): it checks that it receives
    /// exactly the two Java arrays, and answers either way.
    fn sums_to_flat_spy(values: &[u8], total: &[u8]) -> bool {
        unsafe {
            assert!(holds_bytes(values, ARRAYS[0]) && holds_bytes(total, ARRAYS[1]));
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::batch_sum::sums_to_flat, sums_to_flat_spy)]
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

    /// Stands in for `batch_sum::sums_to_flat` where an array is null or unreadable: it checks that the export passes two empty arrays,
    /// whose total is not 32 bytes, which `sums_to_flat_refuses_every_malformed_shape` proves is not equal.
    fn sums_to_flat_of_nothing(values: &[u8], total: &[u8]) -> bool {
        assert!(values.is_empty() && total.is_empty());
        unsafe { ANSWER != 0 }
    }

    #[kani::proof]
    #[kani::stub(crate::batch_sum::sums_to_flat, sums_to_flat_of_nothing)]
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

    /// Stands in for `vault::before_password`: it checks that it receives exactly the export's arguments, and answers anything.
    fn before_password_spy(header_verified: bool, key_file_verified: bool, failures: u32) -> u32 {
        unsafe {
            assert!(header_verified == (SCALARS[0] != 0) && key_file_verified == (SCALARS[1] != 0) && failures == SCALARS[2]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::vault::before_password, before_password_spy)]
    fn before_password_export_passes_its_arguments_unchanged() {
        let (header_verified, key_file_verified, failures): (u8, u8, i32) = (kani::any(), kani::any(), kani::any());
        unsafe {
            SCALARS = [header_verified as u32, key_file_verified as u32, failures as u32];
            ANSWER = kani::any();
        }
        let answer =
            Java_app_airvault_core_islands_Islands_beforePassword(null_mut(), null_mut(), header_verified, key_file_verified, failures);
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `vault::after_wrong_try`: it checks that it receives exactly the export's arguments, and answers anything.
    fn after_wrong_try_spy(failures: u32, wipe_after: u32) -> u32 {
        unsafe {
            assert!(failures == SCALARS[0] && wipe_after == SCALARS[1]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::vault::after_wrong_try, after_wrong_try_spy)]
    fn after_wrong_try_export_passes_its_arguments_unchanged() {
        let (failures, wipe_after): (i32, i32) = (kani::any(), kani::any());
        unsafe {
            SCALARS = [failures as u32, wipe_after as u32, 0];
            ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_afterWrongTry(null_mut(), null_mut(), failures, wipe_after);
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `vault::next_failures`: it checks that it receives exactly the export's arguments, and answers anything.
    fn next_failures_spy(previous: u32) -> u32 {
        unsafe {
            assert!(previous == SCALARS[0]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::vault::next_failures, next_failures_spy)]
    fn next_failures_export_passes_its_arguments_unchanged() {
        let previous: i32 = kani::any();
        unsafe {
            SCALARS = [previous as u32, 0, 0];
            ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_nextFailures(null_mut(), null_mut(), previous);
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `delay::delay_for`: it checks that it receives exactly the export's arguments, and answers anything.
    fn delay_for_spy(failures: i32, learning_week: bool, configured_cap_ms: i64) -> i64 {
        unsafe {
            assert!(failures == SCALARS[0] as i32 && learning_week == (SCALARS[1] != 0) && configured_cap_ms == LONGS[0]);
            LONG_ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::delay::delay_for, delay_for_spy)]
    fn failure_delay_for_export_passes_its_arguments_unchanged() {
        let (failures, learning_week, configured_cap_ms): (i32, u8, i64) = (kani::any(), kani::any(), kani::any());
        unsafe {
            SCALARS = [failures as u32, learning_week as u32, 0];
            LONGS = [configured_cap_ms, 0, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer =
            Java_app_airvault_core_islands_Islands_failureDelayFor(null_mut(), null_mut(), failures, learning_week, configured_cap_ms);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `delay::cap_ms`: it checks that it receives exactly the export's arguments, and answers anything.
    fn cap_ms_spy(learning_week: bool, configured_cap_ms: i64) -> i64 {
        unsafe {
            assert!(learning_week == (SCALARS[0] != 0) && configured_cap_ms == LONGS[0]);
            LONG_ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::delay::cap_ms, cap_ms_spy)]
    fn failure_cap_export_passes_its_arguments_unchanged() {
        let (learning_week, configured_cap_ms): (u8, i64) = (kani::any(), kani::any());
        unsafe {
            SCALARS = [learning_week as u32, 0, 0];
            LONGS = [configured_cap_ms, 0, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_failureCapMs(null_mut(), null_mut(), learning_week, configured_cap_ms);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// The input `delay::from_longs` reads from the Java `long[]` itself.
    static mut INPUT: Option<crate::delay::Input> = None;

    /// A failure-delay export that reads the packed input.
    type DelayExport<R> = unsafe extern "system" fn(*mut c_void, *mut c_void, *mut c_void) -> R;

    /// The answer of `export` for any readable `long[]` of the packed length, with the input it must pass on in [INPUT].
    fn delay_answer<R>(export: DelayExport<R>) -> R {
        let array = any_java_longs();
        kani::assume(array.length as usize == crate::delay::INPUT_LEN);
        unsafe {
            INPUT = crate::delay::from_longs(core::slice::from_raw_parts(array.longs.cast(), crate::delay::INPUT_LEN));
            ANSWER = kani::any();
            LONG_ANSWER = kani::any();
        }
        with_env(|env| unsafe { export(env, null_mut(), reference(&array, false)) })
    }

    /// The answer of `export` for any `long[]` that is null, unreadable or not of the packed length.
    fn malformed_delay_answer<R>(export: DelayExport<R>) -> R {
        let mut array = any_java_longs();
        let is_null: bool = kani::any();
        array.raises = kani::any();
        kani::assume(is_null || array.raises || array.length as usize != crate::delay::INPUT_LEN);
        with_env(|env| unsafe { export(env, null_mut(), reference(&array, is_null)) })
    }

    /// Stands in for `delay::wait_ms`, `delay::elapsed_ms` or `delay::remaining_ms`: it checks that it receives exactly the input of
    /// the Java array, and answers anything.
    fn delay_spy(input: &crate::delay::Input) -> i64 {
        unsafe {
            assert!(INPUT == Some(*input));
            LONG_ANSWER
        }
    }

    /// As [delay_spy], for `delay::reboot_latch`.
    fn reboot_latch_spy(input: &crate::delay::Input) -> bool {
        unsafe {
            assert!(INPUT == Some(*input));
            ANSWER != 0
        }
    }

    /// Stands in for a delay function where the export must not call it.
    fn never_timed(_input: &crate::delay::Input) -> i64 {
        panic!("an export with a malformed array decides nothing")
    }

    /// As [never_timed], for `delay::reboot_latch`.
    fn never_latched(_input: &crate::delay::Input) -> bool {
        panic!("an export with a malformed array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::delay::wait_ms, delay_spy)]
    fn failure_wait_export_passes_its_arguments_unchanged() {
        assert_eq!(delay_answer(Java_app_airvault_core_islands_Islands_failureWaitMs), unsafe { LONG_ANSWER });
    }

    #[kani::proof]
    #[kani::stub(crate::delay::wait_ms, never_timed)]
    fn failure_wait_export_refuses_a_null_unreadable_or_mis_sized_array() {
        assert_eq!(malformed_delay_answer(Java_app_airvault_core_islands_Islands_failureWaitMs), i64::MAX);
    }

    #[kani::proof]
    #[kani::stub(crate::delay::remaining_ms, delay_spy)]
    fn failure_remaining_export_passes_its_arguments_unchanged() {
        assert_eq!(delay_answer(Java_app_airvault_core_islands_Islands_failureRemainingMs), unsafe { LONG_ANSWER });
    }

    #[kani::proof]
    #[kani::stub(crate::delay::remaining_ms, never_timed)]
    fn failure_remaining_export_refuses_a_null_unreadable_or_mis_sized_array() {
        assert_eq!(malformed_delay_answer(Java_app_airvault_core_islands_Islands_failureRemainingMs), i64::MAX);
    }

    #[kani::proof]
    #[kani::stub(crate::delay::elapsed_ms, delay_spy)]
    fn failure_elapsed_export_passes_its_arguments_unchanged() {
        assert_eq!(delay_answer(Java_app_airvault_core_islands_Islands_failureElapsedMs), unsafe { LONG_ANSWER });
    }

    #[kani::proof]
    #[kani::stub(crate::delay::elapsed_ms, never_timed)]
    fn failure_elapsed_export_refuses_a_null_unreadable_or_mis_sized_array() {
        assert_eq!(malformed_delay_answer(Java_app_airvault_core_islands_Islands_failureElapsedMs), i64::MIN);
    }

    #[kani::proof]
    #[kani::stub(crate::delay::reboot_latch, reboot_latch_spy)]
    fn failure_reboot_latch_export_passes_its_arguments_unchanged() {
        assert_eq!(delay_answer(Java_app_airvault_core_islands_Islands_failureRebootLatch), (unsafe { ANSWER } != 0) as u8);
    }

    #[kani::proof]
    #[kani::stub(crate::delay::reboot_latch, never_latched)]
    fn failure_reboot_latch_export_refuses_a_null_unreadable_or_mis_sized_array() {
        assert_eq!(malformed_delay_answer(Java_app_airvault_core_islands_Islands_failureRebootLatch), 1);
    }

    /// Stands in for `approval::verdict`: it checks that it receives exactly the export's arguments, and answers anything.
    fn verdict_spy(approved: &[u8], requested: &[u8]) -> u32 {
        unsafe {
            assert!(holds_bytes(approved, ARRAYS[0]) && holds_bytes(requested, ARRAYS[1]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::approval::verdict, verdict_spy)]
    fn approval_export_passes_its_arguments_unchanged() {
        let (approved, requested) = (any_java_bytes(), any_java_bytes());
        unsafe {
            ARRAYS = [addr_of!(approved), addr_of!(requested), null(), null(), null()];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_approvalVerdict(
                env,
                null_mut(),
                reference(&approved, false),
                reference(&requested, false),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `approval::verdict` where the export must not call it.
    fn never_verdict(_approved: &[u8], _requested: &[u8]) -> u32 {
        panic!("an export with an unreadable array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::approval::verdict, never_verdict)]
    fn approval_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_bytes(), any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_approvalVerdict(
                env,
                null_mut(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
            )
        });
        assert_eq!(answer, crate::approval::NOT_APPROVED_REQUEST as i32);
    }

    /// As [holds_bytes], for a Java `byte[]` that may be null: None exactly for null.
    unsafe fn holds_optional_bytes(copied: Option<&[u8]>, array: *const JavaArray) -> bool {
        match copied {
            None => array.is_null(),
            Some(copied) => !array.is_null() && holds_bytes(copied, array),
        }
    }

    /// Stands in for `transport::accept_key_request`: it checks that it receives exactly the export's arguments, and answers anything.
    fn accept_key_request_spy(wallet_matches: bool, account: i64, keys: &[u8], named: Option<&[u8]>) -> u32 {
        unsafe {
            assert!(wallet_matches == (SCALARS[0] != 0) && account == LONGS[0]);
            assert!(holds_bytes(keys, ARRAYS[0]) && holds_optional_bytes(named, ARRAYS[1]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::transport::accept_key_request, accept_key_request_spy)]
    fn accept_key_request_export_passes_its_arguments_unchanged() {
        let (keys, named) = (any_java_bytes(), any_java_bytes());
        let (wallet_matches, account, no_name): (u8, i64, bool) = (kani::any(), kani::any(), kani::any());
        unsafe {
            ARRAYS = [addr_of!(keys), if no_name { null() } else { addr_of!(named) }, null(), null(), null()];
            SCALARS = [wallet_matches as u32, 0, 0];
            LONGS = [account, 0, 0, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptKeyRequest(
                env,
                null_mut(),
                wallet_matches,
                account,
                reference(&keys, false),
                reference(&named, no_name),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `transport::accept_key_request` where the export must not call it.
    fn never_accept_key_request(_wallet_matches: bool, _account: i64, _keys: &[u8], _named: Option<&[u8]>) -> u32 {
        panic!("an export with an unreadable array decides nothing")
    }

    /// The reasons of a request that names no known account and no matching address, with the wallet reason kept.
    fn unreadable_request(wallet_matches: u8) -> i32 {
        use crate::transport::{ADDRESS_MISMATCH, DIFFERENT_WALLET, UNKNOWN_ACCOUNT};
        let wallet = if wallet_matches == 0 { DIFFERENT_WALLET } else { 0 };
        (wallet | UNKNOWN_ACCOUNT | ADDRESS_MISMATCH) as i32
    }

    /// A null `named` names no address, so it is refused only when it cannot be read.
    #[kani::proof]
    #[kani::stub(crate::transport::accept_key_request, never_accept_key_request)]
    fn accept_key_request_export_refuses_a_null_or_unreadable_array() {
        let (mut keys, mut named) = (any_java_bytes(), any_java_bytes());
        let (wallet_matches, no_keys, no_name): (u8, bool, bool) = (kani::any(), kani::any(), kani::any());
        keys.raises = kani::any();
        named.raises = kani::any();
        kani::assume(no_keys || keys.raises || (!no_name && named.raises));
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptKeyRequest(
                env,
                null_mut(),
                wallet_matches,
                kani::any(),
                reference(&keys, no_keys),
                reference(&named, no_name),
            )
        });
        assert_eq!(answer, unreadable_request(wallet_matches));
    }

    /// Stands in for `transport::accept_address_request`: it checks that it receives exactly the export's arguments, and answers anything.
    fn accept_address_request_spy(
        wallet_matches: bool,
        account: i64,
        account_count: i64,
        address: Option<&[u8]>,
        named: Option<&[u8]>,
    ) -> u32 {
        unsafe {
            assert!(wallet_matches == (SCALARS[0] != 0) && account == LONGS[0] && account_count == LONGS[1]);
            assert!(holds_optional_bytes(address, ARRAYS[0]) && holds_optional_bytes(named, ARRAYS[1]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::transport::accept_address_request, accept_address_request_spy)]
    fn accept_address_request_export_passes_its_arguments_unchanged() {
        let (address, named) = (any_java_bytes(), any_java_bytes());
        let (wallet_matches, account, account_count): (u8, i64, i64) = (kani::any(), kani::any(), kani::any());
        let (no_address, no_name): (bool, bool) = (kani::any(), kani::any());
        unsafe {
            ARRAYS = [
                if no_address { null() } else { addr_of!(address) },
                if no_name { null() } else { addr_of!(named) },
                null(),
                null(),
                null(),
            ];
            SCALARS = [wallet_matches as u32, 0, 0];
            LONGS = [account, account_count, 0, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptAddressRequest(
                env,
                null_mut(),
                wallet_matches,
                account,
                account_count,
                reference(&address, no_address),
                reference(&named, no_name),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `transport::accept_address_request` where the export must not call it.
    fn never_accept_address_request(
        _wallet_matches: bool,
        _account: i64,
        _account_count: i64,
        _address: Option<&[u8]>,
        _named: Option<&[u8]>,
    ) -> u32 {
        panic!("an export with an unreadable array decides nothing")
    }

    /// Both arrays may be null, so an array is refused only when it cannot be read.
    #[kani::proof]
    #[kani::stub(crate::transport::accept_address_request, never_accept_address_request)]
    fn accept_address_request_export_refuses_an_unreadable_array() {
        let (mut address, mut named) = (any_java_bytes(), any_java_bytes());
        let (wallet_matches, no_address, no_name): (u8, bool, bool) = (kani::any(), kani::any(), kani::any());
        address.raises = kani::any();
        named.raises = kani::any();
        kani::assume((!no_address && address.raises) || (!no_name && named.raises));
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptAddressRequest(
                env,
                null_mut(),
                wallet_matches,
                kani::any(),
                kani::any(),
                reference(&address, no_address),
                reference(&named, no_name),
            )
        });
        assert_eq!(answer, unreadable_request(wallet_matches));
    }

    /// Stands in for `transport::accept_path_request`: it checks that it receives exactly the export's arguments, and answers anything.
    fn accept_path_request_spy(fingerprint: u32, accounts: &[u32], claims: &[u32]) -> u32 {
        unsafe {
            assert!(holds_ints(accounts, ARRAYS[0]) && holds_ints(claims, ARRAYS[1]) && fingerprint == SCALARS[0]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::transport::accept_path_request, accept_path_request_spy)]
    fn accept_path_request_export_passes_its_arguments_unchanged() {
        let (accounts, claims) = (any_java_ints(), any_java_ints());
        let fingerprint: i32 = kani::any();
        unsafe {
            ARRAYS = [addr_of!(accounts), addr_of!(claims), null(), null(), null()];
            SCALARS = [fingerprint as u32, 0, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptPathRequest(
                env,
                null_mut(),
                fingerprint,
                reference(&accounts, false),
                reference(&claims, false),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `transport::accept_path_request` where the export must not call it.
    fn never_accept_path_request(_fingerprint: u32, _accounts: &[u32], _claims: &[u32]) -> u32 {
        panic!("an export with an unreadable array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::transport::accept_path_request, never_accept_path_request)]
    fn accept_path_request_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_ints(), any_java_ints()];
        let nulls = fail_some(&mut arrays, kani::any());
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_acceptPathRequest(
                env,
                null_mut(),
                kani::any(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
            )
        });
        assert_eq!(answer, unreadable_request(0));
    }

    /// Stands in for `scope::allows`: it checks that it receives exactly the export's arguments, and answers anything.
    fn allows_spy(curve: u32, path: &[u32], scopes: &[u64]) -> bool {
        unsafe {
            assert!(holds_ints(path, ARRAYS[0]) && holds_longs(scopes, ARRAYS[1]) && curve == SCALARS[0]);
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::scope::allows, allows_spy)]
    fn key_scope_export_passes_its_arguments_unchanged() {
        let (path, scopes) = (any_java_ints(), any_java_longs());
        let curve: i32 = kani::any();
        unsafe {
            ARRAYS = [addr_of!(path), addr_of!(scopes), null(), null(), null()];
            SCALARS = [curve as u32, 0, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_keyScopeAllows(
                env,
                null_mut(),
                curve,
                reference(&path, false),
                reference(&scopes, false),
            )
        });
        assert_eq!(answer, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `scope::allows` where the export must not call it.
    fn never_allows(_curve: u32, _path: &[u32], _scopes: &[u64]) -> bool {
        panic!("an export with an unreadable array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::scope::allows, never_allows)]
    fn key_scope_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_ints(), any_java_longs()];
        let nulls = fail_some(&mut arrays, kani::any());
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_keyScopeAllows(
                env,
                null_mut(),
                kani::any(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
            )
        });
        assert_eq!(answer, 0);
    }

    /// The verdict the stubbed registry check gives.
    static mut VERDICT: crate::registry::Verdict = crate::registry::Verdict { rule: 0, at: [0; 4] };

    /// Stands in for `registry::check_manifest` or `registry::check_shared`: it checks that it receives exactly the Java array, and
    /// answers any verdict.
    fn registry_spy(words: &[u64]) -> crate::registry::Verdict {
        unsafe {
            assert!(holds_longs(words, ARRAYS[0]));
            VERDICT
        }
    }

    /// Stands in for a registry check where the export must not call it.
    fn never_checked(_words: &[u64]) -> crate::registry::Verdict {
        panic!("an export with an unreadable array decides nothing")
    }

    /// A registry export: the words, and the `long[4]` that receives the location.
    type RegistryExport = unsafe extern "system" fn(*mut c_void, *mut c_void, *mut c_void, *mut c_void) -> i32;

    /// `export` passes any readable `long[]` to its check, returns the rule of the verdict, and writes its location into the Java
    /// `long[4]`, or nowhere when that is null.
    fn registry_export_passes_the_words_and_the_verdict(export: RegistryExport) {
        let words = any_java_longs();
        let mut location: [i64; 4] = kani::any();
        let before = location;
        let at = JavaArray { length: 4, ints: null(), longs: location.as_mut_ptr(), bytes: null(), raises: false };
        let no_location: bool = kani::any();
        unsafe {
            ARRAYS = [addr_of!(words), null(), null(), null(), null()];
            VERDICT = crate::registry::Verdict { rule: kani::any(), at: kani::any() };
        }
        let rule = with_env(|env| unsafe { export(env, null_mut(), reference(&words, false), reference(&at, no_location)) });
        assert_eq!(rule, unsafe { VERDICT.rule } as i32);
        let i: usize = kani::any();
        kani::assume(i < 4);
        assert_eq!(location[i], if no_location { before[i] } else { unsafe { VERDICT.at[i] as i64 } });
    }

    /// `export` refuses a null or unreadable `long[]` as malformed.
    fn registry_export_refuses_the_words(export: RegistryExport) {
        let mut arrays = [any_java_longs()];
        let nulls = fail_some(&mut arrays, kani::any());
        let rule = with_env(|env| unsafe { export(env, null_mut(), reference(&arrays[0], nulls[0]), null_mut()) });
        assert_eq!(rule, crate::registry::MALFORMED as i32);
    }

    #[kani::proof]
    #[kani::stub(crate::registry::check_manifest, registry_spy)]
    fn registry_manifest_export_passes_its_arguments_unchanged() {
        registry_export_passes_the_words_and_the_verdict(Java_app_airvault_core_islands_Islands_registryManifestRule);
    }

    #[kani::proof]
    #[kani::stub(crate::registry::check_manifest, never_checked)]
    fn registry_manifest_export_refuses_a_null_or_unreadable_array() {
        registry_export_refuses_the_words(Java_app_airvault_core_islands_Islands_registryManifestRule);
    }

    #[kani::proof]
    #[kani::stub(crate::registry::check_shared, registry_spy)]
    fn registry_shared_export_passes_its_arguments_unchanged() {
        registry_export_passes_the_words_and_the_verdict(Java_app_airvault_core_islands_Islands_registrySharedRule);
    }

    #[kani::proof]
    #[kani::stub(crate::registry::check_shared, never_checked)]
    fn registry_shared_export_refuses_a_null_or_unreadable_array() {
        registry_export_refuses_the_words(Java_app_airvault_core_islands_Islands_registrySharedRule);
    }

    /// Stands in for `cbor::check`: it checks that it receives exactly the export's arguments, and answers any code.
    fn cbor_check_spy(bytes: &[u8], max_depth: u32, max_items: u32, strict_key_order: bool) -> u32 {
        unsafe {
            assert!(holds_bytes(bytes, ARRAYS[0]));
            assert!(max_depth == SCALARS[0] && max_items == SCALARS[1] && strict_key_order == (SCALARS[2] != 0));
            ANSWER
        }
    }

    /// A negative limit is refused as a bad argument.
    #[kani::proof]
    #[kani::stub(crate::cbor::check, cbor_check_spy)]
    fn cbor_check_export_passes_its_arguments_unchanged() {
        let bytes = any_java_bytes();
        let (max_depth, max_items, strict_key_order): (i32, i32, u8) = (kani::any(), kani::any(), kani::any());
        unsafe {
            ARRAYS = [addr_of!(bytes), null(), null(), null(), null()];
            SCALARS = [max_depth as u32, max_items as u32, strict_key_order as u32];
            ANSWER = kani::any();
        }
        let code = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_cborCheck(
                env,
                null_mut(),
                reference(&bytes, false),
                max_depth,
                max_items,
                strict_key_order,
            )
        });
        let expected = if max_depth < 0 || max_items < 0 { crate::cbor::BAD_ARGUMENT } else { unsafe { ANSWER } };
        assert_eq!(code, expected as i32);
    }

    /// Stands in for `cbor::check` where the array is null or unreadable: it checks that the export passes the empty input, which
    /// `cbor_check_refuses_the_empty_input` proves is refused, and answers any refusal.
    fn cbor_check_of_nothing(bytes: &[u8], _max_depth: u32, _max_items: u32, _strict_key_order: bool) -> u32 {
        assert!(bytes.is_empty());
        unsafe { ANSWER }
    }

    #[kani::proof]
    #[kani::stub(crate::cbor::check, cbor_check_of_nothing)]
    fn cbor_check_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        let refusal: u32 = kani::any();
        kani::assume(refusal != crate::cbor::OK);
        unsafe { ANSWER = refusal };
        let code = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_cborCheck(
                env,
                null_mut(),
                reference(&arrays[0], nulls[0]),
                kani::any(),
                kani::any(),
                kani::any(),
            )
        });
        assert_ne!(code, crate::cbor::OK as i32);
    }

    #[kani::proof]
    #[kani::unwind(2)]
    fn cbor_check_refuses_the_empty_input() {
        assert_ne!(crate::cbor::check(&[], kani::any(), kani::any(), kani::any()), crate::cbor::OK);
    }

    /// Stands in for `fee::warnings`: it checks that it receives exactly the export's arguments, and answers anything.
    fn warnings_spy(rate: i32, share: i32, fee: i64, paid: i64, vsize: i64) -> u32 {
        unsafe {
            assert!(rate == SCALARS[0] as i32 && share == SCALARS[1] as i32 && fee == LONGS[0] && paid == LONGS[1] && vsize == LONGS[2]);
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::fee::warnings, warnings_spy)]
    fn btc_fee_warnings_export_passes_its_arguments_unchanged() {
        let (rate, share, fee, paid, vsize): (i32, i32, i64, i64, i64) = (kani::any(), kani::any(), kani::any(), kani::any(), kani::any());
        unsafe {
            SCALARS = [rate as u32, share as u32, 0];
            LONGS = [fee, paid, vsize, 0];
            ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_btcFeeWarnings(null_mut(), null_mut(), rate, share, fee, paid, vsize);
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `fee::fee_rate_tenths`: it checks that it receives exactly the export's arguments, and answers anything.
    fn fee_rate_tenths_spy(fee: i64, vsize: i64) -> i64 {
        unsafe {
            assert!(fee == LONGS[0] && vsize == LONGS[1]);
            LONG_ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::fee::fee_rate_tenths, fee_rate_tenths_spy)]
    fn fee_rate_tenths_export_passes_its_arguments_unchanged() {
        let (fee, vsize): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [fee, vsize, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_feeRateTenths(null_mut(), null_mut(), fee, vsize);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `fee::fee_share_tenths`: it checks that it receives exactly the export's arguments, and answers anything.
    fn fee_share_tenths_spy(fee: i64, paid: i64) -> i64 {
        unsafe {
            assert!(fee == LONGS[0] && paid == LONGS[1]);
            LONG_ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::fee::fee_share_tenths, fee_share_tenths_spy)]
    fn fee_share_tenths_export_passes_its_arguments_unchanged() {
        let (fee, paid): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [fee, paid, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_feeShareTenths(null_mut(), null_mut(), fee, paid);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `solana_fee::base_fee`: it checks that it receives exactly the export's arguments, and answers anything.
    fn base_fee_spy(signatures: u64, lamports_per_signature: u64) -> u64 {
        unsafe {
            assert!(signatures == LONGS[0] as u64 && lamports_per_signature == LONGS[1] as u64);
            LONG_ANSWER as u64
        }
    }

    #[kani::proof]
    #[kani::stub(crate::solana_fee::base_fee, base_fee_spy)]
    fn solana_base_fee_export_passes_its_arguments_unchanged() {
        let (signatures, lamports_per_signature): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [signatures, lamports_per_signature, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_solanaBaseFee(null_mut(), null_mut(), signatures, lamports_per_signature);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `solana_fee::priority_fee`: it checks that it receives exactly the export's arguments, and answers anything.
    fn priority_fee_spy(units: u64, micro_lamports_per_unit: u64) -> u64 {
        unsafe {
            assert!(units == LONGS[0] as u64 && micro_lamports_per_unit == LONGS[1] as u64);
            LONG_ANSWER as u64
        }
    }

    #[kani::proof]
    #[kani::stub(crate::solana_fee::priority_fee, priority_fee_spy)]
    fn solana_priority_fee_export_passes_its_arguments_unchanged() {
        let (units, micro_lamports_per_unit): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [units, micro_lamports_per_unit, 0, 0];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_solanaPriorityFee(null_mut(), null_mut(), units, micro_lamports_per_unit);
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `solana_fee::max_fee`: it checks that it receives exactly the export's arguments, and answers anything.
    fn max_fee_spy(signatures: u64, lamports_per_signature: u64, units: u64, micro_lamports_per_unit: u64) -> u64 {
        unsafe {
            assert!(signatures == LONGS[0] as u64 && lamports_per_signature == LONGS[1] as u64);
            assert!(units == LONGS[2] as u64 && micro_lamports_per_unit == LONGS[3] as u64);
            LONG_ANSWER as u64
        }
    }

    #[kani::proof]
    #[kani::stub(crate::solana_fee::max_fee, max_fee_spy)]
    fn solana_max_fee_export_passes_its_arguments_unchanged() {
        let (signatures, lamports_per_signature): (i64, i64) = (kani::any(), kani::any());
        let (units, micro_lamports_per_unit): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [signatures, lamports_per_signature, units, micro_lamports_per_unit];
            LONG_ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_solanaMaxFee(
            null_mut(),
            null_mut(),
            signatures,
            lamports_per_signature,
            units,
            micro_lamports_per_unit,
        );
        assert_eq!(answer, unsafe { LONG_ANSWER });
    }

    /// Stands in for `solana_offchain::offchain_signers`: it checks that it receives exactly the export's arguments, and answers anything.
    fn offchain_signers_spy(account: &[u8], signers: &[u8]) -> u32 {
        unsafe {
            assert!(holds_bytes(account, ARRAYS[0]) && holds_bytes(signers, ARRAYS[1]));
            ANSWER
        }
    }

    #[kani::proof]
    #[kani::stub(crate::solana_offchain::offchain_signers, offchain_signers_spy)]
    fn solana_offchain_signers_export_passes_its_arguments_unchanged() {
        let (account, signers) = (any_java_bytes(), any_java_bytes());
        unsafe {
            ARRAYS = [addr_of!(account), addr_of!(signers), null(), null(), null()];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_solanaOffchainSigners(
                env,
                null_mut(),
                reference(&account, false),
                reference(&signers, false),
            )
        });
        assert_eq!(answer, unsafe { ANSWER } as i32);
    }

    /// Stands in for `solana_offchain::offchain_signers` where the export must not call it.
    fn never_offchain_signers(_account: &[u8], _signers: &[u8]) -> u32 {
        panic!("an export with an unreadable array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::solana_offchain::offchain_signers, never_offchain_signers)]
    fn solana_offchain_signers_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_bytes(), any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_solanaOffchainSigners(
                env,
                null_mut(),
                reference(&arrays[0], nulls[0]),
                reference(&arrays[1], nulls[1]),
            )
        });
        assert_eq!(answer, (crate::solana_offchain::NOT_FIRST | crate::solana_offchain::NOT_NAMED) as i32);
    }

    /// Stands in for `pairing::continues_run`: it checks that it receives exactly the export's arguments, and answers either way.
    fn continues_run_spy(head: &[u64; 9], run_len: u64, next: &[u64; 9]) -> bool {
        unsafe {
            assert!(holds_longs(head, ARRAYS[0]) && run_len == LONGS[0] as u64 && holds_longs(next, ARRAYS[1]));
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::pairing::continues_run, continues_run_spy)]
    fn continues_run_export_passes_its_arguments_unchanged() {
        let (head, next) = (any_java_longs(), any_java_longs());
        kani::assume(head.length == 9 && next.length == 9);
        let run_len: i64 = kani::any();
        unsafe {
            ARRAYS = [addr_of!(head), addr_of!(next), null(), null(), null()];
            LONGS = [run_len, 0, 0, 0];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_continuesRun(env, null_mut(), reference(&head, false), run_len, reference(&next, false))
        });
        assert_eq!(answer, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `pairing::continues_run` where the export must not call it.
    fn never_continues_run(_head: &[u64; 9], _run_len: u64, _next: &[u64; 9]) -> bool {
        panic!("an export with a malformed array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::pairing::continues_run, never_continues_run)]
    fn continues_run_export_refuses_a_null_unreadable_or_mis_sized_array() {
        let (mut head, mut next) = (any_java_longs(), any_java_longs());
        let (no_head, no_next): (bool, bool) = (kani::any(), kani::any());
        head.raises = kani::any();
        next.raises = kani::any();
        kani::assume(no_head || no_next || head.raises || next.raises || head.length != 9 || next.length != 9);
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_continuesRun(
                env,
                null_mut(),
                reference(&head, no_head),
                kani::any(),
                reference(&next, no_next),
            )
        });
        assert_eq!(answer, 0);
    }

    /// Stands in for `pairing::run_fits`: it checks that it receives exactly the export's arguments, and answers anything.
    fn run_fits_spy(first: u64, count: u64) -> bool {
        unsafe {
            assert!(first == LONGS[0] as u64 && count == LONGS[1] as u64);
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::pairing::run_fits, run_fits_spy)]
    fn run_fits_export_passes_its_arguments_unchanged() {
        let (first, count): (i64, i64) = (kani::any(), kani::any());
        unsafe {
            LONGS = [first, count, 0, 0];
            ANSWER = kani::any();
        }
        let answer = Java_app_airvault_core_islands_Islands_runFits(null_mut(), null_mut(), first, count);
        assert_eq!(answer, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `pairing::is_canonical_uuid`: it checks that it receives exactly the export's arguments, and answers anything.
    fn is_canonical_uuid_spy(text: &[u8]) -> bool {
        unsafe {
            assert!(holds_bytes(text, ARRAYS[0]));
            ANSWER != 0
        }
    }

    #[kani::proof]
    #[kani::stub(crate::pairing::is_canonical_uuid, is_canonical_uuid_spy)]
    fn is_canonical_uuid_export_passes_its_arguments_unchanged() {
        let text = any_java_bytes();
        unsafe {
            ARRAYS = [addr_of!(text), null(), null(), null(), null()];
            ANSWER = kani::any();
        }
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_isCanonicalUuid(
                env,
                null_mut(),
                reference(&text, false),
            )
        });
        assert_eq!(answer, (unsafe { ANSWER } != 0) as u8);
    }

    /// Stands in for `pairing::is_canonical_uuid` where the export must not call it.
    fn never_is_canonical_uuid(_text: &[u8]) -> bool {
        panic!("an export with an unreadable array decides nothing")
    }

    #[kani::proof]
    #[kani::stub(crate::pairing::is_canonical_uuid, never_is_canonical_uuid)]
    fn is_canonical_uuid_export_refuses_a_null_or_unreadable_array() {
        let mut arrays = [any_java_bytes()];
        let nulls = fail_some(&mut arrays, kani::any());
        let answer = with_env(|env| unsafe {
            Java_app_airvault_core_islands_Islands_isCanonicalUuid(
                env,
                null_mut(),
                reference(&arrays[0], nulls[0]),
            )
        });
        assert_eq!(answer, 0);
    }
}
