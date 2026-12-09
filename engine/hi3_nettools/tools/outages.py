"""outages — recent internet outages worldwide, from IODA.

Lists the countries, regions, or networks with the most internet disruption over
a recent window, using the public IODA API (Internet Outage Detection and
Analysis, Georgia Tech / CAIDA). No API key. Only the query leaves the network;
IODA is a read-only public data source.
"""
from __future__ import annotations

import json
import time
import urllib.parse
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..geoatlas import CENTROIDS
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import geomap, marker, stat, stats, table, view


def _tone(score: float, top: float) -> str:
    """Color by how big the score is next to the worst one in this list."""
    if top <= 0:
        return ""
    frac = score / top
    if frac >= 0.5:
        return "bad"
    if frac >= 0.15:
        return "warn"
    return ""


def _compact(n: float) -> str:
    """A short score, e.g. 46999250 -> '47M', 531509 -> '532K'."""
    n = float(n)
    if n >= 1_000_000_000:
        return f"{n / 1_000_000_000:.1f}B".replace(".0B", "B")
    if n >= 1_000_000:
        return f"{n / 1_000_000:.0f}M"
    if n >= 1_000:
        return f"{n / 1_000:.0f}K"
    return f"{n:.0f}"


_API = "https://api.ioda.inetintel.cc.gatech.edu/v2/outages/summary"


def _fetch(entity_type: str, frm: int, until: int, limit: int, related: str = "") -> dict:
    q = {"from": frm, "until": until, "entityType": entity_type, "limit": limit}
    if related:
        q["relatedTo"] = related
    req = urllib.request.Request(f"{_API}?{urllib.parse.urlencode(q)}",
                                 headers={"User-Agent": "hi3-nettools"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


class Outages(NetTool):
    spec = ToolSpec(
        id="outages",
        name="Internet Outages",
        category=Category.DIAGNOSTICS,
        danger=Danger.SAFE,
        summary="List recent internet outages worldwide, by country, region, or network.",
        doc="""
        Shows where the internet is struggling right now. It asks IODA (the
        Internet Outage Detection and Analysis project at Georgia Tech) for the
        countries, regions, or networks (ASNs) with the most disruption over a
        recent window, ranked worst first. IODA infers outages from three signals:
        BGP routing withdrawals, active ping measurements, and internet background
        traffic. A higher score means a larger or longer disruption. Useful for
        telling a local problem from a regional or ISP-wide one, and for a quick
        read on world internet health. On a country result, tap a dot on the map to
        read its score, drill into that country's regions, or open it on IODA. Needs
        internet access; the data lives online. Source: IODA,
        api.ioda.inetintel.cc.gatech.edu.
        """,
        params=[
            Param("scope", ParamType.CHOICE, default="country",
                  choices=["country", "region", "asn"],
                  help="Group outages by country, region, or network (ASN)."),
            Param("hours", ParamType.INT, default=24,
                  help="Look back this many hours."),
            Param("limit", ParamType.INT, default=15,
                  help="Most entries to list."),
            Param("country", ParamType.STRING, default="",
                  help="Drill into one country's regions by ISO code, e.g. TN. "
                       "Leave blank for the worldwide list."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        scope = p["scope"]
        hours = max(1, int(p["hours"]))
        limit = max(1, min(100, int(p["limit"])))
        country = (p.get("country") or "").strip().upper()
        until = int(time.time())
        frm = until - hours * 3600

        # A country code drills into that country's regions, whatever scope says.
        related = ""
        if country:
            scope = "region"
            related = f"country/{country}"

        yield Event.status("querying IODA")
        where = f"regions in {country}" if country else scope
        yield Event.line(f"=== recent internet outages ({where}, last {hours}h) ===")
        try:
            data = await run_blocking(_fetch, scope, frm, until, limit, related)
        except Exception as e:  # noqa: BLE001
            yield Event.error(f"could not reach IODA: {e}")
            return

        rows = data.get("data") or []
        if not rows:
            yield Event.line("No notable outages reported in this window.")
            yield Event.result({"count": 0, "scope": scope}, text="no outages")
            yield Event.status("done")
            return

        listed = []
        for i, row in enumerate(rows, 1):
            ent = row.get("entity") or {}
            name = ent.get("name", "?")
            code = ent.get("code", "")
            score = (row.get("scores") or {}).get("overall", 0) or 0
            cnt = row.get("event_cnt", 0)
            tag = f" ({code})" if code and code != name else ""
            yield Event.line(
                f"{i:2}. {name}{tag}: {cnt} event{'s' if cnt != 1 else ''}, "
                f"score {score:,.0f}")
            listed.append({"name": name, "code": code, "events": cnt,
                           "score": round(float(score))})

        yield Event.line("")
        yield Event.line("Higher score means more disruption. Source: IODA (Georgia Tech).")
        out_rows = [[o["name"] + (f" ({o['code']})" if o["code"] and o["code"] != o["name"] else ""),
                     o["events"], f"{o['score']:,}"] for o in listed]
        top = max((o["score"] for o in listed), default=0)
        tones = [_tone(o["score"], top) for o in listed]
        worst = max(listed, key=lambda o: o["score"]) if listed else None

        # For a worldwide country list, a map reads better than a table, so lead with
        # it. A country drill-down returns regions, which have no map point, so it
        # stays a table. Entries we cannot place still appear in the table.
        if scope == "country" and not country:
            markers = []
            for o in listed:
                loc = CENTROIDS.get((o["code"] or "").upper())
                if loc:
                    markers.append(marker(loc[0], loc[1], o["name"], float(o["score"]),
                                          _tone(o["score"], top), o["code"]))
            headline = ""
            if worst:
                headline = (f"Worst: {worst['name']} ({_compact(worst['score'])}). "
                            f"{len(listed)} countries affected in the last {hours}h.")
            blocks = [
                stats(stat("Affected countries", len(listed)),
                      stat("On map", len(markers))),
                geomap(f"Outages worldwide (last {hours}h)", markers,
                       ["Name", "Events", "Score"], out_rows, tones, headline),
            ]
        else:
            label = f"regions in {country}" if country else f"{scope}s"
            title = (f"Most disrupted regions in {country} (last {hours}h)" if country
                     else f"Most disrupted (last {hours}h)")
            blocks = [
                stats(stat(f"Affected {label}", len(listed))),
                table(["Name", "Events", "Score"], out_rows, title=title, tones=tones),
            ]
        yield Event.result(
            {"count": len(listed), "scope": scope, "country": country,
             "outages": listed, "view": view(*blocks)},
            text=f"{len(listed)} affected {where}")
        yield Event.status("done")
