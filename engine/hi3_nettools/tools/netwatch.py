"""netwatch — watch a subnet and report devices joining and leaving.

Sweeps the subnet on an interval and streams a line whenever a host appears or
disappears, so you can see who comes and goes on a network. Runs until you stop
it. Uses ICMP ping (the system `ping`), no root.
"""
from __future__ import annotations

import asyncio
import ipaddress
import platform
import time
from typing import AsyncIterator

from ..base import NetTool
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import presence, stat, stats, table, timeline, view


async def _ping(ip: str, timeout: int) -> bool:
    if platform.system() == "Windows":
        cmd = ["ping", "-n", "1", "-w", str(timeout * 1000), ip]
    else:
        cmd = ["ping", "-c", "1", "-W", str(timeout), ip]
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd, stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.DEVNULL)
        rc = await proc.wait()
        return rc == 0
    except (FileNotFoundError, PermissionError):
        return False


async def _sweep(hosts: list[str], timeout: int, concurrency: int) -> set[str]:
    sem = asyncio.Semaphore(concurrency)
    live: set[str] = set()

    async def one(ip: str) -> None:
        async with sem:
            if await _ping(ip, timeout):
                live.add(ip)

    await asyncio.gather(*(one(h) for h in hosts))
    return live


class NetWatch(NetTool):
    spec = ToolSpec(
        id="netwatch",
        name="Network Watch",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="Watch a subnet and alert when devices join or leave.",
        doc="""
        Repeatedly sweeps a subnet and reports each change: a host that appears
        (joined) or one that stops answering (left). Good for seeing who is on a
        network over time, or catching a new device the moment it connects. It
        keeps running and streaming changes until you stop it. The first sweep
        establishes the baseline; later sweeps report only differences.
        """,
        params=[
            Param("cidr", required=True, help="Subnet to watch, in CIDR.",
                  placeholder="192.168.1.0/24"),
            Param("interval", ParamType.INT, default=30,
                  help="Seconds between sweeps."),
            Param("timeout", ParamType.INT, default=1,
                  help="Per-host ping timeout in seconds."),
            Param("max_hosts", ParamType.INT, default=1024,
                  help="Safety cap on hosts per sweep."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        try:
            net = ipaddress.ip_network(p["cidr"], strict=False)
        except ValueError as e:
            yield Event.error(f"bad CIDR: {e}")
            return
        hosts = [str(h) for h in net.hosts()][: int(p["max_hosts"])]
        if not hosts:
            yield Event.error("no hosts in range")
            return
        interval = max(5, int(p["interval"]))
        timeout = max(1, int(p["timeout"]))

        yield Event.line(f"watching {p['cidr']} ({len(hosts)} hosts), "
                         f"every {interval}s. Stop to end.")
        known: set[str] = set()
        first = True
        # Accumulated change log, newest first, for the structured view.
        change_rows: list[list[str]] = []
        change_tones: list[str] = []
        # Per-host presence across sweeps (ordered by first appearance), for the timeline.
        seen: dict[str, list[bool]] = {}
        sweep_count = 0

        def _ip_key(s: str) -> tuple:
            return tuple(int(x) for x in s.split("."))

        try:
            while True:
                t0 = time.time()
                live = await _sweep(hosts, timeout, concurrency=64)
                sweep_count += 1
                for ip in live:
                    seen.setdefault(ip, [False] * (sweep_count - 1))
                for ip, cells in seen.items():
                    cells.append(ip in live)
                    if len(cells) > 60:
                        del cells[0]
                if first:
                    for ip in sorted(live, key=lambda s: tuple(int(x) for x in s.split("."))):
                        yield Event.line(f"  baseline: {ip}")
                    yield Event.line(f"· baseline is {len(live)} host(s)")
                    first = False
                else:
                    joined = live - known
                    left = known - live
                    for ip in sorted(joined):
                        hms = time.strftime("%H:%M:%S")
                        yield Event.line(f"+ {hms}  {ip} joined")
                        change_rows.insert(0, [hms, ip, "joined"])
                        change_tones.insert(0, "good")
                    for ip in sorted(left):
                        hms = time.strftime("%H:%M:%S")
                        yield Event.line(f"- {hms}  {ip} left")
                        change_rows.insert(0, [hms, ip, "left"])
                        change_tones.insert(0, "bad")
                known = live
                span = min(sweep_count, 60)
                tl_rows = [presence(ip, seen[ip], seen[ip][-1] if seen[ip] else False)
                           for ip in sorted(seen, key=_ip_key)[:60]]
                plural = "" if span == 1 else "s"
                yield Event.result(
                    {"up": len(live), "changes": len(change_rows),
                     "view": view(
                         stats(stat("Hosts up", len(live)),
                               stat("Changes", len(change_rows))),
                         timeline(f"Presence (last {span} sweep{plural})", tl_rows, span),
                         table(["Time", "Host", "Event"], change_rows[:50],
                               title="Changes (newest first)", ip_col=1,
                               tones=change_tones[:50]))},
                    text=f"{len(live)} up, {len(change_rows)} change(s)")
                elapsed = time.time() - t0
                await asyncio.sleep(max(0.0, interval - elapsed))
        except asyncio.CancelledError:
            yield Event.line("· stopped")
            raise
