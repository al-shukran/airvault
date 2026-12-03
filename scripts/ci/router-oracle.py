#!/usr/bin/env python3
"""Router oracle (FS-660, EXECUTED evidence).

Runs each case of chains/evm/signer/src/test/resources/router-oracle-cases.tsv against the real router bytecode on Ethereum
mainnet and checks the `real` column. One read-only eth_call per case: Multicall3.aggregate3Value reads the router's balance of
each watched token, makes the router call with its value, and reads the balances again. Nothing is signed or sent.

The router's msg.sender is Multicall3, not the signer. So no case may pay the message sender: refundETH reverts here, and the
recipient flag 0x...01 pays Multicall3. Name the signer's address as the recipient instead.

    python3 scripts/ci/router-oracle.py            # every case
    python3 scripts/ci/router-oracle.py ur-sweep   # cases whose name starts with the argument

ROUTER_ORACLE_RPC names the JSON-RPC endpoint (default: a public one). Exit 0: every case matches. Exit 1: a case does not match
or reverts. Exit 2: the endpoint could not be reached, so nothing was checked.
"""
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

RPC = os.environ.get("ROUTER_ORACLE_RPC", "https://ethereum-rpc.publicnode.com")
CASES = pathlib.Path(__file__).resolve().parents[2] / "chains/evm/signer/src/test/resources/router-oracle-cases.tsv"
MULTICALL3 = "0xca11bde05977b3631167028862be2a173976ca11"
NATIVE = "0x" + "00" * 20
# The eth_call sender: any account that holds more ETH than a case sends. WETH9 holds millions.
SENDER = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
AGGREGATE3_VALUE = bytes.fromhex("174dea71")
GET_ETH_BALANCE = bytes.fromhex("4d2301cc")
BALANCE_OF = bytes.fromhex("70a08231")


def word(value):
    return value.to_bytes(32, "big")


def address_word(address):
    return bytes(12) + bytes.fromhex(address[2:])


def rpc(method, params):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params}).encode()
    request = urllib.request.Request(RPC, body, {"Content-Type": "application/json", "User-Agent": "router-oracle"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def balance_call(token, holder):
    """The call that reads `holder`'s balance of `token`: (target, value, calldata)."""
    if token == NATIVE:
        return (MULTICALL3, 0, GET_ETH_BALANCE + address_word(holder))
    return (token, 0, BALANCE_OF + address_word(holder))


def aggregate(calls):
    """Calldata of aggregate3Value((address target, bool allowFailure, uint256 value, bytes callData)[]), no call allowed to fail."""
    bodies = [address_word(t) + word(0) + word(v) + word(0x80) + word(len(d)) + d + bytes(-len(d) % 32) for t, v, d in calls]
    offsets, at = [], 32 * len(bodies)
    for body in bodies:
        offsets.append(word(at))
        at += len(body)
    return AGGREGATE3_VALUE + word(0x20) + word(len(bodies)) + b"".join(offsets) + b"".join(bodies)


def results(data):
    """The return data of each call of an aggregate3Value result, a (bool success, bytes returnData)[]."""
    count = int.from_bytes(data[32:64], "big")
    out = []
    for index in range(count):
        at = 64 + int.from_bytes(data[64 + 32 * index:96 + 32 * index], "big")
        length = int.from_bytes(data[at + 64:at + 96], "big")
        out.append(data[at + 96:at + 96 + length])
    return out


def run(case):
    name, router, value, real, _lensly, watched, calldata = case
    tokens = watched.split(",")
    reads = [balance_call(token, router) for token in tokens]
    calls = reads + [(router, int(value), bytes.fromhex(calldata[2:]))] + reads
    reply = rpc("eth_call", [{"from": SENDER, "to": MULTICALL3, "value": hex(int(value)), "data": "0x" + aggregate(calls).hex()}, "latest"])
    if "error" in reply:
        return "reverts", str(reply["error"].get("message", reply["error"]))[:120]
    data = results(bytes.fromhex(reply["result"][2:]))
    before = [int.from_bytes(d[:32], "big") for d in data[:len(tokens)]]
    after = [int.from_bytes(d[:32], "big") for d in data[len(tokens) + 1:]]
    stays = [f"{token} +{b - a}" for token, a, b in zip(tokens, before, after) if b > a]
    return ("stays" if stays else "empty"), ", ".join(stays) or "no watched balance grew"


def main():
    prefix = sys.argv[1] if len(sys.argv) > 1 else ""
    rows = [line.split("\t") for line in CASES.read_text().splitlines() if line and not line.startswith("#")]
    cases = [row for row in rows if row[0].startswith(prefix)]
    if not cases:
        print(f"no case starts with '{prefix}'")
        return 1
    try:
        block = int(rpc("eth_blockNumber", [])["result"], 16)
        print(f"router oracle: {len(cases)} cases, mainnet block {block}")
        failed = 0
        for case in cases:
            got, detail = run(case)
            ok = got == case[3]
            failed += not ok
            print(f"{'ok  ' if ok else 'FAIL'} {case[0]}: real={got} expected={case[3]} ({detail})")
    except (urllib.error.URLError, TimeoutError, OSError) as error:
        print(f"ROUTER ORACLE NOT RUN: endpoint unreachable: {error}")
        return 2
    print(f"ROUTER ORACLE: {'FAILED' if failed else 'SUCCESSFUL'} ({len(cases) - failed} of {len(cases)} cases match)")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
