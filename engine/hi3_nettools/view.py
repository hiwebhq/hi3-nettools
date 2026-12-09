"""view — build the structured result envelope the app renders as tables, stat
tiles, and cards.

A tool attaches a view to its result event:

    from ..view import view, stats, stat, table, card, field
    yield Event.result({..., "view": view(stats(...), table(...))}, text="…")

The app reads ``data["view"]["blocks"]`` and renders each block by its ``kind``.
A client that gets no view falls back to the tool's streamed text lines, so a
view is always optional and never the only copy of the data.

Block kinds:
  stats  a row of labelled numbers (stat tiles)
  table  columns + rows; ``ip_col`` marks a column of IPs the UI makes tappable
  card   a titled list of label/value fields

A ``tone`` of "good", "warn", or "bad" colors a stat or field; "" is neutral.
"""
from __future__ import annotations

from typing import Any, Optional


def stat(label: str, value: Any, tone: str = "") -> dict:
    d: dict[str, Any] = {"label": label, "value": str(value)}
    if tone:
        d["tone"] = tone
    return d


def stats(*items: dict) -> dict:
    return {"kind": "stats", "items": [i for i in items if i]}


def table(columns: list[str], rows: list[list[Any]], title: str = "",
          ip_col: Optional[int] = None, tones: Optional[list[str]] = None) -> dict:
    d: dict[str, Any] = {
        "kind": "table",
        "columns": list(columns),
        "rows": [[str(c) for c in r] for r in rows],
    }
    if title:
        d["title"] = title
    if ip_col is not None:
        d["ip_col"] = ip_col
    if tones is not None:
        d["tones"] = list(tones)   # one tone per row: good/warn/bad/""
    return d


def field(label: str, value: Any, tone: str = "") -> dict:
    d: dict[str, Any] = {"label": label, "value": str(value)}
    if tone:
        d["tone"] = tone
    return d


def card(title: str, fields: list[dict]) -> dict:
    return {"kind": "card", "title": title, "fields": [f for f in fields if f]}


def spark(title: str, values: list, caption: str = "") -> dict:
    """A sparkline: a small bar chart of numeric values with a caption."""
    d: dict[str, Any] = {
        "kind": "spark",
        "title": title,
        "values": [float(v) for v in values],
    }
    if caption:
        d["caption"] = caption
    return d


def node(label: str, ip: str = "", tone: str = "", kind: str = "") -> dict:
    """A node in a topology graph. ``kind`` of "gateway" is drawn distinctly."""
    d: dict[str, Any] = {"label": str(label)}
    if ip:
        d["ip"] = ip
    if tone:
        d["tone"] = tone
    if kind:
        d["kind"] = kind
    return d


def graph(center: dict, nodes: list[dict], title: str = "") -> dict:
    """A radial topology map: a center node with spokes to each host node.
    ``center`` and each entry of ``nodes`` are built with :func:`node`."""
    d: dict[str, Any] = {
        "kind": "graph",
        "center": center,
        "nodes": [n for n in nodes if n],
    }
    if title:
        d["title"] = title
    return d


def host(ip: str, name: str = "", ports: int = 0, kind: str = "") -> dict:
    """One host cell for a :func:`host_map`: ip, optional name, open-port count, kind."""
    d: dict[str, Any] = {"ip": ip}
    if name:
        d["host"] = name
    if ports:
        d["ports"] = ports
    if kind:
        d["kind"] = kind
    return d


def host_map(cidr: str, hosts: list[dict], title: str = "") -> dict:
    """A subnet map: every address slot in ``cidr``, lit by the hosts found.
    Each entry of ``hosts`` is built with :func:`host`."""
    d: dict[str, Any] = {
        "kind": "hostmap",
        "cidr": cidr,
        "hosts": [h for h in hosts if h],
    }
    if title:
        d["title"] = title
    return d


_RISKY_PORTS = {23, 21, 135, 137, 138, 139, 445, 512, 513, 514, 1433, 1521, 3306,
                3389, 5432, 5900, 5901, 5902, 5903, 6379, 9200, 11211, 27017}
_ADMIN_PORTS = {22, 161, 389, 636, 5985, 5986}


def port_tone(port: int) -> str:
    """Exposure tone for a port: bad = risky/plaintext, warn = remote admin, else ""."""
    if port in _RISKY_PORTS:
        return "bad"
    if port in _ADMIN_PORTS:
        return "warn"
    return ""


def chip(label: str, tone: str = "") -> dict:
    """One service chip: a label and a tone keyed to its exposure risk."""
    d: dict[str, Any] = {"label": label}
    if tone:
        d["tone"] = tone
    return d


