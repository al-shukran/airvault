# Accessibility

This page records accessibility decisions that have been reviewed and accepted. Check it before you file a
finding about screen readers. The test coverage of the Compose screens is in [testing/accessibility.md](testing/accessibility.md).

## Accepted, Do Not Re-Report

### TalkBack Reads the Confirm-Word Quiz, the Restore Suggestions and the Typed Prefix

TalkBack speaks three kinds of recovery-phrase text on purpose. All three are in Lensly. Lumio has none of these screens.

1. **Confirm-word quiz.** `MnemonicConfirmScreen` shows four word choices for each question (`MnemonicQuiz`). Each
   choice is a button, and TalkBack reads it. The position prompt and the "Wrong word" banner are read too.
2. **Restore word suggestions.** `RestoreEntryScreen` shows up to four BIP39 words that start with the letters typed so
   far (`Bip39Autocomplete`). TalkBack reads each suggestion.
3. **Typed prefix.** The word being typed, shown by `PrefixField` on the restore screen, is plain text, so TalkBack reads
   it. The "No word starts with these letters" message is read too.

**Why it is accepted.** A blind owner has to hear the four choices to answer the quiz, and has to hear the suggestions to
pick a restore word. If these words were hidden from accessibility, the owner could not finish the backup or the
restore. Hiding them would lock those owners out of their wallet. It would not make the phrase safer.

**Residual risk.** Someone who can hear the device can hear these words. So can an accessibility service that the owner
has enabled, because such a service reads the window tree and FLAG_SECURE does not stop it. Each quiz question offers
one correct word among four, and each suggestion list gives candidates for the letters typed so far. Screenshots and
screen recordings of these screens are blocked by FLAG_SECURE on release builds (`SecureWindow.kt`).

**What stays hidden.** The code hides the phrase itself in these places:

- Every recovery word on the display screen is hidden from accessibility. The node speaks `Word N of 24` instead
  (`MnemonicDisplayScreen`, `ShowSecretScreen`, through `hiddenFromAccessibility`).
- Every filled word slot on the restore screen is hidden the same way (`WordSlot`), and its hidden row spans the slot's content
  width whatever the word's length, so it does not reveal the letter count.
- The in-app keyboard's key preview and accent-alternates strip are hidden from accessibility and keep the keyboard's fixed
  bounds, so neither their characters nor which key is held is readable. They keep their look and sit over the held key in
  left-to-right and right-to-left layouts. The strip's cells stay in left-to-right order in both layouts, so the highlighted
  accent matches the finger or the Left/Right arrow keys.
- No screen in the wallet flow merges the phrase into one spoken node. Nothing there uses `mergeDescendants`, so the
  phrase is never read as a block.

**Do not re-report.** Do not file a finding that TalkBack speaks quiz choices or restore suggestions. Do not propose
hiding them. A change to the quiz or the restore screen must keep these words speakable. It must also keep the words
hidden on the display and restore slot screens.

## Viewfinder Actions

With a screen reader or Switch Access, the camera viewfinder has the action Camera options, which does the same as the Hidden Entry Gesture.
