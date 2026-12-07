"""Over-the-air self-update.

Backend-agnostic: the update **channel** is chosen in settings and nothing in
the core assumes a particular host.

* ``git``    — the installed tree is a git checkout; compare the current branch
               to its remote and ``pull --ff-only``. Works against any remote.
* ``github`` — compare the installed version to the latest **Release** of a
               ``owner/repo`` on GitHub, then check that tag out (needs the tree
               to be a git checkout; otherwise it reports how to upgrade).

Adding another channel (plain HTTP manifest, private PyPI, …) means adding one
branch to :func:`check` / :func:`apply` — the tools and UI are unchanged.
"""
from __future__ import annotations

import json
import pathlib
import re
import subprocess
import urllib.error
import urllib.request
from typing import AsyncIterator

from . import __version__
from .base import Event, run_blocking, run_subprocess

_UA = "hi3-nettools-updater"


def repo_root() -> pathlib.Path | None:
    """The git checkout the package lives in, or None for a plain install."""
    here = pathlib.Path(__file__).resolve()
    for parent in [here, *here.parents]:
        if (parent / ".git").exists():
            return parent
    return None


def _version_tuple(v: str) -> tuple[int, ...]:
    nums = re.findall(r"\d+", v.lstrip("vV"))
    return tuple(int(n) for n in nums[:4]) or (0,)


def _git_out(root: pathlib.Path, *args: str) -> tuple[int, str]:
    proc = subprocess.run(
        ["git", "-C", str(root), *args],
        capture_output=True, text=True,
    )
    return proc.returncode, (proc.stdout + proc.stderr).strip()


def _github_latest(repo: str) -> dict:
    url = f"https://api.github.com/repos/{repo}/releases/latest"
    req = urllib.request.Request(url, headers={"User-Agent": _UA, "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=15) as resp:  # noqa: S310 — fixed https host
        return json.loads(resp.read().decode())


# --- check ------------------------------------------------------------------

async def check(settings: dict) -> dict:
    """Return ``{current, latest, update_available, detail, channel}``."""
    channel = settings.get("update_channel", "git")
    current = __version__
    if channel == "github":
        return await run_blocking(_check_github, settings, current)
    return await run_blocking(_check_git, settings, current)


def _check_git(settings: dict, current: str) -> dict:
    root = repo_root()
    base = {"channel": "git", "current": current, "update_available": False}
    if root is None:
        return {**base, "latest": None, "detail": "not a git checkout — reinstall with pip to update"}
    rc, _ = _git_out(root, "fetch", "--quiet")
    if rc != 0:
        return {**base, "latest": None, "detail": "git fetch failed — check the remote/network"}
    _, branch = _git_out(root, "rev-parse", "--abbrev-ref", "HEAD")
    source = settings.get("update_source") or ""
    remote_ref = f"origin/{branch}"
    rc, behind = _git_out(root, "rev-list", "--count", f"HEAD..{remote_ref}")
    behind_n = int(behind) if behind.isdigit() else 0
    _, desc = _git_out(root, "describe", "--tags", "--always")
    return {
        **base,
        "latest": desc,
        "update_available": behind_n > 0,
        "behind": behind_n,
        "branch": branch,
        "detail": (f"{behind_n} commit(s) behind {remote_ref}" if behind_n
                   else f"up to date with {remote_ref}"),
    }


def _check_github(settings: dict, current: str) -> dict:
    repo = settings.get("update_source") or ""
    base = {"channel": "github", "current": current, "update_available": False, "repo": repo}
    if "/" not in repo:
        return {**base, "latest": None, "detail": "set update_source to 'owner/repo'"}
    try:
        rel = _github_latest(repo)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return {**base, "latest": None, "detail": f"no releases published for {repo} yet"}
        return {**base, "latest": None, "detail": f"GitHub API error {e.code}"}
    except Exception as exc:  # noqa: BLE001
        return {**base, "latest": None, "detail": f"{type(exc).__name__}: {exc}"}
    tag = rel.get("tag_name", "")
    available = _version_tuple(tag) > _version_tuple(current)
    return {
        **base,
        "latest": tag,
        "update_available": available,
        "detail": (f"release {tag} available (installed {current})" if available
                   else f"installed {current} is at or ahead of latest release {tag}"),
        "url": rel.get("html_url"),
    }


# --- apply ------------------------------------------------------------------

async def apply(settings: dict, *, to: str = "") -> AsyncIterator[Event]:
    """Perform the update, streaming progress. ``to`` optionally pins a ref/tag."""
    channel = settings.get("update_channel", "git")
    root = repo_root()
    if root is None:
        yield Event.error("not a git checkout — reinstall with pip to update, or use a git install")
        return

    if channel == "github":
        repo = settings.get("update_source") or ""
        info = await run_blocking(_check_github, settings, __version__)
        tag = to or info.get("latest")
        if not tag:
            yield Event.error(info.get("detail", "no release to update to"))
            return
        yield Event.line(f"; updating to GitHub release {tag} of {repo}")
        async for ev in run_subprocess(["git", "-C", str(root), "fetch", "--tags", "--quiet", "origin"]):
            yield ev
        async for ev in run_subprocess(["git", "-C", str(root), "checkout", f"tags/{tag}"]):
            yield ev
        yield Event.result({"updated_to": tag}, text=f"checked out {tag} — restart nettools to load it")
        return

    # git channel
    _, branch = await run_blocking(_git_out, root, "rev-parse", "--abbrev-ref", "HEAD")
    target = to or f"origin/{branch}"
    yield Event.line(f"; pulling {target} into {root.name}")
    async for ev in run_subprocess(["git", "-C", str(root), "pull", "--ff-only"]):
        yield ev
    yield Event.result({"branch": branch}, text="updated — restart nettools to load the new version")
