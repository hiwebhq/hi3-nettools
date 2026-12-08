"""dns — forward / reverse / record lookups via dnspython (nslookup/dig-style)."""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import stat, stats, table, view


class Dns(NetTool):
    spec = ToolSpec(
        id="dns",
        name="DNS Lookup",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Resolve DNS records (A/AAAA/MX/NS/TXT/…) or do a reverse PTR lookup.",
        doc="""
        Queries DNS for a name and record type, or does a reverse (PTR) lookup of an
        IP. Optionally target a specific resolver instead of the system one, handy
        for comparing what different DNS servers return, or confirming a dnsspoof.
        """,
        requires=["dnspython"],
        params=[
            Param("name", required=True, help="Domain name, or an IP for reverse lookup.",
                  placeholder="example.com"),
            Param("record", ParamType.CHOICE, default="A",
                  choices=["A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "PTR"],
                  help="Record type. PTR does a reverse lookup of an IP."),
            Param("server", help="Optional resolver to query (default: system).",
                  placeholder="8.8.8.8"),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        name = p["name"]
        if not name:
            yield Event.error("name is required")
            return
        try:
            import dns.resolver
            import dns.reversename
        except ImportError:
            yield Event.error("dnspython not installed — pip install dnspython")
            return

        rtype = p["record"]
        resolver = dns.resolver.Resolver()
        if p.get("server"):
            resolver.nameservers = [p["server"]]
            yield Event.line(f"; using resolver {p['server']}")

        query_name = name
        if rtype == "PTR":
            query_name = str(dns.reversename.from_address(name))
            yield Event.line(f"; reverse lookup {name} -> {query_name}")

        yield Event.line(f"; {rtype} {query_name}")
        try:
            answers = await run_blocking(resolver.resolve, query_name, rtype)
        except Exception as exc:  # NXDOMAIN, NoAnswer, Timeout, …
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        records = [r.to_text() for r in answers]
        for r in records:
            yield Event.line(f"{query_name}\t{rtype}\t{r}")
        rows = [[query_name, rtype, r] for r in records]
        yield Event.result(
            {"name": query_name, "type": rtype, "records": records,
             "view": view(
                 stats(stat("Records", len(records))),
                 table(["Name", "Type", "Data"], rows, title=f"{rtype} records", ip_col=2),
             )},
            text=f"{len(records)} record(s)")
