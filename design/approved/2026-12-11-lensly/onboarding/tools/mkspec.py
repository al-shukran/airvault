#!/usr/bin/env python3
"""python3 -I mkspec.py -> ../spec.md. Prose is here; tokens, roles, signatures and measures are read from the code and the renders."""
import json, re, sys, html
from pathlib import Path
ROOT = Path(__file__).resolve().parents[5]  # repository root
FOUNDATION = Path(__file__).resolve().parents[2] / 'foundation'
HERE = Path(__file__).resolve().parent; W = HERE.parent
REPO = ROOT
FND = W.parent / '2026-12-11-lensly-foundation'
src = (HERE/'gen.py').read_text().replace("\nif __name__ == '__main__': main()", '')
G = {'__file__': str(HERE/'gen.py'), '__name__': 'spec'}; exec(compile(src, 'gen', 'exec'), G)
PAL, TYPE = G['F']['PAL'], G['F']['TYPE']
M = json.loads(re.sub(r'\bNaN\b', 'null', (HERE/'measures.json').read_text()))
strip = lambda s: s.replace('|', '/')

def find(rel, name):
    for root in ('app/src/main/java', 'shared/src/main/java', 'vault-gate/src/main/java'):
        for p in (REPO/root).rglob(rel):
            lines = p.read_text().splitlines()
            for i, l in enumerate(lines):
                if re.match(r'(internal |private )?fun ' + name + r'\b', l):
                    return p.relative_to(REPO), i + 1, lines
    raise SystemExit('not found ' + rel + ' ' + name)

def signature(rel, name):
    p, n, lines = find(rel, name); out = ''; depth = 0
    for l in lines[n-1:]:
        out += ' ' + l.strip()
        depth += l.count('(') - l.count(')')
        if depth <= 0 and '(' in out: break
    out = re.sub(r'\s+', ' ', out).strip().rstrip('{').strip()
    out = out.replace('( ', '(').replace(', )', ')').replace(',)', ')')
    return f'{p.name}:{n}', re.sub(r'^(internal |private )?fun ', '', out)

# state -> (title, file, composable)
SRC = [
 (r'create_password', 'Create App Password', 'CreatePasswordScreen.kt', 'CreatePasswordScreen'),
 (r'confirm_password', 'Repeat Password', 'ConfirmPasswordScreen.kt', 'ConfirmPasswordScreen'),
 (r'unlock', 'Unlock', 'UnlockScreen.kt', 'UnlockScreen'),
 (r'unavailable', 'Not Available', 'UnavailableScreen.kt', 'UnavailableScreen'),
 (r'app_unreadable', 'Unreadable App', 'AppUnreadableScreen.kt', 'AppUnreadableScreen'),
 (r'wallet_detail_unreadable', 'Wallet With an Unreadable App', 'WalletDetailScreen.kt', 'WalletDetailScreen'),
 (r'wallets_unreadable', 'Wallets With an Unreadable App', 'WalletsScreen.kt', 'WalletsScreen'),
 (r'home_', 'Home Without Signatures or Wallets', 'WalletHomeScreen.kt', 'WalletHomeScreen'),
 (r'wallet_start', 'New Wallet', 'WalletStartScreen.kt', 'WalletStartScreen'),
 (r'ceremony_choice', 'Seed Ceremony', 'CeremonyChoiceScreen.kt', 'CeremonyChoiceScreen'),
 (r'dice_|coin_', 'Dice and Coin Entry', 'DiceEntryScreen.kt', 'DiceEntryScreen'),
 (r'skip_warning', 'Skip the Ceremony', 'SkipWarningScreen.kt', 'SkipWarningScreen'),
 (r'ceremony_result', 'Ceremony Result', 'CeremonyResultScreen.kt', 'CeremonyResultScreen'),
 (r'mnemonic_confirm', 'Check Words', 'MnemonicConfirmScreen.kt', 'MnemonicConfirmScreen'),
 (r'restore_', 'Restore Wallet', 'RestoreEntryScreen.kt', 'RestoreEntryScreen'),
 (r'passphrase_backup', 'Passphrase Backup', 'PassphraseBackupScreen.kt', 'PassphraseBackupScreen'),
 (r'passphrase_', 'Passphrase', 'PassphraseScreen.kt', 'PassphraseScreen'),
 (r'wallet_name', 'Name Wallet', 'WalletNameScreen.kt', 'WalletNameScreen'),
 (r'key_entry', 'Private Key Entry', 'KeyEntryScreen.kt', 'KeyEntryScreen'),
 (r'key_address', 'Key Address', 'KeyEntryScreen.kt', 'KeyAddressScreen'),
 (r'key_backup', 'Key Backup', 'KeyBackupScreen.kt', 'KeyBackupScreen'),
 (r'registry_import', 'Registry Import', 'RegistryImportScreen.kt', 'RegistryImportScreen'),
]
def meta(state):
    for pat, title, f, fn in SRC:
        if re.match(pat, state): p, n, _ = find(f, fn); return title, f'{p.name}:{n}', str(p)
    raise SystemExit('no source for ' + state)

