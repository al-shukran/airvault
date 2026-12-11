#!/usr/bin/env python3
"""python3 -I collect.py <capture-dir> -> before/<state>-<variant>[-end].{png,txt} from the scratch renders of today's code."""
import shutil, sys
from pathlib import Path
W = Path(__file__).resolve().parent.parent
SRC = Path(sys.argv[1]); sys.argv = [sys.argv[0]]
code = (W/'tools/gen.py').read_text()
states = []
import re
for block in (code[code.index('STATES = {'):code.index('UNCHANGED = {')], code[code.index('UNCHANGED = {'):code.index('def frame(state')]):
    states += re.findall(r"'([a-z0-9_]+)': ", block)
missing = []
for s in states:
    for v in ('d', 'n', 's', 'sn'):
        for end in ('', '-end'):
            for ext in ('png', 'txt'):
                f = SRC/(v + end)/f'{s}.{ext}'
                if f.exists(): shutil.copy(f, W/'before'/f'{s}-{v}{end}.{ext}')
                elif ext == 'png': missing.append(f'{s}-{v}{end}')
print(len(states), 'states; missing:', missing[:20], len(missing))
