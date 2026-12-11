# Hi3-Nettools API

The engine exposes a small HTTP + WebSocket API. The web dashboard is just one
client of it; you can drive it from scripts the same way. This document is the
single source of truth for the wire format.

Base URL (default): `http://127.0.0.1:8787`

## Model

- A **tool** is a capability (`ping`, `portscan`, `mitm`, …) described by a
  **ToolSpec**. The registry is the source of truth; the dashboard and CLI are
  generated from `/api/tools`.
- Running a tool creates a **job**. A job produces a stream of **events**.

### Event

```json
{ "type": "line|status|result|error", "text": "…", "data": null, "ts": 1733500000.0 }
```

| type | meaning |
|------|---------|
| `line`   | a line of streamed output (e.g. nmap stdout) |
| `status` | lifecycle: `started`, `running`, `done`, `cancelled`, `closed` |
| `result` | a structured payload in `data` (e.g. resolved DNS records) |
| `error`  | a fatal error; the job ends in state `error` |

## Endpoints

### `GET /api/engines`
Which external engines are installed on the host.
```json
{ "nmap": true, "scapy": true, "tcpdump": false, ... }
```

### `GET /api/tools`
The `version` is the engine's own version, and each tool's `category` comes from
the registry (`lan`, `domains`, `web`, `internet`, `utility`, `analysis`,
`shell`, `packet`, `capture`, `mitm`, `exploit`, `system`).

```json
{
  "version": "0.60.0",
  "tools": [
    {
      "id": "ping", "name": "Ping", "category": "lan", "danger": "safe",
      "summary": "...", "doc": "long-form help (the help system)",
      "needs_root": false, "requires": ["ping"],
      "missing": [], "params": [ { "name": "target", "type": "string", ... } ]
    }
  ]
}
```
`missing` lists required engines not installed; the dashboard disables those tools.
`doc` is the module's full help text, shown by the dashboard's Help panel and by
`nettools help <module>`.

The System modules (`settings`, `version`, `update`) are ordinary tools on this
API. Start them with `POST /api/jobs` like any other and stream their output.

### `POST /api/jobs`
Start a job. Body:
```json
{ "tool": "portscan", "params": { "target": "192.168.1.10", "ports": "1-1024" } }
```
Response: `{ "job_id": "a1b2c3d4e5f6" }` (or `404 {"error": "..."}`).

### `GET /api/jobs`
List recent jobs: `[{ "id", "tool_id", "state", "events": <count> }]`.

### `GET /api/jobs/{id}`
Full job including its recorded events; use this to poll or replay.

### `POST /api/jobs/{id}/cancel`
`{ "cancelled": true|false }`. Cancelling a long-running tool (`mitm`,
`dnsspoof`, `capture`) triggers its teardown (e.g. ARP cache restore).

### `WS /ws/jobs/{id}`
Connect to stream events live. The server replays the job's history first, then
pushes new events, and finally sends `{"type":"status","text":"closed"}` before
closing. A late connection to a finished job still gets the full history.

## Example (curl + websocat)

```bash
JOB=$(curl -s localhost:8787/api/jobs -H 'content-type: application/json' \
  -d '{"tool":"ping","params":{"target":"1.1.1.1","count":3}}' | jq -r .job_id)
websocat ws://localhost:8787/ws/jobs/$JOB
```
