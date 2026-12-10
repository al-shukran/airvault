# FS-658: Fee and Amount Arithmetic

## Claims

### Scope

- P1 No calculation overflows or wraps around to a wrong amount. — PART: proved for the Bitcoin warning mask and tenths and for the three Solana fees; the Bitcoin signer's own sums and the EVM Max Fee product are tested. Algorand: Lensly shows the fee field as read and computes nothing. [accepted 2026-12-05]
- P2 Rounding never favours the fee over the user. — PART: restated as "a rate, share or fee Lensly shows is never below the exact value". Proved for Bitcoin tenths and the Solana priority fee; EVM and Algorand amounts are shown exactly (#656 P2.3). [accepted 2026-12-05]
- P3 The fee can never be larger than the amount being sent. — NOT: Lensly does not stop such a fee. On Bitcoin it warns when every input amount is verified, some amount goes to others, and the fee is above the share limit of that amount (P4.1). With nothing sent to others, or an unverified input amount, there is no share warning. Algorand warns above 0.1 ALGO. Ethereum and Solana have no fee warning. [accepted 2026-12-07]
- P4 Fee limits and warnings appear at the correct thresholds. — PART: proved for the Bitcoin mask; the mapping of bits to the warning the user sees and the threshold ranges are tested. No other chain has fee limits. [accepted 2026-12-05]

### Our Code

- P1.1 The Bitcoin warning mask equals its rule for every input, sets only defined bits, and never panics or overflows. [PROVED: mask_equals_spec_for_all_inputs, only_defined_bits_are_set, never_panics_or_overflows]
- P1.2 The Solana base and priority fees are the capped exact values, given `lamports_rounded_up` meets its spec; `max_fee` caps the sum of the two fee answers; none panics or overflows. [PROVED: base_fee_is_the_capped_product, priority_fee_is_the_capped_exact_ceiling, capped_parts_add_to_the_capped_sum, fees_never_panic_or_overflow, max_fee_is_the_capped_sum]
- P1.3 The Bitcoin signer refuses a negative input or output amount, inputs or outputs that add up past the money range, and outputs worth more than the verified inputs. [TESTED: aNegativeAmountIsRefused, inputsThatAddUpPastTheSupplyAreRefusedWithoutWrapping, outputsThatAddUpPastTheSupplyAreRefusedWithoutWrapping, outputsWorthMoreThanTheVerifiedInputsAreRefused] [accepted 2026-12-05]
- P1.4 The EVM Max Fee row (legacy and EIP-1559) and the fee note of an unknown chain show the exact product of gas limit and fee per gas, tested on a product above `Long.MAX_VALUE`. [TESTED: aLegacyMaxFeeAboveTheLongRangeIsShownExactly, anEip1559MaxFeeAboveTheLongRangeIsShownExactly, theFeeNoteOfAnUnknownChainAboveTheLongRangeIsShownExactly] [accepted 2026-12-05]
- P1.5 `max_fee` passes its own arguments to `base_fee` and `priority_fee`. [PROVED: max_fee_is_the_capped_sum]
- P2.1 Given `ceil_div` meets its spec, as its Lean copy C1 does, the island's Bitcoin rate and share are the exact ceilings to a tenth inside the money range, and above every limit outside it. [PROVED: shown_rate_is_the_exact_ceiling, shown_share_is_the_exact_ceiling, tenths_fail_closed_outside_the_money_domain, shown_rate_gap_times_size_is_nonnegative, shown_share_gap_times_amount_is_nonnegative, ceil_div_is_the_ceiling, ceil_div_never_wraps, ceil_div_spec_admits_exactly_ceil_div]
- P2.2 Given `lamports_rounded_up` meets its spec, as its Lean copy C1 does, the Solana priority fee is rounded up exactly. [PROVED: priority_fee_is_the_capped_exact_ceiling, lamports_rounded_up_is_the_ceiling, lamports_rounded_up_never_wraps, lamports_spec_admits_exactly_lamports_rounded_up]
- P2.3 The tenths text shows the tenths value. [TESTED: BtcFeeDisplayTest, BitcoinReviewTest] [accepted 2026-12-05]
- P2.4 A Solana priority fee and maximum fee above the signed 64-bit range show as their exact unsigned number, and above the largest u64 as 18446744073709551615, in the review's fee rows. [TESTED: aPriorityFeeAboveTheLongRangeIsShownExactlyAndCappedAtTheLargestU64, aMaximumFeeAtTheLargestPriorityFeeIsCappedNotWrapped] [accepted 2026-12-05]
- P2.5 The Solana fees are computed from the required signatures plus those of each signature-verify instruction, and from the set unit limit or, with none, the default units. [TESTED: theBaseFeeCountsTheSignaturesOfSignatureVerifyInstructions, eachSignatureVerifyProgramCountsItsSignaturesAndAnEmptyOneCountsNone, aSetLimitSetsTheUnitsOfThePriorityFee, aPriceWithNoLimitHasAPriorityFeeAtTheDefaultUnits] [accepted 2026-12-05]
- P2.6 The Bitcoin fee check and the shown fee rate get the review's fee, the amount it sends to others without the owner's change, and its estimated size. [TESTED: theFeeWarningsComeFromTheReviewsFeeItsAmountSentToOthersAndItsEstimatedSize, theDerivedRowsAgreeWithTheValuesTheyCameFrom] [accepted 2026-12-05]
- P4.1 The mask has no bit for a limit the fee is exactly on, the mask is monotone in the fee, and the limit products are monotone. [PROVED: on_limit_never_warns, monotone_in_fee, rate_limit_product_monotone, share_limit_product_monotone]
- P4.2 `BtcFeeThresholds.of` and the mapping of mask bits to `BtcWarning`. [TESTED: BtcFeeThresholdsTest] [accepted 2026-12-05]
- P4.3 The six fee exports pass their values unchanged. [PROVED: btc_fee_warnings_export_passes_its_arguments_unchanged, fee_rate_tenths_export_passes_its_arguments_unchanged, fee_share_tenths_export_passes_its_arguments_unchanged, solana_base_fee_export_passes_its_arguments_unchanged, solana_priority_fee_export_passes_its_arguments_unchanged, solana_max_fee_export_passes_its_arguments_unchanged]
- P4.4 The Bitcoin review that `VaultSignPorts` prepares takes its fee limits from the saved settings: saving 1 sat/vB and 100 per cent turns a fixed payment's share warning into the rate warning. [TESTED: theOwnersSavedFeeLimitsDecideTheFeeWarningsOfTheBitcoinReview] [accepted 2026-12-05]
- P4.5 A Bitcoin review with an unverified input amount has no fee warning, and `BtcFeeThresholds.warnings` gives no share warning for an amount sent to others of 0. [TESTED: aFeeOfAnUnverifiedRequestHasNoFeeWarning, aRequestThatSendsNothingToOthersHasNoShareToCheck] [accepted 2026-12-05]

### Copies

- C1 (P1, P2) `islands/lean/Ceilings.lean` is a copy of `ceil_div`, `lamports_rounded_up` and their Kani specifications. [GUARDED: pinCheck] [accepted 2026-12-05]

### Outside Facts

- O1 (P1) JDK `BigInteger`: its arithmetic is exact. [ASSUMED] [accepted 2026-12-05]

## Notes

Notes explain. They are not claims, and nothing below is evidence.

- Out of scope: Algorand fee arithmetic (`feeOf` is Lumio code; Lensly shows the fee field as read); Lumio's send-side fees; the Solana unit count chosen by `SolanaRequestReview`; what any chain charges.
- The money range is Lensly's own constant `MAX_MONEY` (in `islands/src/fee.rs` and `BtcSigner.kt`), with `MAX_VSIZE` in `fee.rs`; `Ceilings.lean` pins all three literals.
- Island signatures: `fee::warnings(r, s, f, p, v) -> u32`, `fee::fee_rate_tenths(f, v) -> i64` and `fee::fee_share_tenths(f, p) -> i64` in `islands/src/fee.rs`; `solana_fee::base_fee(s, l)`, `solana_fee::priority_fee(u, m)` and `solana_fee::max_fee(s, l, u, m)`, all `u64`, in `islands/src/solana_fee.rs`.
- P2.1 and P2.2 rest on two parts: Kani proves the caller with `ceil_div` or `lamports_rounded_up` replaced by its specification (`kani::stub`), and `Ceilings.lean` proves that its copy of the division meets that specification and that the specification admits exactly its value. That the copy is the shipped Rust is C1, a text pin (`GUARDED`), so the ceilings of the shipped division are `GUARDED`, not `PROVED`.
- P1.2: `max_fee_is_the_capped_sum` proves `max_fee` with `base_fee` and `priority_fee` replaced by stand-ins that record their values; the two real fees are proved by their own harnesses (the priority fee given `lamports_rounded_up` meets its spec, P2.2), and `capped_parts_add_to_the_capped_sum` gives the sum step.
- P1.3: the fee is the sum of the verified inputs less the sum of the outputs; no line claims more about it than the four refusals.
  P1.4: the three tests use 30,000,000 gas at 2,000 gwei, a product that a `Long` wraps to another positive amount.
- P1.5: the same stand-ins check the arguments that `max_fee` passes them against the harness's inputs, and each must be called once, so the
  harness sees which arguments `max_fee` passes to the two fees. P1.2 and P2.2 rest on `lamports_rounded_up` meeting its specification, which
  C1's copy does.
- P4.3: the six exports are the Bitcoin warning and tenths exports and the three Solana fee exports in `islands/src/jni.rs`. Each harness replaces the island function by one that checks its arguments and answers anything.
- P2.4 to P2.6 are the Kotlin steps around the island's fee answers. P2.4: the exports return a `u64` as a signed `long`, and `.toULong()` in
  `SolanaRequestReview` (`maxFeeLamports`, `priorityFee`) reads it back; the base fee cannot pass the signed range, since `SolanaFees`
  holds at most 5,000,000 lamports a signature. P2.5: `chargedSignatures` and `feeUnits` of `SolanaRequestReview`. P2.6: `BtcSigner.review`
  and `BtcReview.feeRateTenths`; the size is `BtcFeeRate.estimatedVsize`, an estimate. Bites (2026-12-05): `.coerceAtLeast(0L)` before either
  `.toULong()`, a dropped signature count, an ignored unit limit, and a doubled fee, amount or size in `BtcSigner` or
  `feeRateTenths` each fail a named test.
- P4.4 and P4.5 are the cases around the fee check. P4.4: `VaultSignPorts` passes `settings.bitcoinFeeThresholds` to `WalletStore.bitcoinReview`; before 2026-12-05 no test failed with the default limits passed instead. P4.5: `BtcSigner.review` has no fee (`feeSats` null) and no fee warnings unless every input amount is verified, and the review then shows "Unknown"; the island's share rule needs `paid > 0` (P1.1), and `paid` is the outputs that are not the owner's change (P2.6), so a request whose outputs are all change has no share warning whatever its fee. Bites (2026-12-05): the default limits in `VaultSignPorts`, a fee made up for an unverified request in `BtcSigner`, and `paid > 0` dropped from `fee.rs` each fail a named test.
- Bite checks: `>` to `>=` in either warning rule, or a ceiling to a floor in either tenths function, makes at least one harness fail. Earlier bites are recorded in the merged PRs of #658 (#1807, #2259, #2260, #2261).
- Earlier prose (Purpose, State, the money-domain derivations, Traceability, Trusted Base, Status, the Algorand fee argument and the Audit section) is deleted; git history keeps it.
