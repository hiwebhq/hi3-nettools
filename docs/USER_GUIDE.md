# Hi3-Nettools User Guide

A host-based toolkit for authorized network discovery and penetration testing.
Everything runs on the machine you launch it from — there is no separate device.

> **Authorization.** Only point these tools at networks and hosts you own or have
> explicit written permission to test. The active and offensive tools
> (fingerprint, vulnscan, forge, capture, mitm, dnsspoof) can disrupt services and
> intercept other people's traffic. You are responsible for staying in scope and
> within the law.

## Install

```bash
cd hi3-nettools
python3 -m venv .venv && source .venv/bin/activate
pip install -e ./engine
```

Install the system engines you need (the dashboard greys out tools whose engine
is missing):

| Engine | Used by | Install (macOS / Debian) |
|--------|---------|--------------------------|
| `nmap` | discover, portscan, fingerprint, vulnscan | `brew install nmap` / `apt install nmap` |
| `tcpdump` | capture | ships with macOS / `apt install tcpdump` |
| `traceroute` | traceroute | ships with macOS / `apt install traceroute` |
| `scapy` (py) | forge, mitm, dnsspoof | installed with the engine |
| `dnspython` (py) | dns | installed with the engine |
| `mitmproxy` (py, optional) | mitm proxying | `pip install 'hi3-nettools[mitm]'` |

## Two ways to use it

### CLI
```bash
nettools list                                  # tools + engine status
nettools run ping --target 1.1.1.1 --count 3
nettools run dns --name example.com --record MX
nettools run discover --cidr 192.168.1.0/24
nettools run portscan --target 192.168.1.10 --ports 22,80,443
nettools run fingerprint --target 192.168.1.10
```
Boolean flags: pass `--flag` for true, or `--flag false`. Stop a running tool
with Ctrl-C.

### Dashboard
```bash
nettools serve                 # http://127.0.0.1:8787
```
Pick a tool on the left (grouped by category, color-dotted by risk), fill the
form, **Run**, and watch the live console. **Stop** cancels a running job. Three
themes top-right: Dark, Light, and Stealth (dim red on black for the field).

## Privileges

Tools that send raw packets or sniff need root:

```bash
sudo .venv/bin/nettools run forge --target 192.168.1.10 --proto tcp --port 80 --flags S
sudo .venv/bin/nettools serve        # if you'll run forge/capture/mitm/dnsspoof from the UI
```

## The tools

**ping / traceroute / dns** — classic diagnostics. Safe, no privileges.

**discover** — nmap ping-sweep of a subnet (`-sn`), ARP on the local link. Lists
live hosts.

**portscan** — nmap TCP (`-sT`) or UDP (`-sU`) scan. `ports` takes `1-1024`,
`80,443`, or `top`; `fast` scans nmap's common ports.

**fingerprint** — nmap `-O -sV`: OS guess + service/version banners. OS
detection needs root.

**vulnscan** — nmap NSE `vuln` category (or a script glob like `http-vuln*`).
Slow; streams as findings arrive.

**forge** — scapy-crafted TCP/UDP/ICMP packets with chosen flags/payload; shows
replies. Root.

**capture** — tcpdump to a `.pcap` under `captures/`, with a BPF filter and a
packet cap. Root. Open the file in Wireshark afterward.

**mitm** — ARP-poisons the target⇄gateway path so traffic flows through you.
Enable IP forwarding (the tool prints the exact `sysctl`) and point a transparent
proxy (mitmproxy) at the flow. **Stop** restores both ARP caches. Root.

**dnsspoof** — while in-path, answers DNS queries matching a glob (e.g.
`*.example.com`) with a forged A record. Root.

## System: settings, version, update

**settings** — run with no arguments to print the current settings; pass fields
to change them. Stored at `~/.config/hi3-nettools/settings.json` (override with
`HI3_NETTOOLS_CONFIG`), so updates never overwrite them.

```bash
nettools run settings
nettools run settings --update_channel github --update_source hiwebhq/hi3-nettools
nettools run settings --theme stealth
```

**version** — print the installed version and check the active channel for a
newer one (read-only).

**update** — update the toolkit over the air:

```bash
nettools run update --check_only true    # report only
nettools run update                      # apply
nettools run update --to v0.2.0          # pin a tag/ref
```

Update **channels** (set via `settings`):
- `git` (default) — pulls the installed checkout's remote branch (`--ff-only`).
  Works against any git remote.
- `github` — compares the installed version to the configured repo's latest
  **Release** tag, then checks that tag out.

Restart `nettools` after an update to load the new code.

## Online help

Every module carries its own help, from one source:

```bash
nettools help              # index of all modules
nettools help portscan     # full help for one module
```

In the dashboard, open the **Help** panel under any tool's header. Over the API,
each tool in `GET /api/tools` includes a `doc` field.

## A typical flow

1. `discover --cidr 10.0.0.0/24` → find live hosts.
2. `portscan --target <host>` → find open ports.
3. `fingerprint --target <host>` → identify OS/services.
4. `vulnscan --target <host> --ports <open ports>` → flag known issues.
5. For interception: `mitm --target <victim> --gateway <router>`, enable
   forwarding, then `capture` or `dnsspoof` as the engagement requires.

## Troubleshooting

- **Tool greyed out / "needs nmap"** — the engine binary isn't on PATH. Install
  it (table above) and reload.
- **"permission denied — needs root"** — re-run under `sudo`.
- **mitm says it can't resolve MAC** — target/gateway must be reachable on your
  L2 segment; you can't ARP-spoof across a router.
