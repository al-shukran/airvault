# FS-658: Fee and Amount Arithmetic

## FS-658-BTC Bitcoin Fee Warnings

### Purpose

Before signing, the owner is warned when a Bitcoin fee rate or fee share is above their limits, and the warning is never wrong because of arithmetic overflow. It covers #658 properties 1 and 4 for Bitcoin.

### State

- The island is a pure, stateless, deterministic function: `fee::warnings(r, s, f, p, v) -> mask`.
- Inputs: `r` (rate limit, sat/vB, Int32), `s` (share limit, per cent, Int32), `f` (fee, sat, Int64), `p` (paid to others, sat, Int64) and `v` (estimated vsize, vB, Int64). All are treated as mathematical integers ℤ.
- Output: `mask`, a `u32`.
- The limits `r` and `s` are stored in Lensly's settings (`SettingsStore`). That storage is outside the island.

### Preconditions

- None: the function is total on Int32² × Int64³.

#### Guaranteed by Callers, Not Relied on by the Proof

- `r` ∈ [1, 10000] and `s` ∈ [1, 100], through `BtcFeeThresholds.of`.
- `0 ≤ f ≤ 21,000,000 × 10⁸` and `0 ≤ p ≤ 21,000,000 × 10⁸`. The bound is `MAX_MONEY`, enforced by `plusMoney` in `BtcSigner`. `f` is never negative, because `BtcSigner` refuses outputs above inputs.
- `v` is bounded by the transaction size.

### Postconditions

With WarnRate ⇔ `v > 0 ∧ f > r·v` and WarnShare ⇔ `p > 0 ∧ 100·f > s·p`:

- POST-1: bit 0 of `mask` ⇔ WarnRate.
- POST-2: bit 1 of `mask` ⇔ WarnShare.
- POST-3: `mask` ∈ {0, 1, 2, 3}.
- POST-4: the call returns, with no panic.

### Invariants

Each invariant holds for every input.

- INV-1: no intermediate value overflows.
- INV-2: a value exactly on a limit never warns. `f = r·v` gives no rate warning, and `100·f = s·p` gives no share warning.
- INV-3, monotone in the fee: if `f₁ ≤ f₂` (everything else equal), every bit set for `f₁` is set for `f₂`.
- INV-4, monotone in the limits: if `r₁ ≤ r₂` and `s₁ ≤ s₂`, every bit set for `(r₂, s₂)` is set for `(r₁, s₁)`. Status: proved (#1811), see Verification Method.

### Verification Criteria

- Every POST and INV except INV-4 has a Kani harness that reports VERIFIED over all inputs, with no `kani::assume` except the ordering premise of INV-3.
- A mutation (`>` to `>=` in either rule) makes at least one harness FAIL.
- pr-ok fails if any harness fails.

### Verification Method

- Kani bit-precise bounded model checking. The island has no loops, so the check is complete for every input, not sampled.
- Command: `cd islands && cargo kani`. CI: the pr-ok step `kani`, which runs when `islands/` changes.
- INV-4 is not checked by one harness over both limits. That harness calls `warnings` twice, so the solver must relate two 128-bit products with different factors, and it did not finish in over 30 minutes (#1811). Instead, two lemma harnesses each check one product, and a short deduction finishes the proof:
  - `rate_limit_product_monotone`: if `v > 0` and `r₁ ≤ r₂`, then `(r₂ − r₁)·v ≥ 0`.
  - `share_limit_product_monotone`: if `p > 0` and `s₁ ≤ s₂`, then `(s₂ − s₁)·p ≥ 0`.
  Each product is exact in i128. Here `|r|` and `|s|` are at most 2³¹, and `|v|` and `|p|` are at most 2⁶³, so every product has magnitude below 2⁹⁵ and none overflows (`never_panics_or_overflows` covers this for `warnings`). Over the integers, `r₂·v − r₁·v = (r₂ − r₁)·v ≥ 0`, so `r₁·v ≤ r₂·v`. If `f > r₂·v`, then `f > r₁·v`, so a rate warning under `(r₂, s₂)` is a rate warning under `(r₁, s₁)`. The share rule works the same way with `p`. If `v ≤ 0` or `p ≤ 0`, that rule does not warn at either limit. `mask_equals_spec_for_all_inputs` ties the bits of `warnings` to the rules for every input, so the argument holds for the shipped function.
- Supporting evidence, which is not proof: `BtcFeeThresholdsTest` (including the #1807 cases) and `BtcFeeWarningsDifferentialTest` (200,000 random inputs against BigInteger).

### Traceability

| Item | Harness | Code |
| :--- | :--- | :--- |
| POST-1, POST-2 | `mask_equals_spec_for_all_inputs` | `islands/src/fee.rs` |
| POST-3 | `only_defined_bits_are_set` | `islands/src/fee.rs` |
| POST-4, INV-1 | `never_panics_or_overflows` | `islands/src/fee.rs` |
| INV-2 | `on_limit_never_warns` | `islands/src/fee.rs` |
| INV-3 | `monotone_in_fee` | `islands/src/fee.rs` |
| INV-4 | `rate_limit_product_monotone`, `share_limit_product_monotone`, with `mask_equals_spec_for_all_inputs` | `islands/src/fee.rs` |

### Assumptions

- JNI passes the five values unchanged (`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`).
- Kotlin maps the bits to `BtcWarning` (tested, not proved). The mapping is in `chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BtcFeeThresholds.kt`.
- The fee is inputs minus outputs, and is only computed when every input amount is verified (`BtcSigner`).

### Trusted Base

The [shared trusted base](README.md#trusted-base-shared-by-every-proof) applies. This specification adds two entries of its own:

- the Kotlin mapping of bits to `BtcWarning` (tested, not proved);
- the displayed `Double` percentage, which Kotlin computes.

### Out of Scope

- #658 property 2 (rounding never favours the fee): the displayed percentage is a `Double`, and its rounding is open.
- #658 property 3 (fee never larger than the amount): as written it cannot be specified. Token fees and amounts are in different units, and the Bitcoin review warns rather than blocks. It awaits a decision on warn versus block.
- The fee arithmetic of the other chains.

### Status

Proved for POST-1 to POST-4 and INV-1 to INV-4. The `kani` step of the `ci` workflow reruns the proofs on every change to `islands/`: [ci workflow runs](https://github.com/al-shukran/airvault/actions/workflows/ci.yml).

Fixed by this proof: #1807 (`Long` overflow in the old Kotlin), with its two concrete inputs:

- rate 10,000 sat/vB, vsize 922,337,203,685,478 vB, fee 0: the old code raised a false rate warning;
- share 1 per cent, paid 1 sat, fee 92,233,720,368,547,759 sat, vsize 0: the old code missed a share warning.
