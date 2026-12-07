"""forge — craft and send TCP / UDP / ICMP packets with scapy.

Authorized targets only. Sending raw packets needs root on most systems.
"""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Forge(NetTool):
    spec = ToolSpec(
        id="forge",
        name="Packet Forge",
        category=Category.PACKET,
        danger=Danger.OFFENSIVE,
        summary="Build and send custom TCP/UDP/ICMP packets and show replies.",
        doc="""
        Crafts and sends raw packets with scapy — TCP (with any flag combination),
        UDP, or ICMP — and shows what comes back. Useful for probing firewall
        behaviour (e.g. a bare SYN), testing how a service reacts to odd input, or
        hand-building a packet nmap won't. Needs root. Authorized targets only.
        """,
        requires=["scapy"],
        needs_root=True,
        params=[
            Param("target", required=True, help="Destination host/IP.",
                  placeholder="192.168.1.10"),
            Param("proto", ParamType.CHOICE, default="tcp",
                  choices=["tcp", "udp", "icmp"], help="Packet type to forge."),
            Param("port", ParamType.INT, default=80,
                  help="Destination port (tcp/udp)."),
            Param("flags", default="S",
                  help="TCP flags (S=SYN, A=ACK, F=FIN, R=RST, P=PSH).",
                  placeholder="S"),
            Param("payload", default="", help="Optional payload bytes (udp/tcp)."),
            Param("count", ParamType.INT, default=1, help="How many to send."),
            Param("timeout", ParamType.INT, default=3, help="Reply wait, seconds."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        try:
            from scapy.all import IP, TCP, UDP, ICMP, Raw, sr1  # type: ignore
        except ImportError:
            yield Event.error("scapy not installed — pip install scapy")
            return

        proto = p["proto"]
        if proto == "icmp":
            pkt = IP(dst=target) / ICMP()
            desc = f"ICMP echo -> {target}"
        elif proto == "udp":
            pkt = IP(dst=target) / UDP(dport=p["port"])
            desc = f"UDP -> {target}:{p['port']}"
        else:
            pkt = IP(dst=target) / TCP(dport=p["port"], flags=p["flags"])
            desc = f"TCP[{p['flags']}] -> {target}:{p['port']}"
        if p["payload"]:
            pkt = pkt / Raw(load=p["payload"].encode())

        yield Event.line(f"; forging {desc}  x{p['count']}")
        replies = []
        for i in range(max(1, p["count"])):
            try:
                reply = await run_blocking(sr1, pkt, timeout=p["timeout"], verbose=0)
            except PermissionError:
                yield Event.error("permission denied — raw sockets need root (sudo)")
                return
            except Exception as exc:  # noqa: BLE001
                yield Event.error(f"{type(exc).__name__}: {exc}")
                return
            if reply is None:
                yield Event.line(f"[{i+1}] no reply (filtered/timeout)")
            else:
                summary = reply.summary()
                yield Event.line(f"[{i+1}] {summary}")
                replies.append(summary)
        yield Event.result({"sent": p["count"], "replies": replies},
                           text=f"{len(replies)}/{p['count']} replied")
