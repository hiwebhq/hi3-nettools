"""The :class:`NetTool` base class and shared execution helpers.

A tool implements :meth:`NetTool.run`, an async generator that yields
:class:`Event` objects. That single contract is consumed two ways:

* the CLI iterates it directly and prints each event;
* the server hands it to the job runner, which fans events out to WebSocket
  subscribers and records them for later polling.

Most tools shell out to a system binary; :func:`run_subprocess` streams its
stdout/stderr line by line so the dashboard console updates live.
"""
from __future__ import annotations

import asyncio
import shlex
from abc import ABC, abstractmethod
from typing import AsyncIterator

from .models import Event, ToolSpec


class NetTool(ABC):
    """Base class for every capability. Subclasses set ``spec`` and ``run``."""

    #: Static description used to build the CLI and dashboard. Subclasses
    #: override this with a concrete :class:`ToolSpec`.
    spec: ToolSpec

    @abstractmethod
    async def run(self, **params) -> AsyncIterator[Event]:  # pragma: no cover
        """Execute the tool, yielding :class:`Event`s as work proceeds.

        ``params`` are already coerced to their declared types. Implementations
        should yield a terminal :meth:`Event.status` (``"done"``) or
        :meth:`Event.error` so consumers know when the stream is finished.
        """
        raise NotImplementedError
        yield  # noqa: make this an async generator for type checkers

    # -- helpers available to every tool -------------------------------------

    def _coerce(self, params: dict) -> dict:
        """Apply each param's declared type + default to a raw dict."""
        out = {}
        by_name = {p.name: p for p in self.spec.params}
        for p in self.spec.params:
            out[p.name] = p.coerce(params.get(p.name, p.default))
        # pass through anything extra untouched
        for k, v in params.items():
            if k not in by_name:
                out[k] = v
        return out


async def run_subprocess(
    cmd: list[str],
    *,
    label: str | None = None,
    timeout: float | None = None,
) -> AsyncIterator[Event]:
    """Run ``cmd`` and stream combined stdout/stderr as LINE events.

    Yields a final STATUS event: ``"done"`` on exit 0, else an ERROR event with
    the return code. Never raises for a non-zero exit — the caller decides.
    """
    shown = label or " ".join(shlex.quote(c) for c in cmd)
    yield Event.line(f"$ {shown}")
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
        )
    except FileNotFoundError:
        yield Event.error(f"command not found: {cmd[0]!r} — is it installed and on PATH?")
        return
    except PermissionError:
        yield Event.error(f"permission denied running {cmd[0]!r} — try with sudo")
        return

    assert proc.stdout is not None
    try:
        while True:
            try:
                raw = await asyncio.wait_for(proc.stdout.readline(), timeout=timeout)
            except asyncio.TimeoutError:
                proc.kill()
                yield Event.error(f"timed out after {timeout}s")
                await proc.wait()
                return
            if not raw:
                break
            yield Event.line(raw.decode("utf-8", "replace").rstrip("\n"))
        rc = await proc.wait()
    except asyncio.CancelledError:
        proc.kill()
        await proc.wait()
        raise

    if rc == 0:
        yield Event.status("done")
    else:
        yield Event.error(f"exited with code {rc}")


async def run_blocking(fn, *args, **kwargs):
    """Run a blocking callable (scapy, dnspython) off the event loop."""
    loop = asyncio.get_running_loop()
    return await loop.run_in_executor(None, lambda: fn(*args, **kwargs))
