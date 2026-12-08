#!/usr/bin/env bash
# Fails when a tracked text file holds a BIP39 mnemonic: 12 or more consecutive English BIP39 words. The words may be split across
# lines by the quotes and "+" of a string concatenation. A run passes only when it equals a line of scripts/ci/mnemonic-allowlist.txt,
# which holds the standard published vectors. The report names the file and line, never the words, because CI logs are public.
#
# Usage: scripts/ci/check-mnemonics.sh

set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root"
export LC_ALL=C

wordlist=scripts/ci/bip39-english.txt
allowlist=scripts/ci/mnemonic-allowlist.txt
for file in "$wordlist" "$allowlist"; do
  if [ ! -f "$file" ]; then
    echo "check-mnemonics: $file is missing" >&2
    exit 1
  fi
done

# Every line of every tracked text file as file:line:text. grep -I skips binary files, and the wordlist is left out.
scan=$(mktemp)
index=$(mktemp)
tokens=$(mktemp)
trap 'rm -f "$scan" "$index" "$tokens"' EXIT
git grep -I -n -e . -- . ":(exclude)$wordlist" > "$scan" || [ $? -eq 1 ]

# Each scan line becomes a header record (a control-A byte and its number) and one record per run of letters or
# of non-letters. The header's file and line go to $index. awk's split() is too slow on a 7 MB line
# (design/approved/large-text/review.html), so sed does the splitting, which takes about 2 s.
awk -v idxfile="$index" '
  match($0, /^[^:]*:[0-9]+:/) {
    split(substr($0, 1, RLENGTH - 1), where, ":")
    print (NR "\t" where[1] "\t" where[2]) > idxfile
    text = substr($0, RLENGTH + 1)
    gsub(/\001/, "#", text)
    printf "\001%d\n%s\n", NR, text
  }
' "$scan" | LC_ALL=C sed -E 's/[A-Za-z]+/\n&\n/g' > "$tokens"

awk -v wordlist="$wordlist" -v allowlist="$allowlist" -v idxfile="$index" -v q="'" '
  BEGIN {
    joinable = "^[[:space:]\"" q "+]*$"
    nonjoin = "[^[:space:]\"" q "+]"
    while ((getline w < wordlist) > 0) bip[w] = 1
    close(wordlist)
    while ((getline a < allowlist) > 0) {
      if (a ~ /^[[:space:]]*(#|$)/) continue
      gsub(/[[:space:]]+/, " ", a)
      sub(/^ /, "", a)
      sub(/ $/, "", a)
      allowed[tolower(a)] = 1
    }
    close(allowlist)
    while ((getline row < idxfile) > 0) {
      split(row, p, "\t")
      ifile[p[1]] = p[2]
      iline[p[1]] = p[3]
    }
    close(idxfile)
  }
  # A header record starts a scan line. Its gap is a newline, which joins words, unless the line is in the allowlist.
  substr($0, 1, 1) == "\001" {
    n = substr($0, 2)
    file = ifile[n]
    line = iline[n]
    if (file != current) {
      flush()
      current = file
      gap = ""
      files++
    } else {
      # Lines of the allowlist are separate mnemonics, so a line never joins the next one.
      keep((file == allowlist) ? "#" : "\n")
    }
    next
  }
  /^[A-Za-z]+$/ {
    token(tolower($0), line, file)
    next
  }
  {
    keep($0)
  }
  # gap is the text between two BIP39 words. Only whitespace, quotes and "+" can join two words, so the first
  # other character turns the gap into the sentinel "#", which never joins and stops the gap from growing.
  function keep(s) {
    if (gap == "#") return
    gap = (s ~ nonjoin) ? "#" : gap s
  }
  function token(word, line, file) {
    if ((word in bip) && gap ~ joinable && inrun > 0) {
      runwords = runwords " " word
      inrun++
    } else {
      flush()
      if (word in bip) {
        runwords = word
        inrun = 1
        runline = line
        runfile = file
      }
    }
    gap = ""
  }
  function flush() {
    if (inrun >= 12 && !(runwords in allowed)) {
      printf "%s:%s: %d consecutive BIP39 words, which is not an allowlisted mnemonic (%s)\n", runfile, runline, inrun, allowlist
      bad = 1
    }
    inrun = 0
    runwords = ""
  }
  END {
    flush()
    if (bad) exit 1
    printf "check-mnemonics: %d text files checked, no BIP39 mnemonic outside %s\n", files, allowlist
  }
' "$tokens"
