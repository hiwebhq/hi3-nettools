"""FastAPI app: REST job control + WebSocket live output, serving the dashboard.

Endpoints (see docs/API.md for the full spec):

    GET  /api/engines           -> {engine_id: installed?}
    GET  /api/tools             -> [ToolSpec, …]  (+ `missing` per tool)
    POST /api/jobs              -> {job_id}            body: {tool, params}
    GET  /api/jobs              -> [job summary, …]
    GET  /api/jobs/{id}         -> full job (state + events)
    POST /api/jobs/{id}/cancel  -> {cancelled: bool}
    WS   /ws/jobs/{id}          -> stream of Event dicts, then closes

Static dashboard is served from ../../../web at `/`.
"""
from __future__ import annotations

import pathlib

from fastapi import FastAPI, WebSocket, WebSocketDisconnect
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles

from .. import __version__, registry
from ..deps import engine_status, missing
from ..runner import JobManager

WEB_DIR = pathlib.Path(__file__).resolve().parents[3] / "web"


def create_app() -> FastAPI:
    app = FastAPI(title="Hi3-Nettools", version=__version__)
    jobs = JobManager()

    @app.get("/api/engines")
    def api_engines():
        return engine_status()

    @app.get("/api/tools")
    def api_tools():
        out = []
        for tool in registry.all_tools():
            d = tool.spec.to_dict()
            d["missing"] = missing(tool.spec.requires)
            out.append(d)
        return {"version": __version__, "tools": out}

    @app.post("/api/jobs")
    async def api_start(payload: dict):
        tool_id = payload.get("tool")
        tool = registry.get(tool_id or "")
        if tool is None:
            return JSONResponse({"error": f"unknown tool {tool_id!r}"}, status_code=404)
        params = tool._coerce(payload.get("params") or {})
        job = jobs.start(tool, params)
        return {"job_id": job.id}

    @app.get("/api/jobs")
    def api_jobs():
        return [
            {"id": j.id, "tool_id": j.tool_id, "state": j.state.value, "events": len(j.events)}
            for j in jobs.list()
        ]

    @app.get("/api/jobs/{job_id}")
    def api_job(job_id: str):
        job = jobs.get(job_id)
        if job is None:
            return JSONResponse({"error": "not found"}, status_code=404)
        return job.to_dict()

    @app.post("/api/jobs/{job_id}/cancel")
    async def api_cancel(job_id: str):
        return {"cancelled": await jobs.cancel(job_id)}

    @app.websocket("/ws/jobs/{job_id}")
    async def ws_job(ws: WebSocket, job_id: str):
        await ws.accept()
        job = jobs.get(job_id)
        if job is None:
            await ws.send_json({"type": "error", "text": "job not found"})
            await ws.close()
            return
        q = job.subscribe()
        try:
            while True:
                event = await q.get()
                if event is None:  # stream closed
                    await ws.send_json({"type": "status", "text": "closed"})
                    break
                await ws.send_json(event.to_dict())
        except WebSocketDisconnect:
            pass
        finally:
            await ws.close()

    if WEB_DIR.is_dir():
        app.mount("/", StaticFiles(directory=str(WEB_DIR), html=True), name="web")

    return app
