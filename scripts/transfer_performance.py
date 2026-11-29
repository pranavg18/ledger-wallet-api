"""Measure NFR-PERF-1 against a running local Ledger Wallet API."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from http.client import HTTPConnection, HTTPException
import json
import platform
from threading import Barrier, BrokenBarrierError
from time import perf_counter_ns
from urllib.parse import urlsplit
from uuid import UUID, uuid4


CLIENTS = 20
WARMUP_TRANSFERS = 5
LIMIT_NS = 200_000_000
HTTP_TIMEOUT_SECONDS = 10
START_TIMEOUT_SECONDS = 90
CURRENCY = "INR"


class BenchmarkError(Exception):
    """The load run did not produce a valid latency measurement."""


def post(connection, path, payload, *, idempotent=False):
    headers = {"Content-Type": "application/json"}
    if idempotent:
        headers["Idempotency-Key"] = str(uuid4())
    body = json.dumps(payload).encode("utf-8")
    start = perf_counter_ns()
    connection.request("POST", path, body=body, headers=headers)
    response = connection.getresponse()
    content = response.read()
    elapsed_ns = perf_counter_ns() - start
    if response.status != 201:
        raise BenchmarkError(f"{path} expected HTTP 201, got {response.status}")
    if response.getheader("Idempotent-Replayed", "").lower() == "true":
        raise BenchmarkError(f"{path} replayed a response for a newly generated key")
    return content, elapsed_ns


def create_wallet(connection):
    user, _ = post(
        connection,
        "/api/v1/users",
        {"name": "Transfer benchmark", "email": f"perf-{uuid4()}@example.test"},
    )
    user_id = UUID(json.loads(user)["id"])
    wallet, _ = post(
        connection, f"/api/v1/users/{user_id}/wallets", {"currency": CURRENCY}
    )
    return str(UUID(json.loads(wallet)["id"]))


def prepare_pairs(host, port, transfers):
    pairs = []
    with closing(HTTPConnection(host, port, timeout=HTTP_TIMEOUT_SECONDS)) as connection:
        for _ in range(CLIENTS):
            pairs.append((create_wallet(connection), create_wallet(connection)))
        if len({wallet_id for pair in pairs for wallet_id in pair}) != CLIENTS * 2:
            raise BenchmarkError("setup returned duplicate wallet IDs")
        for source, _ in pairs:
            post(
                connection,
                "/api/v1/deposits",
                {
                    "walletId": source,
                    "amountMinor": WARMUP_TRANSFERS + transfers,
                    "currency": CURRENCY,
                },
                idempotent=True,
            )
    return pairs


def run_client(host, port, pair, transfers, start):
    source, destination = pair
    payload = {
        "sourceWalletId": source,
        "destinationWalletId": destination,
        "amountMinor": 1,
        "currency": CURRENCY,
    }
    with closing(HTTPConnection(host, port, timeout=HTTP_TIMEOUT_SECONDS)) as connection:
        try:
            for _ in range(WARMUP_TRANSFERS):
                post(connection, "/api/v1/transfers", payload, idempotent=True)
        except (BenchmarkError, OSError, HTTPException):
            start.abort()
            raise
        try:
            start.wait(timeout=START_TIMEOUT_SECONDS)
        except BrokenBarrierError:
            # The caller reports the failed client's warm-up error, if one occurred.
            return []
        return [
            post(connection, "/api/v1/transfers", payload, idempotent=True)[1]
            for _ in range(transfers)
        ]


def run_benchmark(host, port, transfers):
    pairs = prepare_pairs(host, port, transfers)
    start = Barrier(CLIENTS)
    with ThreadPoolExecutor(max_workers=CLIENTS) as workers:
        jobs = [
            workers.submit(run_client, host, port, pair, transfers, start) for pair in pairs
        ]
        samples = [elapsed_ns for job in jobs for elapsed_ns in job.result()]
    if len(samples) != CLIENTS * transfers:
        raise BenchmarkError("clients did not complete the coordinated measurement")
    return sorted(samples)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--transfers-per-client", type=int, default=50)
    args = parser.parse_args()
    try:
        url = urlsplit(args.base_url)
        port = url.port if url.port is not None else 80
    except ValueError:
        parser.error("--base-url must be a valid local HTTP URL")
    if (
        url.scheme != "http"
        or url.hostname not in {"localhost", "127.0.0.1", "::1"}
        or port == 0
        or url.username is not None
        or url.path not in {"", "/"}
        or url.query
        or url.fragment
    ):
        parser.error("--base-url must be a loopback HTTP origin, for example http://localhost:8080")
    if not 1 <= args.transfers_per_client <= 10**12 - WARMUP_TRANSFERS:
        parser.error("--transfers-per-client must be positive and fit in a single source deposit")

    try:
        samples = run_benchmark(url.hostname, port, args.transfers_per_client)
    except (BenchmarkError, OSError, HTTPException, ValueError, TypeError, KeyError) as error:
        # Return no percentile when setup or any transfer failed.
        print(f"Invalid benchmark run: {error}")
        return 2

    # Use the nearest rank of the observed samples and compare before display rounding.
    p95_ns = samples[(95 * len(samples) + 99) // 100 - 1]
    passed = p95_ns < LIMIT_NS
    print(f"Environment: {platform.platform()}, Python {platform.python_version()}")
    print(f"Clients: {CLIENTS}; warm-up per client: {WARMUP_TRANSFERS}; samples: {len(samples)}")
    print(f"Transfer p95: {p95_ns / 1_000_000:.6f} ms (limit: < 200 ms)")
    print("NFR-PERF-1:", "PASS" if passed else "FAIL")
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
