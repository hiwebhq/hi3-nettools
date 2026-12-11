# Hi3-NetTools

**Network engineer in your pocket!**

Hi3-NetTools is a network discovery and penetration toolkit that runs two ways:
as a **native Android app** you carry into the field, and as a **desktop project**
(a web dashboard and a CLI) backed by a Python engine. Point it at networks and
hosts you own or are authorized to test: it discovers, maps, fingerprints, scans
for vulnerabilities, forges packets, and runs interception tooling.

The Android app has two engine modes:

- **Standalone** runs the core tools natively on the phone, with no server, no
  internet, and no root. This is the "in your pocket" mode, for working on an
  isolated or private network.
- **Network engine** drives the full Python engine (all 31 modules) over its API.
  The engine runs wherever has the network: on the phone in Termux, a laptop, a
  pentest VM, or a drop box.

The same Python engine powers the web dashboard and the `nettools` CLI on the
desktop, so one tool registry drives every surface.

This is an original project. It shares no code or branding with any other
product, only the general idea of a network-analysis toolkit (the category nmap
front-ends, cSploit, and bettercap live in).

```
 Android app ─┬─ Standalone: tools run on the phone (offline, no root)
              │
              └─ Network mode ─┐
 Web dashboard ────────────────┼──> Hi3-NetTools engine ──> nmap · scapy
 CLI (nettools) ───────────────┘      (FastAPI, streamed)     mitmproxy · tcpdump
                                   laptop / VM / drop box / Termux
```

## Screenshots

### The Android app

A launcher grid of icon tiles grouped by category, with the offensive and
engine-only tools under an Advanced section. Settings switches between standalone
and network mode, picks a theme, and updates the app over the air. These are from
standalone mode, running on-device with no server.

| Home | A tool running | Settings |
|------|----------------|----------|
| ![Launcher grid home](docs/screenshots/app-home.png) | ![Network Info, live output](docs/screenshots/app-run.png) | ![Settings: engine mode, theme, updates](docs/screenshots/app-settings.png) |

The SSH terminal connects a live shell straight from the device, in either mode,
and saves sessions for one-tap reconnect. Fields that take a CIDR or host offer
one-tap fills from the device's current network:

| SSH connect + saved sessions | Current-network quick-fill |
|------------------------------|----------------------------|
| ![SSH connect form with a saved session](docs/screenshots/app-ssh-saved.png) | ![This subnet / gateway / my IP chips on a CIDR field](docs/screenshots/app-quickfill.png) |

Per-module help opens from a top-line info button as a popup, and the output
console starts collapsed so it stays out of the way. Tapping any IP in a result opens
it in another tool. Internet Outages lists live world outages from IODA:

| Per-module help popup | Internet Outages (IODA) |
|-----------------------|-------------------------|
| ![Help popup with description and parameters](docs/screenshots/app-help.png) | ![Recent internet outages ranked by country](docs/screenshots/app-outages.png) |

Scan and discovery results render as stat tiles, tables, and cards instead of plain
text, and the raw stream stays in the collapsible console below. Table rows carry
the tap-an-IP handoff, so a DNS answer or an inventory row opens straight into another tool:

| Structured table (tappable IPs) | Certificate card with tone colors |
|---------------------------------|-----------------------------------|
| ![DNS lookup rendered as a table](docs/screenshots/app-result-table.png) | ![TLS certificate rendered as stat tiles and a card](docs/screenshots/app-result-card.png) |

### The desktop dashboard

With the inline help panel open and the three built-in themes (dark, light, and a
dim-red "stealth" mode for the field):

![Dashboard, dark theme, Port Scan with help open](docs/screenshots/dashboard-dark.png)

| Light | Stealth |
|-------|---------|
| ![Light theme](docs/screenshots/dashboard-light.png) | ![Stealth theme](docs/screenshots/dashboard-stealth.png) |

## Layout

| Path | What |
|------|------|
| `engine/`  | Python package `hi3_nettools`: tool modules, async job runner, FastAPI server, CLI |
| `web/`     | Single-page dashboard (ink-dark / light / stealth-red themes) with built-in help |
| `app/`     | Native Android app (Kotlin + Jetpack Compose): a native on-device engine for standalone mode, plus a client of the Python engine's API for network mode |
| `docs/`    | `API.md`, the HTTP/WS API spec (single source of truth) · `USER_GUIDE.md` |

## Tool suite

Each tool is a module registered in one place. The CLI and dashboard are
generated from that registry, so adding a tool surfaces it everywhere: in the
navigation, the CLI, and the help system.

**Discovery & diagnostics** (safe/active)
- `netinfo`: this host's interfaces, gateway, DNS, routes, ARP, public IP
- `ping`: reachability + RTT (wraps system `ping`)
- `traceroute`: hop-by-hop path (wraps `traceroute` / `tracert`)
- `dns`: forward/reverse/record lookups; also a 'public resolvers' mode that checks propagation across a dozen worldwide resolvers
- `discover`: map a subnet, list live hosts (nmap `-sn` ping sweep / ARP)
- `inventory`: ARP scan into IP + MAC + vendor (OUI) + device-type + hostname asset list
- `services`: find devices by what they advertise over mDNS/Bonjour and SSDP/UPnP (AirPlay, Chromecast, printers, NAS, routers), with a device-type guess
- `netwatch`: watch a subnet over time and report each host that joins or leaves
- `latencywatch`: ping a list of hosts over hours and chart latency over time, with min/avg/max, loss, and the best/worst time of day (app)
- `wifi`: scan nearby Wi-Fi networks (SSID, signal, channel, security)
- `portscan`: TCP/UDP port scan of a host or range (nmap)
- `whois`: registration/ownership for a domain or IP (TCP 43, follows referrals)
- `wol`: wake a host with a Wake-on-LAN magic packet
- `email`: a domain's mail-security posture from its MX, SPF, and DMARC records
- `asn`: origin ASN, AS name, BGP prefix, country and registry for an IP or domain (app)
- `ripe`: BGP routing from RIPE's RIS route collectors, prefix, origin, AS paths (app)
- `snmp`: SNMP v1/v2c browser: system group, interface table, walk, or single get (app)
- `speedtest`: measure internet latency, download, and upload (Cloudflare endpoints)
- `inetcheck`: connectivity, public IP, ISP/ASN, and latency to major resolvers
- `outages`: recent internet outages worldwide, by country, region, or network (IODA)

