"""speedtest — measure internet latency, download, and upload throughput.

Uses Cloudflare's open speed endpoints (speed.cloudflare.com). It sends only the
sizing request; no account or identifying data. Results are a rough field
measurement, not a lab benchmark.
"""
from __future__ import annotations

import time
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

_DOWN = "https://speed.cloudflare.com/__down?bytes={n}"
_UP = "https://speed.cloudflare.com/__up"
# A plain browser-like UA; the endpoint 403s unknown clients. No identifying data.
_UA = "Mozilla/5.0 (compatible; hi3-nettools)"


def _request(url: str, data: bytes | None = None) -> urllib.request.Request:
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET")
    req.add_header("User-Agent", _UA)
    if data is not None:
        req.add_header("Content-Type", "application/octet-stream")
    return req


def _latency(samples: int) -> tuple[float, float]:
    """Return (min_ms, avg_ms) from small timed requests."""
    times = []
    for _ in range(samples):
        t0 = time.perf_counter()
        with urllib.request.urlopen(_request(_DOWN.format(n=1)), timeout=10) as r:
            r.read()
        times.append((time.perf_counter() - t0) * 1000)
    return (min(times), sum(times) / len(times))


def _download(nbytes: int) -> float:
    """Return Mbps for downloading nbytes."""
    t0 = time.perf_counter()
    got = 0
    with urllib.request.urlopen(_request(_DOWN.format(n=nbytes)), timeout=60) as r:
        while True:
            chunk = r.read(65536)
            if not chunk:
                break
            got += len(chunk)
    dt = time.perf_counter() - t0
    return (got * 8) / dt / 1e6 if dt > 0 else 0.0


def _upload(nbytes: int) -> float:
    """Return Mbps for uploading nbytes."""
    t0 = time.perf_counter()
    with urllib.request.urlopen(_request(_UP, data=b"0" * nbytes), timeout=60) as r:
        r.read()
    dt = time.perf_counter() - t0
    return (nbytes * 8) / dt / 1e6 if dt > 0 else 0.0


class SpeedTest(NetTool):
    spec = ToolSpec(
        id="speedtest",
        name="Speed Test",
        category=Category.DIAGNOSTICS,
        danger=Danger.SAFE,
        summary="Measure internet latency, download, and upload speed.",
        doc="""
        Measures your internet connection: latency (round-trip to the test
        server), download throughput, and upload throughput, in Mbps. Uses
        Cloudflare's public speed endpoints. Pick smaller sizes on a slow or
        metered link. This measures the path to Cloudflare's edge, so it is a
        practical field reading rather than a certified benchmark.
        """,
        params=[
            Param("down_mb", ParamType.INT, default=25,
                  help="Download sample size in MB."),
            Param("up_mb", ParamType.INT, default=10,
                  help="Upload sample size in MB."),
            Param("pings", ParamType.INT, default=5,
                  help="Latency samples."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        down = max(1, int(p["down_mb"])) * 1_000_000
        up = max(1, int(p["up_mb"])) * 1_000_000
        pings = max(1, int(p["pings"]))

        try:
            yield Event.line("measuring latency …")
            lo, avg = await run_blocking(_latency, pings)
            yield Event.line(f"  latency: {lo:.0f} ms min, {avg:.0f} ms avg")

            yield Event.line(f"measuring download ({down // 1_000_000} MB) …")
            dmbps = await run_blocking(_download, down)
            yield Event.line(f"  download: {dmbps:.1f} Mbps")

            yield Event.line(f"measuring upload ({up // 1_000_000} MB) …")
            umbps = await run_blocking(_upload, up)
            yield Event.line(f"  upload: {umbps:.1f} Mbps")

            yield Event.result(
                {"latency_ms": round(avg, 1), "download_mbps": round(dmbps, 1),
                 "upload_mbps": round(umbps, 1)},
                text=f"{dmbps:.1f}↓ / {umbps:.1f}↑ Mbps, {avg:.0f} ms",
            )
            yield Event.status("done")
        except Exception as e:  # noqa: BLE001
            yield Event.error(f"speed test failed: {e}")
