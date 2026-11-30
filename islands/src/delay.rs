//! The failure delay of FS-655 (threats 4 to 9 of `FailureDelay.kt`): the wait that follows wrong App Password tries, the part of that wait
//! already served, and the wait still to run. Kotlin reads the saved failure state, the two clock readings and `Settings.Global.BOOT_COUNT`,
//! and passes them as plain integers (`from_longs`, through `jni`); this file decides. Every sum and difference saturates, so no input
//! panics and no arithmetic wraps. A clock change can keep or lengthen a wait, and it never shortens one.
//!
//! The constants are the ones `FailureDelay` in shared/src/main/java/app/lensly/core/vault/FailureDelay.kt names.
#![forbid(unsafe_code)]

/// The first wait after one wrong try, in milliseconds. Each further wrong try doubles it, up to the cap.
pub const BASE_DELAY_MS: i64 = 10_000;

/// The learning week, in milliseconds: the first week after the vault is made.
pub const LEARNING_PERIOD_MS: i64 = 7 * 24 * 60 * 60 * 1000;

/// The cap while the learning week is proven to run, in milliseconds.
pub const LEARNING_CAP_MS: i64 = 10_000;

/// The lowest and highest cap the owner may choose, in milliseconds. `MAX_CAP_MS` is the documented maximum of every wait.
pub const MIN_CAP_MS: i64 = 10_000;
pub const MAX_CAP_MS: i64 = 3_600_000;

/// From this exponent on, `BASE_DELAY_MS << exponent` exceeds every cap, so the cap applies.
const MAX_EXPONENT: i32 = 40;

/// The number of entries in the packed input that `from_longs` reads.
pub const INPUT_LEN: usize = 13;

/// Bits of the flags entry of the packed input: whether the wait runs the full cap, which optional values are present, and whether an
/// earlier save latched a reboot (`reboot_seen`).
const FULL_CAP_WAIT: u64 = 1;
const STORED_BOOT_PRESENT: u64 = 2;
const CREATED_ELAPSED_PRESENT: u64 = 4;
const CREATED_BOOT_PRESENT: u64 = 8;
const NOW_BOOT_PRESENT: u64 = 16;
const REBOOT_SEEN: u64 = 32;

/// The decision's inputs: the saved failure state, the vault's creation time and the configured cap, and the clocks and the boot count now.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Input {
    /// `fullCapWait`: a clock or boot-count anomaly whose copies verified, so the wait runs the full cap.
    pub full_cap_wait: bool,
    /// `rebootSeen`: a reboot that an earlier save latched (see `reboot_latch`). No decision clears it.
    pub reboot_seen: bool,
    /// `failures`: the consecutive wrong tries.
    pub failures: i32,
    /// `bootCount`: the boot count saved with the state, or None when the device did not report it.
    pub stored_boot: Option<i32>,
    /// `createdBootCount`: the boot count when the vault was made, or None.
    pub created_boot: Option<i32>,
    /// `createdElapsedMs`: the monotonic reading when the vault was made, or None.
    pub created_elapsed_ms: Option<i64>,
    /// `lastFailureWallMs`: the wall clock at the last failure.
    pub last_failure_wall_ms: i64,
    /// `lastFailureElapsedMs`: the monotonic clock at the last failure.
    pub last_failure_elapsed_ms: i64,
    /// `elapsedAtSave`: how much of the wait had run when the state was saved.
    pub elapsed_at_save_ms: i64,
    /// `configuredCapMs`: the cap the owner chose, or the default.
    pub configured_cap_ms: i64,
    /// `vaultCreatedWallMs`: the wall clock when the vault was made.
    pub vault_created_wall_ms: i64,
    /// The boot count now, or None when it could not be read.
    pub now_boot: Option<i32>,
    /// The wall clock now.
    pub now_wall_ms: i64,
    /// The monotonic clock now.
    pub now_elapsed_ms: i64,
}

