"""whois — query a WHOIS server (TCP 43) for a domain or IP, following one referral."""
from __future__ import annotations

import socket
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

_DEFAULT_SERVER = "whois.iana.org"


def _ask(server: str, query: str, timeout: float) -> str:
    with socket.create_connection((server, 43), timeout=timeout) as sock:
        sock.sendall((query + "\r\n").encode("utf-8", "replace"))
        chunks = []
        while True:
            data = sock.recv(4096)
            if not data:
                break
            chunks.append(data)
    return b"".join(chunks).decode("utf-8", "replace")


def _referral(text: str) -> str | None:
    for line in text.splitlines():
        low = line.lower()
        for key in ("refer:", "whois:"):
            if low.strip().startswith(key):
                return line.split(":", 1)[1].strip()
    return None


class Whois(NetTool):
    spec = ToolSpec(
        id="whois",
        name="WHOIS",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Look up registration/ownership for a domain or IP over WHOIS.",
        doc="""
        Queries a WHOIS server (TCP port 43) for a domain or IP and prints the raw
        record: registrar, registrant, name servers, and dates for a domain, or the
        owning network and contacts for an IP. By default it starts at IANA and
        follows one referral to the authoritative registry, so you land on the
        detailed record. Set 'server' to query a specific WHOIS host directly.
        """,
        requires=[],
        params=[
            Param("query", required=True, help="Domain name or IP address.",
                  placeholder="example.com"),
            Param("server", help=f"WHOIS server (default: {_DEFAULT_SERVER}, with referral).",
                  placeholder=_DEFAULT_SERVER),
            Param("timeout", ParamType.INT, default=10, help="Connect/read timeout (seconds)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        query = p["query"]
        if not query:
            yield Event.error("query is required")
            return
        timeout = float(p["timeout"])
        server = p.get("server") or _DEFAULT_SERVER
        yield Event.line(f"; whois {query} @ {server}")
        try:
            text = await run_blocking(_ask, server, query, timeout)
        except Exception as exc:
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        # When starting at IANA (no explicit server), follow one referral.
        if not p.get("server"):
            ref = _referral(text)
            if ref and ref != server:
                yield Event.line(f"; referral -> {ref}")
                try:
                    text = await run_blocking(_ask, ref, query, timeout)
                    server = ref
                except Exception as exc:
                    yield Event.line(f"; referral failed: {exc} (showing IANA record)")

        for line in text.splitlines():
            yield Event.line(line)
        yield Event.result({"query": query, "server": server, "raw": text},
                           text=f"whois via {server}")