def table(head, rows):
    return '\n'.join(['| ' + ' | '.join(head) + ' |', '|' + '---|' * len(head)] + ['| ' + ' | '.join(strip(str(c)) for c in r) + ' |' for r in rows])

S = []
S.append('''# Lensly Cover, Gate and Onboarding

Area design on top of the approved foundation `../2026-12-11-lensly-foundation/spec.md`. Rendered from origin/master fe7e4f7dd. Looks only: no behaviour, default, step, refusal or keyboard change. Nothing in the repo changed.

Frames: `png/<state>-<variant>.png`, today `png/before-<state>-<variant>.png`. Variants: `d` day and `n` night at 411.43 x 914.29 dp (1.75 px/dp); `s` day and `sn` night at 360 x 800 dp, font scale 2.0 (2 px/dp). Every frame adds a 40 dp status bar above the app content. `-end` frames are scrolled to the end.

## Scope

| audit row | screen | drawn here |
|---|---|---|''')
rows = []
byid = {}
for st, (sid, _, _) in G['STATES'].items(): byid.setdefault(sid, []).append(st)
NOTE = {
 'CAM-1': 'not restyled: the camera cover keeps CoverTheme (foundation 6.3, proposal C1)', 'CAM-2': 'not restyled (as CAM-1)', 'CAM-3': 'not restyled (as CAM-1)', 'CAM-4': 'not restyled (as CAM-1)', 'CAM-5': 'not restyled (as CAM-1)',
 'CAM-6': 'grid not restyled (proposal C3). Its password gate (GalleryGate.kt:179) is the Unlock page, drawn under GATE-3', 'CAM-7': 'no visible screen',
 'GATE-5': 'no screen exists: after an erase the app shows the camera cover. Nothing added', 'ONB-8': 'drawn by the foundation (onb8); it has no other state'}
order = [f'CAM-{i}' for i in range(1, 8)] + [f'GATE-{i}' for i in range(1, 8)] + [f'ONB-{i}' for i in range(1, 19)]
for sid in order:
    rows.append(f'| {sid} | ' + (meta(byid[sid][0])[0] if sid in byid else '-') + ' | ' + (', '.join(byid[sid]) if sid in byid else NOTE.get(sid, 'MISSING')) + ' |')
S.append('\n'.join(rows))
S.append('\nStates already drawn by the foundation and not repeated: GATE-1 g1, g1err, g1mis; GATE-3 g3, g3busy, g3warn; ONB-1 h1empty (no wallets, day), h1backup.')

S.append('''
## Decisions
- Decision (2026-12-11): New Wallet keeps one emphasised choice (Create) and two hairline rows.
- Decision (2026-12-11): the Not Available pages are dark, like the password pages. This matches today: all four routes sit outside the vault theme (HiddenArea.kt:147-160, WalletRoutes.kt:139).
''')

