"""Guess a device's type from the cheap signals we already collect.

No network of its own: it maps an OUI vendor string, a hostname, any mDNS/SSDP
service types, and open ports to a human label like "Printer" or "Apple device".
Best-effort and deliberately conservative: returns "" when nothing matches.
"""
from __future__ import annotations

# vendor substring (lowercased) -> label
_VENDOR = [
    ("apple", "Apple device"),
    ("samsung", "Samsung device"),
    ("google", "Google device"),
    ("amazon", "Amazon device"),
    ("raspberry", "Raspberry Pi"),
    ("ubiquiti", "Network gear (Ubiquiti)"),
    ("cisco", "Network gear (Cisco)"),
    ("tp-link", "Network gear (TP-Link)"),
    ("netgear", "Network gear (Netgear)"),
    ("mikrotik", "Network gear (MikroTik)"),
    ("hikvision", "IP camera"),
    ("dahua", "IP camera"),
    ("axis", "IP camera"),
    ("sonos", "Sonos speaker"),
    ("roku", "Roku"),
    ("espressif", "ESP32/IoT"),
    ("texas instrument", "IoT device"),
    ("intel", "Computer"),
    ("dell", "Computer (Dell)"),
    ("liteon", "Computer"),
    ("vmware", "Virtual machine"),
    ("microsoft", "Microsoft device"),
    ("synology", "NAS (Synology)"),
    ("qnap", "NAS (QNAP)"),
    ("nest", "Nest device"),
    ("ring", "Ring device"),
    ("philips", "Smart home (Philips)"),
    ("lg electronics", "LG device"),
]

# mDNS/SSDP service token (lowercased) -> label
_SERVICE = [
    ("_airplay", "Apple TV / AirPlay"),
    ("_raop", "AirPlay speaker"),
    ("_googlecast", "Chromecast / smart TV"),
    ("_spotify-connect", "Speaker"),
    ("_sonos", "Sonos speaker"),
    ("_ipp", "Printer"),
    ("_printer", "Printer"),
    ("_pdl-datastream", "Printer"),
    ("_scanner", "Scanner"),
    ("_smb", "File server / NAS"),
    ("_afpovertcp", "File server (Apple)"),
    ("_nfs", "NAS"),
    ("_homekit", "HomeKit accessory"),
    ("_hap", "HomeKit accessory"),
    ("_hue", "Philips Hue bridge"),
    ("_ssh", "Server / computer"),
    ("_workstation", "Computer"),
    ("_companion-link", "Apple device"),
    ("mediarenderer", "Media player / TV"),
    ("internetgatewaydevice", "Router / gateway"),
    ("printer", "Printer"),
]

# open port -> label (signature ports only)
_PORTS = {
    9100: "Printer", 631: "Printer", 515: "Printer",
    554: "IP camera", 32400: "Plex media server",
    8008: "Chromecast / smart TV", 8009: "Chromecast / smart TV",
    62078: "iPhone / iPad", 445: "Windows / SMB host",
    3389: "Windows (RDP)", 5000: "NAS / media",
    1883: "IoT (MQTT)", 8883: "IoT (MQTT)",
}


def guess_device_type(
    vendor: str = "",
    hostname: str = "",
    services: list[str] | None = None,
    ports: list[int] | None = None,
) -> str:
    """Return a short device-type label, or "" if nothing is confident."""
    services = services or []
    ports = ports or []
    host_l = (hostname or "").lower()
    svc_blob = " ".join(services).lower()

    # Services are the strongest signal.
    for token, label in _SERVICE:
        if token in svc_blob:
            return label

    # Hostname hints.
    for token, label in _SERVICE:
        if token.strip("_") and token.strip("_") in host_l:
            return label
    for key in ("iphone", "ipad", "macbook", "appletv"):
        if key in host_l:
            return "Apple device"
    if "printer" in host_l or "hp" == host_l[:2]:
        return "Printer"

    # Signature ports.
    for port in ports:
        if port in _PORTS:
            return _PORTS[port]

    # Vendor last (coarsest).
    vend_l = (vendor or "").lower()
    for token, label in _VENDOR:
        if token in vend_l:
            return label

    return ""