def chips(title: str, items: list[dict], subtitle: str = "") -> dict:
    """A wrap of service chips, colored by risk. Each item is built with :func:`chip`."""
    d: dict[str, Any] = {"kind": "chips", "chips": [c for c in items if c]}
    if title:
        d["title"] = title
    if subtitle:
        d["subtitle"] = subtitle
    return d


def latency(title: str, samples: list[float], caption: str = "") -> dict:
    """A latency chart: round-trip time per probe as a filled line with an average
    guide. A sample of -1 marks a dropped probe (drawn as a red tick)."""
    d: dict[str, Any] = {"kind": "latency", "title": title, "samples": samples}
    if caption:
        d["caption"] = caption
    return d


def hop(n: int, ip: str, host: str = "", rtt: float = -1.0, lan: bool = False) -> dict:
    """One rung of a traceroute ladder. ``rtt`` in ms, or -1 for no reply.
    ``lan`` marks a hop on a private (local) network."""
    d: dict[str, Any] = {"n": n, "ip": ip or "*"}
    if host:
        d["host"] = host
    if rtt >= 0:
        d["rtt"] = rtt
    if lan:
        d["lan"] = True
    return d


def ladder(title: str, hops: list[dict]) -> dict:
    """A traceroute hop ladder: each hop a rung with a latency bar, drawn top to
    bottom from you to the target. Each entry is built with :func:`hop`."""
    return {"kind": "ladder", "title": title, "hops": hops}


def presence(ip: str, cells: list[bool], up: bool, host: str = "") -> dict:
    """One host row of a :func:`timeline`: its up/down state across recent sweeps."""
    d: dict[str, Any] = {"ip": ip, "up": up, "cells": [1 if c else 0 for c in cells]}
    if host:
        d["host"] = host
    return d


def timeline(title: str, rows: list[dict], sweeps: int) -> dict:
    """A presence timeline: one row per host, up/down across the recent sweeps,
    newest on the right. Each entry is built with :func:`presence`."""
    return {"kind": "timeline", "title": title, "sweeps": sweeps, "rows": rows}


def marker(lat: float, lon: float, label: str, value: float,
           tone: str = "", code: str = "") -> dict:
    """One point on a :func:`geomap`: a location, a label, a magnitude (which sizes
    the dot) and an optional tone (which colors it)."""
    d: dict[str, Any] = {"lat": lat, "lon": lon, "label": label, "value": value}
    if tone:
        d["tone"] = tone
    if code:
        d["code"] = code
    return d


def geomap(title: str, markers: list[dict], columns: list[str],
           rows: list[list], tones: list[str] | None = None,
           headline: str = "") -> dict:
    """A world map of located points, with a Map/Table toggle. ``markers`` are built
    with :func:`marker`; ``columns``/``rows``/``tones`` are the same table shown in
    Table mode. ``headline`` is a one-line summary shown above the map. Entries
    without a known location still appear in the table."""
    d: dict[str, Any] = {"kind": "geomap", "title": title, "markers": markers,
                         "columns": columns, "rows": rows}
    if tones:
        d["tones"] = tones
    if headline:
        d["headline"] = headline
    return d


def seg(label: str, value: int, tone: str = "") -> dict:
    """One slice of a :func:`donut`: a label, a count, and a tone for its color."""
    d: dict[str, Any] = {"label": label, "value": value}
    if tone:
        d["tone"] = tone
    return d


def donut(title: str, segments: list[dict]) -> dict:
    """A severity donut: arcs sized by each segment's share, total in the center.
    Each entry of ``segments`` is built with :func:`seg`."""
    d: dict[str, Any] = {"kind": "donut", "segments": [s for s in segments if s]}
    if title:
        d["title"] = title
    return d


def zone(upto: float, tone: str) -> dict:
    """One tone band of a :func:`gauge`, covering the track up to ``upto``."""
    return {"upto": upto, "tone": tone}


def gauge(label: str, value: float, max: float, zones: list[dict],
          caption: str = "", title: str = "") -> dict:
    """A horizontal gauge: a value on a 0..``max`` track painted in ``zones``.
    Each entry of ``zones`` is built with :func:`zone`."""
    d: dict[str, Any] = {
        "kind": "gauge", "label": label, "value": value, "max": max,
        "zones": [z for z in zones if z],
    }
    if caption:
        d["caption"] = caption
    if title:
        d["title"] = title
    return d


def view(*blocks: dict) -> dict:
    return {"blocks": [b for b in blocks if b]}
