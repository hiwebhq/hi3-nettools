"""Probe which external engines are available on this host.

Tools declare what they need via ``ToolSpec.requires`` using the ids below. The
dashboard greys out tools whose engines are missing and shows this table on the
Device/Status view.
"""
from __future__ import annotations

import importlib.util
import platform
import shutil

# id -> (kind, locator). kind "bin" -> shutil.which; "py" -> import check.
_ENGINES: dict[str, tuple[str, str]] = {
    "ping": ("bin", "ping"),
    "traceroute": ("bin", "tracert" if platform.system() == "Windows" else "traceroute"),
    "nmap": ("bin", "nmap"),
    "tcpdump": ("bin", "tcpdump"),
    "scapy": ("py", "scapy"),
    "dnspython": ("py", "dns"),
    "mitmproxy": ("py", "mitmproxy"),
    "hydra": ("bin", "hydra"),
    "pymetasploit3": ("py", "pymetasploit3"),
    "ssh": ("bin", "ssh"),
    "sshpass": ("bin", "sshpass"),
}


def _present(kind: str, locator: str) -> bool:
    if kind == "bin":
        return shutil.which(locator) is not None
    return importlib.util.find_spec(locator) is not None


def engine_status() -> dict[str, bool]:
    """Return ``{engine_id: installed?}`` for every known engine."""
    return {eid: _present(kind, loc) for eid, (kind, loc) in _ENGINES.items()}


def missing(requires: list[str]) -> list[str]:
    """Of the engine ids a tool requires, which are not installed."""
    status = engine_status()
    return [r for r in requires if not status.get(r, False)]
