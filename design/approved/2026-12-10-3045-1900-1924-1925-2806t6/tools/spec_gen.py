#!/usr/bin/env python3
"""Writes <item>/spec.md: hand-written screen list, rules and copy, plus token and size tables taken from the kit and the fresh manifest.
Run after gen.py: python3 -I tools/spec_gen.py"""
import json, pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from kit2 import ROLES, PAL
import lensly_kit as LK
LK.LPAL["light"]["negative"] = "#BC2637"; LK.LPAL["dark"]["negative"] = "#FF6B7A"
ROLES.update({"amountL": (38, 44, -0.05, "mono", 300), "L_rowTitle": (18, 24, -0.01, "head", 600), "L_small": (12, 16, 0, "body", 400), "L_section": (16, 22, 0, "body", 500)})
FAM = {"head": "Archivo wdth 114", "body": "Archivo wdth 92", "mono": "JetBrains Mono"}

def roles_table(names):
    r = ["| Role | Font | Size/line (sp at 100%) | Tracking (em) | Weight |", "|---|---|---|---|---|"]
    for n in names:
        s, l, t, f, w = ROLES[n]
        r.append(f"| {n} | {FAM[f]} | {s}/{l} | {t} | {w} |")
    return "\n".join(r)
def colours_table(pal, names):
    r = ["| Token | Day | Night |", "|---|---|---|"]
    for n in names: r.append(f"| {n} | {pal['light'][n]} | {pal['dark'][n]} |")
    return "\n".join(r)
def comp_table(rows):
    return "\n".join(["| Element (data-m) | CSS property | Value |", "|---|---|---|"] + [f"| {a} | {b} | {c} |" for a, b, c in rows])
def measured(item, keys):
    man = json.loads((ROOT / item / "manifest.json").read_text())
    r = ["| Frame | Element | Height (dp) |", "|---|---|---|"]
    for stem, m in man.items():
        for k in keys:
            if k in m["sizes"]: r.append(f"| {stem} | {k} | {m['sizes'][k]} |")
        r.append(f"| {stem} | scroll | {m['scroll']} |")
    return "\n".join(r)
def copy_table(rows):
    return "\n".join(["| Status | Where | Text |", "|---|---|---|"] + [f"| {s} | {w} | {t} |" for s, w, t in rows])

COMMON = """## Platform mapping (Android, Compose)
- Theme: Lumio frames use ClearAirTheme (shared/.../theme/ClearAirColors.kt:56-92, ClearAirType.kt:60-170); Lensly frames use LumenTheme (LumenColors.kt, LumenType.kt:62-78). No new token.
- Insets: content sits inside the system bars as today (edge-to-edge, status bar 40 dp in the frames). Footers stay pinned above the navigation bar as today.
- RTL: rows mirror (label start, value end); addresses stay LTR (mono groups of 4, no-break groups).
- Font scale: sizes are sp and follow Android 14 non-linear scaling (frames at 130% use the AOSP table in kit2.sp). Nothing clips: every text wraps.
- Reduced motion: no animation is added. Accessibility: each new text is a plain Text node read in order; caution glyphs are decorative (contentDescription null) because the text says it; touch targets stay 48 dp.
- UI only: no default, range, timeout, landing screen or navigation changes beyond the Decision named above.
"""

