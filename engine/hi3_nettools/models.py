"""Core data types shared by the engine, the CLI, and the server.

Everything here is a plain dataclass/enum so it serializes to JSON cleanly for
the HTTP/WS API (see ``docs/API.md``).
"""
from __future__ import annotations

import enum
import time
import uuid
from dataclasses import dataclass, field, asdict
from typing import Any, Optional


class Category(str, enum.Enum):
    """How tools are grouped in the dashboard's left-hand navigation."""
    DISCOVERY = "discovery"      # ping, traceroute, dns, discover, portscan, services, netwatch, wifi
    MAPPING = "mapping"          # fingerprint, vulnscan
    DIAGNOSTICS = "diagnostics"  # speedtest, inetcheck (internet health)
    ANALYSIS = "analysis"        # assess (AI risk summary)
    PACKET = "packet"            # forge
    CAPTURE = "capture"          # capture (pcap)
    MITM = "mitm"                # mitm, dnsspoof, creds
    EXPLOIT = "exploit"          # msf, bruteforce
    SHELL = "shell"              # ssh (interactive terminal / command runner)
    SYSTEM = "system"            # settings, version, update (OTA)


class Danger(str, enum.Enum):
    """Advisory risk level, surfaced as a colored badge in the UI."""
    SAFE = "safe"            # passive / read-only, no privileges
    ACTIVE = "active"        # touches the target (scans, probes)
    OFFENSIVE = "offensive"  # injects/intercepts — authorized targets only


class ParamType(str, enum.Enum):
    STRING = "string"
    INT = "int"
    BOOL = "bool"
    CHOICE = "choice"


@dataclass
class Param:
    """One input to a tool. The dashboard renders a form field from this."""
    name: str
    type: ParamType = ParamType.STRING
    label: str = ""
    help: str = ""
    required: bool = False
    default: Any = None
    choices: list[str] = field(default_factory=list)
    placeholder: str = ""

    def __post_init__(self) -> None:
        if not self.label:
            self.label = self.name.replace("_", " ").title()

    def to_dict(self) -> dict:
        d = asdict(self)
        d["type"] = self.type.value
        return d

    def coerce(self, raw: Any) -> Any:
        """Turn a string (from CLI/HTTP) into the declared type."""
        if raw is None:
            return self.default
        if self.type is ParamType.INT:
            return int(raw)
        if self.type is ParamType.BOOL:
            if isinstance(raw, bool):
                return raw
            return str(raw).strip().lower() in ("1", "true", "yes", "on")
        return str(raw)


@dataclass
class ToolSpec:
    """Static description of a tool — the registry is a list of these."""
    id: str
    name: str
    category: Category
    danger: Danger
    summary: str
    params: list[Param] = field(default_factory=list)
    requires: list[str] = field(default_factory=list)   # engine ids, see deps.py
    needs_root: bool = False
    doc: str = ""   # long-form help, shown by the help system (CLI/dashboard/API)

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "name": self.name,
            "category": self.category.value,
            "danger": self.danger.value,
            "summary": self.summary,
            "params": [p.to_dict() for p in self.params],
            "requires": self.requires,
            "needs_root": self.needs_root,
            "doc": self.doc.strip(),
        }


class EventType(str, enum.Enum):
    LINE = "line"        # a line of streamed output
    STATUS = "status"    # job lifecycle: started/running/done/error
    RESULT = "result"    # a structured result payload (dict)
    ERROR = "error"      # a fatal error message


@dataclass
class Event:
    """One item in a job's output stream."""
    type: EventType
    text: str = ""
    data: Optional[dict] = None
    ts: float = field(default_factory=time.time)

    def to_dict(self) -> dict:
        return {"type": self.type.value, "text": self.text, "data": self.data, "ts": self.ts}

    # Convenience constructors ------------------------------------------------
    @staticmethod
    def line(text: str) -> "Event":
        return Event(EventType.LINE, text=text)

    @staticmethod
    def status(text: str) -> "Event":
        return Event(EventType.STATUS, text=text)

    @staticmethod
    def result(data: dict, text: str = "") -> "Event":
        return Event(EventType.RESULT, text=text, data=data)

    @staticmethod
    def error(text: str) -> "Event":
        return Event(EventType.ERROR, text=text)


class JobState(str, enum.Enum):
    PENDING = "pending"
    RUNNING = "running"
    DONE = "done"
    ERROR = "error"
    CANCELLED = "cancelled"


def new_job_id() -> str:
    return uuid.uuid4().hex[:12]