S.append('\n## 1. Colour Tokens\nSame as foundation section 1. No new colour.\n')
S.append(table(['token', 'day', 'night'], [[k, PAL['light'][k], PAL['dark'][k]] for k in PAL['light']]))
S.append('\n## 2. Type Roles\nSame as foundation section 2. Fonts: Archivo variable (H width 114, B width 92), JetBrains Mono variable (M). No new role.\n')
S.append(table(['role', 'family', 'weight', 'size sp', 'line sp', 'tracking em'], [[k, *v] for k, v in TYPE.items()]))
S.append('''
## 3. Spacing, Shapes, Surfaces
Foundation section 3. Gutter 20 dp. Radii: capsule full, note, field, panel and entry tile 16 dp, key 10 dp, checkbox 6 dp. Rows are separated by a 1 dp hairline (`line`), not cards. Panels (commitment, hashes, key hex, entry tiles) fill `raised`.

## 4. Components''')
comp = [
 ('Top bar', 'DetailTopBar.kt', 'DetailTopBar', 'foundation Top bar'),
 ('Home top bar', 'HomeTopBar.kt', 'HomeTopBar', 'foundation Top bar'),
 ('Primary capsule', 'PillButton.kt', 'PillButton', 'foundation Primary capsule: ink fill, 52 dp minimum; disabled raised with ink2'),
 ('Warning and error note', 'InlineBanner.kt', 'InlineBanner', 'foundation washes: spark for warnings, rose for errors; radius 16, padding 12 and 14'),
 ('Page headline (foundation gap)', 'ScreenHeadline.kt', 'ScreenHeadline', 'titleXL in title case; no all capitals'),
 ('Step segments (foundation gap)', 'PasswordStep.kt', 'StepSegments', '3 dp bars, 8 dp gaps (4 dp for 24 restore words), done ink, rest line'),
 ('Wallet choice (foundation gap)', 'WalletStartScreen.kt', 'ChoiceRow', 'emphasised: pri fill, onpri text, radius 16; others hairline rows with arrow'),
 ('Prefix field', 'RestoreEntryScreen.kt', 'PrefixField', 'foundation text field (kit_textfield): 52 dp minimum, radius 16; 2 dp ink while typing, rose when no word matches; 1 dp line once complete'),
 ('Suggestion row (foundation gap)', 'RestoreEntryScreen.kt', 'SuggestionRow', 'raised capsules; keeps its 56 dp slot when empty; two columns from font scale 1.5'),
 ('Word slot (foundation gap)', 'RestoreEntryScreen.kt', 'WordSlot', 'filled: raised capsule, number ink2, word lowercase rowValue; current: 2 dp ink border; empty: 1 dp line; one column from scale 1.5'),
 ('Name field', 'WalletNameScreen.kt', 'NameField', 'foundation text field (kit_textfield): 2 dp ink border, spark when the name is full'),
 ('Password field', 'PasswordField.kt', 'PasswordField', 'foundation text field, password variant (kit_textfield dots_n): 56 dp box, 2 dp ink border; no dot past the last slot'),
 ('Status line', 'PasswordField.kt', 'GateStatusLine', 'label role; busy shows progress dots in spark'),
 ('Address', 'AddressText.kt', 'AddressText', 'foundation: 13.5/20 mono, 0x, groups of 4'),
 ('Keyboard', 'SecureKeyboard.kt', 'SecureKeyboard', 'colours only'),
 ('Hex keyboard', 'SecureKeyboard.kt', 'SecureHexKeyboard', 'colours only: keys raised, backspace spark, done pri; same key faces and touch areas'),
]
crows = []
for label, f, fn, change in comp:
    at, sig = signature(f, fn); crows.append([label, f'`{at}`', f'`{sig}`', change])
