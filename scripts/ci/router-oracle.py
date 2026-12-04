#!/usr/bin/env python3
"""Router oracle (FS-660, EXECUTED evidence).

Runs each case of chains/evm/signer/src/test/resources/router-oracle-cases.tsv against the real router bytecode on Ethereum
mainnet and checks the `real` column. One read-only eth_call per case: Multicall3.aggregate3Value reads the router's balance of
each watched token, makes the router call with its value, and reads the balances again. Nothing is signed or sent.
The router's caller is the signer, as in a real transaction: the eth_call goes to the signer's address with a state override whose
code accepts plain ETH (so refundETH and flag 0x...01 pay the signer) and delegatecalls Multicall3 for everything else.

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
# The signer of every case (the address the case file names); the override gives it more ETH than any case sends.
SIGNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"
SIGNER_BALANCE = hex(10**20)
# The signer's code for the eth_call: empty calldata stops (accepts ETH); any other calldata is delegatecalled to Multicall3 and
# its return data or revert is passed back.
SIGNER_CODE = "0x" + "".join([
    "36", "15", "6032", "57",                     # 00: if calldatasize == 0, jump to 0x32 (stop)
    "36", "5f", "5f", "37",                       # 05: copy the calldata to memory 0
    "5f", "5f", "36", "5f", "73" + MULTICALL3[2:], "5a", "f4",  # 09: delegatecall(gas, Multicall3, 0, calldatasize, 0, 0)
    "3d", "5f", "5f", "3e",                       # 24: copy the return data to memory 0
    "602e", "57", "3d", "5f", "fd",               # 28: on failure revert with it
    "5b", "3d", "5f", "f3",                       # 2e: on success return it
    "5b", "00",                                   # 32: stop
])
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
    call = {"from": SIGNER, "to": SIGNER, "value": hex(int(value)), "data": "0x" + aggregate(calls).hex()}
    reply = rpc("eth_call", [call, "latest", {SIGNER: {"code": SIGNER_CODE, "balance": SIGNER_BALANCE}}])
    if "error" in reply:
        return "reverts", str(reply["error"].get("message", reply["error"]))[:120]
    data = results(bytes.fromhex(reply["result"][2:]))
    if len(data) != 2 * len(tokens) + 1:
        return "reverts", f"the call returned {len(data)} results, not {2 * len(tokens) + 1}"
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
