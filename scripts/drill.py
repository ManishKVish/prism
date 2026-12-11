#!/usr/bin/env python3
"""End-to-end degradation drills for a Prism gateway. Zero dependencies (stdlib).

Runs the three checks that docs/VERIFICATION.md reports and prints the numbers
the doc quotes, so they can be reproduced on demand:

  1. failover      - inject {"mode": "down"} on alpha and confirm a `fast`
                     request comes from beta with x-prism-fallback: true.
  2. timeout       - make both mocks slower than the gateway's upstream timeout
                     and confirm the request ends as 502 upstream_error with a
                     "timed out" message, not a hang.
  3. health skip   - make alpha fail every request until the health window marks
                     it degraded, then confirm a new request does not touch
                     alpha at all and is served by beta.

The mocks are restored to a healthy state in every case, including a crash.

Usage:
    python3 scripts/drill.py --url http://localhost:8090 --key <virtual-key>

The key must have cache off, or a repeat prompt is served from cache and the
routing checks prove nothing. The research key is the demo default.
"""

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
import uuid

RESULTS = []


def record(name, ok, detail=""):
    tag = "PASS" if ok else "FAIL"
    RESULTS.append((tag, name, detail))
    print(f"  {tag:4}  {name}" + (f"  ({detail})" if detail else ""))
    return ok


