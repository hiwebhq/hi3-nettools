# Hi3-Nettools User Guide

A host-based toolkit for authorized network discovery and penetration testing.
Everything runs on the machine you launch it from. There is no separate device.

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
| `scapy` (py) | forge, mitm, dnsspoof, inventory, creds | installed with the engine |
| `dnspython` (py) | dns | installed with the engine |
| `mitmproxy` (py, optional) | mitm proxying | `pip install 'hi3-nettools[mitm]'` |
| `hydra` | bruteforce | `brew install hydra` / `apt install hydra` |
| `pymetasploit3` (py, optional) | msf | `pip install 'hi3-nettools[exploit]'` (+ run `msfrpcd`) |

## Three ways to use it

The Android app is covered in its own section below. The CLI and dashboard both
run on the desktop against the Python engine.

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

**netinfo**: the host's own network context: hostname, interfaces, default
gateway, routes, DNS resolvers, ARP table, and (optionally) the public egress IP.
Safe. Run it first on a new network.

**ping / traceroute**: classic diagnostics. Safe, no privileges.

**dns**: forward, reverse, and record lookups. Set `resolvers` to `public` for a
propagation check: it queries the record across a dozen worldwide resolvers in
parallel and flags any that disagree. Safe, no privileges.

**discover**: nmap ping-sweep of a subnet (`-sn`), ARP on the local link. Lists
live hosts.

**inventory**: ARP-scans a subnet and enriches each host with its MAC vendor
(OUI) and reverse-DNS hostname → an asset list. `online_vendor` falls back to
macvendors.com for MACs the local DB misses. Root, local segment.

**services**: finds devices by what they advertise over mDNS/Bonjour and
SSDP/UPnP (AirPlay, Chromecast, printers, NAS, routers), with a device-type
guess. Safe.

**netwatch**: watches a subnet over repeated sweeps and reports each host that
joins or leaves, so you can see what comes and goes. Safe.

**wifi**: lists nearby Wi-Fi networks with SSID, signal, channel, and security.
Safe.

**http**: requests a URL and reports the status, response headers, redirect
chain, and timing. Safe.

**tls**: inspects a server's certificate: subject, issuer, SANs, expiry,
protocol, cipher, and trust. Safe.

**whois**: registration and ownership for a domain or IP over WHOIS (TCP 43,
follows registry referrals). Safe.

**wol**: sends a Wake-on-LAN magic packet to power on a host by its MAC. Safe.

**speedtest**: measures internet latency, download, and upload against
Cloudflare endpoints. Safe.

**inetcheck**: connectivity, public IP, ISP/ASN, and latency to the major public
resolvers, for a quick read on the uplink. Safe.

**outages**: recent internet outages worldwide, from the IODA project, grouped
by country, region, or network. Reads live data online. Safe.

**assess**: hands the findings from a scan to Claude for a plain-English risk
read (summary, prioritized risks, remediation, or a report). Needs an Anthropic
API key in settings. Safe.

**portscan**: nmap TCP (`-sT`) or UDP (`-sU`) scan. `ports` takes `1-1024`,
`80,443`, or `top`; `fast` scans nmap's common ports.

**fingerprint**: nmap `-O -sV`: OS guess + service/version banners. OS
detection needs root.

**vulnscan**: nmap NSE `vuln` category (or a script glob like `http-vuln*`).
Slow; streams as findings arrive.

**forge**: scapy-crafted TCP/UDP/ICMP packets with chosen flags/payload; shows
replies. Root.

**capture**: tcpdump to a `.pcap` under `captures/`, with a BPF filter and a
packet cap. Root. Open the file in Wireshark afterward.

**mitm**: ARP-poisons the target⇄gateway path so traffic flows through you.
Enable IP forwarding (the tool prints the exact `sysctl`) and point a transparent
proxy (mitmproxy) at the flow. **Stop** restores both ARP caches. Root.

**dnsspoof**: while in-path, answers DNS queries matching a glob (e.g.
`*.example.com`) with a forged A record. Root.

**creds**: sniffs an interface and pulls cleartext credentials, cookies, HTTP
Basic auth, and login-form fields from live traffic (and FTP USER/PASS). Only
sees cleartext. Run it alongside `mitm`. Root.

**msf**: connects to a running `msfrpcd` to search Metasploit modules and launch
exploits against a host. Start the daemon (`msfrpcd -P <pw> -S -a 127.0.0.1`) and
pass the password via the `password` param or `MSF_RPC_PASSWORD`.

