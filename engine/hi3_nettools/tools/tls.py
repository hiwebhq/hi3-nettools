"""tls — inspect a server's TLS certificate and negotiated protocol."""
from __future__ import annotations

import os
import socket
import ssl
import tempfile
from datetime import datetime, timezone
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import card, field, gauge, stat, stats, view, zone


def _flatten(pairs) -> dict:
    """ssl's subject/issuer come as a tuple of ((k, v),) tuples."""
    out: dict[str, str] = {}
    for rdn in pairs or ():
        for k, v in rdn:
            out[k] = v
    return out


def _inspect(host: str, port: int, servername: str, timeout: float) -> dict:
    # Connect without verification so we can inspect any cert (self-signed, expired).
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    with socket.create_connection((host, port), timeout=timeout) as sock:
        with ctx.wrap_socket(sock, server_hostname=servername) as ss:
            proto = ss.version()
            cipher = ss.cipher()
            der = ss.getpeercert(binary_form=True)

    pem = ssl.DER_cert_to_PEM_cert(der)
    tmp = tempfile.NamedTemporaryFile("w", suffix=".pem", delete=False)
    try:
        tmp.write(pem)
        tmp.close()
        cert = ssl._ssl._test_decode_cert(tmp.name)  # stdlib cert->dict decoder
    finally:
        os.unlink(tmp.name)

    sans = [v for typ, v in cert.get("subjectAltName", ()) if typ == "DNS"]
    not_after = cert.get("notAfter")
    days_left = None
    if not_after:
        try:
            exp = datetime.strptime(not_after, "%b %d %H:%M:%S %Y %Z").replace(tzinfo=timezone.utc)
            days_left = (exp - datetime.now(timezone.utc)).days
        except ValueError:
            pass

    # Does the system trust store accept it for this name?
    trusted = True
    reason = ""
    try:
        vctx = ssl.create_default_context()
        with socket.create_connection((host, port), timeout=timeout) as s2:
            with vctx.wrap_socket(s2, server_hostname=servername):
                pass
    except ssl.SSLCertVerificationError as exc:
        trusted, reason = False, exc.verify_message or str(exc)
    except Exception as exc:
        trusted, reason = False, f"{type(exc).__name__}: {exc}"

    return {
        "host": host, "port": port, "servername": servername,
        "protocol": proto, "cipher": cipher[0] if cipher else None,
        "subject": _flatten(cert.get("subject")),
        "issuer": _flatten(cert.get("issuer")),
        "not_before": cert.get("notBefore"),
        "not_after": not_after,
        "days_left": days_left,
        "serial": cert.get("serialNumber"),
        "sans": sans,
        "trusted": trusted,
        "untrusted_reason": reason,
    }


class Tls(NetTool):
    spec = ToolSpec(
        id="tls",
        name="TLS Certificate",
        category=Category.MAPPING,
        danger=Danger.ACTIVE,
        summary="Inspect a TLS server's certificate, SANs, expiry, and protocol.",
        doc="""
        Opens a TLS connection and reports the certificate (subject, issuer, validity
        window, days to expiry, serial, and subject alternative names) plus the
        negotiated protocol and cipher. It also says whether the system trust store
        accepts the certificate for that name. It inspects any certificate, including
        self-signed or expired ones, so use it to audit expiry and chains. Set
        'servername' to check a specific SNI virtual host.
        """,
        requires=[],
        params=[
            Param("host", required=True, help="Server hostname or IP.",
                  placeholder="example.com"),
            Param("port", ParamType.INT, default=443, help="TLS port."),
            Param("servername", help="SNI server name to request (default: host).",
                  placeholder="example.com"),
            Param("timeout", ParamType.INT, default=10, help="Connect timeout (seconds)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        host = p["host"]
        if not host:
            yield Event.error("host is required")
            return
        servername = p.get("servername") or host
        yield Event.line(f"; TLS {host}:{p['port']} (SNI {servername})")
        try:
            r = await run_blocking(_inspect, host, int(p["port"]), servername, float(p["timeout"]))
        except Exception as exc:
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        yield Event.line(f"protocol : {r['protocol']}  {r['cipher'] or ''}")
        yield Event.line(f"subject  : {r['subject'].get('commonName', '?')}")
        yield Event.line(f"issuer   : {r['issuer'].get('commonName', '?')} "
                         f"({r['issuer'].get('organizationName', '')})")
        expiry = r["not_after"] or "?"
        if r["days_left"] is not None:
            expiry += f"  ({r['days_left']} days left)"
        yield Event.line(f"valid    : {r['not_before']} -> {expiry}")
        if r["sans"]:
            yield Event.line(f"SANs     : {', '.join(r['sans'])}")
        if r["trusted"]:
            yield Event.line("trusted  : yes (system trust store)")
        else:
            yield Event.line(f"trusted  : NO, {r['untrusted_reason']}")

        days = r["days_left"]
        if days is None:
            days_tone = ""
        elif days < 0:
            days_tone = "bad"
        elif days < 30:
            days_tone = "warn"
        else:
            days_tone = "good"
        trust_tone = "good" if r["trusted"] else "bad"
        fields = [
            field("Subject", r["subject"].get("commonName", "?")),
            field("Issuer", r["issuer"].get("commonName", "?")),
            field("Protocol", f"{r['protocol']}  {r['cipher'] or ''}".strip()),
            field("Valid from", r["not_before"] or "?"),
            field("Valid to", r["not_after"] or "?"),
        ]
        if days is not None:
            fields.append(field("Days left", days, tone=days_tone))
        if r["serial"]:
            fields.append(field("Serial", r["serial"]))
        if r["sans"]:
            fields.append(field("SANs", ", ".join(r["sans"])))
        fields.append(field("Trusted", "yes" if r["trusted"] else "NO", tone=trust_tone))
        blocks = [
            stats(
                stat("Protocol", r["protocol"] or "?"),
                stat("Days left", days if days is not None else "?", tone=days_tone),
                stat("Trusted", "yes" if r["trusted"] else "no", tone=trust_tone),
            ),
        ]
        if days is not None:
            if days < 0:
                caption = f"Expired {-days} days ago."
            elif days == 0:
                caption = "Expires today."
            else:
                caption = f"{days} days until expiry."
            blocks.append(gauge(
                "Certificate expiry", max(0, min(days, 90)), 90,
                [zone(14, "bad"), zone(30, "warn"), zone(90, "good")],
                caption=caption, title="TLS validity",
            ))
        blocks.append(card("Certificate", fields))
        r["view"] = view(*blocks)
        yield Event.result(r, text=f"{r['protocol']}, "
                           f"{'trusted' if r['trusted'] else 'untrusted'}")
