# FS-658: Fee and Amount Arithmetic

Issue #658 asks four things of every fee and amount that a review shows. The properties are numbered as the issue numbers them:

- P1: no calculation overflows or wraps around to a wrong amount.
- P2: rounding never favours the fee over the user.
- P3: the fee can never be larger than the amount being sent.
- P4: fee limits and warnings appear at the correct thresholds.

P3 is out of scope for this specification (see Out of Scope in each chain). Each chain below states which properties apply to it: Bitcoin, Solana, EVM and Algorand.

## FS-658-BTC Bitcoin Fee Warnings

### Purpose

Before signing, the owner is warned when a Bitcoin fee rate or fee share is above their limits, and the warning is never wrong because of arithmetic overflow. The fee rate and the fee share that the review shows are rounded up to a tenth, so the value shown is never below the real one. Inside the money domain the value is exact; outside it the value is above every limit. It covers P1, P2 and P4 for Bitcoin.

### State

- The island is a pure, stateless, deterministic set of functions, in `islands/src/fee.rs`:
  - `fee::warnings(r, s, f, p, v) -> mask`, the warnings;
  - `fee::fee_rate_tenths(f, v)` and `fee::fee_share_tenths(f, p)`, the rate and the share that the review shows.
- Inputs: `r` (rate limit, sat/vB, Int32), `s` (share limit, per cent, Int32), `f` (fee, sat, Int64), `p` (paid to others, sat, Int64) and `v` (estimated vsize, vB, Int64). All are treated as mathematical integers ℤ.
- Outputs: `mask`, a `u32`; the rate in tenths of a sat/vB, and the share in tenths of a per cent, both `i64`.
- The limits `r` and `s` are stored in Lensly's settings (`SettingsStore`). That storage is outside the island.

### Preconditions

- None: every function is total on Int32² × Int64³.

#### The Money Domain

The rate is exact over `D_rate = {0 ≤ f ≤ MAX_MONEY, 1 ≤ v ≤ MAX_VSIZE}`, and the share over `D_share = {0 ≤ f ≤ MAX_MONEY, 1 ≤ p ≤ MAX_MONEY}`. The bounds are the signer's and the consensus ones:

- `MAX_MONEY = 21,000,000 × 10⁸` sat, enforced by `plusMoney` in `BtcSigner`. `f` is never negative, because `BtcSigner` refuses outputs above inputs; `p` is never negative for the same reason.
- `MAX_VSIZE = 1,000,000` vB. A transaction's weight is at most the block limit of 4,000,000 weight units, and a vbyte is four weight units.
- `r` ∈ [1, 10000] and `s` ∈ [1, 100], through `BtcFeeThresholds.of`. The limit lemmas below use these ranges.

### Postconditions

With WarnRate ⇔ `v > 0 ∧ f > r·v` and WarnShare ⇔ `p > 0 ∧ 100·f > s·p`:

- POST-1: bit 0 of `mask` ⇔ WarnRate.
- POST-2: bit 1 of `mask` ⇔ WarnShare.
- POST-3: `mask` ∈ {0, 1, 2, 3}.
- POST-4: the calls return, with no panic.
- POST-5: inside `D_rate`, `fee_rate_tenths(f, v)` is `⌈10·f / v⌉`.
- POST-6: inside `D_share`, `fee_share_tenths(f, p)` is `⌈1000·f / p⌉`.
- POST-7 (fail closed): outside `D_rate` the rate is `i64::MAX`, and outside `D_share` the share is `i64::MAX`. Both are above every limit, so no warning is shown with a low number.

### Invariants

Each invariant holds for every input.

- INV-1: no intermediate value overflows. Inside the domains every product fits in u64: `10·f ≤ 2.1·10¹⁶`, and `1000·f ≤ 2.1·10¹⁸`. Outside them the functions return without arithmetic on the out-of-domain values.
- INV-2: a value exactly on a limit never warns. `f = r·v` gives no rate warning, and `100·f = s·p` gives no share warning.
- INV-3, monotone in the fee: if `f₁ ≤ f₂` (everything else equal), every bit set for `f₁` is set for `f₂`.
- INV-4, monotone in the limits: if `r₁ ≤ r₂` and `s₁ ≤ s₂`, every bit set for `(r₂, s₂)` is set for `(r₁, s₁)`. Status: proved.
- INV-5, the key link: when the rate warns, the shown rate is above the limit, `fee_rate_tenths(f, v) > 10·r`.
- INV-6, the key link for the share: when the share warns, `fee_share_tenths(f, p) > 10·s`.