SPECS = {
"3045": dict(title="#3045 Lensly: One Unreadable App Record Refuses Only That App", body="""Decision (2026-12-09): one unreadable App record (Bitcoin, Solana or Algorand) refuses only that App; the wallet stays listed with Delete Wallet or re-derive. Frames draw Bitcoin; Solana and Algorand take the same layout with their App name and chain logo.

## Screens, top to bottom
1. **Wallets** (app/src/main/java/app/lensly/ui/home/WalletsScreen.kt:28, row from WalletCards.kt:90). Unchanged except the affected row: under the count line ("3 accounts · master 1A2B3C4D", count of readable accounts) one more line, 2 dp below: caution triangle 14 dp + 6 dp gap + "{App} App could not be read" in L_body, colour warning. More than one unreadable App: one line per App, in the Manage Apps order.
2. **Wallet page** (WalletDetailScreen.kt:245-260, AppRow). The unreadable App keeps its row and its place; caption "Could not be read" in L_body warning, with the 14 dp triangle and 5 dp gap; the arrow stays (the row opens screen 3). Other Apps, Manage Apps, the ⋮ menu with Delete Wallet (WalletDetailScreen.kt:297) and the tip are unchanged.
3. **App could not be read** (new hidden route next to HiddenRoute.UNREADABLE_WALLET). Top bar: back, "{App}" title, lock. Scroll body, 14 dp side padding: banner 16 dp below the bar (RiskBanner look: 12% warning fill, 50% warning edge, radius 16, padding 16, gap 10): triangle 22 dp + title "This App Could Not Be Read" (L_bodyLB), then two L_body paragraphs. 24 dp: "What You Can Do" (L_bodyLB). 10 dp: option "Set Up Bitcoin Again" (L_bodyLB) and its L_body ink2 text 2 dp below. 16 dp: option "Delete Wallet" and its text. Footer pinned (padding 8/16/12): primary capsule min 56 dp, radius 28, ink fill, label L_bodyLB background colour "Set Up {App} Again"; under it a 48 dp text action "Delete Wallet" in L_bodyLB negative.
   - Set Up {App} Again: re-derives the App as Manage Apps does when it adds the App (Decision 2026-12-10, option A: Lensly erases the unreadable record first, then makes the fresh App). Delete Wallet: today's flow (ShredRoutes.kt:28, App Password, warning, confirmation).
   - A sign request for the unreadable App keeps today's refusal; other Apps sign as before.

## Rule conflicts resolved
- The Decision says "Delete Wallet or re-derive": both are offered on screen 3; Delete Wallet also stays in its current place.
- Destructive action uses Lumen negative (DayNegative #BC2637 / NightNegative #FF6B7A), as SheetOption(destructive = true) does.
- No sentence promises what the secret holds: "The wallet's other Apps are not affected" is true by the Decision (only that App is refused).
""", roles=["L_title", "L_rowTitle", "L_body", "L_bodyLB", "L_small", "L_section"], cols=["background", "sheet", "hairline", "ink", "ink2", "warning", "negative"], lumen=True,
 comps=[("ldestructive", "color", "rgb(188, 38, 55)"), ("lrow", "min-height", "57px"), ("lcard", "border-top-left-radius", "28px"), ("ltopbar", "min-height", "56px"), ("hold", "min-height", "56px"), ("hold", "border-top-left-radius", "28px")],
 keys=["ltopbar#1", "lrow#1", "lcard#1", "lflag#1", "lalert#1", "lopt#1", "lopt#2", "hold#1"],
 copy=[("NEW", "Wallets row", "Bitcoin App could not be read"), ("NEW", "Wallet page row", "Could not be read"), ("NEW", "App page banner title", "This App Could Not Be Read"),
       ("NEW", "App page banner", "Lensly could not read what it stored for the Bitcoin App of Seed wallet, so it cannot show, change or sign with its accounts."),
       ("NEW", "App page banner", "The wallet's other Apps are not affected."), ("NEW", "App page heading", "What You Can Do"),
       ("NEW", "App page option text", "Lensly makes the Bitcoin App again from this wallet's secret, as when you first added it. Bitcoin accounts you added later, and their names, labels and groups, are not brought back."),
       ("NEW", "App page option text", "Removes Seed wallet and all its Apps from this phone. Lensly asks for your App Password first."),
       ("NEW", "App page button", "Set Up Bitcoin Again")]),
"1900": dict(title="#1900 Lumio: Pairing Review Lists Address Book Changes", body="""Decision (2026-12-07): the review lists New, Changed and Removed entries with name, network and full address in groups of 4, and "{n} unchanged". Save and Update are not gated. Behaviour and texts are on master (PairScreens.kt:198-252, PairBookDiff.kt); this spec changes looks only.

## Screens, top to bottom (Pair with Lensly, step 2 of 2, PairScreens.kt:112-163)
Top bar, eyebrow "Pair · 2 of 2", "Add {name}?" titleXL, "Read from Lensly just now", App rows, Address Book row: unchanged. Then BookSections:
1. Eyebrow per group, 22 dp above, 2 dp below, 20 dp gutter: "CHANGED · n" in **sparkText** (was ink2); "NEW · n", "REMOVED · n" stay ink2.
2. Entry (data-m bookentry): padding 12 dp top and bottom, 20 dp side margins; a 1 dp hairline above every entry but the first of its group. Name rowTitle ink; network caption ink2; 10 dp; address in the address role (13.5/20 mono), groups of 4, alternating ink/ink2 as ClearAirAddressGrid does.
3. Changed entry note (data-m was): 10 dp below the address, 12 dp start padding behind a 2 dp hairline rule: "Was" caption ink2 on its own line, then the old address in the address role, ink2. "Was named {name}" uses the same block with no address.
4. Removed entries: address in ink2 (all groups), as they leave the book.
5. "{n} unchanged" body ink2, 10 dp below the last group. Then the existing footer texts and Update / Cancel.

## Rule conflicts resolved
- Addresses mono 13.5/20 groups of 4 (project rule) as built.
- No tick, no gate (Decision).
""", roles=["titleXL", "rowTitle", "body", "caption", "eyebrow", "address", "rowValue", "button"], cols=["background", "ink", "ink2", "hairline", "sparkText", "primary", "onPrimary"], lumen=False,
 comps=[("bookentry", "padding-top", "12px"), ("bookentry", "padding-bottom", "12px"), ("was", "margin-top", "10px"), ("was", "padding-left", "12px"), ("button", "min-height", "52px")],
 keys=["topbar#1", "bookentry#1", "was#1", "bookentry#2", "bookentry#3", "bookentry#4", "unchanged#1", "button#1"],
 copy=[("existing", "Eyebrow", "CHANGED · 1"), ("existing", "Count line", "1 unchanged"), ("existing", "Button", "Update")]),
"1924": dict(title="#1924 Lumio Bitcoin: Held Coins (as built)", body="""Decision (2026-12-01, plan 2026-12-07): marked or unchecked coins stay out of Use Max and automatic selection unless the tick on the review confirms; the review shows a Coins row and a warning; Use Max shows a note. Built on master (PR #2841): BtcSendRoutes.kt:804 (Coins row), :851 (useMaxNote), :861 (coinsConfirm), SendPages.kt:551 (ClearAirAlertNote of the confirm row).

**No look change is proposed.** The frames draw the built screen at the sizes and themes no golden covers, for approval as built.

## Screens, top to bottom
1. **Review** (SendReviewPage, SendPages.kt:425): step bar (3 of 5), heading, To card, rows Amount, Fee, Spends, Coins, Change, Network, From (12 dp vertical padding, hairline under each); 18 dp; alert note (raised fill, radius 18, padding 14/16, alert glyph 18 dp); 12 dp; tick row (min 48 dp, box 22 dp, 16 dp gap). Footer: footnote, Show to Lensly (disabled: raised fill, ink2 label), hint "Tick the box to show this send." 8 dp below, Edit.
2. **Amount** (SendAmountPage): unchanged rows; the note (info glyph) 18 dp under Spends.
""", roles=["titleXL", "rowTitle", "body", "small", "rowValue", "address", "button", "eyebrow", "amountL"], cols=["background", "raised", "ink", "ink2", "hairline", "spark", "sparkText"], lumen=False,
 comps=[("alertnote", "border-top-left-radius", "18px"), ("alertnote", "margin-top", "18px"), ("tick", "min-height", "48px"), ("button", "min-height", "52px"), ("kvrow", "padding-top", "12px")],
 keys=["topbar#1", "heading#1", "tocard#1", "kvrow#1", "alertnote#1", "tick#1", "hint#1", "button#1"],
 copy=[("existing", "Tick", "I accept spending these coins."), ("existing", "Hint", "Tick the box to show this send.")]),
"1925": dict(title="#1925 Lumio Bitcoin: Effective Fee Rate Row", body="""Decision (2026-12-01): when the effective rate is above the chosen one, the review shows it with a short reason; the row appears only then. Built on master: BtcSendRoutes.kt:801 (row), :810-815 (value and note).

## Change
The row note (small 13/18 ink2, 4 dp under the row) starts with the chosen rate: "You chose {rate} sat/vB. " then today's sentence. {rate} uses the same one-decimal format as the row value (effectiveRateText), here 12.0. Nothing else moves: row order Amount, Fee, Effective Rate, Spends, Network, From.

## Rule conflicts resolved
- Wording fix within the decided row (rule K): without the chosen rate the reader cannot see that 15.0 sat/vB is above anything. Marked NEW for the owner.
""", roles=["titleXL", "rowTitle", "body", "small", "rowValue", "button"], cols=["background", "ink", "ink2", "hairline", "primary", "onPrimary"], lumen=False,
 comps=[("rownote", "margin-top", "4px"), ("kvrow", "padding-top", "12px"), ("button", "min-height", "52px")],
 keys=["topbar#1", "heading#1", "tocard#1", "kvrow#3", "rownote#1", "button#1"],
 copy=[("NEW", "Effective Rate note", "You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee.")]),
"2806-t6": dict(title="#2806 T6 Lensly: Also Signed: Its Cancel (Bitcoin, Solana, Algorand)", body="""Pattern: approved frame presign-lensly (design/approved/2764-2762-pending-send-and-approvals/png/presign-lensly-*.html). Build in app/src/main/java/app/lensly/ui/sign/ReviewScreen.kt:114-117 through RiskBanner (ReviewBlocks.kt:359) and ReviewSection (ReviewBlocks.kt:438); HoldToSign.kt:116 label "Hold to Sign Both". Data from the #2764 cancel frames.

## Screens, top to bottom (each chain)
Today's review unchanged down to the banner. The banner gains one CAUTION item (last) with the chain's sentence; the count in the title includes it. After the chain's own detail sections: ReviewSection "Also Signed: Its Cancel" (L_bodyLB, hairline under, 24 dp above) with lfact rows (L_body label ink2, value ink, mono for amounts and fees, 4 dp vertical padding). Footer "Hold to Sign Both", Reject.

| Chain | Rows (label · value) |
|---|---|
| Bitcoin | Spends · Same 2 coins as this send; To · Your account · {account}; Amount · {inputs less fee}; Fee Rate · {rate} sat/vB; Network Fee · {fee} BTC |
| Solana | To · Your account · {account}; Value · 0 SOL; Nonce Account · Same as this send; Priority Fee · {n} lamports; Max Fee · {n} lamports |
| Algorand | To · Your account · {account}; Value · 0 ALGO; Lease · Same as this send; Valid Rounds · Same as this send; Fee · {fee} ALGO |

## What Lensly must check before it shows a sentence (CancelShape per chain, T3 pattern; a failed check refuses the request with READER_FALLBACK)
- Solana: same nonce account and nonce value as the send, one transfer of 0 lamports from and to the signing account, fee payer the signing account.
- Algorand: payment of 0 from and to the signing account, no close-to, no rekey, same lease, FirstValid, LastValid and genesis as the send.
- Bitcoin: inputs equal the send's outpoints in order (plan); Decision (2026-12-10, option A): exactly one output, to an address Lensly derives itself for the signing account (from the PSBT derivation data), worth the inputs less the fee, with a fee above the send's.

## Rule conflicts resolved
- "lands" for Solana, as the approved Lumio Solana cancel copy says.
- Algorand: no fee claim (#2764 decision 5.4); the existing lease caution stays until #2798 decides it.
- Solana and Algorand To and Value rows use the labels of the approved EVM frame (Decision 2026-12-10); they are existing text.
- Values that are long ids (lease, nonce account) are stated as "Same as this send", because Lensly checks equality; no shortened ids in the new rows.
""", roles=["L_title", "L_sentence", "L_sentMono", "L_body", "L_bodyLB", "L_mono"], cols=["background", "ink", "ink2", "hairline", "raised", "warning", "positive"], lumen=True,
 comps=[("lfact", "padding-top", "4px"), ("lbanner", "border-top-left-radius", "16px"), ("lbanner", "padding-top", "12px"), ("hold", "height", "56px")],
 keys=["lbanner#1", "lsentence#1", "hold#1"],
 copy=[("NEW", "Bitcoin banner", "Lensly also signs a cancel for this send: the same 2 coins back to this same account, fee 0.00003916 BTC. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."),
       ("NEW", "Solana banner", "Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee 105000 lamports. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it lands first."),
       ("NEW", "Algorand banner", "Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee 0.01 ALGO. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."),
       ("existing", "Section title (approved)", "Also Signed: Its Cancel"), ("existing", "Solana and Algorand row label (approved EVM frame)", "Value")]),
}