/// Unpacks the input that Kotlin passes as a `long[]` of [`INPUT_LEN`] entries, in this order: the flags (the bits above), the failure
/// count, the stored boot count, the created boot count, the boot count now, the last failure's wall and monotonic times, the elapsed time
/// at save, the created monotonic time, the configured cap, the vault's creation wall time, the wall clock now and the monotonic clock now.
/// An optional value is present only when its flag is set. None for any other length.
pub fn from_longs(v: &[u64]) -> Option<Input> {
    if v.len() != INPUT_LEN {
        return None;
    }
    let flags = v[0];
    let long = |i: usize| v[i] as i64;
    let present = |bit: u64| flags & bit != 0;
    Some(Input {
        full_cap_wait: present(FULL_CAP_WAIT),
        reboot_seen: present(REBOOT_SEEN),
        failures: long(1) as i32,
        stored_boot: present(STORED_BOOT_PRESENT).then(|| long(2) as i32),
        created_boot: present(CREATED_BOOT_PRESENT).then(|| long(3) as i32),
        now_boot: present(NOW_BOOT_PRESENT).then(|| long(4) as i32),
        last_failure_wall_ms: long(5),
        last_failure_elapsed_ms: long(6),
        elapsed_at_save_ms: long(7),
        created_elapsed_ms: present(CREATED_ELAPSED_PRESENT).then(|| long(8)),
        configured_cap_ms: long(9),
        vault_created_wall_ms: long(10),
        now_wall_ms: long(11),
        now_elapsed_ms: long(12),
    })
}

/// The cap in force: the learning cap while the learning week runs, otherwise the configured cap (`FailureDelay.capMs`).
pub fn cap_ms(learning_week: bool, configured_cap_ms: i64) -> i64 {
    if learning_week {
        LEARNING_CAP_MS.min(configured_cap_ms)
    } else {
        configured_cap_ms
    }
}

/// The wait after `failures` consecutive wrong tries (`FailureDelay.delayFor`): zero with no failures, else the doubling delay up to the cap.
pub fn delay_for(failures: i32, learning_week: bool, configured_cap_ms: i64) -> i64 {
    if failures <= 0 {
        return 0;
    }
    let cap = cap_ms(learning_week, configured_cap_ms);
    // failures >= 1 here, so the exponent is at least 0 and cannot overflow.
    let exponent = failures - 1;
    if exponent >= MAX_EXPONENT {
        return cap;
    }
    cap.min(BASE_DELAY_MS << exponent)
}

/// Whether the boot count went down: a count below the one saved with the state (`FailureDelay.bootCountWentBack`). No reboot does that.
fn went_back(input: &Input) -> bool {
    matches!((input.stored_boot, input.now_boot), (Some(stored), Some(now)) if now < stored)
}

/// Whether the monotonic clock reads below the time saved with the last failure: a reboot since that save, which the saved failure shows
/// (threat 4). A reboot whose reading has already passed the saved time is not shown.
fn rebooted_since_the_save(input: &Input) -> bool {
    input.now_elapsed_ms < input.last_failure_elapsed_ms.saturating_add(input.elapsed_at_save_ms)
}

/// The reboot latch that a save writes with this decision: set when an earlier save latched a reboot, or when the saved failure shows one
/// now. The decision never clears a set latch; a right password clears it in the failure record. A save moves the failure's times onto
/// this boot, which erases the reboot those times showed, so the latch is what keeps it (issue #1996).
pub fn reboot_latch(input: &Input) -> bool {
    input.reboot_seen || rebooted_since_the_save(input)
}

/// Whether the learning week is proven to run (`FailureDelay.learningWeekOpen`). The boot count must be the one recorded at creation, which
/// shows that no reboot came since, the monotonic time since creation must lie inside the week, and the wall clock must not read before the
/// vault was made. A count that went down never opens it, and neither does a reboot that the saved failure shows or an earlier save
/// latched: a count set back after such a reboot cannot reopen the week (issues #1853 and #1996).
fn learning_week_open(input: &Input) -> bool {
    if went_back(input) || reboot_latch(input) {
        return false;
    }
    match (input.created_elapsed_ms, input.created_boot, input.now_boot) {
        (Some(created_elapsed), Some(created_boot), Some(now_boot)) if now_boot == created_boot => {
            let age = input.now_elapsed_ms.saturating_sub(created_elapsed);
            (0..LEARNING_PERIOD_MS).contains(&age) && input.now_wall_ms >= input.vault_created_wall_ms
        }
        _ => false,
    }
}

