#!/usr/bin/env python3
"""python3 -I spec_check.py : spec.md against the rendered frames. The checks are the foundation's checker, imported
unchanged where possible; this file points it at this folder and states what each frame of this area must show."""
import re, sys, asyncio
from pathlib import Path

HERE = Path(__file__).resolve().parent
FOUND = HERE.parent.parent / '2026-12-11-lensly-foundation' / 'tools' / 'spec_check.py'
src = FOUND.read_text().rstrip()
assert src.endswith('asyncio.run(main())')
src = src[:-len('asyncio.run(main())')]

def patch(old, new):
    global src
    assert src.count(old) == 1, 'foundation checker changed: ' + old
    src = src.replace(old, new)

# in-vault keyboards only (JetBrains Mono labels, 'Space', 16 dp under the keys), their sizes read from the same frame's dump
patch("gate = sid != 'set5pw'", "gate = False")
patch("dumpf = BEF / (('set5pw-' + v if not gate else 'g3-' + v) + '.txt')", "dumpf = BEF / (sid + '-' + v + '.txt')")
patch("for f in PNG.glob('g1-' + v + '.png'):", "for f in PNG.glob('hready-' + v + '.png'):")
# an after frame may scroll further than today's, in which case today's strings are those of the unscrolled screen
patch("for l in (BEF/(name + '.txt')).read_text().splitlines():",
      "for l in (BEF/(name + '.txt') if (BEF/(name + '.txt')).exists() else BEF/(name.removesuffix('-end') + '.txt')).read_text().splitlines():")
# the over-cap Address Book frame draws the first eight of the 502 entries
patch("if m and ' CLICK ' not in l and len(m[1]) > 1:", "if m and ' CLICK ' not in l and len(m[1]) > 1 and not re.match(r'Zed (?!00[1-5]$)', m[1]):")
# today's times carry a narrow no-break space; rows that scroll sideways by design (filter chips, bulk actions) are not overflow
patch("ISOLATES = ''.join(map(chr, (0x2068, 0x2069)))", "ISOLATES = ''.join(map(chr, (0x2068, 0x2069, 0x202F)))")
patch("return r.width&&(r.right>q.right+.5||r.left<q.left-.5)", "return r.width&&!e.closest('[data-m=filters],[data-m=bulkbar]')&&(r.right>q.right+.5||r.left<q.left-.5)")
g = {'__file__': str(HERE / 'spec_check.py'), '__name__': 'checker'}
exec(compile(src, str(FOUND), 'exec'), g)

g['KB_FRAMES'] = ('pacct', 'pwallet', 'pstyle', 'rename', 'abadd', 'pairpw', 'exportpw')
g['BEFORE_FOCUS'] = {}
V = {  # state -> what must be fully in view for the frame to show it
 'hmany': ['Back Up 5 Wallets'], 'hdebug': ['Software keystore'], 'hfirst': ['LENSLY'], 'hready': ['10 s'], 'hpaired': ['Wallet Paired'],
 'cempty': ['No signatures yet'], 'cstatus': ['Signed 48'], 'capp': ['Arbitrum One 12'], 'cweek': ['Jan 9'], 'ctx': ['Pair This Wallet'],
 'wallets': ['Seed wallet'], 'walletsbad': ['Bitcoin App could not be read'], 'detail': ['Seed wallet'], 'detailkey': ['Single Key'], 'detailbad': ['Could not be read'],
 'detailnone': ['No Apps Installed'], 'wopts': ['Delete Wallet'], 'wsecret': ['Keep It Private', 'Reveal', 'Cancel'], 'apps': ['Bitcoin'], 'appsref': ["This wallet's Apps cannot be changed."],
 'uninstall': ['Uninstall Bitcoin?', 'Cancel'], 'appopts': ['Generate Accounts'], 'evm': ['Add Account'], 'evmref': ['A wallet keeps at most 100 Ethereum accounts.'],
 'evmadd': ['Deriving Address'], 'evmder': ['Deriving Addresses'], 'evmsel': ['2 selected', 'Select All'], 'evmkey': ['has exactly one Account'], 'btc': ['Generate Accounts'],
 'btcnone': ['No accounts of this script type.', 'Taproot BIP86'], 'btckey': ['No Bitcoin accounts yet.'], 'sol': ['Add Account'], 'solkey': ['cannot hold Solana accounts.'],
 'algo': ['Add Account'], 'acctopts': ['Edit Profile'], 'bulk': ['Generate 20 Accounts'], 'bulkempty': ['Generate'], 'bulkrefused': ['Above the Bulk Cap of 100'],
 'bulkrun': ['Deriving 18 of 50'], 'bulkfail': ['Run failed. Nothing was saved'], 'bulkbtc': ['Generate 3 Accounts'], 'bulkbtckey': ['cannot hold Bitcoin accounts.'],
 'pacct': ['7/32'], 'pidle': ['Save'], 'pwallet': ['Car', '3/16'], 'pstyle': ['Rent', '4/16'], 'rename': ['Base name'], 'activity': ['Request'],
 'actfilter': ['Nothing Here Yet'], 'actempty': ['No Activity Yet'], 'history': ['Request'], 'histempty': ['No Reviews Yet'], 'record': ['Signed'], 'recref': ['Refused'],
 'ab': ['Alice'], 'abempty': ['No Saved Addresses'], 'aberr': ['The Address Book could not be read.'], 'abcap': ['The other 2 are not sent.'], 'abadd': ['0/16'],
 'abnew': ['Set by the address'], 'abedit': ['Carol'], 'abdel': ['Delete This Address?', 'Cancel'], 'abscan': ['Hold the camera over the code that Lumio shows.', 'Cancel'],
 'pair1': ['Seed wallet'], 'pair1empty': ['There are no wallets to pair yet.'], 'pair2': ['Recommended'], 'pair2key': ['Cannot Be Paired'], 'pair3': ['Show Code'], 'pair3entry': ['Show Code'],
 'pair4': ['Done'], 'pair4noapp': ['Ethereum Is Not Installed'], 'pair4none': ['No App Is Installed'], 'pairload': ['Loading Wallets'], 'pairpw': ['Password'],
 'export': ['Done'], 'exporttext': ['Done'], 'export2': ['Account 1 of 2', 'Next'], 'exportkey': ['Done'], 'exportpw': ['Password'],
}
g['VISIBLE'] = V
g['wanted'] = lambda sid, v: V[sid]
rc = 0
try:
    asyncio.run(g['main']())
except SystemExit as x:
    rc = x.code or 0
sys.stdout.flush()
# every glyph in a circle or tile is centred, and no icon or logo is a screenshot crop
import subprocess
sys.exit(subprocess.run([sys.executable, '-I', str(Path(__file__).resolve().with_name('centre_check.py'))]).returncode or rc)
