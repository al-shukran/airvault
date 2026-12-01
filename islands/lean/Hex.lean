/-!
# FS-656-P2: the hex text of a review row

`hexText` (`core/model/.../Review.kt`) writes bytes as lowercase hex, two digits a byte. `DisplayValue.Bytes` shows bytes that way, and so
does `toHex()` of `app.lensly.core.wallet`, which calls `hexText`. `hex32Upper` writes a 32-bit number as eight upper-case digits, for the
sequence of a Bitcoin input. This file proves that a reader who reads the text the hex way gets back exactly the bytes (`read_hexText`) or
the number (`read_hex32Upper`), so two different values never show the same text (`hexText_injective`, `hex32Upper_injective`).

The reader reads each digit by its value (`0`-`9`, `a`-`f`, `A`-`F`) and never looks at the writer's table, so a wrong character in a
table is a digit that reads as another value, and the proofs fail.

The Kotlin is transcribed below over lists of characters and naturals. For a byte of unsigned value `b < 256`, the high digit
`(b shr 4) and 15` is `b / 16 % 16` and the low digit `b and 15` is `b % 16`; a JVM byte has the same bits 0 to 7 as its unsigned value.
`HEX[n]` is the `n`-th character of the table. The last command of this file reads the Kotlin file and fails if it no longer contains the
transcribed lines verbatim.

Check, from `islands/`: `lean lean/Hex.lean`. Core Lean 4 only (`scripts/ci/run-step.sh` pins the release); no Mathlib.
-/

set_option warningAsError true

/-! ## Digits -/

/-- `HEX` of `Review.kt`: the digit of each value from 0 to 15. -/
def hexTable : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']

/-- `HEX_UPPER` of `Review.kt`: the capital digit of each value from 0 to 15. -/
def hexTableUpper : List Char := ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F']

theorem hexTable_spells : hexTable = "0123456789abcdef".toList := rfl

theorem hexTableUpper_spells : hexTableUpper = "0123456789ABCDEF".toList := rfl

/-- `HEX[n]` for `n < 16`. -/
def hexDigit (n : Nat) : Char := hexTable.getD n '0'

/-- `HEX_UPPER[n]` for `n < 16`. -/
def hexDigitUpper (n : Nat) : Char := hexTableUpper.getD n '0'

/-- The value a reader reads from one hex digit, `0`-`9`, `a`-`f` or `A`-`F`; none for any other character. -/
def digitVal (c : Char) : Option Nat :=
  if 48 ≤ c.toNat ∧ c.toNat ≤ 57 then some (c.toNat - 48)
  else if 97 ≤ c.toNat ∧ c.toNat ≤ 102 then some (c.toNat - 87)
  else if 65 ≤ c.toNat ∧ c.toNat ≤ 70 then some (c.toNat - 55)
  else none

theorem digitVal_hexDigit : ∀ n, n < 16 → digitVal (hexDigit n) = some n := by decide

theorem digitVal_hexDigitUpper : ∀ n, n < 16 → digitVal (hexDigitUpper n) = some n := by decide

/-! ## The text of bytes -/

/-- The two digits `hexText` writes for a byte `b < 256`: the high digit, then the low one. -/
def byteHex (b : Nat) : List Char := [hexDigit (b / 16 % 16), hexDigit (b % 16)]

/-- `hexText(bytes)`: the two digits of each byte, the first byte first. -/
def hexText : List Nat → List Char
  | [] => []
  | b :: bs => byteHex b ++ hexText bs

/-! ## How a reader reads it -/

/-- The bytes a reader reads from hex text: two digits a byte, the high digit first. None when a character is not a digit or the count is odd. -/
def readHex : List Char → Option (List Nat)
  | [] => some []
  | [_] => none
  | h :: l :: rest => do
    let hi ← digitVal h
    let lo ← digitVal l
    let bs ← readHex rest
    return (hi * 16 + lo) :: bs

theorem readHex_pair (hi lo : Nat) (hhi : hi < 16) (hlo : lo < 16) (rest : List Char) :
    readHex (hexDigit hi :: hexDigit lo :: rest) = (readHex rest).map (fun bs => (hi * 16 + lo) :: bs) := by
  rw [readHex, digitVal_hexDigit hi hhi, digitVal_hexDigit lo hlo]
  cases readHex rest <;> rfl

/-- What the review shows is what is signed: reading the hex text of any bytes gives back those bytes. -/
theorem read_hexText (bs : List Nat) (h : ∀ b ∈ bs, b < 256) : readHex (hexText bs) = some bs := by
  induction bs with
  | nil => rfl
  | cons b rest ih =>
    have hb : b < 256 := h b (by simp)
    have hrest : readHex (hexText rest) = some rest := ih fun c hc => h c (by simp [hc])
    have hsum : b / 16 % 16 * 16 + b % 16 = b := by omega
    show readHex (hexDigit (b / 16 % 16) :: hexDigit (b % 16) :: hexText rest) = some (b :: rest)
    rw [readHex_pair (b / 16 % 16) (b % 16) (by omega) (by omega) (hexText rest), hrest, hsum]
    rfl