/// The wait that the last failure starts, as seen now (`FailureDelay.waitFor`). It is zero with no failures. It is the full cap after a
/// clock or boot-count anomaly (`full_cap_wait`) and after a count that went down, and otherwise the delay of the failures in force.
pub fn wait_ms(input: &Input) -> i64 {
    if input.full_cap_wait || went_back(input) {
        return input.configured_cap_ms;
    }
    if input.failures <= 0 {
        return 0;
    }
    delay_for(input.failures, learning_week_open(input), input.configured_cap_ms)
}

/// The milliseconds of the wait served since the last failure (`FailureDelay.elapsedSinceFailure`), as the least the clocks allow.
/// A monotonic reading below the save time proves a reboot. The wait then goes on from the served time plus the time since this boot, and
/// with a readable boot count the wall clock is not used at all. Without a restart, the monotonic time since the failure bounds the served
/// time, and the wall time since the failure can only shorten it. A boot count that went up without a reboot is not believed to show one,
/// so only the monotonic time counts then.
pub fn elapsed_ms(input: &Input) -> i64 {
    let wall_elapsed = input.now_wall_ms.saturating_sub(input.last_failure_wall_ms);
    if rebooted_since_the_save(input) {
        let continued = input.elapsed_at_save_ms.saturating_add(input.now_elapsed_ms);
        return if input.stored_boot.is_some() { continued } else { wall_elapsed.min(continued) };
    }
    let monotonic_elapsed = input.now_elapsed_ms.saturating_sub(input.last_failure_elapsed_ms);
    if let (Some(stored), Some(now)) = (input.stored_boot, input.now_boot) {
        if now > stored {
            return monotonic_elapsed;
        }
    }
    monotonic_elapsed.min(wall_elapsed)
}

