"""ssh — run a command on a remote host over SSH and stream its output.

This is the non-interactive command runner that backs the CLI, the dashboard,
and network-engine mode. It drives the system ``ssh`` client, so it uses the
same key, agent, and config you already have. For a live interactive shell,
use the SSH Terminal in the Android app, which opens a PTY straight from the
device.
"""
from __future__ import annotations

import shutil
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Ssh(NetTool):
    spec = ToolSpec(
        id="ssh",
        name="SSH Run",
        category=Category.SHELL,
        danger=Danger.ACTIVE,
        summary="Log into a host over SSH and run a command, streaming its output.",
        doc="""
        Opens an SSH connection to a host you have access to and runs one
        command (or a short `;`-joined sequence), streaming stdout and stderr
        back live. It drives the system `ssh` client, so your existing keys,
        agent, and ~/.ssh/config all apply.

        Authentication: key or agent auth works with no secret here (the runner
        uses BatchMode so it never hangs on a prompt). For password auth, set
        `password`; that path needs `sshpass` installed on the engine host.

        Host keys are accepted on first use (accept-new) so automation does not
        stall, and the host key is recorded in your known_hosts.

        This runs a single command and returns. For an interactive session
        (a live shell, paging, TUIs), use the SSH Terminal in the Android app,
        which connects a PTY directly from the device.
        """,
        requires=["ssh"],
        params=[
            Param("host", required=True, help="Hostname or IP to connect to.",
                  placeholder="10.0.0.5"),
            Param("user", required=True, help="Username to log in as.",
                  placeholder="root"),
            Param("command", required=True, help="Command to run on the host.",
                  placeholder="uname -a; id"),
            Param("port", ParamType.INT, default=22, help="SSH port."),
            Param("key_path", help="Path to a private key file (optional).",
                  placeholder="~/.ssh/id_ed25519"),
            Param("password", help="Password (needs sshpass on the engine host). "
                  "Leave blank to use key/agent auth."),
            Param("timeout", ParamType.INT, default=20,
                  help="Connect timeout in seconds."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        host = (p.get("host") or "").strip()
        user = (p.get("user") or "").strip()
        command = (p.get("command") or "").strip()
        if not host or not user or not command:
            yield Event.error("host, user, and command are required")
            return

        if shutil.which("ssh") is None:
            yield Event.error("the 'ssh' client is not installed on this host")
            return

        port = str(p.get("port") or 22)
        timeout = str(p.get("timeout") or 20)
        key_path = (p.get("key_path") or "").strip()
        password = (p.get("password") or "").strip()

        base = [
            "ssh",
            "-o", "StrictHostKeyChecking=accept-new",
            "-o", f"ConnectTimeout={timeout}",
            "-p", port,
        ]
        if key_path:
            base += ["-i", key_path]

        if password:
            if shutil.which("sshpass") is None:
                yield Event.error(
                    "password auth needs 'sshpass' (brew install hudochenkov/sshpass/sshpass, "
                    "or apt install sshpass). Use key/agent auth instead, or install it.")
                return
            # sshpass feeds the password; BatchMode would disable password auth.
            cmd = ["sshpass", "-p", password] + base + [f"{user}@{host}", command]
            label = f"ssh -p {port} {user}@{host} {command}"
        else:
            # No secret here: rely on key/agent auth and never block on a prompt.
            cmd = base + ["-o", "BatchMode=yes", f"{user}@{host}", command]
            label = " ".join(cmd)

        async for ev in run_subprocess(cmd, label=label, timeout=120):
            yield ev
