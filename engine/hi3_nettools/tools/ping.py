"""ping — reachability and round-trip time, by wrapping the system `ping`."""
from __future__ import annotations

import platform
import re
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, EventType, Param, ParamType, ToolSpec
from ..view import latency, stat, stats, view

_RTT_RE = re.compile(r"time[=<]\s*([\d.]+)\s*ms", re.IGNORECASE)
_LOSS_RE = re.compile(r"([\d.]+)%\s*(?:packet )?loss", re.IGNORECASE)
_RECV_RE = re.compile(r"(\d+)\s+(?:packets\s+)?received", re.IGNORECASE)
_SENT_RE = re.compile(r"(\d+)\s+packets transmitted", re.IGNORECASE)


class Ping(NetTool):
    spec = ToolSpec(
        id="ping",
        name="Ping",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Check host reachability and measure round-trip time.",
        doc="""
        Sends ICMP echo requests to a host and reports each reply and its
        round-trip time, then a loss/latency summary. It is safe and needs no privileges.
        Use it first to confirm a target is up before scanning it.
        """,
        requires=["ping"],
        params=[
            Param("target", required=True, help="Hostname or IP to ping.",
                  placeholder="1.1.1.1"),
            Param("count", ParamType.INT, default=4, help="Number of echo requests."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        count = str(p["count"])
        flag = "-n" if platform.system() == "Windows" else "-c"
        rtts: list[float] = []
        loss = None
        recv = sent = None
        async for ev in run_subprocess(["ping", flag, count, target], timeout=60):
            yield ev
            if ev.type is EventType.LINE:
                m = _RTT_RE.search(ev.text)
                if m:
                    rtts.append(float(m.group(1)))
                lm = _LOSS_RE.search(ev.text)
                if lm:
                    loss = float(lm.group(1))
                rm = _RECV_RE.search(ev.text)
                if rm:
                    recv = int(rm.group(1))
                sm = _SENT_RE.search(ev.text)
                if sm:
                    sent = int(sm.group(1))

        if rtts or loss is not None:
            avg = sum(rtts) / len(rtts) if rtts else 0.0
            loss_val = loss if loss is not None else 0.0
            loss_tone = "good" if loss_val <= 0 else ("warn" if loss_val < 50 else "bad")
            blocks = [stats(
                stat("Received", f"{recv if recv is not None else len(rtts)}/{sent or count}"),
                stat("Loss", f"{loss_val:.0f}%", loss_tone),
                stat("Avg RTT", f"{avg:.1f} ms" if rtts else "-"),
            )]
            if rtts:
                jit = (sum(abs(b - a) for a, b in zip(rtts, rtts[1:])) / (len(rtts) - 1)
                       if len(rtts) > 1 else 0.0)
                blocks.append(latency(
                    "Round-trip (ms)", rtts,
                    caption=f"min {min(rtts):.1f} · avg {avg:.1f} · max {max(rtts):.1f} "
                            f"· jitter {jit:.1f} ms"))
            yield Event.result({"rtts": rtts, "loss": loss_val, "view": view(*blocks)},
                               text=f"{loss_val:.0f}% loss")
