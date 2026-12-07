"""assess — an AI read on scan output: a plain-English risk summary.

Feeds the output of a scan (or a quick built-in port sweep of a target) to
Claude and streams back an assessment: what the host looks like, what is
exposed, and what to look at first. This is an analysis layer over findings you
already gathered, not a scanner itself.

The findings you pass are sent to the Anthropic API (api.anthropic.com) to be
analysed. Only the text you give it leaves the machine. Set the API key in
`settings` (anthropic_api_key) or the ANTHROPIC_API_KEY environment variable.
"""
from __future__ import annotations

import json
import os
import socket
import urllib.error
import urllib.request
from typing import AsyncIterator

from .. import config
from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

_API_URL = "https://api.anthropic.com/v1/messages"
_API_VERSION = "2026-10-21"
_DEFAULT_MODEL = "claude-haiku-5-5"

# A short, dependency-free top-ports sweep used when a bare target is given.
_TOP_PORTS = [21, 22, 23, 25, 53, 80, 110, 139, 143, 443, 445, 993, 995,
              1723, 3306, 3389, 5900, 8080]
_SERVICES = {
    21: "ftp", 22: "ssh", 23: "telnet", 25: "smtp", 53: "dns", 80: "http",
    110: "pop3", 139: "netbios", 143: "imap", 443: "https", 445: "smb",
    993: "imaps", 995: "pop3s", 1723: "pptp", 3306: "mysql", 3389: "rdp",
    5900: "vnc", 8080: "http-alt",
}

_FOCUS = {
    "summary": (
        "Write a concise plain-English assessment: what this host or network "
        "appears to be, which services are exposed, and the most notable "
        "security observations."
    ),
    "risks": (
        "Produce a prioritised list of security risks, highest severity first. "
        "For each, give the issue, why it matters, and a severity of high, "
        "medium, or low."
    ),
    "remediation": (
        "Produce concrete remediation steps for the issues visible in the "
        "findings, ordered by impact, with the specific action to take for each."
    ),
    "report": (
        "Write a short assessment suitable for a report: a one-paragraph "
        "overview, the key findings as bullets, and recommended next steps."
    ),
}

_SYSTEM = (
    "You are a senior network security analyst reviewing output from network "
    "scanning tools during an authorised penetration test. {focus} Base every "
    "statement strictly on the findings provided; do not invent hosts, ports, "
    "or services that are not present. If the findings are empty or "
    "inconclusive, say so plainly rather than speculating. Keep it tight and "
    "skip filler."
)


def _sweep(target: str, timeout: float) -> str:
    """A quick TCP connect sweep of the common ports, as findings text."""
    try:
        ip = socket.gethostbyname(target)
    except OSError as exc:
        return f"(could not resolve {target}: {exc})"
    open_ports = []
    for port in _TOP_PORTS:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.settimeout(timeout)
        try:
            if s.connect_ex((ip, port)) == 0:
                open_ports.append(port)
        except OSError:
            pass
        finally:
            s.close()
    lines = [f"Quick TCP port sweep of {target} ({ip}):"]
    if open_ports:
        for p in open_ports:
            lines.append(f"  {p}/tcp open {_SERVICES.get(p, '')}".rstrip())
    else:
        lines.append("  no common TCP ports open")
    return "\n".join(lines)