/// The wait still to run, in milliseconds (`FailureDelay.isBlocked` and `FailureStore.remainingWaitMs`). It is zero when the attempt is not
/// blocked. Otherwise it is the wait less the served time, and never more than the wait.
pub fn remaining_ms(input: &Input) -> i64 {
    let wait = wait_ms(input);
    let elapsed = elapsed_ms(input);
    if wait > 0 && elapsed < wait {
        wait.saturating_sub(elapsed).min(wait)
    } else {
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// One wrong try saved at wall 100 ms and monotonic 0 ms, with a 60 s cap and no boot counts. Read at wall 200 ms and monotonic 10,050 ms.
    fn one_failure() -> Input {
        Input {
            full_cap_wait: false,
            reboot_seen: false,
            failures: 1,
            stored_boot: None,
            created_boot: None,
            created_elapsed_ms: None,
            last_failure_wall_ms: 100,
            last_failure_elapsed_ms: 0,
            elapsed_at_save_ms: 0,
            configured_cap_ms: 60_000,
            vault_created_wall_ms: 0,
            now_boot: None,
            now_wall_ms: 200,
            now_elapsed_ms: 10_050,
        }
    }

    /// The wall clock set far into the past keeps the wait: at Long.MIN_VALUE + 50 ms it is at least the 9,900 ms left at 200 ms.
    #[test]
    fn a_wall_clock_set_far_into_the_past_keeps_the_remaining_wait() {
        let mut input = one_failure();
        assert_eq!(remaining_ms(&input), 9_900);
        input.now_wall_ms = i64::MIN + 50;
        assert!(remaining_ms(&input) >= 9_900);
    }

    /// A count lowered below the saved one restores the full cap, and the learning week does not reopen. Saved at count 5, created at 4.
    #[test]
    fn a_count_below_the_saved_one_restores_the_full_cap() {
        let lowered = Input {
            failures: 2,
            stored_boot: Some(5),
            created_boot: Some(4),
            created_elapsed_ms: Some(100),
            last_failure_wall_ms: 2_000_000,
            last_failure_elapsed_ms: 500_000,
            vault_created_wall_ms: 1_000_000,
            now_boot: Some(4),
            now_wall_ms: 2_005_000,
            now_elapsed_ms: 600_000,
            configured_cap_ms: 60_000,
            ..one_failure()
        };
        assert_eq!(wait_ms(&lowered), 60_000);
        assert_eq!(remaining_ms(&lowered), 55_000);
        let unchanged = Input { now_boot: Some(5), ..lowered };
        assert_eq!(remaining_ms(&unchanged), 15_000);
    }

    /// A reboot continues the wait from the served time: 300,000 ms saved plus 50,000 ms since this boot.
    #[test]
    fn a_reboot_continues_the_served_time() {
        let rebooted = Input {
            stored_boot: Some(3),
            elapsed_at_save_ms: 300_000,
            last_failure_elapsed_ms: 1_000,
            now_elapsed_ms: 50_000,
            ..one_failure()
        };
        assert_eq!(elapsed_ms(&rebooted), 350_000);
    }

    /// A count raised without a reboot is not believed: the wall clock, even set back, does not move the served time.
    #[test]
    fn a_raised_boot_count_measures_the_monotonic_time_alone() {
        let raised = Input { stored_boot: Some(3), now_boot: Some(4), now_wall_ms: -5_000, now_elapsed_ms: 10_050, ..one_failure() };
        assert_eq!(elapsed_ms(&raised), 10_050);
    }

    /// The packed input reads the same fields as the struct it packs: the hand case of a lowered count, with its flags set.
    #[test]
    fn the_packed_input_reads_its_fields_in_order() {
        let words: [u64; INPUT_LEN] = [30, 2, 5, 4, 4, 2_000_000, 500_000, 0, 100, 60_000, 1_000_000, 2_005_000, 600_000];
        let unpacked = from_longs(&words).expect("13 entries");
        assert_eq!(unpacked.stored_boot, Some(5));
        assert_eq!(unpacked.created_boot, Some(4));
        assert_eq!(unpacked.now_boot, Some(4));
        assert_eq!(unpacked.created_elapsed_ms, Some(100));
        assert!(!unpacked.full_cap_wait);
        assert_eq!(wait_ms(&unpacked), 60_000);
        assert!(from_longs(&[0; 12]).is_none());
    }

    /// The review's case of issue #1853: created at boot 4, one second after the boot. Four wrong tries saved at boot 4 after 3 s of uptime,
    /// then a restart in which the count reads 4 again and the uptime is 2 s. The saved failure shows the restart (2 s is below 3 s), so the
    /// learning week stays closed and the owner's 60 s cap applies.
    #[test]
    fn a_restart_with_the_count_set_back_keeps_the_owners_cap() {
        let restarted = Input {
            failures: 4,
            stored_boot: Some(4),
            created_boot: Some(4),
            created_elapsed_ms: Some(1_000),
            last_failure_wall_ms: 1_000_000,
            last_failure_elapsed_ms: 3_000,
            configured_cap_ms: 60_000,
            now_boot: Some(4),
            now_wall_ms: 1_001_000,
            now_elapsed_ms: 2_000,
            ..one_failure()
        };
        assert_eq!(wait_ms(&restarted), 60_000);
    }

    /// A latch an earlier save set keeps the owner's cap. The save moved the failure's times onto this boot, so no reboot shows in them,
    /// and the count reads its creation value, so the learning week would run without the latch.
    #[test]
    fn a_latched_reboot_keeps_the_owners_cap_after_a_save_moved_the_times() {
        let latched = Input {
            failures: 2,
            reboot_seen: true,
            stored_boot: Some(4),
            created_boot: Some(4),
            created_elapsed_ms: Some(1_000),
            last_failure_wall_ms: 1_001_000,
            last_failure_elapsed_ms: 2_000,
            configured_cap_ms: 60_000,
            vault_created_wall_ms: 1_000_000,
            now_boot: Some(4),
            now_wall_ms: 1_001_000,
            now_elapsed_ms: 2_000,
            ..one_failure()
        };
        assert_eq!(wait_ms(&latched), 20_000);
        assert_eq!(wait_ms(&Input { reboot_seen: false, ..latched }), 10_000);
    }

    /// The flags entry carries the latch in bit 32, and no other bit sets it.
    #[test]
    fn the_reboot_latch_is_read_from_its_flag_bit() {
        let latched: [u64; INPUT_LEN] = [REBOOT_SEEN, 1, 0, 0, 0, 0, 0, 0, 0, 60_000, 0, 0, 0];
        assert!(from_longs(&latched).expect("13 entries").reboot_seen);
        assert!(!from_longs(&[0; INPUT_LEN]).expect("13 entries").reboot_seen);
    }
}

#[cfg(kani)]
mod proofs {
    use super::*;

    fn any_optional_i32() -> Option<i32> {
        if kani::any() { Some(kani::any()) } else { None }
    }

    fn any_optional_i64() -> Option<i64> {
        if kani::any() { Some(kani::any()) } else { None }
    }

    /// Every field is unconstrained, so each harness covers every saved state, clock reading and boot count.
    fn any_input() -> Input {
        Input {
            full_cap_wait: kani::any(),
            reboot_seen: kani::any(),
            failures: kani::any(),
            stored_boot: any_optional_i32(),
            created_boot: any_optional_i32(),
            created_elapsed_ms: any_optional_i64(),
            last_failure_wall_ms: kani::any(),
            last_failure_elapsed_ms: kani::any(),
            elapsed_at_save_ms: kani::any(),
            configured_cap_ms: kani::any(),
            vault_created_wall_ms: kani::any(),
            now_boot: any_optional_i32(),
            now_wall_ms: kani::any(),
            now_elapsed_ms: kani::any(),
        }
    }

    /// (c) The wait never exceeds the documented maximum, which is the cap the owner may choose: the constructor of `FailureDelay` admits
    /// only caps from `MIN_CAP_MS` to `MAX_CAP_MS`, and this premise is that check.
    #[kani::proof]
    fn wait_never_exceeds_the_documented_maximum() {
        let input = any_input();
        kani::assume(MIN_CAP_MS <= input.configured_cap_ms && input.configured_cap_ms <= MAX_CAP_MS);
        let wait = wait_ms(&input);
        assert!(0 <= wait && wait <= MAX_CAP_MS);
    }

    /// (d) No input panics or overflows, whatever the saved state, the clocks and the boot counts, and any 13 words unpack without a panic.
    #[kani::proof]
    fn never_panics() {
        let input = any_input();
        let _ = wait_ms(&input);
        let _ = elapsed_ms(&input);
        let _ = remaining_ms(&input);
        let _ = cap_ms(kani::any(), kani::any());
        let _ = delay_for(kani::any(), kani::any(), kani::any());
        let words: [u64; INPUT_LEN] = kani::any();
        let _ = from_longs(&words);
    }

    /// (b, threat 6) A backward wall-clock step never shortens the remaining wait, whatever else the inputs are.
    #[kani::proof]
    fn a_backward_wall_step_never_shortens_the_wait() {
        let mut input = any_input();
        let (before, after): (i64, i64) = (kani::any(), kani::any());
        kani::assume(after <= before);
        input.now_wall_ms = before;
        let remaining_before = remaining_ms(&input);
        input.now_wall_ms = after;
        assert!(remaining_ms(&input) >= remaining_before);
    }

    /// (b, threat 9) A boot count below the saved one never shortens the remaining wait, against the same inputs with any higher count.
    #[kani::proof]
    fn a_lower_boot_count_never_shortens_the_wait() {
        let mut input = any_input();
        let (stored, lower, higher): (i32, i32, i32) = (kani::any(), kani::any(), kani::any());
        kani::assume(lower < stored && lower < higher);
        input.stored_boot = Some(stored);
        input.now_boot = Some(higher);
        let remaining_before = remaining_ms(&input);
        input.now_boot = Some(lower);
        assert!(remaining_ms(&input) >= remaining_before);
    }

    /// (threat 9) A count below the saved one gives the full cap, whatever the clocks say.
    #[kani::proof]
    fn a_count_below_the_saved_one_gives_the_full_cap() {
        let mut input = any_input();
        let (stored, lower): (i32, i32) = (kani::any(), kani::any());
        kani::assume(lower < stored);
        input.stored_boot = Some(stored);
        input.now_boot = Some(lower);
        assert_eq!(wait_ms(&input), input.configured_cap_ms);
    }

    /// (threat 4) After a reboot the served time is the saved time plus the time since this boot, so a reboot never resets the wait.
    #[kani::proof]
    fn a_reboot_continues_the_served_time() {
        let input = any_input();
        kani::assume(input.stored_boot.is_some());
        kani::assume(rebooted_since_the_save(&input));
        assert_eq!(elapsed_ms(&input), input.elapsed_at_save_ms.saturating_add(input.now_elapsed_ms));
    }

    /// (threat 5) Without a reboot, the served time never exceeds the monotonic time since the failure, so a forward wall-clock jump within
    /// one boot cannot end the wait early.
    #[kani::proof]
    fn a_forward_wall_jump_within_a_boot_never_serves_more_than_the_monotonic_time() {
        let input = any_input();
        kani::assume(!rebooted_since_the_save(&input));
        assert!(elapsed_ms(&input) <= input.now_elapsed_ms.saturating_sub(input.last_failure_elapsed_ms));
    }

    /// (threat 7) After a reboot the wall clock never credits more than the saved time plus the time since this boot, with or without a count.
    #[kani::proof]
    fn a_wall_jump_across_a_reboot_never_credits_more_than_the_continued_time() {
        let input = any_input();
        kani::assume(rebooted_since_the_save(&input));
        assert!(elapsed_ms(&input) <= input.elapsed_at_save_ms.saturating_add(input.now_elapsed_ms));
    }

    /// (threat 8) A count raised without a reboot: the served time is the monotonic time since the failure, whatever the wall clock reads,
    /// so it cannot overstate the time that passed. A raised count also ends the learning week when it differs from the count at creation.
    #[kani::proof]
    fn a_raised_boot_count_without_a_reboot_measures_the_monotonic_time_alone() {
        let mut input = any_input();
        let (stored, raised): (i32, i32) = (kani::any(), kani::any());
        kani::assume(raised > stored);
        input.stored_boot = Some(stored);
        input.now_boot = Some(raised);
        kani::assume(!rebooted_since_the_save(&input));
        let served = elapsed_ms(&input);
        assert_eq!(served, input.now_elapsed_ms.saturating_sub(input.last_failure_elapsed_ms));
        let mut moved = input;
        moved.now_wall_ms = kani::any();
        assert_eq!(elapsed_ms(&moved), served);
        if input.created_boot.is_some() && input.created_boot != Some(raised) {
            assert!(!learning_week_open(&input));
        }
    }

    /// (threat 16, issue #1853) After a reboot that the saved failure shows, the learning week never applies, whatever the boot count reads:
    /// a boot count set back to its creation value cannot shorten the wait.
    #[kani::proof]
    fn after_a_detected_reboot_the_learning_week_never_applies() {
        let input = any_input();
        kani::assume(rebooted_since_the_save(&input));
        assert!(!learning_week_open(&input));
    }

    /// (threat 16, issue #1996) A reboot that an earlier save latched closes the learning week, whatever the saved times and boot counts read.
    #[kani::proof]
    fn a_latched_reboot_keeps_the_learning_week_closed() {
        let mut input = any_input();
        input.reboot_seen = true;
        assert!(!learning_week_open(&input));
    }

    /// (issue #1996) The latch only goes on: a decision never drops a latch that was set.
    #[kani::proof]
    fn the_reboot_latch_is_never_lost() {
        let input = any_input();
        assert!(!input.reboot_seen || reboot_latch(&input));
    }

    /// (issue #1996) A reboot that the saved failure shows sets the latch, which the save that the decision feeds then writes.
    #[kani::proof]
    fn a_detected_reboot_sets_the_reboot_latch() {
        let input = any_input();
        kani::assume(rebooted_since_the_save(&input));
        assert!(reboot_latch(&input));
    }

    /// (threat 16, issue #1996) The latch one decision returns keeps the learning week closed after the save that writes it. The save moves
    /// the failure's times onto this boot as `FailureStore.stamped` does, so the next decision reads no reboot from those times, and the
    /// latch alone must close the week, whatever the boot counts read.
    #[kani::proof]
    fn a_latch_set_by_one_save_keeps_the_learning_week_closed_after_the_next_save() {
        let first = any_input();
        kani::assume(rebooted_since_the_save(&first));
        let served: i64 = kani::any();
        kani::assume(served >= 0);
        let now_elapsed: i64 = kani::any();
        let second = Input {
            reboot_seen: reboot_latch(&first),
            last_failure_elapsed_ms: now_elapsed.saturating_sub(served),
            elapsed_at_save_ms: served,
            now_elapsed_ms: now_elapsed,
            ..any_input()
        };
        assert!(!learning_week_open(&second));
    }
}