/-- Two different lists of bytes never show the same hex text. -/
theorem hexText_injective (bs cs : List Nat) (hb : ∀ b ∈ bs, b < 256) (hc : ∀ c ∈ cs, c < 256)
    (h : hexText bs = hexText cs) : bs = cs := by
  have h1 := read_hexText bs hb
  have h2 := read_hexText cs hc
  rw [h] at h1
  exact Option.some.inj (h1.symm.trans h2)

/-! ## A 32-bit number -/

/-- The eight digits of `hex32Upper`, the most significant first: digit `i` is `value / 16^i % 16`. -/
def hexNibbles (v : Nat) : List Nat :=
  [v / 268435456 % 16, v / 16777216 % 16, v / 1048576 % 16, v / 65536 % 16, v / 4096 % 16, v / 256 % 16, v / 16 % 16, v % 16]

/-- The capital digits `hex32Upper` writes for `v`, from `HEX_UPPER[(value shr (28 - 4 * digit)) and 15]`. -/
def hex32Digits (v : Nat) : List Char := (hexNibbles v).map hexDigitUpper

/-- A reader's number from hex digits, the most significant first, folded in from `acc`. -/
def readNumber (acc : Nat) : List Char → Option Nat
  | [] => some acc
  | c :: cs => do
    let d ← digitVal c
    readNumber (acc * 16 + d) cs

theorem readNumber_map (acc : Nat) (ds : List Nat) (h : ∀ d ∈ ds, d < 16) :
    readNumber acc (ds.map hexDigitUpper) = some (ds.foldl (fun a d => a * 16 + d) acc) := by
  induction ds generalizing acc with
  | nil => rfl
  | cons d rest ih =>
    have hd : digitVal (hexDigitUpper d) = some d := digitVal_hexDigitUpper d (h d (by simp))
    have hr := ih (acc * 16 + d) fun e he => h e (by simp [he])
    simp only [List.map_cons, readNumber, hd, List.foldl_cons]
    exact hr

/-- What the review shows is what is signed: the eight digits of a 32-bit number read back to that number. -/
theorem read_hex32Upper (v : Nat) (hv : v < 4294967296) : readNumber 0 (hex32Digits v) = some v := by
  have hlt : ∀ d ∈ hexNibbles v, d < 16 := by
    intro d hd
    simp [hexNibbles] at hd
    omega
  unfold hex32Digits
  rw [readNumber_map 0 (hexNibbles v) hlt]
  congr 1
  unfold hexNibbles
  simp only [List.foldl_cons, List.foldl_nil]
  omega

/-- Two different 32-bit numbers never show the same text. -/
theorem hex32Upper_injective (v w : Nat) (hv : v < 4294967296) (hw : w < 4294967296)
    (h : hex32Digits v = hex32Digits w) : v = w := by
  have h1 := read_hex32Upper v hv
  have h2 := read_hex32Upper w hw
  rw [h] at h1
  exact Option.some.inj (h1.symm.trans h2)

/-! ## The Kotlin the definitions above transcribe -/

/-- Each file, and the lines of it that a definition above transcribes. -/
def transcribed : List (String × String) := [
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "private const val HEX = \"0123456789abcdef\"
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "private const val HEX_UPPER = \"0123456789ABCDEF\"
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "fun hexText(bytes: ByteArray): String {
    val text = CharArray(2 * bytes.size)
    for ((index, byte) in bytes.withIndex()) {
        val b = byte.toInt()
        text[2 * index] = HEX[(b shr 4) and 15]
        text[2 * index + 1] = HEX[b and 15]
    }
    return String(text)
}
"),
  ("../core/model/src/main/kotlin/app/airvault/core/model/Review.kt", "fun hex32Upper(value: Long): String {
    require(value in 0..0xFFFFFFFFL) { \"value is not a 32-bit number\" }
    val text = CharArray(8)
    for (digit in 0 until 8) {
        text[digit] = HEX_UPPER[((value shr (28 - 4 * digit)) and 15L).toInt()]
    }
    return String(text)
}
")]

/- Fails the check when the Kotlin file no longer contains, verbatim, the lines proved above: a change to any of them must change its
transcription here, and then its proof must still go through. -/
#eval show IO Unit from do
  for (file, kotlin) in transcribed do
    let source ← IO.FS.readFile file
    unless (source.splitOn kotlin).length > 1 do
      throw <| IO.userError s!"{file} no longer contains these lines, which lean/Hex.lean proves:\n{kotlin}"