for label, at, sig, change in [
  ('Dice and coin pad, last-five row, counters (foundation gap)', *signature('DiceEntryScreen.kt', 'EntryPad'), 'tiles raised, radius 16, same boxes as today; newest of last five 2 dp sparkt border; counters titleXL mono'),
  ('Word grid', *signature('MnemonicDisplayScreen.kt', 'WordGrid'), 'foundation onb8')]:
    crows.append([label, f'`{at}`', f'`{sig}`', change])
crows += [['Check row', 'in PassphraseBackupScreen.kt, KeyBackupScreen.kt', 'inline Row with Checkbox, unchanged', 'foundation checkbox (kit_checkbox): 20 dp box, 5 dp corners, in a 48 dp row; on: pri fill, onpri check'],
          ['Value panel (foundation gap)', 'in CeremonyChoice, CeremonyResult, KeyBackup', 'inline, unchanged', 'raised fill, radius 16, eyebrow label, rowValue groups that wrap whole']]
S.append(table(['component', 'code today', 'signature (unchanged)', 'look'], crows))
S.append('''
States: pressed scales to 0.98 (ClearAirMotion.PRESS_SCALE); focus is Compose's; disabled capsule as above; disabled keys keep alpha 0.4.

## 5. Motion
Foundation section 5. No new animation or haptic. Dice and coin shuffle, progress dots and screen transitions keep today's timing; reduced motion as today.

## 6. Platform Mapping (Android, Compose)
Foundation section 6. In addition:
1. Password pages: `LenslyClearTheme(forceDark = true)`, also for UnlockScreen inside GalleryGate (HiddenBackdrop). Camera, gallery grid and their dialogs keep CoverTheme.
2. UnavailableScreen is dark on all four routes, as today.
3. Keyboards keep today's text styles (foundation 6.3).

## 7. Accessibility and Usability
Foundation section 7. In addition:
- TalkBack labels, order, headings and live regions of every screen are today's.
- At 360 dp and scale 2.0: the top bar title wraps (today it is cut); restore words take one column and suggestions two (today both are cut to "ABAN"); content scrolls, bottom buttons and keyboard stay on screen.
- Warnings and refusals keep icon and words; colour is never the only cue.

## 8. Screens, Top to Bottom
Day frame (`d`). All numbers in dp, measured from the render. `gap` is the space above the element (to the lowest element that ends above it). Repeated parts (keys, word slots, tiles) are listed once with a count.
''')
SKIP = {'statusbar'}
def rows_of(name):
    els = M[name]['els']; out = []; seen = {}
    for el in els:
        m = el['m']
        if m in SKIP: continue
        if m in seen: seen[m][1] += 1; continue
        seen[m] = [el, 1]; out.append(m)
    res = []
    for m in out:
        el, n = seen[m]
        above = [a['y'] + a['h'] for a in els if a['m'] != 'statusbar' and a['y'] + a['h'] <= el['y'] + .1]
        gapv = el['y'] - max(above) if above else el['y'] - 40
        text = re.sub(r'\s+', ' ', el.get('t') or '')[:44]
        res.append([m, n, round(el['x'], 1), round(el['y'], 1), round(el['w'], 1), round(el['h'], 1), round(gapv, 1), text])
    return res
for st, (sid, _, force) in G['STATES'].items():
    title, at, path = meta(st)
    where = f'{path}:{at.split(chr(58))[1]}'
    S.append(f'\n### {sid} {title}: {st}\n`{where}`' + (', always dark' if force == 'dark' else '') + '\n')
    S.append(table(['element', 'count', 'x', 'y', 'w', 'h', 'gap', 'text'], rows_of(st + '-d')))

