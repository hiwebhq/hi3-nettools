"""http — probe an HTTP(S) endpoint: status, headers, redirect chain, timing."""
from __future__ import annotations

import time
import urllib.error
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import stat, stats, table, view

_UA = "hi3-nettools/http"
_MAX_BODY = 2_000_000  # cap the body we read just to measure its size


class _ChainRedirect(urllib.request.HTTPRedirectHandler):
    """Records each redirect hop while still following it."""

    def __init__(self) -> None:
        self.chain: list[tuple[int, str]] = []

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        self.chain.append((code, newurl))
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def _probe(url: str, method: str, follow: bool, timeout: float) -> dict:
    handler = _ChainRedirect()
    handlers: list = [handler] if follow else [_NoRedirect()]
    opener = urllib.request.build_opener(*handlers)
    req = urllib.request.Request(url, method=method, headers={"User-Agent": _UA})
    started = time.monotonic()
    try:
        resp = opener.open(req, timeout=timeout)
    except urllib.error.HTTPError as exc:
        resp = exc  # an HTTPError is still a response (4xx/5xx)
    elapsed = time.monotonic() - started

    body_len = 0
    if method != "HEAD":
        body = resp.read(_MAX_BODY)
        body_len = len(body)
    headers = list(resp.headers.items())
    return {
        "final_url": resp.geturl(),
        "status": resp.status,
        "reason": resp.reason,
        "version": getattr(resp, "version", 0),
        "headers": headers,
        "redirects": handler.chain,
        "body_len": body_len,
        "elapsed_ms": round(elapsed * 1000, 1),
    }


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


class Http(NetTool):
    spec = ToolSpec(
        id="http",
        name="HTTP Probe",
        category=Category.MAPPING,
        danger=Danger.ACTIVE,
        summary="Request a URL and report status, headers, redirects, and timing.",
        doc="""
        Sends one HTTP(S) request and reports the status line, response headers, the
        redirect chain it followed, the response time, and the body size. Use it to
        check whether a service is up, what server it runs, where it redirects, and
        how fast it answers. HEAD skips the body. Turn off 'follow' to see the first
        hop's raw 3xx instead of the final page.
        """,
        requires=[],
        params=[
            Param("url", required=True, help="Full URL to request.",
                  placeholder="https://example.com"),
            Param("method", ParamType.CHOICE, default="GET", choices=["GET", "HEAD"],
                  help="Request method. HEAD fetches headers only."),
            Param("follow", ParamType.BOOL, default=True,
                  help="Follow redirects to the final response."),
            Param("timeout", ParamType.INT, default=10, help="Per-request timeout (seconds)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        url = p["url"]
        if not url:
            yield Event.error("url is required")
            return
        if "://" not in url:
            url = "http://" + url
        yield Event.line(f"{p['method']} {url}")
        try:
            r = await run_blocking(_probe, url, p["method"], p["follow"], float(p["timeout"]))
        except Exception as exc:  # DNS failure, refused, TLS error, timeout
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        for code, dest in r["redirects"]:
            yield Event.line(f"  {code} -> {dest}")
        ver = {10: "HTTP/1.0", 11: "HTTP/1.1"}.get(r["version"], "HTTP")
        yield Event.line(f"{ver} {r['status']} {r['reason']}  ({r['elapsed_ms']} ms)")
        if r["final_url"] != url:
            yield Event.line(f"final: {r['final_url']}")
        for k, v in r["headers"]:
            yield Event.line(f"{k}: {v}")
        if p["method"] != "HEAD":
            yield Event.line(f"[body {r['body_len']} bytes]")

        status_tone = {2: "good", 3: "warn"}.get(r["status"] // 100, "bad")
        blocks = [stats(
            stat("Status", r["status"], status_tone),
            stat("Time", f"{r['elapsed_ms']} ms"),
            stat("Size", "-" if p["method"] == "HEAD" else f"{r['body_len']} B"),
        )]
        if r["redirects"]:
            blocks.append(table(["Code", "Redirect to"],
                                [[c, d] for c, d in r["redirects"]], title="Redirects"))
        blocks.append(table(["Header", "Value"],
                            [[k, v] for k, v in r["headers"]], title="Response headers"))
        r["view"] = view(*blocks)
        yield Event.result(r, text=f"{r['status']} in {r['elapsed_ms']} ms")
