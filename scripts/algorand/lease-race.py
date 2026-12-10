#!/usr/bin/env python3
"""Algorand lease race (#2797 T0): which of two transactions with one lease confirms.

    ALGOD_URL=http://127.0.0.1:PORT ALGOD_TOKEN=... ALGO_SENDER_MNEMONIC="..." \
        python3 -I scripts/algorand/lease-race.py [--different-leases]

Needs py-algorand-sdk (pip install py-algorand-sdk). The sender key comes from the environment and is never written
anywhere: use a throwaway key on testnet or LocalNet, never a key that holds real funds.

Steps, as Lumio's cancel does them (lumio/src/main/java/app/lumio/send/algorand/AlgorandSlot.kt):
1. Send A: a 1 ALGO payment to a fresh address, with a random 32-byte lease, at the network's minimum fee, valid for
   1,000 rounds (as a Lumio send).
2. Send B right after A, before a block holds A: a 0 ALGO payment from the sender to the sender, no close-to, the
   same lease and the same first and last valid rounds, at ten times the minimum fee (ReplacementFee.algorandCancelFee).
3. Wait for each submitted transaction to confirm or leave the pool, then submit B once more, after A confirmed.

Prints the network, the algod build, both transaction IDs, the exact algod reply to each submit, and which one confirmed.

--different-leases gives B its own lease (the bite check): both should then confirm, which shows the run tells the two
cases apart. Exit 0 when the outcome is the one the mode expects (same lease: exactly one confirms; different leases:
both confirm), 1 otherwise, 2 on a setup error.
"""

import argparse
import os
import sys
import time

from algosdk import account, mnemonic
from algosdk.atomic_transaction_composer import AccountTransactionSigner
from algosdk.error import AlgodHTTPError
from algosdk.transaction import PaymentTxn
from algosdk.v2client import algod

VALID_ROUNDS = 1000
CANCEL_FEE_MULTIPLE = 10
WAIT_ROUNDS = 10


def submit(client, label, signed):
    try:
        client.send_transaction(signed)
        print(f"{label} submit: accepted")
        return True
    except AlgodHTTPError as e:
        print(f"{label} submit: refused, HTTP {e.code}: {e}")
        return False


def settle(client, txid, start_round):
    """Confirmed round of txid, or None once it left the pool or WAIT_ROUNDS passed, plus the pool error if any."""
    while True:
        try:
            info = client.pending_transaction_info(txid)
        except AlgodHTTPError as e:
            return None, f"HTTP {e.code}: {e}"
        if info.get("confirmed-round"):
            return info["confirmed-round"], ""
        if info.get("pool-error"):
            return None, info["pool-error"]
        now = client.status()["last-round"]
        if now > start_round + WAIT_ROUNDS:
            return None, f"still pending after {WAIT_ROUNDS} rounds"
        client.status_after_block(now)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--different-leases", action="store_true", help="bite check: give B its own lease")
    args = parser.parse_args()

    try:
        client = algod.AlgodClient(os.environ.get("ALGOD_TOKEN", ""), os.environ["ALGOD_URL"])
        key = mnemonic.to_private_key(os.environ["ALGO_SENDER_MNEMONIC"])
    except KeyError as e:
        print(f"missing environment variable {e}", file=sys.stderr)
        return 2
    sender = account.address_from_private_key(key)

    versions = client.versions()
    build = versions["build"]
    print(f"date (UTC): {time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime())}")
    print(f"network: {versions['genesis_id']} {versions['genesis_hash_b64']}")
    print(f"algod: {build['major']}.{build['minor']}.{build['build_number']} {build['channel']} commit {build['commit_hash']}")
    print(f"mode: {'different leases (bite)' if args.different_leases else 'same lease'}")

    sp = client.suggested_params()
    sp.flat_fee = True
    sp.last = sp.first + VALID_ROUNDS
    min_fee = sp.min_fee
    lease_a = os.urandom(32)
    lease_b = os.urandom(32) if args.different_leases else lease_a
    receiver = account.generate_account()[1]

    sp.fee = min_fee
    tx_a = PaymentTxn(sender, sp, receiver, 1_000_000, lease=lease_a)
    sp.fee = min_fee * CANCEL_FEE_MULTIPLE
    tx_b = PaymentTxn(sender, sp, sender, 0, lease=lease_b)
    signer = AccountTransactionSigner(key)
    signed_a, signed_b = (signer.sign_transactions([tx], [0])[0] for tx in (tx_a, tx_b))
    id_a, id_b = signed_a.get_txid(), signed_b.get_txid()
    print(f"rounds: first {tx_a.first_valid_round} last {tx_a.last_valid_round} (both)")
    print(f"A: {id_a} pay 1 ALGO to {receiver}, fee {tx_a.fee} microAlgos, lease {lease_a.hex()}")
    print(f"B: {id_b} pay 0 ALGO to sender, fee {tx_b.fee} microAlgos, lease {lease_b.hex()}")

    start = client.status()["last-round"]
    sent_a = submit(client, "A", signed_a)
    sent_b = submit(client, "B", signed_b)

    confirmed = {}
    for label, txid, sent in (("A", id_a, sent_a), ("B", id_b, sent_b)):
        if not sent:
            confirmed[label] = None
            continue
        rnd, err = settle(client, txid, start)
        confirmed[label] = rnd
        print(f"{label}: " + (f"confirmed in round {rnd}" if rnd else f"not confirmed ({err})"))

    if confirmed["A"] and not args.different_leases:
        submit(client, "B again, after A confirmed", signed_b)

    winners = [label for label, rnd in confirmed.items() if rnd]
    print(f"outcome: {', '.join(winners) or 'none'} confirmed")
    expected = 2 if args.different_leases else 1
    if len(winners) == expected:
        print("result: as expected for this mode")
        return 0
    print(f"result: UNEXPECTED, {expected} should confirm in this mode")
    return 1


if __name__ == "__main__":
    sys.exit(main())