### Verification Criteria

- Every POST and INV that Kani proves reports VERIFIED over its domain, or is proved by the composition of such harnesses, and of the Lean theorems of `islands/lean/Ceilings.lean`, that the Traceability table names.
- POST-5 and POST-6 are two bounds each. From below, `t·v ≥ 10·f`, and from above, `t·v < 10·f + v`, which is `(t − 1)·v < 10·f`. Together they determine `t` as the ceiling: if `q₁ < q₂` both met them, `q₂·v ≥ q₁·v + v ≥ 10·f + v`. They are proved in two parts (see [The Exact Ceilings](#the-exact-ceilings)): Kani proves `shown_rate_is_the_exact_ceiling` and `shown_share_is_the_exact_ceiling` with `ceil_div` replaced by its specification, and Lean proves that `ceil_div` meets that specification for every input.
- INV-5 follows from `mask_equals_spec_for_all_inputs`, the lower bound of POST-5 (proved) and the gap lemma `shown_rate_gap_times_size_is_nonnegative` (proved). When the rate warns, `v > 0` and `f > r·v`. Outside `D_rate` the shown rate is `i64::MAX`, above `10·r`. Inside it, suppose `t ≤ 10·r`. The gap lemma gives `(10·r − t)·v ≥ 0`, so `t·v ≤ 10·r·v`; the lower bound gives `10·f ≤ t·v`, so `10·f ≤ 10·r·v`, which contradicts `f > r·v`. INV-6 is the same with `100·f > s·p`, `1000·f`, `10·s`, `shown_share_gap_times_amount_is_nonnegative` (proved) and the lower bound of POST-6 (proved). `warned_fees_show_above_their_limits_over_seeded_samples` checks INV-5 and INV-6 directly, at the limits.
- INV-4 is proved from `mask_equals_spec_for_all_inputs` and the two lemmas `rate_limit_product_monotone` and `share_limit_product_monotone`. For `v > 0` and `r₁ ≤ r₂`, `(r₂ − r₁)·v ≥ 0`, so `r₁·v ≤ r₂·v`; for `paid > 0` and `s₁ ≤ s₂`, `s₁·paid ≤ s₂·paid`. If the rate warns at `(r₂, v, f)`, then `f > r₂·v ≥ r₁·v`, so it warns at `(r₁, v, f)`. The share is the same with `100·f`. Each lemma has one product, and each premise is the condition the rule already requires (`vsize > 0`, `paid > 0`).
- POST-7 is proved by `tenths_fail_closed_outside_the_money_domain`.
- The assumptions are the premises of the statements and no others. The exact-ceiling statements and the key-link lemmas assume their domains (`D_rate`, `D_share`, and the parsed ranges of `r` and `s`). The INV-4 lemmas assume `r₁ ≤ r₂` (or `s₁ ≤ s₂`) and `v > 0` (or `paid > 0`). INV-3 assumes its ordering premise. The warnings harnesses assume nothing.
- A mutation (`>` to `>=` in either rule, or `⌈ ⌉` to `⌊ ⌋` in either tenths function) makes at least one harness FAIL.
- pr-ok fails if any harness in the PR gate fails.

### Verification Method

- Kani bit-precise bounded model checking. The island has no loops, so the check is complete over each harness's domain, not sampled. The two divisions (`ceil_div` and `lamports_rounded_up`) are proved in Lean 4 instead, and Kani replaces them by their specification (see The Exact Ceilings).
- The PR gate (the `kani` step of pr-ok, `ci.yml`) runs every harness. Each one takes under 80 seconds on the branch, and the gate runs them in about five minutes. A harness that takes longer than 3 minutes goes to the nightly run, listed in `islands/kani-nightly.txt` (#1820). A harness that does not finish in 60 minutes is dropped, and its property is tested, not machine-checked (see Traceability).
- A first INV-4 harness related two 128-bit products and did not finish in over 30 minutes (#1811), so each lemma now has one product. The domains above keep every product in u64, and each bound is one product or one division.
- Command: `cd islands && cargo kani`, and `cd islands && lean lean/Ceilings.lean` with Lean 4.35.0. CI: the pr-ok steps `lean` and `kani`, which run when `islands/` changes, and the nightly `kani` job.
- Supporting evidence, which is not proof: the island's differential tests `shown_tenths_equal_exact_ceilings_over_seeded_samples` (the formula, so POST-5 and POST-6) and `warned_fees_show_above_their_limits_over_seeded_samples` (INV-5 and INV-6); `BtcFeeThresholdsTest` (including the #1807 cases), `BtcFeeDisplayTest` (the text for a share of 10.04 per cent and a rate of 200.007 sat/vB), `BtcFeeWarningsDifferentialTest` (200,000 random inputs against BigInteger), and the review tests of `BitcoinReviewTest`.
- Why the divisions are not proved in Kani: every attempt to check a ceiling through CBMC's divider timed out. Division-free statements of the bounds over the money domain timed out under CaDiCaL and Kissat (20-minute cap); even the bare identity `(n/d)*d + n%d == n` timed out at Bitcoin widths (n < 2^55, d < 2^20), while the 16-bit and 8-bit versions verified in 67 s. Function contracts for `ceil_div` (u64) and `lamports_rounded_up` (u128) timed out under CaDiCaL and Kissat (20 minutes each) and the u64 contract also timed out under Z3 5.4.1 through CBMC's SMT back end (25-minute cap). Bitwuzla, in Kani 0.68, returned VERIFICATION FAILED with 0 failed checks, which is a back-end error, not a verdict.

#### The Exact Ceilings

POST-5, POST-6 and SOL-POST-2 are each proved in two parts.

1. Kani proves the caller with the division replaced by its specification. `ceil_div_spec` (in `fee.rs`) checks `d ≥ 1` at the call and returns some u64 `q` with `n ≤ q·d < n + d`, in u128, where neither side wraps. `lamports_rounded_up_spec` (in `solana_fee.rs`) checks `x ≤ 2^128 − 1 − 10⁶` at the call and returns some u128 `q` whose checked product `q·10⁶` does not overflow and satisfies `x ≤ q·10⁶ < x + 10⁶`. Over every input of the harness's domain, Kani then proves the property: the dividend is computed without overflow, the shown i64 is not negative, and it meets both bounds (Bitcoin); or the priority fee is the cap above `u64::MAX·10⁶` micro-lamports and meets both bounds at or below it (Solana).
2. Lean proves that the division meets that specification. `islands/lean/Ceilings.lean` transcribes `ceil_div` into Lean's `UInt64` and `lamports_rounded_up` into `BitVec 128`, and proves, for every input (every u64 `n` and `d ≥ 1`; every u128 `x`): the `+` of the body never wraps, so the Rust never panics (`ceil_div_never_wraps`, `lamports_rounded_up_never_wraps`), and the result `q` satisfies `n ≤ q·d < n + d` (`ceil_div_is_the_ceiling`, `lamports_rounded_up_is_the_ceiling`). The theorems use only Lean's three standard axioms (`propext`, `Classical.choice`, `Quot.sound`), and the file is checked with `set_option warningAsError true`, so a `sorry` fails it. Its last command reads `src/fee.rs` and `src/solana_fee.rs` and fails unless they hold the transcribed lines exactly once as code, outside comments and strings, as whole declarations (`pinCheck`, #2328, #2465).

The composition: the value that the real function returns satisfies the specification (part 2), and the call meets the stub's precondition (part 1 checks it; for Solana, `units·price ≤ (2^64 − 1)^2`, below the bound, and then the real `q·10⁶ < x + 10⁶ < 2^128`, so its checked product does not overflow). So every run of the real code is one of the runs that Kani checked with the stub, and the property holds for it.

3. Lean proves that each stub admits exactly the value of the real function, so the harnesses check no run the real code cannot take and miss none it can. `Ceilings.lean` transcribes `is_ceiling` and the check of `lamports_rounded_up_spec`, and proves `ceil_div_spec_admits_exactly_ceil_div` (for every u64 `n`, `q` and `d ≥ 1`, `is_ceiling(q, n, d)` holds exactly when `q` is `ceil_div(n, d)`) and `lamports_spec_admits_exactly_lamports_rounded_up` (the same for every u128 `x` the stub's assertion lets through). The pin covers each piece the composition relies on (#2259): `ceil_div`, `lamports_rounded_up`, `is_ceiling`, `ceil_div_spec`, `lamports_rounded_up_spec`, the `kani::stub` attribute and first line of each of the three stubbed harnesses, and the callers `fee_rate_tenths`, `fee_share_tenths`, `in_rate_domain`, `in_share_domain` and `priority_fee`. A change to any of them fails the check until its transcription, and the proof, follow.

The money domain is tied to the shipped constants (#2260). `Ceilings.lean` defines `maxMoney` as 21,000,000 BTC of 10⁸ satoshis and `maxVsize` as the 4,000,000 weight-unit block limit at four weight units per vbyte, renders each as the literal Rust and Kotlin write, and pins `MAX_MONEY` and `MAX_VSIZE` in `fee.rs` and `MAX_MONEY` in `BtcSigner.kt` to those literals. A change to any of the three fails the check.

### Traceability

Times are the CBMC verification times measured locally on the branch, with a 60-minute cap. `PR gate` runs in pr-ok; `dropped` is tested, not machine-checked. A composed item has no harness of its own: its tier is that of its slowest named harness, and its time is `-`. An item with no harness in the repository also has `-`.

| Item | Harness | Tier | Time |
| :--- | :--- | :--- | :--- |
| POST-1, POST-2 | `mask_equals_spec_for_all_inputs` | PR gate | 72 s |
| POST-3 | `only_defined_bits_are_set` | PR gate | 1.9 s |
| POST-4, INV-1 | `never_panics_or_overflows` | PR gate | 1.8 s |
| INV-2 | `on_limit_never_warns` | PR gate | 69 s |
| INV-3 | `monotone_in_fee` | PR gate | 65 s |
| INV-4 | `rate_limit_product_monotone` and `share_limit_product_monotone`, with `mask_equals_spec_for_all_inputs` | PR gate | 0.7 s and 0.7 s |
| POST-5, both bounds | `shown_rate_is_the_exact_ceiling`, with `ceil_div_is_the_ceiling`, `ceil_div_never_wraps` and `ceil_div_spec_admits_exactly_ceil_div` (Lean, `islands/lean/Ceilings.lean`) | PR gate (Kani and Lean) | 19 s |
| POST-6, both bounds | `shown_share_is_the_exact_ceiling`, with the same Lean theorems | PR gate (Kani and Lean) | 30 s |
| `ceil_div` meets its specification | `ceil_div_is_the_ceiling` and `ceil_div_never_wraps` (Lean) | PR gate (`lean`) | under 1 s for the file |
| POST-7 | `tenths_fail_closed_outside_the_money_domain` | PR gate | 0.3 s |
| INV-5 | `shown_rate_gap_times_size_is_nonnegative` (0.9 s), with `mask_equals_spec_for_all_inputs` and the lower bound of POST-5 | PR gate | - |
| INV-6 | `shown_share_gap_times_amount_is_nonnegative` (0.9 s), with `mask_equals_spec_for_all_inputs` and the lower bound of POST-6 | PR gate | - |

### Assumptions

- JNI passes the values unchanged, and returns the island's results unchanged (`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`).
- Kotlin maps the bits to `BtcWarning`, and the tenths to the text (tested, not proved). The mapping is in `chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BtcFeeThresholds.kt`, and the text is in `BitcoinReview.kt` (`warningText`, `tenthsText`).
- The fee is inputs minus outputs, and is only computed when every input amount is verified (`BtcSigner`).
- The money domain is a caller guarantee: `BtcSigner` enforces `MAX_MONEY`, and the consensus block limit bounds the size of a transaction. A review outside the domain shows `i64::MAX` (POST-7).

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds one entry of its own:

- the Kotlin mapping of the bits and the tenths to `BtcWarning` and to text (tested, not proved);
- for POST-5, POST-6 and SOL-POST-2: the Lean 4.35.0 kernel and elaborator, Kani's stubbing (`kani::stub`), and the reading of Rust in the transcription of `islands/lean/Ceilings.lean`. The Lean theorems are about the transcription, not the Rust itself; what is trusted is that Rust's `/`, `%`, `*`, `checked_mul`, comparisons and non-wrapping `+` on u64 and u128 are those of Lean's `UInt64` and `BitVec 128` as transcribed, and that `u64::from` and `u128::from` of a `bool` are 1 for true and 0 for false (#2261). The file pins every transcribed piece of the shipped Rust and the shipped constants (see The Exact Ceilings), so a change to the Rust fails the check until the transcription and its proof follow.

### Out of Scope

- #658 property 3 (fee never larger than the amount): out of scope for this specification. Today's behaviour stays: the Bitcoin share warning only.
- The other chains are specified in their own sections below.

### Status

Proved for POST-1 to POST-7 and INV-1 to INV-6: INV-4 from its two lemmas, the exact ceilings POST-5 and POST-6 by Kani with the Lean proof of the pinned transcription of `ceil_div` and of its Kani specification (see The Exact Ceilings), and INV-5 and INV-6 from their lower bounds and gap lemmas. The `lean` and `kani` steps of the `ci` workflow rerun the PR-gate proofs on every change to `islands/`: [ci workflow runs](https://github.com/al-shukran/airvault/actions/workflows/ci.yml).

Fixed by this proof:

- #1807 (`Long` overflow in the old Kotlin), with its two concrete inputs:
  - rate 10,000 sat/vB, vsize 922,337,203,685,478 vB, fee 0: the old code raised a false rate warning;
  - share 1 per cent, paid 1 sat, fee 92,233,720,368,547,759 sat, vsize 0: the old code missed a share warning.
- #658 property 2 for the Bitcoin values shown: the fee rate and the fee share were a `Double` rounded to a tenth, which rounds down. 10.04 per cent showed as "10.0%", next to "above your limit of 10%". They are now the island's values, rounded up.

## FS-658-SOL Solana Fee

### Purpose

The Solana review shows its base fee, its priority fee and its max fee, the most the transaction can cost in fees. The three are computed by the island in `islands/src/solana_fee.rs`, so P1 and P2 are proved for them. P4 does not apply: a Solana fee has no limit to warn about.

### State

- `solana_fee::base_fee(s, l)`, `solana_fee::priority_fee(u, m)` and `solana_fee::max_fee(s, l, u, m)`: pure and total, with `u64` inputs and outputs.
  - `s`: the signatures the network charges, which are the signatures the transaction requires and the ones its signature-verify instructions check.
  - `l`: lamports per signature. `u`: compute units. `m`: micro-lamports per unit.
- The units `u` are chosen by the review, from the limit the transaction sets or from the default units of its instructions capped at `maxUnits`. That choice is in Kotlin (`SolanaRequestReview`) and is not proved.

### Postconditions

- SOL-POST-1: `base_fee(s, l)` is `s·l`, capped at `u64::MAX`.
- SOL-POST-2: `priority_fee(u, m)` is `⌈u·m / 10⁶⌉`, capped at `u64::MAX`. It never falls below the real fee, and it is less than one lamport above it.
- SOL-POST-3: `max_fee(s, l, u, m)` is `s·l + ⌈u·m / 10⁶⌉`, capped at `u64::MAX`, with no wrap.

### Invariants

- SOL-INV-1: no input panics or overflows in any of the three functions.
- SOL-INV-2: `max_fee` never falls when an input rises.

### Verification Criteria and Method

- Every SOL-POST and SOL-INV that Kani proves reports VERIFIED over all inputs, or is proved by the composition that the Traceability table names. SOL-POST-2 is proved in two parts, as POST-5 is (see FS-658-BTC, The Exact Ceilings): `priority_fee_is_the_capped_exact_ceiling` replaces `lamports_rounded_up` by its specification, and Lean proves `lamports_rounded_up_is_the_ceiling` and `lamports_rounded_up_never_wraps` for every u128. No harness assumes anything but the stub's specification.
- SOL-POST-3 is the composition of SOL-POST-1, SOL-POST-2 and `capped_parts_add_to_the_capped_sum`. `max_fee` is the saturating sum of `base_fee` and `priority_fee`, both capped, and the lemma shows that this is `min(x + y, u64::MAX)` for the exact `x = s·l` and `y = ⌈u·m / 10⁶⌉`.
- SOL-INV-2 is the composition of the three monotone steps. `s·l` rises with `s` and with `l`, and `u·m` rises with `u` and with `m`, since the factors are non-negative and the products do not wrap. The ceiling does not fall as its dividend rises: if `x₁ ≤ x₂` and `P₁ = ⌈x₁ / 10⁶⌉ ≥ P₂ + 1`, where `P₂ = ⌈x₂ / 10⁶⌉`, then `P₁·10⁶ ≥ x₂ + 10⁶ ≥ x₁ + 10⁶`, which contradicts `P₁·10⁶ < x₁ + 10⁶` (SOL-POST-2, from above). The capped sum rises with each part.
- Command: `cd islands && cargo kani` and `cd islands && lean lean/Ceilings.lean`, as for FS-658-BTC.

### Traceability

Times as for FS-658-BTC.

| Item | Harness | Tier | Time |
| :--- | :--- | :--- | :--- |
| SOL-POST-1 | `base_fee_is_the_capped_product` | PR gate | 74 s |
| SOL-POST-2, both bounds and the cap | `priority_fee_is_the_capped_exact_ceiling`, with `lamports_rounded_up_is_the_ceiling`, `lamports_rounded_up_never_wraps` and `lamports_spec_admits_exactly_lamports_rounded_up` (Lean, `islands/lean/Ceilings.lean`) | PR gate (Kani and Lean) | 38 s |
| SOL-POST-3 | `capped_parts_add_to_the_capped_sum`, with SOL-POST-1 and SOL-POST-2 | PR gate | 0.3 s |
| SOL-INV-1 | `fees_never_panic_or_overflow` | PR gate | 11 s |
| SOL-INV-2 | SOL-POST-1 and SOL-POST-2, with the monotone steps above | as SOL-POST-2 | - |

### Assumptions

- `SolanaRequestReview` passes the values to `Islands.solanaBaseFee`, `solanaPriorityFee` and `solanaMaxFee` unchanged, and reads the results as unsigned (`Long` bits).
- The fee constants of `SolanaFees` are not needed by the proof: the island is total.
- Supporting evidence, which is not proof: the island's differential test `priority_fee_equals_the_exact_capped_ceiling_over_seeded_samples`, `SolanaFeeIslandTest` (values above `Long.MAX_VALUE`), `SolanaSplReviewTest` (the priority fee), `SolanaRequestCheckTest`, and `SolanaReviewRowsTest` (a fee above the largest u64 shows `ULong.MAX_VALUE`).

### Out of Scope

- The unit count of the review (the sum of the default units of its instructions, capped at `maxUnits`) is Kotlin arithmetic on counts, and it is not proved.
- Lumio's send-side priority fee (`SolanaPriorityFee.lamports`) is Kotlin arithmetic and is not proved. Its inputs are small constants.

### Status

Proved for SOL-POST-1 to SOL-POST-3 and SOL-INV-1 and SOL-INV-2, with the tiers of the Traceability table. SOL-POST-2, the exact priority fee, is proved by Kani with the Lean proof of `lamports_rounded_up`, so P2 for the priority fee is proved. P4 does not apply: there are no Solana fee limits. P3 is out of scope, as for every chain.

## FS-658-EVM EVM Fee

### Purpose

The EVM review shows its fee as "Max Fee": the gas limit times the gas price (a legacy transaction), or times the max fee per gas (an EIP-1559 transaction).

### Arithmetic and Display

- The product is a `BigInteger` (`tx.gasLimit * gasPrice` and `tx.gasLimit * maxFeePerGas` in `EvmReview.kt`). A `BigInteger` has no width, so the product cannot wrap (P1, by construction).
- The fee is formatted by `Amounts.format`, which divides by the power of ten of the token's decimals and prints the remainder in full, with no rounding (P2, by construction).
- There are no fee limits on EVM, so P4 does not apply.

### Status

P1 and P2 hold by the types and the code, and no island decides them, so no Kani harness covers them. They are checked by the review tests, including the "Max Fee" rows of `SignPipelineTest`. P3 is out of scope, as for every chain.

## FS-658-ALGO Algorand Fee

### Purpose

The Algorand review shows the transaction's fee as read from the transaction: `txn.fee`, a `ULong` in microalgos.

### Arithmetic and Display

- The arithmetic is in `feeOf` (`lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt:269`, and `AsaSend.kt:149` for asset transfers). It starts from the minimum fee and repeats `fee = max(minFee, feePerByte × encoded size)` for at most `FEE_ROUNDS` = 3 rounds (`AlgorandSend.kt:92`), then returns the last fee without measuring that fee's own size. The multiply cannot wrap (P1): `feePerByte` and `minFee` are bounded by `MAX_FEE` = 10^12 when the suggested parameters are read (`lumio/src/main/java/app/lumio/data/provider/algorand/AlgorandAlgod.kt:153-154, 285`), so the product stays far below 2^64 for a transaction of a few kilobytes. The fee path has no division.
- The fee settles in practice because the encoded fee widens only at 128, 256, 65536 and 2^32 (`chains/algorand/signer/src/main/kotlin/app/lensly/core/algorand/AlgoTxnEncoder.kt:68-71`), and each width change moves the signed size by a few bytes, a few percent of the transaction. No two width boundaries fall within one round's growth, so the fee returned is at least `feePerByte` times its own size. A one-off probe of 360,108 minimum-fee and per-byte combinations on master found no shortfall for payments. The probe is not kept in the repository, so this argument is the guarantee.
- The display is exact: the fee is converted to a `BigInteger` and shown with six decimal places by `DisplayValue.Amount` (`algoAmount` in `AlgorandReview.kt`, line 241). P2 holds because the display is exact.
- Algorand has no fee warning. `AlgorandWarning` (`chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandRequestReview.kt:13`) has close-to, unknown-asset, group and lease warnings only. There are no fee limits on Algorand, so P4 does not apply.

### Status

P1 and P2 hold by the code and no island decides them, so no Kani harness covers them. P3 is out of scope, as for every chain.

## Audit: EVM and Algorand Money Arithmetic

This audit checks P1, P2 and P4 for EVM and Algorand against master. EVM money is `BigInteger` throughout: the Max Fee is `gasLimit * maxFeePerGas` (`lumio/src/main/java/app/lumio/evm/EvmSend.kt:77`), the transaction's numeric fields are `BigInteger` (`chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/UnsignedTx.kt:21-29`), and Lensly's `Amounts.format` divides by the token's power of ten with `divideAndRemainder` and prints the remainder in full, without rounding (`chains/evm/signer/src/main/kotlin/app/lensly/core/registry/Amounts.kt:14`). The only EVM fee warning fires when a max fee or priority fee is more than `FAR_ABOVE` (`lumio/src/main/java/app/lumio/evm/EvmAdvanced.kt:25`) times the suggested fee (`EvmAdvanced.kt:71-76`). Algorand plans are `BigInteger` and the transaction amounts are `ULong`, and the plan checks `bitLength() < Long.SIZE_BITS` before it narrows the amount to `Long` (`lumio/src/main/java/app/lumio/send/algorand/AlgorandSend.kt:153`, `AsaSend.kt:73`, `AlgorandAssets.kt:83`). The one narrowing without that check, `amount.toLong()` in the fee template (`AlgorandSend.kt:264`, `AsaSend.kt:141`), is reached only from `AlgorandSendRoute.kt:207`, which passes an amount of 1. No transaction or fee amount uses `Double`; the USD price in `PriceQuote` is display only. The Algorand fee path has no division and no fee warning. P1 and P2 are covered by unit tests of the fee and amount rules (`AlgorandSendTest`, including `theFeeCoversTheSignedSizeAtTheFeePerByte`, and `AsaSendTest`) and by this audit; they are not proved. P4 applies to EVM only, as the sections above state.
