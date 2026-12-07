"""Async job runner: turns a tool's event stream into a shareable job.

The CLI doesn't need this — it just iterates ``tool.run()`` directly. The server
uses it so several dashboard clients can watch the same job live (WebSocket) and
so a late-joining client can replay what already happened (REST poll).
"""
from __future__ import annotations

import asyncio
from dataclasses import dataclass, field
from typing import Optional

from .base import NetTool
from .models import Event, EventType, JobState, new_job_id


@dataclass
class Job:
    id: str
    tool_id: str
    params: dict
    state: JobState = JobState.PENDING
    events: list[Event] = field(default_factory=list)
    _subscribers: list[asyncio.Queue] = field(default_factory=list, repr=False)
    _task: Optional[asyncio.Task] = field(default=None, repr=False)

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "tool_id": self.tool_id,
            "params": self.params,
            "state": self.state.value,
            "events": [e.to_dict() for e in self.events],
        }

    def subscribe(self) -> asyncio.Queue:
        q: asyncio.Queue = asyncio.Queue()
        # Replay history so a late subscriber sees the whole run.
        for e in self.events:
            q.put_nowait(e)
        if self.state in (JobState.DONE, JobState.ERROR, JobState.CANCELLED):
            q.put_nowait(None)  # sentinel: stream is closed
        else:
            self._subscribers.append(q)
        return q

    def _emit(self, event: Optional[Event]) -> None:
        if event is not None:
            self.events.append(event)
        for q in self._subscribers:
            q.put_nowait(event)


class JobManager:
    """Owns running jobs. One instance lives in the FastAPI app."""

    def __init__(self, max_history: int = 200) -> None:
        self._jobs: dict[str, Job] = {}
        self._order: list[str] = []
        self._max_history = max_history

    def get(self, job_id: str) -> Optional[Job]:
        return self._jobs.get(job_id)

    def list(self) -> list[Job]:
        return [self._jobs[i] for i in self._order if i in self._jobs]

    def start(self, tool: NetTool, params: dict) -> Job:
        job = Job(id=new_job_id(), tool_id=tool.spec.id, params=params)
        self._jobs[job.id] = job
        self._order.append(job.id)
        self._evict()
        job._task = asyncio.create_task(self._drive(job, tool, params))
        return job

    async def cancel(self, job_id: str) -> bool:
        job = self._jobs.get(job_id)
        if job and job._task and not job._task.done():
            job._task.cancel()
            return True
        return False

    async def _drive(self, job: Job, tool: NetTool, params: dict) -> None:
        job.state = JobState.RUNNING
        job._emit(Event.status("started"))
        try:
            async for event in tool.run(**params):
                job._emit(event)
                if event.type is EventType.ERROR:
                    job.state = JobState.ERROR
            if job.state is JobState.RUNNING:
                job.state = JobState.DONE
                job._emit(Event.status("done"))
        except asyncio.CancelledError:
            job.state = JobState.CANCELLED
            job._emit(Event.status("cancelled"))
        except Exception as exc:  # noqa: BLE001 — surface any tool crash to the client
            job.state = JobState.ERROR
            job._emit(Event.error(f"{type(exc).__name__}: {exc}"))
        finally:
            job._emit(None)  # close all subscriber streams
            job._subscribers.clear()

    def _evict(self) -> None:
        while len(self._order) > self._max_history:
            old = self._order.pop(0)
            self._jobs.pop(old, None)