S.append('''
## 9. What Changes
- Colours, fonts and shapes: Clear Air tokens; gate and vault headlines leave all capitals; sentence case labels become the roles in section 2.
- Primary buttons: amber capsules become ink capsules (cream at night). The cover-red Close becomes the gate capsule; the red backspace key becomes amber.
- Password fields: the underline becomes a 56 dp bordered field.
- Title case (design rule): "Create or Restore Your First Wallet", "I Compared Them", "Device-Generated" (today sentence case). The empty home keeps its two even lines.
- Ceremony checksum word and restore words show lowercase (foundation D4; today "RIVER", "AB_").
- New Wallet: Restore and Import Private Key lose their white cards.
- Long wallet names and top bar titles wrap instead of ending in "...".
- At font scale 1.5 and over: restore words in one column, suggestions in two.
- No new sentence, screen, step, warning or setting.

## 10. Measures Checked Against the Renders
`tools/spec_check.py` renders every frame again and compares every row of section 8, the tokens of section 1, the roles of section 2, every key with the keyboard code, the status bar, the named state in view, sideways overflow, and today's strings.

## 11. Shared with Lumio, and Distinct
| item | shared | distinct in Lensly | reason |
|---|---|---|---|
| Palette, fonts, type scale, radii, capsule, hairline rows | yes | | one family |
| Password page | field, capsule and note shapes | always dark, no logo, no app name | the camera hides the vault; nothing on the gate names it |
| Keyboard | | in-app secure and hex keyboards | no system keyboard sees a secret |
| Recovery words, dice, coins, private key | | only Lensly | only the vault makes and holds secrets |
| Camera cover | | not Clear Air | it must look like a stock camera |

## 12. Ideas Not Adopted
- Proposal C1 to C4: a restyled gallery grid and a 180 ms fade after the gesture.
- G1: both password fields on one page, strength in words, "At least 10 characters" (the app needs 12).
- G2 and G3: "Welcome Back", an Unlock button, a wrong-password message, a countdown and a tries-left line before the third try from the end. Today a wrong or refused try clears the field with no message.
- G4: an "erased its vault" page with Start Again. Today the app shows the camera.
- O1 and O2: "Your Vault Is Empty", radio rows with Continue.
- O3 to O6: radio rows for dice or coins, six large tiles without a keypad, 256 coin flips, a checkbox on skipping.
- O7: "Your Randomness Is Mixed In" with a check mark, a verdict the app does not give.
- O8 and O9: hold-to-show words in three columns, radio choices in the word check.
- O10 and O11: one field per word, a passphrase switch row.

## 13. Rule Conflicts Resolved
1. Title case rule against today's labels: title case for titles, headings and buttons.
2. "Draw the keyboard as today" against "no clipped text" at large font: keys unchanged, the content above scrolls (foundation D3).
3. "No clipped text" against today's top bar ellipsis: titles wrap.
4. "Real official logo" against the installed-result list, where Linea shows its letter L although `chain_linea.xml` is bundled: kept as today (looks only), reported as a finding.

## 14. Foundation Gaps
The foundation has no component for: page headline, step segments, wallet choice, suggestion row, word slot, dice and coin pad, value panel, hex keyboard. All are in section 4. Text fields and the check row now come from the foundation (`kit_textfield`, `kit_checkbox`); `kit_textfield` has no border colour for a full name, so this folder sets it. The hex row insets are only in this folder's `tools/gen.py`.

## 15. Known Gaps
- Not drawn: gallery grid, photo viewer, delete dialog and video error (CAM, not restyled, no screenshot); key press previews, pressed and focused states.
- Not tested: TalkBack, right-to-left, a real phone.
- Today's committed golden of the completed and invalid-checksum restore screens still shows the keyboard: it is captured before the keyboard slides away. The `before` frames here are renders after it has gone, which is what the code does (RestoreEntryScreen.kt:98).
- The frames scale text linearly; Android 14 and later scale large headings less, so a phone shows less wrapping than the `s` frames.
- Not drawn: the backup-allowed refusal under "Not Available" (a release build cannot show it).
- Wallet avatars and logos are the app's own vectors and swatches (tools/centring.py), not cuts from screenshots.
''')
(W/'spec.md').write_text('\n'.join(S) + '\n')
print('spec.md', len((W/'spec.md').read_text().splitlines()), 'lines')
