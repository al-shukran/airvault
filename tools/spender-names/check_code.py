#!/usr/bin/env python3
"""Check the bundled spender-name list of Lumio's Token Approvals screen on chain (#2762 D3, R4). Stdlib only.

    python3 -I tools/spender-names/check_code.py [--list lumio/src/main/assets/approvals/spenders.json]

For every line it asks the public RPCs of the line's network for eth_chainId and eth_getCode(address, "latest"). A line passes when at
least one RPC answers with the network's chain ID and code whose SHA-256 is the line's codeSha256, and no RPC that answers with that
chain ID gives other code. Empty code, other code, an RPC answering with another chain ID, or no answer at all fails the run (exit 1),
so a name stays in the list only while its address holds the code it held when its source was read. Answers are parsed as JSON only.
The nightly workflow runs it (job spender-names).
"""
import argparse
import hashlib
import json
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_LIST = ROOT / "lumio" / "src" / "main" / "assets" / "approvals" / "spenders.json"
USER_AGENT = "airvault-spender-check/1.0"
TIMEOUT_S = 10
ATTEMPTS = 3

# Keyless endpoints Lumio itself offers (lumio/src/main/java/app/lumio/data/rpc/RpcPlugins.kt: 1RPC and dRPC), keyed by chain ID.
RPCS = {
    1: ["https://public.1rpc.io/eth", "https://eth.drpc.org"],
    10: ["https://public.1rpc.io/op", "https://optimism.drpc.org"],
    137: ["https://public.1rpc.io/matic", "https://polygon.drpc.org"],
    8453: ["https://public.1rpc.io/base", "https://base.drpc.org"],
    42161: ["https://public.1rpc.io/arb", "https://arbitrum.drpc.org"],
}


def rpc(url, method, params):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params}).encode()
    problem = "no attempt"
    for attempt in range(ATTEMPTS):
        req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json", "User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT_S) as resp:
                payload = json.loads(resp.read().decode())
            if "error" not in payload:
                return payload.get("result")
            problem = "error " + str(payload["error"])[:120]
        except (urllib.error.URLError, OSError, ValueError) as err:
            problem = type(err).__name__ + " " + str(err)[:80]
        time.sleep(2 ** attempt)
    raise RuntimeError(problem)


def code_of(hex_code):
    if not isinstance(hex_code, str) or not hex_code.startswith("0x"):
        raise RuntimeError("malformed code answer")
    return bytes.fromhex(hex_code[2:])


def check_line(line, chain_ids):
    """Returns None when the line passes, else why it fails."""
    chain, address, expected = line["chainId"], line["address"], line["codeSha256"]
    urls = RPCS.get(chain)
    if not urls:
        return "no RPC for chain %d" % chain
    matched, notes = False, []
    for url in urls:
        try:
            if url not in chain_ids:
                chain_ids[url] = int(rpc(url, "eth_chainId", []), 16)
            if chain_ids[url] != chain:
                return "%s answers chain %d, not %d" % (url, chain_ids[url], chain)
            code = code_of(rpc(url, "eth_getCode", [address, "latest"]))
        except (RuntimeError, ValueError, TypeError) as err:
            notes.append("%s: %s" % (url, err))
            continue
        if not code:
            return "%s: no code at %s" % (url, address)
        actual = hashlib.sha256(code).hexdigest()
        if actual != expected:
            return "%s: code SHA-256 %s, list has %s" % (url, actual, expected)
        matched = True
    return None if matched else "no RPC answered: " + "; ".join(notes)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--list", type=Path, default=DEFAULT_LIST)
    args = parser.parse_args()
    lines = json.loads(args.list.read_text(encoding="utf-8"))["spenders"]
    chain_ids, failed = {}, 0
    for line in lines:
        problem = check_line(line, chain_ids)
        label = "%d %s %s" % (line["chainId"], line["address"], line["name"])
        if problem:
            failed += 1
            print("FAIL " + label + ": " + problem)
        else:
            print("ok   " + label)
    print("%d of %d lines hold their recorded code" % (len(lines) - failed, len(lines)))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