**Utilities & field tools** (safe; native to the Android app)
- `subnet`: offline IPv4 CIDR calculator (range, mask, wildcard, binary, split)
- `dhcp`: read the device's active Wi-Fi DHCP lease (server, IP, gateway, DNS, time)
- `reach`: test a list of `host:port` targets at once with per-row connect times
- `throughput`: TCP throughput test (up or down) to any plain TCP listener, on a gauge

**AI** (safe; needs an Anthropic API key)
- `assess`: hands scan findings to Claude for a plain-English risk read

**Mapping & fingerprinting** (active)
- `fingerprint`: OS + service/version detection (nmap `-O -sV`)
- `vulnscan`: known-vuln checks via nmap NSE `vuln` category
- `http`: request a URL and report status, headers, redirect chain, and timing
- `tls`: inspect a server's certificate, SANs, expiry, protocol, and trust

**Offensive / testing** (active, authorized targets only)
- `forge`: craft & send TCP/UDP/ICMP packets (scapy)
- `capture`: capture traffic to PCAP (tcpdump / scapy)
- `mitm`: ARP-spoof interception + HTTP proxy hand-off (scapy + mitmproxy)
- `dnsspoof`: answer DNS queries with forged records during a MITM
- `creds`: live dissection of sniffed traffic for cleartext creds/cookies/HTTP

**Exploitation** (active, authorized targets only)
- `msf`: search Metasploit modules and launch exploits via `msfrpcd`
- `bruteforce`: online credential testing (SSH/FTP/RDP/…) via THC-hydra

**Shell** (active, authorized targets only)
- `ssh`: log into a host and work over SSH. The Android app opens a live
  interactive terminal straight from the device (password or private-key auth),
  plus a local shell on the phone itself, and saves sessions for one-tap
  reconnect; the engine and CLI run a single command and stream its output.
- `serial`: a USB-OTG serial console into a switch or router (app; FTDI, CP210x,
  CH34x, PL2303, CDC-ACM adapters), with no network at all

**System**
- `settings`: view/change engine settings, including the update channel
- `version`: report the installed version and check the channel for a newer one
- `update`: update the toolkit over the air (git or GitHub Releases channel)

> All tools ship in a single build. There is no attack/recon gate; this is an
> internal, authorized testing tool. See Legal / ethics below.

## Install

Python 3.10+. External engines are optional per-tool; the dashboard shows which
are present and greys out tools whose engine is missing.

```bash
cd hi3-nettools
python3 -m venv .venv && source .venv/bin/activate
pip install -e ./engine            # installs the `nettools` command
# System engines (install what you need):
#   macOS:  brew install nmap
#   Debian: sudo apt install nmap tcpdump traceroute
```

`scapy` and `mitmproxy` come in as Python deps; `nmap`, `tcpdump`, `traceroute`,
`ping` are system binaries the engine shells out to.

## Run

**Web dashboard**

```bash
nettools serve                     # http://127.0.0.1:8787
nettools serve --host 0.0.0.0 --port 8787
```

The dashboard groups tools by category, dots each by risk, renders a form from
the tool's parameters, streams output live, and shows per-module Help inline.

**CLI**

```bash
nettools list                      # all tools, categories, and engine status
nettools help                      # the help index
nettools help portscan             # full help for one module
nettools run ping --target 1.1.1.1
nettools run discover --cidr 192.168.1.0/24
nettools run portscan --target 192.168.1.10 --ports 1-1024
nettools run fingerprint --target 192.168.1.10
```

Tools that send raw packets or sniff (`forge`, `capture`, `mitm`, `dnsspoof`)
need elevated privileges; run those under `sudo` (or grant the capability).

## Android app

