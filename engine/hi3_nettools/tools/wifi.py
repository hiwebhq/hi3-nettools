"""wifi — scan for nearby Wi-Fi networks (SSID, signal, channel, security).

On the engine host this drives the OS scanner (nmcli on Linux, system_profiler on
macOS). On Android the native app scans directly via WifiManager. Visibility into
the RF around you: access points, their signal, channel, and security.
"""
from __future__ import annotations

import platform
import shutil
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, ToolSpec


class Wifi(NetTool):
    spec = ToolSpec(
        id="wifi",
        name="Wi-Fi Scan",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="List nearby Wi-Fi networks: SSID, signal, channel, security.",
        doc="""
        Scans for Wi-Fi access points in range and lists each one's SSID, signal
        strength, channel, and security. On Linux it uses `nmcli`; on macOS it uses
        `system_profiler`. On the Android app this runs natively through the OS
        Wi-Fi scanner (which needs location permission). Handy for spotting
        rogue APs, channel congestion, and open networks on site.
        """,
        params=[],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        system = platform.system()
        if system == "Linux" and shutil.which("nmcli"):
            cmd = ["nmcli", "-f", "SSID,BSSID,CHAN,SIGNAL,SECURITY", "dev", "wifi", "list"]
            async for ev in run_subprocess(cmd, timeout=30):
                yield ev
            return
        if system == "Darwin" and shutil.which("system_profiler"):
            # Lists the current AP and visible networks on macOS.
            cmd = ["system_profiler", "SPAirPortDataType"]
            async for ev in run_subprocess(cmd, timeout=30):
                yield ev
            return
        yield Event.error(
            "no supported Wi-Fi scanner on this host "
            "(need nmcli on Linux or system_profiler on macOS). "
            "The Android app scans Wi-Fi natively.")