def http_json(method, url, body=None, headers=None, timeout=120):
    """Returns (status, headers_lower, parsed body or raw text)."""
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(
        url, data=data, method=method,
        headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode(errors="replace")
            hdrs = {k.lower(): v for k, v in resp.headers.items()}
            status = resp.status
    except urllib.error.HTTPError as e:
        raw = e.read().decode(errors="replace")
        hdrs = {k.lower(): v for k, v in e.headers.items()}
        status = e.code
    try:
        return status, hdrs, json.loads(raw)
    except json.JSONDecodeError:
        return status, hdrs, raw


def set_mock(base, **config):
    status, _, body = http_json("POST", base.rstrip("/") + "/admin/config", config)
    if status != 200:
        raise RuntimeError(f"mock at {base} refused config {config}: {status} {body}")
    return body


def clean_mock(base):
    return set_mock(base, mode="ok", fail_rate=0, latency_ms=0)


def chat(args, prompt):
    body = {"model": args.model, "messages": [{"role": "user", "content": prompt}]}
    return http_json("POST", args.url.rstrip("/") + "/v1/chat/completions", body,
                     {"Authorization": f"Bearer {args.key}"}, timeout=args.request_timeout)


def login(args):
    """The admin plane needs a JWT; the gateway ships no default service token."""
    status, _, body = http_json("POST", args.url.rstrip("/") + "/auth/login",
                                {"username": args.username, "password": args.password})
    if status != 200 or not isinstance(body, dict) or not body.get("token"):
        raise RuntimeError(f"sign-in as {args.username} failed: {status} {body}")
    return body["token"]


def health(args):
    status, _, body = http_json("GET", args.url.rstrip("/") + "/admin/providers/health",
                                headers={"Authorization": f"Bearer {args.token}"})
    if status != 200:
        raise RuntimeError(f"/admin/providers/health returned {status}: {body}")
    return body


def provider_stat(snapshot, name):
    return (snapshot.get("providers") or {}).get(name) or {}


def wait_for_window(args, seconds, reason):
    if seconds <= 0:
        return
    print(f"  ..    waiting {seconds}s for the health window ({reason})")
    time.sleep(seconds)


def failover_drill(args):
    print("\n[1] Failover: alpha is down")
    set_mock(args.alpha, mode="down")
    try:
        status, headers, body = chat(args, f"({uuid.uuid4().hex[:8]}) failover drill")
    finally:
        clean_mock(args.alpha)
    provider = headers.get("x-prism-provider", "")
    record("returns 200", status == 200, f"got {status}")
    record("served by beta", provider.startswith("beta/"), provider or "missing header")
    record("x-prism-fallback is true", headers.get("x-prism-fallback") == "true",
           headers.get("x-prism-fallback", "missing"))
    record("x-prism-cache is a miss", headers.get("x-prism-cache") == "miss",
           headers.get("x-prism-cache", "missing"))
    record("x-prism-cost-usd is present", bool(headers.get("x-prism-cost-usd")),
           headers.get("x-prism-cost-usd", "missing"))
    record("body has choices and usage",
           isinstance(body, dict) and bool(body.get("choices")) and bool(body.get("usage")))


def timeout_drill(args):
    print(f"\n[2] Timeout: both mocks sleep {args.slow_ms}ms, upstream timeout is {args.upstream_timeout_ms}ms")
    started = time.monotonic()
    set_mock(args.alpha, latency_ms=args.slow_ms)
    set_mock(args.beta, latency_ms=args.slow_ms)
    try:
        status, headers, body = chat(args, f"({uuid.uuid4().hex[:8]}) timeout drill")
        # Stop the clock before the restore, so the number covers the request only.
        elapsed = round((time.monotonic() - started) * 1000)
    finally:
        clean_mock(args.alpha)
        clean_mock(args.beta)
    error = body.get("error", {}) if isinstance(body, dict) else {}
    message = str(error.get("message", ""))
    # The gateway maps an exhausted chain to 502 upstream_error; the message says why.
    record("returns 502 upstream_error", status == 502 and error.get("type") == "upstream_error",
           f"got {status} {error.get('type', '')}")
    record("error names the timeout", "timed out" in message.lower(), message[:90] or "no message")
    record("request did not hang", elapsed < args.request_timeout * 1000, f"{elapsed} ms")
    print(f"  ..    wall clock {elapsed} ms for two timed-out attempts")


def health_skip_drill(args):
    print("\n[3] Health skip: alpha fails every request")
    window = int(health(args).get("window_seconds", 60))
    wait_for_window(args, window + 2, "age out the timeout drill")

    set_mock(args.alpha, fail_rate=1.0)
    try:
        statuses = []
        for i in range(args.warm_requests):
            status, headers, _ = chat(args, f"({uuid.uuid4().hex[:8]}) health drill {i}")
            statuses.append((status, headers.get("x-prism-provider", ""),
                             headers.get("x-prism-fallback", "")))
        record(f"{args.warm_requests} requests still return 200",
               all(s == 200 for s, _, _ in statuses),
               str([s for s, _, _ in statuses]))
        record("every one was served by beta with fallback",
               all(p.startswith("beta/") and f == "true" for _, p, f in statuses),
               str(statuses[:2]))

        snapshot = health(args)
        alpha = provider_stat(snapshot, "alpha")
        record("alpha is degraded in the health window", alpha.get("healthy") is False,
               f"healthy={alpha.get('healthy')} failed={alpha.get('failed')} "
               f"error_rate={alpha.get('error_rate')}")
        record("alpha has at least 5 failed attempts", alpha.get("failed", 0) >= 5,
               f"failed={alpha.get('failed')}")
        record("beta is still healthy", provider_stat(snapshot, "beta").get("healthy") is True,
               f"healthy={provider_stat(snapshot, 'beta').get('healthy')}")

        before = alpha.get("failed", 0)
        started = time.monotonic()
        status, headers, _ = chat(args, f"({uuid.uuid4().hex[:8]}) skip drill")
        elapsed = round((time.monotonic() - started) * 1000)
        after = provider_stat(health(args), "alpha").get("failed", 0)
        record("skipped request returns 200 from beta",
               status == 200 and headers.get("x-prism-provider", "").startswith("beta/")
               and headers.get("x-prism-fallback") == "true",
               f"{status} {headers.get('x-prism-provider', '')} "
               f"fallback={headers.get('x-prism-fallback')}")
        record("alpha was not called at all", after == before,
               f"failed {before} -> {after}")
        print(f"  ..    skipped request took {elapsed} ms with no alpha attempt")
    finally:
        clean_mock(args.alpha)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--url", default="http://localhost:8090", help="gateway base URL")
    parser.add_argument("--key", required=True, help="virtual key with cache off")
    parser.add_argument("--model", default="fast", help="alias to drill (default: fast)")
    parser.add_argument("--username", default="admin", help="an ADMIN account")
    parser.add_argument("--password", default="Admin123!", help="password of that account")
    parser.add_argument("--alpha", default="http://localhost:9001", help="alpha mock base URL")
    parser.add_argument("--beta", default="http://localhost:9002", help="beta mock base URL")
    parser.add_argument("--upstream-timeout-ms", type=int, default=8000,
                        help="value of PRISM_UPSTREAM_TIMEOUT_MS for the running gateway")
    parser.add_argument("--latency-margin-ms", type=int, default=2000,
                        help="how far the mocks must exceed the timeout")
    parser.add_argument("--warm-requests", type=int, default=3,
                        help="requests used to push alpha past the failure threshold")
    parser.add_argument("--request-timeout", type=int, default=120,
                        help="client-side HTTP timeout in seconds")
    args = parser.parse_args()
    args.slow_ms = args.upstream_timeout_ms + args.latency_margin_ms

    print("Prism degradation drills")
    print(f"  gateway {args.url}  model {args.model}  alpha {args.alpha}  beta {args.beta}")

    print("\n[0] Preflight and reset")
    try:
        for base in (args.alpha, args.beta):
            status, _, _ = http_json("GET", base.rstrip("/") + "/health")
            if status != 200:
                raise RuntimeError(f"mock {base} is not up ({status})")
        clean_mock(args.alpha)
        clean_mock(args.beta)
        args.token = login(args)
        snapshot = health(args)
        record("gateway reachable and admin sign-in accepted", True,
               f"window {snapshot.get('window_seconds')}s")

        # A run that stopped an hour ago leaves nothing behind, but a run from a
        # minute ago leaves failures in the window. Wait them out, do not fail.
        if not (provider_stat(snapshot, "alpha").get("healthy", True)
                and provider_stat(snapshot, "beta").get("healthy", True)):
            wait_for_window(args, int(snapshot.get("window_seconds", 60)) + 2,
                            "start from a clean window")
            snapshot = health(args)
        def state(name):
            entry = provider_stat(snapshot, name)
            if not entry:
                return "no samples"
            return f"healthy={entry.get('healthy')} failed={entry.get('failed')}"

        record("no provider starts degraded",
               provider_stat(snapshot, "alpha").get("healthy", True)
               and provider_stat(snapshot, "beta").get("healthy", True),
               f"alpha {state('alpha')}, beta {state('beta')}")
    except Exception as e:  # noqa: BLE001 - a drill script reports, it does not crash
        print(f"  FAIL  preflight: {e}")
        print("\nStart the mocks and the gateway first (see README, Quick start).")
        sys.exit(1)

    try:
        failover_drill(args)
        timeout_drill(args)
        health_skip_drill(args)
    except Exception as e:  # noqa: BLE001 - always restore the mocks
        print(f"\n  FAIL  drill aborted: {e}")
        RESULTS.append(("FAIL", "drill aborted", str(e)))
    finally:
        restored = []
        for base in (args.alpha, args.beta):
            try:
                restored.append(clean_mock(base))
            except Exception as e:  # noqa: BLE001
                print(f"  FAIL  could not restore {base}: {e}")
                RESULTS.append(("FAIL", f"restore {base}", str(e)))
        if restored:
            print(f"\n  ..    mocks restored: {restored[0]} / {restored[-1]}")

    fails = [r for r in RESULTS if r[0] == "FAIL"]
    print("\n" + "=" * 52)
    print(f"  {len(RESULTS) - len(fails)} passed, {len(fails)} failed")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
