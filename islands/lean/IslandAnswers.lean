/-!
# FS-660: the Kotlin mapping of the step and router answers

The step check and the router ledger answer Kotlin with a 32-bit number through JNI (`islands/src/jni.rs`, whose Kani proofs show the
exports return the island's answer with the same bits). Kotlin reads each answer only through one function of `Islands.kt`
(`core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt`): `StepsVerdict.of` and `RouterReport.of`. The JNI methods are
private to `Islands`, so no other Kotlin code sees the number (COMPILED). This file proves that the two functions read the island's
answers by the island's own constants:

- `refused_when_the_island_refuses`: an answer with OVERFLOW or MALFORMED, as `islands/src/router.rs` defines them, is `Refused`, and
  so is an answer with any bit the island's PRESENT, KNOWN_AT_LEAST and LEFTOVER do not name (`refused_when_a_bit_is_unknown`).
- `read_reads_the_island_bits`: a `Read` report holds exactly the island's PRESENT, KNOWN_AT_LEAST and LEFTOVER bits.
- `shown_iff_zero`: the steps are `Shown` exactly when the island answers 0, which `steps::check` answers exactly when every condition
  of FS-660 POST-1 to POST-4 holds (Kani, `zero_exactly_when_every_condition_holds`).

A Kotlin `Int` has the bits of the `u32` the island answers (`as i32` keeps them), so the transcription uses `UInt32`: Kotlin's `and`,
`or` and `inv()` are `&&&`, `|||` and `~~~` on the same bits, and `!= 0` and `== 0` compare the same bits with zero. The last command
of this file reads the Rust and Kotlin files and fails if they no longer contain the transcribed lines verbatim.

Check, from `islands/`: `lean lean/IslandAnswers.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## The island's constants, as `islands/src/router.rs` defines them -/

def rustPRESENT : UInt32 := 1
def rustKNOWN_AT_LEAST : UInt32 := 2
def rustLEFTOVER : UInt32 := 4
def rustOVERFLOW : UInt32 := 8
def rustMALFORMED : UInt32 := 16

/-! ## The Kotlin mapping, as `Islands.kt` writes it -/

def PRESENT : UInt32 := 1
def KNOWN_AT_LEAST : UInt32 := 2
def LEFTOVER : UInt32 := 4

/-- `RouterReport` of `Islands.kt`. -/
inductive RouterReport where
  | refused (bits : UInt32)
  | read (present knownAtLeast leftover : Bool)

/-- `RouterReport.of`. -/
def routerReportOf (bits : UInt32) : RouterReport :=
  if (bits &&& ~~~(PRESENT ||| KNOWN_AT_LEAST ||| LEFTOVER)) != 0 then
    .refused bits
  else
    .read ((bits &&& PRESENT) != 0) ((bits &&& KNOWN_AT_LEAST) != 0) ((bits &&& LEFTOVER) != 0)

/-- `StepsVerdict` of `Islands.kt`. -/
inductive StepsVerdict where
  | shown
  | refused (reasons : UInt32)

/-- `StepsVerdict.of`. -/
def stepsVerdictOf (answer : UInt32) : StepsVerdict := if answer == 0 then .shown else .refused answer

/-! ## The proofs -/

/-- An answer whose bits outside the island's PRESENT, KNOWN_AT_LEAST and LEFTOVER are not all zero is refused. -/
theorem refused_when_a_bit_is_unknown (bits : UInt32)
    (h : (bits &&& ~~~(rustPRESENT ||| rustKNOWN_AT_LEAST ||| rustLEFTOVER)) ≠ 0) : routerReportOf bits = .refused bits := by
  unfold routerReportOf
  have h' : (bits &&& ~~~(PRESENT ||| KNOWN_AT_LEAST ||| LEFTOVER)) ≠ 0 := h
  simp [h']

/-- An answer with the island's OVERFLOW or MALFORMED bit is refused. -/
theorem refused_when_the_island_refuses (bits : UInt32) (h : (bits &&& (rustOVERFLOW ||| rustMALFORMED)) ≠ 0) :
    routerReportOf bits = .refused bits := by
  apply refused_when_a_bit_is_unknown
  intro hz
  have outside : (~~~(rustPRESENT ||| rustKNOWN_AT_LEAST ||| rustLEFTOVER) &&& (rustOVERFLOW ||| rustMALFORMED))
      = rustOVERFLOW ||| rustMALFORMED := by decide
  apply h
  rw [← outside, ← UInt32.and_assoc, hz]
  decide

/-- A report Kotlin reads holds exactly the island's PRESENT, KNOWN_AT_LEAST and LEFTOVER bits. -/
theorem read_reads_the_island_bits (bits : UInt32) (present knownAtLeast leftover : Bool)
    (h : routerReportOf bits = .read present knownAtLeast leftover) :
    present = ((bits &&& rustPRESENT) != 0) ∧ knownAtLeast = ((bits &&& rustKNOWN_AT_LEAST) != 0) ∧
      leftover = ((bits &&& rustLEFTOVER) != 0) := by
  unfold routerReportOf at h
  split at h
  · cases h
  · cases h
    exact ⟨rfl, rfl, rfl⟩

/-- The steps are shown exactly when the island answers 0. -/
theorem shown_iff_zero (answer : UInt32) : stepsVerdictOf answer = .shown ↔ answer = 0 := by
  unfold stepsVerdictOf
  by_cases h : answer = 0 <;> simp [h]

/-! ## The pins -/

/-- The Rust and Kotlin lines transcribed above, verbatim. -/
def transcribed : List (String × String) := [
  ("src/router.rs", "pub const PRESENT: u32 = 1;"),
  ("src/router.rs", "pub const KNOWN_AT_LEAST: u32 = 2;"),
  ("src/router.rs", "pub const LEFTOVER: u32 = 4;"),
  ("src/router.rs", "pub const OVERFLOW: u32 = 8;"),
  ("src/router.rs", "pub const MALFORMED: u32 = 16;"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        const val PRESENT = 1
"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        const val KNOWN_AT_LEAST = 2
"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        const val LEFTOVER = 4
"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        internal fun of(bits: Int): RouterReport = if ((bits and (PRESENT or KNOWN_AT_LEAST or LEFTOVER).inv()) != 0) {
            Refused(bits)
        } else {
            Read(present = (bits and PRESENT) != 0, knownAtLeast = (bits and KNOWN_AT_LEAST) != 0, leftover = (bits and LEFTOVER) != 0)
        }
"),
  ("../core/islands/src/main/kotlin/app/airvault/core/islands/Islands.kt", "        internal fun of(answer: Int): StepsVerdict = if (answer == 0) Shown else Refused(answer)
")]

/- Fails the check when a file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, text) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn text).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/IslandAnswers.lean proves:\n{text}"
