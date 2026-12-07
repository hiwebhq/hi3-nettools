"""The single source of truth for which tools exist.

Importing :mod:`hi3_nettools.tools` registers every tool (each module defines a
:class:`NetTool` subclass). The CLI and server both build themselves from
:func:`all_tools` / :func:`get`.
"""
from __future__ import annotations

from .base import NetTool
from . import tools as _tools  # noqa: F401 — side effect: imports all tool modules


def _collect() -> dict[str, NetTool]:
    out: dict[str, NetTool] = {}
    for cls in _all_subclasses(NetTool):
        spec = getattr(cls, "spec", None)
        if spec is None:
            continue  # abstract/intermediate base
        inst = cls()
        out[inst.spec.id] = inst
    return out


def _all_subclasses(cls) -> set:
    subs = set(cls.__subclasses__())
    for s in list(subs):
        subs |= _all_subclasses(s)
    return subs


_REGISTRY: dict[str, NetTool] = _collect()


def all_tools() -> list[NetTool]:
    return sorted(_REGISTRY.values(), key=lambda t: (t.spec.category.value, t.spec.name))


def get(tool_id: str) -> NetTool | None:
    return _REGISTRY.get(tool_id)


def specs() -> list[dict]:
    return [t.spec.to_dict() for t in all_tools()]
