"""services — discover devices and the services they advertise on the LAN.

Listens for the names devices broadcast about themselves: mDNS/Bonjour (printers,
AirPlay, Chromecast, SSH, SMB, …) and SSDP/UPnP (smart TVs, routers, media
servers). Turns a bare host list into a labelled inventory, with a best-effort
device-type guess. Multicast UDP, no root.
"""
from __future__ import annotations

import asyncio
import socket
import struct
import time
from typing import AsyncIterator

from ..base import NetTool
from ..devid import guess_device_type
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import stat, stats, table, view

_MDNS_ADDR = ("224.0.0.251", 5353)
_SSDP_ADDR = ("239.255.255.250", 1900)

# Service types worth asking about directly (many devices only answer specifics).
_MDNS_TYPES = [
    "_services._dns-sd._udp.local",
    "_http._tcp.local", "_https._tcp.local", "_ssh._tcp.local",
    "_workstation._tcp.local", "_smb._tcp.local", "_afpovertcp._tcp.local",
    "_ipp._tcp.local", "_printer._tcp.local", "_pdl-datastream._tcp.local",
    "_airplay._tcp.local", "_raop._tcp.local", "_googlecast._tcp.local",
    "_spotify-connect._tcp.local", "_sonos._tcp.local", "_hap._tcp.local",
    "_homekit._tcp.local", "_companion-link._tcp.local", "_device-info._tcp.local",
]


def _encode_name(name: str) -> bytes:
    out = b""
    for label in name.split("."):
        if label:
            out += bytes([len(label)]) + label.encode()
    return out + b"\x00"


def _mdns_query(names: list[str]) -> bytes:
    # One query, many PTR questions. ID 0, standard query.
    header = struct.pack(">HHHHHH", 0, 0, len(names), 0, 0, 0)
    body = b""
    for n in names:
        body += _encode_name(n) + struct.pack(">HH", 12, 1)  # QTYPE PTR, QCLASS IN
    return header + body


def _read_name(buf: bytes, off: int) -> tuple[str, int]:
    labels = []
    jumped = False
    end = off
    while True:
        if off >= len(buf):
            break
        length = buf[off]
        if length == 0:
            off += 1
            if not jumped:
                end = off
            break
        if length & 0xC0 == 0xC0:  # pointer
            ptr = ((length & 0x3F) << 8) | buf[off + 1]
            if not jumped:
                end = off + 2
            off = ptr
            jumped = True
            continue
        labels.append(buf[off + 1: off + 1 + length].decode("utf-8", "replace"))
        off += 1 + length
    return ".".join(labels), (end if jumped else off)


def _parse_mdns(buf: bytes) -> dict:
    """Return {host: {"names": set, "addrs": set}} from one mDNS packet."""
    out: dict = {}
    try:
        qd, an, ns, ar = struct.unpack(">HHHH", buf[4:12])
        off = 12
        for _ in range(qd):
            _, off = _read_name(buf, off)
            off += 4
        recs: list[tuple[str, int, bytes, int]] = []
        for _ in range(an + ns + ar):
            name, off = _read_name(buf, off)
            rtype, rclass, ttl, rdlen = struct.unpack(">HHIH", buf[off:off + 10])
            off += 10
            rdata = buf[off:off + rdlen]
            recs.append((name, rtype, rdata, off))
            off += rdlen
        # Collect service instance names and A records.
        names: set[str] = set()
        addrs: dict[str, str] = {}
        for name, rtype, rdata, roff in recs:
            if rtype == 12:  # PTR
                inst, _ = _read_name(buf, roff)
                names.add(inst)
                names.add(name)
            elif rtype == 1 and len(rdata) == 4:  # A
                addrs[name] = socket.inet_ntoa(rdata)
            elif rtype == 33:  # SRV -> target host
                try:
                    tgt, _ = _read_name(buf, roff + 6)
                    names.add(name)
                except Exception:  # noqa: BLE001
                    pass
        return {"names": names, "addrs": addrs}
    except Exception:  # noqa: BLE001
        return out


def _collect_mdns(duration: float) -> dict:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
    sock.settimeout(0.5)
    instances: set[str] = set()
    addr_names: dict[str, set[str]] = {}
    try:
        sock.sendto(_mdns_query(_MDNS_TYPES), _MDNS_ADDR)
        t_end = time.time() + duration
        while time.time() < t_end:
            try:
                data, src = sock.recvfrom(9000)
            except socket.timeout:
                continue
            parsed = _parse_mdns(data)
            for n in parsed.get("names", set()):
                if n.endswith(".local") and not n.startswith("_"):
                    instances.add(n)
            for host, ip in parsed.get("addrs", {}).items():
                addr_names.setdefault(ip, set()).add(host)
    finally:
        sock.close()
    return {"instances": instances, "addrs": addr_names}