def _call_api(key: str, model: str, system: str, user: str, max_tokens: int) -> dict:
    body = json.dumps({
        "model": model,
        "max_tokens": max_tokens,
        "system": system,
        "messages": [{"role": "user", "content": user}],
    }).encode()
    req = urllib.request.Request(
        _API_URL,
        data=body,
        method="POST",
        headers={
            "x-api-key": key,
            "anthropic-version": _API_VERSION,
            "content-type": "application/json",
        },
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        return json.loads(resp.read().decode())


class Assess(NetTool):
    spec = ToolSpec(
        id="assess",
        name="AI Assess",
        category=Category.ANALYSIS,
        danger=Danger.SAFE,
        summary="Send scan findings to Claude for a plain-English risk assessment.",
        doc="""
        Hands scan output to Claude and streams back an assessment in plain
        English: what the host or network looks like, what is exposed, and what
        to examine first.

        Give it findings one of two ways:
          * paste or pipe a scan's output into 'findings', or
          * pass a bare 'target' and it runs a quick top-ports TCP sweep first,
            then assesses that.

        'focus' shapes the answer: summary (default), risks (a prioritised,
        severity-rated list), remediation (concrete fixes), or report (an
        executive write-up).

        The findings you pass are sent to the Anthropic API (api.anthropic.com)
        for analysis, so only pass what you are comfortable sending there. Set
        the key in `settings` (anthropic_api_key) or the ANTHROPIC_API_KEY
        environment variable. Leave 'model' blank to use the configured default
        (claude-haiku-5-5), which is fast and inexpensive for this.
        """,
        requires=[],
        params=[
            Param("findings", help="Scan output to assess. Leave blank to sweep 'target' instead.",
                  placeholder="paste nmap/portscan/discover output"),
            Param("target", help="A host to quick-sweep when no findings are given.",
                  placeholder="192.168.1.10"),
            Param("focus", ParamType.CHOICE, default="summary",
                  choices=["summary", "risks", "remediation", "report"],
                  help="What kind of assessment to produce."),
            Param("model", ParamType.CHOICE, default="",
                  choices=["", "claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"],
                  help="Blank uses the configured default."),
            Param("max_tokens", ParamType.INT, default=1024,
                  help="Cap on the length of the assessment."),
            Param("timeout_ms", ParamType.INT, default=600,
                  help="Per-port timeout for the built-in sweep."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)

        key = os.environ.get("ANTHROPIC_API_KEY") or config.load().get("anthropic_api_key", "")
        if not key:
            yield Event.error(
                "no Anthropic API key — set anthropic_api_key in `settings` or the "
                "ANTHROPIC_API_KEY environment variable")
            return

        findings = (p["findings"] or "").strip()
        target = (p["target"] or "").strip()
        if not findings and target:
            yield Event.line(f"; no findings given — quick-sweeping {target} first")
            findings = await run_blocking(_sweep, target, float(p["timeout_ms"]) / 1000.0)
            for ln in findings.splitlines():
                yield Event.line(ln)
        if not findings:
            yield Event.error("provide 'findings' text to assess, or a 'target' to sweep")
            return

        focus = p["focus"] or "summary"
        model = (p["model"] or "").strip() or config.load().get("assess_model") or _DEFAULT_MODEL
        system = _SYSTEM.format(focus=_FOCUS.get(focus, _FOCUS["summary"]))
        user = f"Findings to assess:\n\n{findings}"

        yield Event.line(f"; assessing with {model} (focus: {focus}) …")
        try:
            data = await run_blocking(_call_api, key, model, system, user, int(p["max_tokens"]))
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", "replace")[:500]
            yield Event.error(f"API error {exc.code}: {detail}")
            return
        except urllib.error.URLError as exc:
            yield Event.error(f"could not reach the Anthropic API: {exc.reason}")
            return
        except Exception as exc:  # noqa: BLE001 — surface anything else cleanly
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        text = "".join(
            block.get("text", "")
            for block in data.get("content", [])
            if block.get("type") == "text"
        ).strip()
        yield Event.line("")
        for ln in text.splitlines():
            yield Event.line(ln)

        usage = data.get("usage", {})
        tokens = f"{usage.get('input_tokens', '?')} in / {usage.get('output_tokens', '?')} out"
        yield Event.line("")
        yield Event.line(f"; {model}  ({tokens} tokens)")
        yield Event.result(
            {"model": model, "focus": focus, "assessment": text, "usage": usage},
            text=f"assessed ({tokens} tokens)",
        )
