"""System modules: settings, version, and over-the-air update.

These live in the SYSTEM category and, like every other tool, are generated into
the CLI, the dashboard, and the help system from their ToolSpec.
"""
from __future__ import annotations

from typing import AsyncIterator

from .. import __version__, config, ota
from ..base import NetTool
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Settings(NetTool):
    spec = ToolSpec(
        id="settings",
        name="Settings",
        category=Category.SYSTEM,
        danger=Danger.SAFE,
        summary="View or change engine settings, including the update channel.",
        params=[
            Param("update_channel", ParamType.CHOICE, default="", choices=["", "git", "github"],
                  label="Update channel", help="Leave blank to keep the current value."),
            Param("update_source", default="",
                  label="Update source", help="git: remote branch override. github: 'owner/repo'."),
            Param("auto_check", ParamType.CHOICE, default="", choices=["", "true", "false"],
                  label="Auto-check", help="Check for updates when the dashboard loads."),
            Param("theme", ParamType.CHOICE, default="", choices=["", "dark", "light", "stealth"],
                  label="Default theme"),
            Param("anthropic_api_key", default="", label="Anthropic API key",
                  help="Key for the `assess` AI tool. Stored locally; masked when shown."),
            Param("assess_model", ParamType.CHOICE, default="",
                  choices=["", "claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"],
                  label="Assess model", help="Default model for the `assess` tool."),
        ],
        doc="""
        Shows the current settings when run with no changes, otherwise applies the
        fields you set and prints the result. Blank fields are left unchanged.

        Settings persist in ~/.config/hi3-nettools/settings.json (override with the
        HI3_NETTOOLS_CONFIG environment variable) so an over-the-air update never
        overwrites them.

        The update channel controls where `update` pulls from. See the `update`
        module's help.
        """,
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        changes = {
            "update_channel": p["update_channel"],
            "update_source": p["update_source"],
            "theme": p["theme"],
            "anthropic_api_key": p["anthropic_api_key"],
            "assess_model": p["assess_model"],
        }
        if p["auto_check"]:
            changes["auto_check"] = p["auto_check"] == "true"
        applied = {k: v for k, v in changes.items() if v not in ("", None)}
        if applied:
            settings = config.update(changes)
            yield Event.line(f"; updated: {', '.join(applied)}")
        else:
            settings = config.load()
            yield Event.line("; current settings (pass fields to change them):")
        for key in sorted(settings):
            val = settings[key]
            if ("key" in key or "token" in key) and val:
                val = f"set ({len(str(val))} chars, …{str(val)[-4:]})"
            yield Event.line(f"  {key} = {val}")
        yield Event.line(f"; file: {config.config_path()}")
        yield Event.result(settings)


class Version(NetTool):
    spec = ToolSpec(
        id="version",
        name="Version",
        category=Category.SYSTEM,
        danger=Danger.SAFE,
        summary="Report the installed version and check the channel for a newer one.",
        doc="""
        Prints the installed version, then queries the active update channel for the
        latest available version and whether an update is waiting.

        This does not change anything. Use the `update` module to apply one.
        """,
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        yield Event.line(f"Hi3-Nettools {__version__}")
        settings = config.load()
        yield Event.line(f"; channel: {settings.get('update_channel')}  source: {settings.get('update_source')}")
        info = await ota.check(settings)
        latest = info.get("latest") or "unknown"
        yield Event.line(f"; installed: {info.get('current')}")
        yield Event.line(f"; latest:    {latest}")
        yield Event.line(f"; {info.get('detail', '')}")
        if info.get("update_available"):
            yield Event.line("; an update is available — run `update` to apply it")
        yield Event.result(info, text=("update available" if info.get("update_available") else "up to date"))


class Update(NetTool):
    spec = ToolSpec(
        id="update",
        name="Update (OTA)",
        category=Category.SYSTEM,
        danger=Danger.SAFE,
        summary="Update the toolkit over the air from the configured channel.",
        doc="""
        Pulls and applies the latest version from the active update channel
        (configure it in `settings`):

        * git: pulls the installed checkout's remote branch (--ff-only).
        * github: checks out the latest GitHub Release tag of the configured
                   owner/repo.

        Options:
          --check_only true   report what would happen without changing anything
          --to <ref/tag>      update to a specific commit/branch (git) or tag (github)

        A self-updater is a code-execution path: it only pulls over the channel you
        configured (git over your remote, or GitHub Releases over HTTPS). Restart
        nettools after an update to load the new version.
        """,
        params=[
            Param("check_only", ParamType.BOOL, default=False,
                  help="Only report whether an update is available."),
            Param("to", default="", help="Specific ref/tag to update to (optional)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        settings = config.load()
        info = await ota.check(settings)
        yield Event.line(f"; channel: {info.get('channel')}  {info.get('detail', '')}")
        if p["check_only"]:
            yield Event.result(info, text=("update available" if info.get("update_available") else "up to date"))
            return
        if not info.get("update_available") and not p["to"]:
            yield Event.line("; already up to date — nothing to do")
            yield Event.status("done")
            return
        async for ev in ota.apply(settings, to=p["to"]):
            yield ev