SB_SRC = "design/system/2026-11-21-lumio-clear-air-part-1.html:136-137 and 2026-11-25-lensly-clear-air-part-1.html:136-137 (.sb), as the approved #2764/#2762 frames draw it"
def sb_line(pal):
    return (f"0. **Status bar** (data-m statusbar, every frame; {SB_SRC}): height 40 dp, padding 8 dp top and 30 dp each side; left the time \"9:41\" in JetBrains Mono 600, 13 sp, "
            f"tracking -0.02 em; right the signal, Wi-Fi and battery icons, 54x12 dp; colour ink ({pal['light']['ink']} day / {pal['dark']['ink']} night) on the screen background "
            f"({pal['light']['background']} / {pal['dark']['background']}). The system draws it on the phone (edge-to-edge); the app adds nothing there.")
def with_sb(body, pal):
    m = __import__("re").search(r"## Screens, top to bottom[^\n]*\n", body)
    if m: return body[:m.end()] + sb_line(pal) + "\n" + body[m.end():]
    i = body.index("\n## ")   # an item without a screen list (#1925): add one before its first section
    return body[:i] + "\n\n## Screens, top to bottom\n" + sb_line(pal) + "\n1. Today's review below it, unchanged except the row note under Change.\n" + body[i:]
SB_COMPS = [("statusbar", "height", "40px"), ("statusbar", "padding-top", "8px"), ("statusbar", "font-size", "13px"), ("statusbar", "font-weight", "600")]

for item, s in SPECS.items():
    pal = LK.LPAL if s["lumen"] else PAL
    s["body"] = with_sb(s["body"], pal); s["comps"] = SB_COMPS + s["comps"]; s["keys"] = ["statusbar#1"] + s["keys"]
    if "background" not in s["cols"]: s["cols"] = ["background"] + s["cols"]
    md = (f"# {s['title']}\n\nReview page: ../review.html (section {item}). Generator: ../tools/gen.py (frames), ../tools/review_gen.py (page), ../tools/spec_check.py (check). "
          f"Frames: html/<frame>-<w>-<scale>-<theme>.html (live), png/ (1080x2400 renders, -end when the page scrolls). Befores: before/ (Roborazzi goldens from origin/master).\n\n"
          f"{s['body']}\n{COMMON}\n## Tokens: type\n{roles_table(s['roles'])}\n\n## Tokens: colour\n{colours_table(pal, s['cols'])}\n\n"
          f"## Components (checked against the 411 dp day frame)\n{comp_table(s['comps'])}\n\n## Copy\n{copy_table(s['copy'])}\n\n"
          f"## Measured sizes (Playwright, dp)\n{measured(item, s['keys'])}\n")
    (ROOT / item / "spec.md").write_text(md)
print("specs written")