A native Kotlin/Jetpack Compose app (in `app/`) in the same Hi3 look as the
dashboard (dark/light/stealth). The home screen is a launcher grid of icon tiles
grouped by category, with the offensive and engine-only tools under an Advanced
section (tiles that can't run in the current mode are dimmed). Tapping a tile
opens its parameter form and help, runs the job, and streams output live. It has
two engine modes, switched in Settings:

### Standalone mode (no server, fully offline)

Tools run natively on the device: pure-Kotlin networking, no Python, no server,
no internet. This suits an isolated or private network. These modules run
standalone, without root:

> `netinfo` · `ping` · `dns` (built-in resolver client) · `portscan` (TCP
> connect) · `discover` (subnet sweep) · `traceroute`\* · `fingerprint` (service
> banners) · `vulnscan` (native assessment) · `inventory`* · `services` (mDNS + SSDP) · `netwatch` · `wifi`\* ·
> `speedtest` · `inetcheck` · `outages`† · `http` · `tls` · `whois` · `wol` ·
> `asn` (ASN/BGP)† · `ripe` (RIS looking glass)† · `email` (SPF/DMARC/MX) ·
> `forge` (TCP/UDP connect probe)‡ · `bruteforce` (SSH/FTP/HTTP Basic)‡ ·
> `msf` (Metasploit RPC)‡ · `capture` (DNS, via a local VpnService) ·
> `ssh` (interactive terminal)

`*` best-effort: `traceroute` uses the device's `ping` binary; `inventory`'s
MAC/vendor depends on `/proc/net/arp` access; `wifi` needs location permission
and `services` depends on the network passing multicast.
`‡` `forge` is a connect-based probe, not raw packet injection; `bruteforce`
covers SSH, FTP, and HTTP Basic natively; `msf` drives a reachable `msfrpcd` over
a hand-rolled MessagePack-RPC client. Raw TCP flags/ICMP, and RDP/SMB/VNC brute,
still need the network engine. All three are offensive: authorized targets only.
`†` `outages` runs natively but reads live data online, so it needs internet
(the outage data lives online); it is not for a disconnected network.

Three modules (`mitm`, `dnsspoof`, `creds`) can't run unprivileged on-device;
they appear in the list but are marked "needs network engine." That's an Android
constraint: ARP spoofing, DNS spoofing for other hosts, and promiscuous capture
all need raw packet access (root), which the network engine provides.

### Network engine mode (all 31 modules)

Drives the Python engine over its REST + WebSocket API: the full offensive/root
toolkit. The engine runs either on the phone or on a host.

On-device via Termux: run the engine in Termux and point the app at
`http://127.0.0.1:8787`.

```bash
# In Termux on the phone:
pkg install python nmap tcpdump
pip install -e /path/to/hi3-nettools/engine
nettools serve           # engine now listening on 127.0.0.1:8787
```

Then open the app and it connects to the local engine. For tools that need raw
sockets (scapy/tcpdump), Termux must have the capability (typically a rooted
device), exactly as on any host.

Remote host: run `nettools serve --host 0.0.0.0` on your pentest box and set the
engine URL in the app's Settings to `http://<box-ip>:8787`.

Build the app (needs JDK 17 and the Android SDK with `platforms;android-35`):

```bash
cd app
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew assembleDebug      # -> app/app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # to a connected device/emulator
```

The debug build is verified compiling (AGP 8.7.3 / Gradle 8.11.1 / Compose BOM
2024.12.01). Point the app at an engine in Settings on first launch.

### In-app updates

The app updates itself from this repo. Settings has an App updates section:
"Check for updates" reads `dist/version.json`, and if it names a higher
versionCode than the installed build, the app downloads `dist/hi3-nettools.apk`,
verifies its SHA-256, and launches the installer. Android asks you to allow
installs from the app the first time.

To cut a new update: bump `versionCode` and `versionName` in
`app/app/build.gradle.kts`, then run `scripts/release-apk.sh "what changed"` and
commit `dist/`. The downloaded APK must be signed with the same key as the
installed build, so build releases on the same machine (the debug keystore is
per-machine).

## Updating over the air

Hi3-NetTools can update itself. Check and apply from the CLI or the System →
Update module in the dashboard:

```bash
nettools run version               # current vs. latest on the active channel
nettools run update --check_only true
nettools run update                # pull the update
```

The update channel is configurable and backend-agnostic. It is not tied to any
one host:

- `git` (default): pulls from the git remote of the installed checkout. Works
  against any remote, self-hosted or GitHub.
- `github`: compares the installed version to the latest GitHub Release of a repo
  you name, then checks out that tag.

Set the channel with the settings module:

```bash
nettools run settings                                   # show current settings
nettools run settings --update_channel github --update_source hiwebhq/hi3-nettools
```

Settings persist in `~/.config/hi3-nettools/settings.json` (override with the
`HI3_NETTOOLS_CONFIG` environment variable), so an update never overwrites them.

## Online help

Every module ships its own help, available four ways from the same source (the
tool's `ToolSpec`):

- Android app: the Help panel on each tool's detail screen.
- Dashboard: the Help panel under each tool's header.
- CLI: `nettools help <module>`, or `nettools help` for the index.
- API: each tool in `GET /api/tools` carries a `doc` field.

## Status: v0.64

- ✅ New tool: Latency Watch (My Network, standalone native). Give it a list of hosts or IPs
  and an interval, then let it run for minutes or hours and watch latency over time. For each
  host it tracks minimum, average, and maximum round-trip time, packet loss, a live latency
  chart, and an average by hour of day that calls out the best and worst times to a destination,
  which answers "when is this link quietest." The run keeps going in the background with an
  ongoing notification (a specialUse foreground service, so no fixed daily cap), survives leaving
  and returning to the screen, and stops only when you tap Stop. Targets and interval are
  remembered for next time, and results share out as text/CSV. Verified on an emulator: a 2s
  monitor of three hosts collected real round trips (min 3, avg 9, max 48 ms, 0% loss), kept
  running across leaving and returning (7 to 24 samples, no restart), populated the by-hour
  strip, and Stop ended it cleanly while keeping the data for review and share. A literal
  multi-hour unattended run with the screen off is the one part that needs field confirmation;
  for very long runs you may also need to exempt the app from battery optimization.

## Status: v0.63

- ✅ Persistent terminal sessions. The on-device local shell, and a live SSH session, now keep
  running in the background when you leave the Terminal screen, and reattach with full scrollback
  when you come back. A ping or a long job left running stays running. Before, the screen owned
  the backend and tore it down the moment you navigated away, so the session (and anything it was
  running) died. The backends are now held at the process level instead, and a session ends only
  when you tap Disconnect, or when you exit the app with the Power button. After a disconnect,
  returning to the screen shows the connect form rather than a stale console. Verified on an
  emulator: a continuous ping started in the local shell kept climbing across leaving and
  returning (seq 5 to 42, no restart, scrollback intact), Disconnect stopped it, and a later
  return showed the connect form.

## Status: v0.62

- ✅ Terminal control keys. Ctrl-C and Ctrl-D now work in the on-device local shell. The local
  shell runs over plain pipes with no PTY, so the kernel line discipline that turns a typed ^C
  into a SIGINT does not exist: a raw control byte just sat unread in the running program's
  input, which is why a continuous ping could not be stopped. Ctrl-C now sends a real SIGINT to
  the shell's foreground child (the ping, found by walking /proc for the shell's descendants),
  which stops it and returns to the prompt while leaving the shell itself alive; at an idle
  prompt it just redraws the prompt. Ctrl-D forwards an end-of-file: at an idle prompt it exits
  the shell, as a terminal does. The SSH side already allocated a PTY, so its control keys
  reached the remote signal handling and were unaffected. Verified on an emulator: a continuous
  ping was interrupted by Ctrl-C (it printed its statistics and returned to the prompt), and
  Ctrl-D exited the shell.

## Status: v0.61

- ✅ Help brought up to date. The in-app help system was already current: the Help index and
  each tool's info popup render from the tool registry, so every module carries its own
  description from one source. The hand-written docs had fallen behind, so the USER_GUIDE tool
  list now covers every engine module it was missing (services, netwatch, wifi, http, tls,
  whois, wol, speedtest, inetcheck, outages, assess, ssh), notes the DNS public-resolvers
  propagation mode, and gains an Android section on standalone vs network mode and the
  native-only field tools. The README tool suite lists the native tools it was missing (asn,
  ripe, snmp, subnet, dhcp, reach, throughput, serial, assess), and the API doc example was
  refreshed. Internet Outages also picked up its own icon on the home grid and help index
  instead of the generic terminal fallback. All doc prose is dash-free.

## Status: v0.60

- ✅ Internet Outages inputs. The outages tool traded its generic int/string fields for a
  purpose-built panel. The look-back window is a chip row (6h / 24h / 3 days / 7 days), the result
  count is a chip row (10 / 15 / 25 / 50), the grouping is a Countries / Regions / Networks
  selector, and the country drill is a searchable picker that shows real country names instead of
  asking for a raw ISO code. The world-map and region-table results, the tap-to-drill handoff,
  export, and help are all unchanged; only the inputs were refined.

## Status: v0.59

- ✅ Local shell prompt. The on-device shell now uses a plain `$` prompt instead of the full
  working-directory path, which on a phone in portrait had been taking up most of the line. The
  shell still starts in the app's sandbox directory (writable, unprivileged); only the prompt is
  shortened, via a small rc file pointed at by the shell's `ENV`, so even the first prompt is
  short.

## Status: v0.58

- ✅ Terminal polish. The connect form is tighter: the local shell is now a compact button on
  the title row rather than a full card, the auto-open toggle is a single line, and the stray
  vertical space is gone. The saved-session catalog is always visible, showing "Saved sessions
  (0)" with a short hint on how to add one when the list is empty, so it is clear where saved
  sessions live. The local shell now runs interactively, so its prompt appears the moment it
  opens rather than after the first Enter; the two cosmetic no-terminal warnings are filtered
  out, and a typed command reads inline after the prompt like a normal shell.

## Status: v0.57

- ✅ Terminal. The SSH Terminal now opens three ways. A **local shell on this device** spawns
  the system shell unprivileged inside the app sandbox, so quick on-device checks (getprop, ip
  addr, ping, ps) run with no host and no network at all, handy on an isolated subnet. **Auto-open
  last session** reconnects your last SSH session the moment the screen opens; it fires once per
  entry, so a disconnect lands you back on the form, and the toggle lives both on the form and in a
  new SSH terminal section of Settings. The **saved-session catalog** gained a count, a filter once
  the list grows past a few, and a per-row load-into-form and delete, alongside the existing
  tap-to-connect. One shared console view now drives either the remote SSH session or the local
  shell.

## Status: v0.56

- ✅ Header controls. A red Power button sits on the top app bar, just left of a three-dot
  overflow menu, on every top-level screen (Tools, Network, History, Settings). The Power
  button closes every screen, drops the app from recents, and ends the process so nothing
  lingers in the background. The header reads, left to right: search, help, power, and the
  overflow menu; the old reload icon is gone. The overflow menu gathers the secondary
  destinations in one place: Settings, Help, About, and a Privacy policy page. This matches
  the control pattern in the other Hi3 apps. The Privacy policy page states plainly that the
  app runs on the device with no account and no tracking, keeps what you create on the phone,
  reaches out only to the targets you choose, uses a generic client name for the few tools
  that query public services, and sends result text to the AI provider only when you turn the
  assist on with your own key.

## Status: v0.54

- ✅ Deeper native vulnerability assessment. The Vulnerability Scan gains a depth control:
  quick stops at ports, exposed services, and banners; standard adds TLS and HTTP security
  headers; thorough additionally runs active checks. In thorough mode it probes whether a
  flagged data store actually answers with no authentication (Redis PING, Memcached stats,
  and HTTP checks for Elasticsearch, Docker, CouchDB, and etcd), so an "exposed" note becomes
  a confirmed finding. It also checks risky HTTP methods (TRACE, PUT, DELETE) and looks for a
  few sensitive paths, each confirmed by a content signature so a soft 404 does not cause a
  false hit (.git, .env, server-status, actuator). The port and version-signature tables grew
  (more data stores and known-CVE banners such as Apache 2.4.49), the header check now covers
  X-Content-Type-Options, X-Powered-By, and HSTS, and the TLS check adds self-signed, weak key,
  weak signature hash, and hostname-mismatch findings. Verified on an emulator against staged
  services: thorough mode confirmed Docker, CouchDB, and Memcached as unauthenticated, flagged
  TRACE/PUT/DELETE and the exposed paths on a vulnerable web server, matched the Apache 2.4.49
  banner, and flagged self-signed.badssl.com as self-signed.

## Status: v0.53

- ✅ Serial Console over USB-OTG (standalone, native), under Shell on the home grid. Consoles
  into a switch, router, or other gear through a USB-to-serial adapter plugged into the phone,
  with no network at all. It uses the usb-serial-for-android driver, so it covers the chips
  real console cables use: FTDI, CP210x, CH34x, PL2303, and CDC-ACM. The connect form picks
  the adapter and the line settings (baud, data bits, parity, stop bits, and line ending),
  then an interactive terminal mirrors the SSH one, with control keys and a keyboard toggle.
  This is the one tool that needs hardware to exercise fully: the terminal UI, adapter
  detection, and the empty-state path are verified on an emulator, and the live serial link
  is tested in the field with a cable. A Cisco-style console is usually 9600 8N1 with CR.

## Status: v0.52

- ✅ Throughput test (standalone, native), under Internet on the home grid. Opens a TCP
  connection to a far-end host and measures throughput for a few seconds, either sending
  (upload) or receiving (download). It reports the average and peak rate on a gauge, the
  bytes transferred, the duration, and a per-interval rate series. This is a raw TCP stream
  rather than the full iperf3 control protocol, so it pairs with any plain TCP listener: run
  `nc -l 5201 </dev/zero` on the far end for a download test, or `nc -l 5201 >/dev/null` for
  an upload test. Verified on an emulator against an `nc` listener: a download read about
  291 Mbps average (335 peak, 104 MB in three seconds) and an upload wrote about 199 Mbps.

## Status: v0.51

- ✅ SNMP Browser (standalone, native). Polls a device with SNMP v1 or v2c over UDP 161,
  with a hand-rolled BER/ASN.1 client and no external library. Four modes: `system` reads
  the system group (description, object ID, uptime, contact, name, location); `interfaces`
  walks the interface table and shows each port with its up/down status and speed; `walk`
  returns every value under a base OID; and `get` reads a single OID. Verified on an
  emulator against a real net-snmp agent: the system group came back with the right
  description, a correctly decoded object ID and a human-readable uptime, and the interface
  walk listed all eighteen interfaces with their status and link speeds (100 Mbps, 1.0 Gbps).

## Status: v0.50

- ✅ New field utilities for the standalone engine, grouped under Utilities on the home
  grid. **Subnet Calculator**: offline IPv4 CIDR math, reporting the network and broadcast
  addresses, the usable host range and count, the subnet mask and wildcard, and a binary
  view, with an optional split into equal subnets. **DHCP Lease**: reads the active lease
  the device holds over Wi-Fi (DHCP server, assigned IP, gateway, DNS, subnet mask, and
  lease time), useful for spotting a wrong gateway or an unexpected server. **Reachability**:
  tests a list of host:port targets at once and shows reachable or not with the connect
  time, colored green or red per row. All three are native and need no root. Verified on an
  emulator: 10.0.8.0/22 computed the correct range and mask and split into four /24s; a
  reachability run marked 1.1.1.1:443 and 8.8.8.8:53 reachable and 1.1.1.1:22 unreachable;
  the DHCP tool read the active lease.

## Status: v0.49

- ✅ Theming and accessibility. The Theme picker gains an Auto option that follows the
  device's system light/dark setting, alongside the existing Dark, Light and Stealth
  schemes. A contrast pass over the light theme confirmed it reads cleanly throughout:
  the console, result tables, stat tiles, status chips and the network map all adapt,
  and the semantic status colors (green, amber, red) hold on both backgrounds. Verified
  on an emulator: the light theme rendered across screens, and selecting Auto with the
  system in dark mode switched the app to dark.

## Status: v0.48

- ✅ Onboarding and discovery. A first-run "start here" card now greets a new user on the
  home grid, with the slogan and three pointers (what the mode bar means, run Discover
  first, hold a tile to pin it); one tap dismisses it for good. Home tiles carry a small
  last-run badge drawn from history, so the grid doubles as a dashboard: "9 open" on Port
  Scan, "4 hosts" on Discover, "2 high" on Vuln Scan, or a red "!" when the last run failed.
  And opening a greyed-out, engine-only tool (MITM, DNS spoof, credential sniff) now shows
  a clear "Not available here" banner explaining it needs the network engine and how to
  switch, instead of a silent dead end. Verified on an emulator: the card dismissed, badges
  rendered on the tiles, and MITM showed its banner with Run disabled.

## Status: v0.47

- ✅ Result consistency and polish. Result tables are now sortable: tap a column header
  to sort by it (numeric-aware for ports, latency and scores), tap again to reverse, with
  an arrow marking the active column. Any result cell copies to the clipboard on a long
  press, with a short confirmation. And a run that finishes without a structured view no
  longer leaves a blank area: one status card appears, neutral for success or red for an
  error (with the error text), and a tap opens the raw output. Verified on an emulator: a
  12-resolver DNS propagation table re-sorted alphabetically, a long press copied a cell,
  and a refused TLS connection drew the red "Run failed" card with its detail.

## Status: v0.46

- ✅ Navigation overhaul. A persistent bottom navigation bar now carries the four
  top-level destinations (Tools, Network, History, Settings), so the map, run history
  and settings are one tap away from anywhere instead of hidden behind top-bar icons
  that only showed on the home screen. The top bar is decluttered to Search, Help and
  Reload. A new global tool search opens from any top-level screen: it autofocuses,
  filters every tool live by name, id, summary or category, and opens the pick straight
  into its screen. Drill-down screens hide the bottom bar and show a back arrow as before.
  Verified on an emulator: the four tabs switch and show their selected state, search
  "tls" matched TLS Certificate and Vulnerability Scan, and tapping a result opened the tool.

## Status: v0.45

- ✅ Internet Outages map, interactive. The outages world map now does more than show
  where disruption is. A one-line headline sits above it ("Worst: Tunisia (50M). 15 countries
  affected in the last 24h."), and a legend reads off the dot scale (minor, moderate, severe).
  Tap a country dot and two actions appear: "Regions here" re-runs the tool scoped to that
  country's regions (a ranked table of its worst-hit areas), and "Open on IODA" opens that
  country's live IODA dashboard in the browser. The tool gained a Country field for the same
  drill by ISO code. Built in both engines (IODA's relatedTo filter for the region drill, a
  shared compact-score and headline), and verified on an emulator against live data: the
  headline and legend drew, a tap on the worst dot offered both actions, "Regions here" brought
  back "Most disrupted regions in TN" with Tunis at the top, and the IODA link was well formed.

## Status: v0.44

- ✅ Internet Outages world map. The Internet Outages tool now opens on a map instead
  of a plain list. Each affected country sits at its place on a world map, drawn as a dot
  whose size and color track how bad the disruption is: small blue for minor, up to large
  red for the worst. Tap a dot to read the country and its score. A Map / Table toggle sits
  in the corner (Map first), and Table mode shows the same ranked list as before, so nothing
  is lost. Countries the atlas cannot place still show up in the table, and the stat row says
  how many of the affected countries made it onto the map. A new `geomap` renderer block
  carries it, built by both engines from a shared country-centroid atlas
  (engine/hi3_nettools/geoatlas.py, mirrored to the app by scripts/gen_geoatlas.py so the two
  stay identical, 198 countries). Verified on an emulator against live IODA data: the map drew
  13 of 15 affected countries, a tap on the worst dot read "Tunisia, score 46,999,250", and
  the Table toggle switched to the ranked list.

## Status: v0.43

- ✅ Netwatch presence timeline (round 2, visual enhancement #4). Network Watch now draws a
  presence timeline above its change log: one row per host, a strip of cells across the recent
  sweeps (green for answered, dim for silent), newest on the right, with a dot for the host's
  current state. You can see at a glance who has been up, who comes and goes, and when a host
  dropped. A new `timeline` renderer block carries it, built by both engines (view.py
  presence/timeline, NativeEngine vPresence/vTimeline); each engine now keeps a per-host
  up/down history across sweeps, capped at the last 60. Verified on an emulator: a watch of a
  small range over four 5-second sweeps drew a row per live host with its green presence strip.
  (The emulator's internal hosts stay up, so every cell is green; the dim/transition cells are
  covered by a unit test and render on a real network when a host joins or leaves.)

## Status: v0.42

- ✅ Traceroute hop ladder (round 2, visual enhancement #3). Traceroute now draws the route
  as a vertical ladder, you at the top and the target at the bottom. Each hop is a rung with
  a numbered circle (amber for a LAN/private address, blue once the path reaches the public
  internet), the IP and its rDNS name, and a latency bar sized by the round-trip time and
  colored by it (green/amber/red). A "leaves your network" divider marks the first public
  hop. A new `ladder` renderer block carries it, built by both engines (view.py hop/ladder,
  NativeEngine vHop/vLadder); the hop table stays below as detail. Verified on an emulator:
  a 12-hop trace to 8.8.8.8 through the network engine drew the full ladder with three amber
  LAN hops, the divider, and nine blue public hops with rDNS names and proportional latency
  bars. (The native, on-device traceroute collapses to one hop behind the emulator's NAT; on
  a real network it shows the whole path.)

## Status: v0.41

- ✅ Unified network map (round 2, visual enhancement #2). A new Network screen (the hub
  icon in the top bar) keeps a per-host map that accumulates across tool runs this session,
  so isolated scans build one picture of the network. Discover seeds each host with its IP
  and hostname; Port Scan and Fingerprint add open ports and service names; Vuln Scan adds
  a risk score and finding counts; Inventory adds MAC and vendor; TLS adds a cert note. Each
  host card shows risk-colored port chips, a risk pill, a findings badge, and which tools
  have seen it; tapping a host opens the same "Open in..." launcher as a result IP. The
  ViewModel folds each finished run's console into the map (NetworkMap.ingest), persisted on
  device. Verified on an emulator: a /24 discover seeded four hosts, then a port scan of one
  merged its nine ports into that host's card (shown "seen by discover, portscan"), and the
  host tap opened the tool launcher.

## Status: v0.40

- ✅ Live-streaming visuals (round 2, visual enhancement #1). The subnet map and the ping
  latency chart now build up while a scan runs, rather than appearing only at the end. As
  Network Discovery finds each host, that cell lights up on a live subnet map; as Ping
  gets each reply, the round-trip line extends. The detail screen parses the streaming
  console client-side and draws the matching `hostmap`/`latency` block (flagged `live` so
  it does not re-animate on every update); the final structured result takes over when the
  run finishes. Native Discovery was changed to stream each host the moment it answers (a
  channel-backed `sweepStreaming`) instead of emitting them all in a batch. Verified on an
  emulator: a /24 sweep lit the live grid cell by cell while still running.

## Status: v0.39

- ✅ Service exposure view (visual enhancement #4). Port Scan and Fingerprint now show a
  `chips` block: a wrap of service chips colored by exposure risk. Red marks risky or
  plaintext services (Telnet, FTP, SMB, RDP, VNC, and unauthenticated data stores like
  MySQL, Redis, Mongo, Elasticsearch), amber marks remote admin (SSH, WinRM, LDAP, SNMP),
  blue marks ordinary services. A subtitle counts the risky ones. Both engines emit it
  (view.py chip/chips/port_tone, NativeEngine vChip/vChips/portRiskTone). Verified on an
  emulator against a host with mixed services: MySQL and Redis drew red, WinRM amber, and
  the HTTP-alt ports blue, with "2 risky services exposed".

## Status: v0.38

- ✅ Latency chart (visual enhancement #3). Ping's flat sparkline is now a `latency`
  chart: round-trip time per probe drawn as a filled line with point markers, a dashed
  average guide, and dropped probes as red ticks along the baseline. The caption adds
  jitter (mean change between replies) alongside min/avg/max. The line draws in left to
  right on first show. Both engines emit it (native marks each timeout in the series so
  losses show as ticks; the Python ping draws the reply series). Verified on an emulator:
  a 14-probe ping drew the filled line, point dots, average guide, and jitter caption.

## Status: v0.37

- ✅ Security posture dashboard (visual enhancement #2). Two new shared chart blocks:
  a `donut` (a severity ring with the total in the center and a legend) and a `gauge`
  (a horizontal track painted in tone zones with a value marker). Vulnerability Scan now
  shows findings as a red/amber/neutral donut and a 0-100 risk meter weighted by severity.
  TLS Certificate shows a days-to-expiry gauge, red under 14 days, amber under 30. Both
  blocks live in the renderer and are emitted by both engines, so any tool can reuse them.
  Verified on an emulator: a scan of an expired-certificate host drew the donut (1 high,
  1 medium), a risk score of 55 (elevated), and the ranked findings; a TLS check drew the
  expiry gauge.

## Status: v0.36

- ✅ Live subnet map (visual enhancement #1). Network Discovery now draws the whole
  address range as a grid of cells, one per slot, lit by what the sweep found: blue for
  a live host, amber for the likely gateway, dim for a quiet slot. A /24 and smaller shows
  all 254 slots, so density reads at a glance; a larger range packs only the hosts found.
  Cells reveal with a brief sweep-in, and tapping a lit cell opens that IP elsewhere. Built
  as a shared `hostmap` block in the renderer (both engines emit it), so other tools can
  reuse it. Verified on an emulator: a real sweep of a /24 drew the grid with the live
  hosts lit and the cell handoff working.

## Status: v0.35

- ✅ Structured results in history. A reopened run now shows the same tables, stat
  tiles, and cards it had live, rendered above the text output, not just the plain
  console. The run's result view is stored with the entry (dropped only when it exceeds
  a size cap, falling back to text). Tapping an IP in a saved table copies it. The JSON
  export carries the view too. Verified on an emulator: a saved DNS lookup reopened with
  its "A records" table and record-count tile intact.
- ✅ Quick-fill chips on target fields. Any field that takes a CIDR or a host (discover,
  port scan, ping, vuln scan, and the rest) shows one-tap chips for this subnet, the
  gateway, and this device's IP, read live from the active network. Confirmed on an
  emulator: the chips showed the real subnet and gateway, and tapping one filled the
  field. (This shipped as part of the detail-screen work and is documented here.)
- Also tidied the history entry's action row so the Delete control no longer wraps on
  narrow screens; it is now a trash icon on the right.

## Status: v0.34

- ✅ Run history. Every finished run is saved on-device automatically (tool, params,
  output, mode, time). A History screen (clock icon on the home bar) lists them newest
  first; tap one to reopen its full output, Re-run it with the same params prefilled, or
  Delete it. Export one run as text or JSON, or the whole history as CSV. Capped at 100
  entries, stored locally only. Verified end-to-end on an emulator (save, reopen, re-run,
  delete, empty state)

## Status: v0.33

- ✅ Consolidation: folded the DNS Propagation tool into DNS Lookup as a `resolvers`
  choice (this resolver / all public). One tile instead of two, no lost capability, and
  no stray fields since both modes share name + record. Verified on an emulator: google.com
  single lookup returns A records; the public mode runs the dozen-resolver propagation check
- ✅ Home grouping now puts the DNS/domain tools together under "DNS & Domains", so related
  tools sit side by side without merging ones whose parameters differ (email stays separate)

## Status: v0.32

- ✅ Home redesign for a 28-tool grid. Tools are regrouped into task-oriented sections
  (My Network, DNS & Domains, Web & Services, Internet, Utilities, AI) instead of one
  16-tile "Discovery" wall. Grouping is a client-side presentation choice, so both engines
  and network mode are unchanged
- ✅ Search field filters the grid as you type (name, id, or summary); no API key needed
- ✅ Favorites: hold any tile to pin it to a Favorites group at the top, with a star badge.
  Recently opened tools also surface in a Recent group
- ✅ Shorter tile labels (e.g. Vulnerability Scan -> Vuln Scan) so names fit without wrapping.
  The Help index uses the same grouping, for one source of truth

## Status: v0.31

- ✅ Email security (`email`): rates a domain's anti-spoofing posture from its MX, SPF
  (TXT), and DMARC (`_dmarc.<domain>` TXT) records, flagging each pass, weak, or fail.
  Native, no root. Verified on an emulator against google.com (MX smtp.google.com, SPF
  softfail `~all`, DMARC `p=reject`, posture "partial")
- ✅ DNS propagation (`dnsprop`): queries one record across a dozen public resolvers
  (Google, Cloudflare, Quad9, OpenDNS, and more) in parallel and shows whether they agree.
  Verified against example.com (11 resolvers agreed, Yandex returned different CDN IPs,
  correctly flagged as a mismatch)
- ✅ DNS client now sends an EDNS0 OPT record (4096-byte buffer), so large TXT/SPF answers
  no longer truncate. This also improves the `dns` lookup tool

## Status: v0.30

- ✅ ASN / BGP lookup (`asn`): maps an IP or domain to its origin ASN, AS name, covering
  BGP prefix, country, and registry via Team Cymru's public IP-to-ASN DNS service. Native,
  no key, no root. Verified on an emulator against 8.8.8.8 (AS15169, GOOGLE, 8.8.8.0/24, arin)
- ✅ RIPE looking glass (`ripe`): BGP routing from RIPE's RIS route collectors via the
  RIPEstat API: the covering prefix and holder, origin AS, whether it is announced, and a
  table of collectors with the AS paths they see. Verified against 8.8.8.8 (8.8.8.0/24,
  announced, AS15169, real AS paths)

## Status: v0.29

- ✅ Native vulnerability assessment: `vulnscan` now runs on-device with no nmap and no
  root. It scans the target, reads banners, and flags findings ranked worst first:
  exposed or plaintext services (Telnet, FTP, SMB, RDP, VNC, unauthenticated Redis /
  MongoDB / Elasticsearch / Docker), service versions with known issues, weak TLS
  (expired, untrusted, obsolete protocol or cipher), and missing HTTP security headers.
  Verified on an emulator against scanme.nmap.org (open ports, OpenSSH 6.x, HTTP header
  gaps) and expired.badssl.com (expired certificate flagged high). The full nmap NSE
  script set still runs in network mode
- ✅ On-device DNS capture: a local VpnService captures only the device's DNS lookups
  and leaves every other flow on the normal network, so connectivity is unaffected and
  no root is needed. A live list shows each domain the device and its apps resolve, with
  record type and answer IPs, and exports to text. Verified end to end on an emulator:
  consent, live A/PTR capture forwarded to the real upstream, and a clean stop that
  restores the normal resolver. Full packet capture with HTTP and cleartext credentials
  stays on the network engine
- ✅ Native Metasploit RPC: a hand-rolled MessagePack-RPC client talks to a reachable
  `msfrpcd` on-device (search modules, launch exploits, list sessions). The MessagePack
  codec is verified both ways against Python's `msgpack`; the live daemon handshake needs
  a reachable `msfrpcd` to confirm
- ✅ AI master switch: Settings turns all AI features (Ask bar, Explain, AI Assess) on or
  off together; off hides them
- ✅ AI command bar: an "Ask NetTools" box on the home screen turns a plain-English
  request ("scan my subnet for web servers") into the right tool, opened with its
  parameters prefilled. Uses the Anthropic key from Settings; works in either mode
- ✅ Finding explainer: an Explain action on any finished result gives a plain-English,
  per-finding read (what each open port, service, or certificate issue means and the
  next step). Same key
- ✅ About page: tap the logo for the title, description, version, and the use-at-your-
  own-risk disclaimer
- ✅ Help module: a ? in the header opens a full index of every module and what it does,
  drawn from the same tool registry, with tap-to-open
- ✅ Native offensive tools: `forge` (socket TCP/UDP probe with banner grab) and
  `bruteforce` (SSH via the bundled client, plus FTP and HTTP Basic) now run
  standalone on-device, no root. Verified on a device against a live SSH server
- ✅ Uniform blue tile icons on the home grid; risk is shown by the Advanced
  grouping, the detail-screen badge, and the offensive safety gate
- ✅ Topology map: Network Discovery results draw a radial map of the subnet, a
  center node with a spoke to each live host, the likely gateway (.1) in amber, and
  each node taps through to another tool
- ✅ SSH terminal keyboard: the command bar sits directly above the soft keyboard and
  clear of the gesture bar, with a keyboard toggle to read back through history
- ✅ Native Android app (Kotlin/Compose): a launcher grid of icon tiles grouped by
  category, with an Advanced section for the offensive/engine-only tools
- ✅ Safety gate: any tool marked offensive (forge, mitm, dnsspoof, creds, msf,
  bruteforce) confirms before it runs, with a "don't ask again this session" option
- ✅ Param presets and inline validation: fields flag a bad CIDR, IP, port, or MAC
  before Run (a blocked run highlights the fields), and you can save and re-apply
  named parameter presets per tool, kept on the device
- ✅ Share a result: once a tool finishes, a share action on its screen copies or
  sends the output as text or JSON (the structured view and data included) through
  the Android share sheet
- ✅ Structured results: tools emit a self-describing view (stat tiles, tables, cards,
  and a latency sparkline) rendered the same in the app, with table rows carrying the
  tap-an-IP handoff and optional per-row color; the raw stream stays in a console that
  starts collapsed. Rich views now cover ping, traceroute, discover, fingerprint, dns,
  http, tls, inventory, portscan, netinfo, inetcheck, outages, services, and netwatch.
  Tightened Settings onto one screen with info popups
- ✅ Usability: CIDR/host fields offer one-tap fills from the device's current
  network (this subnet, gateway, my IP); the SSH terminal saves sessions for
  one-tap reconnect; tool output is selectable
- ✅ Two engine modes switched in Settings: Standalone (28 modules running natively
  on-device, no server, no root, fully offline) and Network engine (all 31 modules
  via the API), plus in-app over-the-air updates from GitHub
- ✅ Standalone native engine: netinfo, ping, dns (built-in resolver), portscan,
  discover, traceroute, fingerprint, inventory, http, tls, whois, wol, AI assess,
  and an interactive SSH terminal
- ✅ Async job runner with live line-streaming (subprocess + Python tools)
- ✅ Tool registry generates the app, CLI, dashboard, and help from one source
- ✅ Dependency probing (which engines are installed) surfaced in the UI
- ✅ FastAPI server: REST jobs + WebSocket live output
- ✅ Dashboard: category nav, per-tool param forms, live console, inline help, 3 themes
- ✅ System module: settings, version check, and over-the-air update
- ✅ Online help on every module (app, CLI, dashboard, API) + deep-link `?tool=`/`?theme=`
- ✅ 31 modules, including netinfo, asset inventory (OUI+hostname+device-type), service
  discovery (mDNS/SSDP), Wi-Fi scan, network watch, speed test, internet check, internet
  outages (IODA), HTTP/TLS probes, WHOIS, Wake-on-LAN, Metasploit RPC, credential brute
  (hydra), and credential dissection
- ✅ AI Assess: hands scan output to Claude for a plain-English risk read (summary,
  prioritised risks, remediation, or report), in both engines; needs an Anthropic API key
- ✅ SSH terminal: a live interactive shell on the Android device itself (JSch,
  password or key auth), working in either engine mode; the engine/CLI `ssh` runs
  a single command over the system client
- 🔲 Roadmap: saved-session history & export
  (JSON/CSV), topology graph view, scheduled scans, result diffing

See `docs/API.md` for the API and `docs/USER_GUIDE.md` for the manual.

## License

GPL-3.0-or-later (see `LICENSE`), consistent with the GPL tooling the engine
orchestrates (nmap, scapy).

## Legal / ethics

Scanning, fingerprinting, packet injection, and traffic interception against
systems you do not own or lack explicit written authorization to test is illegal
in most jurisdictions. Hi3-NetTools is built for authorized penetration testing
and your own infrastructure. You are responsible for staying within the scope of
your engagement and the law. The offensive tools are here because the work needs
them. That is not permission to point them anywhere.
