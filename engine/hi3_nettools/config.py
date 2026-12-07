"""Persistent engine settings.

Stored as JSON outside the install tree so an over-the-air update never
overwrites it. Location: ``$HI3_NETTOOLS_CONFIG`` if set, else
``~/.config/hi3-nettools/settings.json``.
"""
from __future__ import annotations

import json
import os
import pathlib
from typing import Any

DEFAULTS: dict[str, Any] = {
    # Update channel: "git" (pull the installed checkout's remote) or
    # "github" (compare to a repo's latest Release, then check out that tag).
    "update_channel": "git",
    # For git: optional override of the remote branch (default: current branch).
    # For github: "owner/repo" to read releases from.
    "update_source": "hiwebhq/hi3-nettools",
    # Check for updates automatically when the dashboard loads.
    "auto_check": False,
    # Default dashboard theme: dark | light | stealth.
    "theme": "dark",
    # AI assessment (the `assess` tool). The key is read from the
    # ANTHROPIC_API_KEY environment variable first, then this setting.
    "anthropic_api_key": "",
    # Default model for `assess` when its 'model' param is left blank.
    "assess_model": "claude-haiku-5-5",
}


def config_path() -> pathlib.Path:
    env = os.environ.get("HI3_NETTOOLS_CONFIG")
    if env:
        return pathlib.Path(env).expanduser()
    return pathlib.Path.home() / ".config" / "hi3-nettools" / "settings.json"


def load() -> dict[str, Any]:
    """Return settings, falling back to (and filling in) defaults."""
    path = config_path()
    data = dict(DEFAULTS)
    if path.is_file():
        try:
            data.update(json.loads(path.read_text()))
        except (OSError, json.JSONDecodeError):
            pass  # corrupt/unreadable → defaults
    return data


def save(settings: dict[str, Any]) -> pathlib.Path:
    path = config_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(settings, indent=2, sort_keys=True) + "\n")
    return path


def update(changes: dict[str, Any]) -> dict[str, Any]:
    """Merge ``changes`` (ignoring None/empty values) into stored settings."""
    settings = load()
    for key, val in changes.items():
        if val is None or val == "":
            continue
        if key not in DEFAULTS:
            continue  # ignore unknown keys
        settings[key] = val
    save(settings)
    return settings
