"""`nettools` command — list tools, run one, or start the dashboard server.

The CLI drives the engine directly (no server needed): it instantiates the tool
and iterates its event stream, printing each line as it arrives.
"""
from __future__ import annotations

import argparse
import asyncio
import sys

from . import __version__, registry
from .deps import engine_status, missing
from .models import Danger, EventType

_DANGER_TAG = {Danger.SAFE: "safe", Danger.ACTIVE: "active", Danger.OFFENSIVE: "OFFENSIVE"}


def _cmd_list(_args) -> int:
    status = engine_status()
    print(f"Hi3-Nettools {__version__} — tools:\n")
    cat = None
    for tool in registry.all_tools():
        s = tool.spec
        if s.category.value != cat:
            cat = s.category.value
            print(f"  [{cat}]")
        miss = missing(s.requires)
        flag = "" if not miss else f"  (needs: {', '.join(miss)})"
        root = "  root" if s.needs_root else ""
        print(f"    {s.id:<12} {_DANGER_TAG[s.danger]:<9} {s.summary}{flag}{root}")
    print("\nEngines:")
    for eid, ok in status.items():
        print(f"    {'✓' if ok else '✗'} {eid}")
    return 0


def _cmd_help(args) -> int:
    if not args.tool:
        print(f"Hi3-Nettools {__version__} — help\n")
        print("Run `nettools help <module>` for full help on one module.\n")
        cat = None
        for tool in registry.all_tools():
            s = tool.spec
            if s.category.value != cat:
                cat = s.category.value
                print(f"  [{cat}]")
            print(f"    {s.id:<12} {s.summary}")
        print("\nUsage: nettools run <module> --key value …")
        return 0
    tool = registry.get(args.tool)
    if tool is None:
        print(f"unknown module: {args.tool!r} (try `nettools help`)", file=sys.stderr)
        return 2
    s = tool.spec
    print(f"{s.name}  ({s.id})")
    print(f"  category : {s.category.value}")
    print(f"  risk     : {_DANGER_TAG[s.danger]}" + ("   (needs root)" if s.needs_root else ""))
    if s.requires:
        miss = missing(s.requires)
        print(f"  engines  : {', '.join(s.requires)}" + (f"   MISSING: {', '.join(miss)}" if miss else ""))
    print(f"\n{s.summary}")
    if s.doc:
        print("\n" + "\n".join(line.strip() for line in s.doc.strip().splitlines()))
    if s.params:
        print("\nParameters:")
        for p in s.params:
            req = " (required)" if p.required else ""
            dflt = f" [default: {p.default}]" if p.default not in (None, "") else ""
            ch = f" {{{'|'.join(p.choices)}}}" if p.choices else ""
            print(f"  --{p.name}{ch}{req}{dflt}")
            if p.help:
                print(f"      {p.help}")
    print(f"\nExample: nettools run {s.id}" +
          "".join(f" --{p.name} <{p.name}>" for p in s.params if p.required))
    return 0


def _cmd_run(args) -> int:
    tool = registry.get(args.tool)
    if tool is None:
        print(f"unknown tool: {args.tool!r} (try `nettools list`)", file=sys.stderr)
        return 2
    miss = missing(tool.spec.requires)
    if miss:
        print(f"warning: missing engine(s): {', '.join(miss)}", file=sys.stderr)

    # Collect --key value pairs into a params dict.
    params: dict[str, str] = {}
    extras = list(args.params)
    while extras:
        key = extras.pop(0)
        if not key.startswith("--"):
            print(f"expected --param, got {key!r}", file=sys.stderr)
            return 2
        name = key[2:]
        if extras and not extras[0].startswith("--"):
            params[name] = extras.pop(0)
        else:
            params[name] = "true"  # bare flag -> boolean true

    coerced = tool._coerce(params)

    async def _go() -> int:
        rc = 0
        try:
            async for ev in tool.run(**coerced):
                if ev.type is EventType.ERROR:
                    print(f"! {ev.text}", file=sys.stderr)
                    rc = 1
                elif ev.type is EventType.STATUS:
                    print(f"· {ev.text}")
                elif ev.type is EventType.RESULT:
                    if ev.text:
                        print(f"= {ev.text}")
                else:
                    print(ev.text)
        except KeyboardInterrupt:
            print("\n· cancelled")
        return rc

    return asyncio.run(_go())


def _cmd_serve(args) -> int:
    try:
        import uvicorn
    except ImportError:
        print("uvicorn not installed — pip install 'uvicorn[standard]'", file=sys.stderr)
        return 1
    from .server.app import create_app

    print(f"Hi3-Nettools dashboard → http://{args.host}:{args.port}")
    uvicorn.run(create_app(), host=args.host, port=args.port, log_level="warning")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="nettools", description="Hi3-Nettools toolkit")
    parser.add_argument("--version", action="version", version=f"hi3-nettools {__version__}")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("list", help="list tools and engine status").set_defaults(fn=_cmd_list)

    ph = sub.add_parser("help", help="help index, or full help for one module")
    ph.add_argument("tool", nargs="?")
    ph.set_defaults(fn=_cmd_help)

    pr = sub.add_parser("run", help="run a tool: nettools run <tool> --key value …")
    pr.add_argument("tool")
    pr.add_argument("params", nargs=argparse.REMAINDER)
    pr.set_defaults(fn=_cmd_run)

    ps = sub.add_parser("serve", help="start the web dashboard")
    ps.add_argument("--host", default="127.0.0.1")
    ps.add_argument("--port", type=int, default=8787)
    ps.set_defaults(fn=_cmd_serve)

    args = parser.parse_args(argv)
    return args.fn(args)


if __name__ == "__main__":
    raise SystemExit(main())