def _collect_ssdp(duration: float) -> list[dict]:
    msg = (
        "M-SEARCH * HTTP/1.1\r\n"
        "HOST: 239.255.255.250:1900\r\n"
        'MAN: "ssdp:discover"\r\n'
        "MX: 2\r\n"
        "ST: ssdp:all\r\n\r\n"
    ).encode()
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
    sock.settimeout(0.5)
    seen: dict[str, dict] = {}
    try:
        sock.sendto(msg, _SSDP_ADDR)
        t_end = time.time() + duration
        while time.time() < t_end:
            try:
                data, src = sock.recvfrom(4096)
            except socket.timeout:
                continue
            headers = {}
            for line in data.decode("utf-8", "replace").split("\r\n")[1:]:
                if ":" in line:
                    k, _, v = line.partition(":")
                    headers[k.strip().upper()] = v.strip()
            ip = src[0]
            entry = seen.setdefault(ip, {"ip": ip, "server": "", "st": set(), "location": ""})
            entry["server"] = entry["server"] or headers.get("SERVER", "")
            entry["location"] = entry["location"] or headers.get("LOCATION", "")
            if headers.get("ST"):
                entry["st"].add(headers["ST"])
    finally:
        sock.close()
    return list(seen.values())


class Services(NetTool):
    spec = ToolSpec(
        id="services",
        name="Service Discovery",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="Find devices and the services they advertise (mDNS/Bonjour + SSDP/UPnP).",
        doc="""
        Discovers devices by the names and services they broadcast, the way Fing
        recognises equipment. It asks over mDNS/Bonjour (AirPlay, Chromecast,
        printers, SSH, SMB, HomeKit, …) and SSDP/UPnP (smart TVs, routers, media
        servers), then lists what answered with a best-effort device-type guess.
        Multicast on the local link, no root; results depend on what each device
        chooses to advertise.
        """,
        params=[
            Param("duration", ParamType.INT, default=4,
                  help="Seconds to listen for responses."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        from ..base import run_blocking
        p = self._coerce(params)
        dur = max(2, int(p["duration"]))

        yield Event.line(f"listening {dur}s for mDNS + SSDP announcements …")
        mdns, ssdp = await asyncio.gather(
            run_blocking(_collect_mdns, float(dur)),
            run_blocking(_collect_ssdp, float(dur)),
        )

        dev_rows: list[list[str]] = []
        yield Event.line("")
        yield Event.line("=== mDNS / Bonjour ===")
        instances = sorted(mdns["instances"])
        if not instances:
            yield Event.line("; nothing answered (some networks block multicast)")
        for inst in instances:
            svc_types = [t for t in _MDNS_TYPES if t.rsplit(".local", 1)[0] in inst]
            kind = guess_device_type(services=[inst] + svc_types)
            label = f"  {inst}"
            if kind:
                label += f"   [{kind}]"
            yield Event.line(label)
        for ip, names in sorted(mdns["addrs"].items()):
            yield Event.line(f"  {ip}  ({', '.join(sorted(names))})")
            dev_rows.append([ip, ", ".join(sorted(names)),
                             guess_device_type(services=list(names)) or "-"])

        yield Event.line("")
        yield Event.line("=== SSDP / UPnP ===")
        if not ssdp:
            yield Event.line("; no UPnP devices answered")
        for d in sorted(ssdp, key=lambda x: x["ip"]):
            kind = guess_device_type(services=list(d["st"]), hostname=d["server"])
            extra = f"   [{kind}]" if kind else ""
            yield Event.line(f"  {d['ip']}  {d['server'] or '(device)'}{extra}")
            if d["location"]:
                yield Event.line(f"      {d['location']}")
            dev_rows.append([d["ip"], d["server"] or "(device)", kind or "-"])

        yield Event.result(
            {"mdns": instances, "ssdp": [d["ip"] for d in ssdp],
             "view": view(
                 stats(stat("mDNS", len(instances)), stat("UPnP", len(ssdp))),
                 table(["IP", "Device / service", "Type"], dev_rows,
                       title="Discovered devices", ip_col=0),
             )},
            text=f"{len(instances)} mDNS, {len(ssdp)} UPnP",
        )
        yield Event.status("done")
