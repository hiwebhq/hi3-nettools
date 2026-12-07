"""bruteforce — online credential testing against a service, via THC-hydra.

Drives hydra to test credentials against SSH/FTP/RDP/SMB/HTTP/etc. Supply a
single username/password or wordlist files. Authorized targets only — this is a
noisy, active attack that can lock accounts.
"""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

_SERVICES = ["ssh", "ftp", "rdp", "smb", "telnet", "mysql", "postgres", "vnc",
             "http-get", "http-post-form"]


class BruteForce(NetTool):
    spec = ToolSpec(
        id="bruteforce",
        name="Credential Brute",
        category=Category.EXPLOIT,
        danger=Danger.OFFENSIVE,
        summary="Test credentials against a service (SSH/FTP/RDP/…) with THC-hydra.",
        requires=["hydra"],
        doc="""
        Runs THC-hydra to try credentials against a network service. Give a single
        username (`username`) or a userlist file (`userlist`), and likewise a single
        password (`password`) or a `passlist` file — at least one of each is required.

        Supported `service` values include ssh, ftp, rdp, smb, telnet, mysql,
        postgres, vnc, http-get. For http-post-form you must pass the form string
        hydra expects via `extra`.

        This is loud and active: it can trigger lockouts and alerts. Use only against
        targets you are authorized to test, and prefer tight wordlists.
        """,
        params=[
            Param("target", required=True, help="Host/IP to attack.", placeholder="192.168.1.10"),
            Param("service", ParamType.CHOICE, default="ssh", choices=_SERVICES,
                  help="Service/module to attack."),
            Param("username", default="", help="Single username."),
            Param("userlist", default="", help="Path to a username wordlist (-L)."),
            Param("password", default="", help="Single password."),
            Param("passlist", default="", help="Path to a password wordlist (-P)."),
            Param("port", ParamType.INT, default=0, help="Non-default port (optional)."),
            Param("tasks", ParamType.INT, default=16, help="Parallel tasks (-t)."),
            Param("stop_on_first", ParamType.BOOL, default=True,
                  help="Stop at the first valid pair (-f)."),
            Param("extra", default="", help="Extra hydra args (e.g. http-post-form string)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        if not p["target"]:
            yield Event.error("target is required")
            return
        if not (p["username"] or p["userlist"]):
            yield Event.error("provide a username or a userlist")
            return
        if not (p["password"] or p["passlist"]):
            yield Event.error("provide a password or a passlist")
            return

        cmd = ["hydra"]
        cmd += (["-l", p["username"]] if p["username"] else ["-L", p["userlist"]])
        cmd += (["-p", p["password"]] if p["password"] else ["-P", p["passlist"]])
        if p["port"]:
            cmd += ["-s", str(p["port"])]
        cmd += ["-t", str(p["tasks"])]
        if p["stop_on_first"]:
            cmd.append("-f")
        cmd += ["-I"]  # ignore an existing restore file
        if p["extra"]:
            cmd += p["extra"].split()
        cmd += [p["target"], p["service"]]

        yield Event.line("; hydra is active and noisy — authorized targets only")
        async for ev in run_subprocess(cmd, timeout=3600):
            yield ev