```bash
nettools run msf --action search --query eternalblue --password <pw>
nettools run msf --action exploit \
  --module exploit/windows/smb/ms17_010_eternalblue --target 10.0.0.5 --password <pw>
```

**bruteforce**: THC-hydra against a service. Give a single username or `userlist`
and a single password or `passlist`.

```bash
nettools run bruteforce --target 10.0.0.5 --service ssh --username root --passlist rockyou.txt
```

**ssh**: logs into a host over SSH and runs a single command, streaming its
output. On the engine and CLI this is one command per run; the Android app opens
a full interactive terminal (see below).

```bash
nettools run ssh --host 10.0.0.5 --username root --command "uname -a"
```

## System: settings, version, update

**settings**: run with no arguments to print the current settings; pass fields
to change them. Stored at `~/.config/hi3-nettools/settings.json` (override with
`HI3_NETTOOLS_CONFIG`), so updates never overwrite them.

```bash
nettools run settings
nettools run settings --update_channel github --update_source hiwebhq/hi3-nettools
nettools run settings --theme stealth
```

**version**: print the installed version and check the active channel for a
newer one (read-only).

**update**: update the toolkit over the air:

```bash
nettools run update --check_only true    # report only
nettools run update                      # apply
nettools run update --to v0.2.0          # pin a tag/ref
```

Update **channels** (set via `settings`):
- `git` (default): pulls the installed checkout's remote branch (`--ff-only`).
  Works against any git remote.
- `github`: compares the installed version to the configured repo's latest
  **Release** tag, then checks that tag out.

Restart `nettools` after an update to load the new code.

## Android app

The native Android app (in `app/`) is the "in your pocket" surface. It has two
engine modes, switched in Settings:

- **Standalone** runs the core tools natively on the phone in pure Kotlin, with
  no server, no internet, and no root. This is for working on an isolated or
  private network. It adds field tools that are native-only and do not exist in
  the Python engine: `subnet` (offline CIDR calculator), `dhcp` (read the active
  Wi-Fi lease), `reach` (host:port reachability matrix), `iperf` (TCP throughput
  test), `snmp` (SNMP v1/v2c browser), `asn` (ASN/BGP lookup), `ripe` (RIS
  looking glass), `email` (SPF/DMARC/MX posture), `serial` (a USB-OTG serial
  console into a switch or router), and `latencywatch` (a long-running latency
  monitor over a list of hosts, with a per-hour-of-day read, that keeps running
  in the background). The `ssh` tool opens a full interactive
  terminal on the device, including a local shell on the phone itself, and saves
  sessions for one-tap reconnect.
- **Network engine** drives the full Python engine over its REST + WebSocket API,
  so the phone gets the complete offensive and root toolkit. Run `nettools serve`
  on a laptop, a pentest VM, a drop box, or on the phone in Termux, and point the
  app at it in Settings.

Three modules (`mitm`, `dnsspoof`, `creds`) cannot run unprivileged on-device, so
in standalone mode they appear greyed with a "needs network engine" note. The app
updates itself over the air from the repo (Settings → App updates). Build and
install details are in the project README.

## Online help

Every module carries its own help, from one source:

```bash
nettools help              # index of all modules
nettools help portscan     # full help for one module
```

In the dashboard, open the **Help** panel under any tool's header. In the Android
app, tap the info button on a tool's screen, or open the Help index from the
header. Over the API, each tool in `GET /api/tools` includes a `doc` field. All
four come from the same `ToolSpec`, so there is one source of truth.

## A typical flow

1. `discover --cidr 10.0.0.0/24` → find live hosts.
2. `portscan --target <host>` → find open ports.
3. `fingerprint --target <host>` → identify OS/services.
4. `vulnscan --target <host> --ports <open ports>` → flag known issues.
5. For interception: `mitm --target <victim> --gateway <router>`, enable
   forwarding, then `capture` or `dnsspoof` as the engagement requires.

## Troubleshooting

- **Tool greyed out / "needs nmap"**: the engine binary isn't on PATH. Install
  it (table above) and reload.
- **"permission denied, needs root"**: re-run under `sudo`.
- **mitm says it can't resolve MAC**: target/gateway must be reachable on your
  L2 segment; you can't ARP-spoof across a router.
