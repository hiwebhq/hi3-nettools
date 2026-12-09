#!/usr/bin/env python3
"""Generate the Kotlin GeoAtlas from engine/hi3_nettools/geoatlas.py so the two stay identical."""
import sys, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(root / "engine"))
from hi3_nettools.geoatlas import CENTROIDS

out = root / "app/app/src/main/java/com/hi3/nettools/data/GeoAtlas.kt"
lines = []
lines.append("package com.hi3.nettools.data")
lines.append("")
lines.append("/** Approximate country centroids (ISO 3166-1 alpha-2 -> lat, lon) for the")
lines.append(" *  Internet Outages world map. Generated from engine/hi3_nettools/geoatlas.py")
lines.append(" *  by scripts/gen_geoatlas.py; edit that source and regenerate, do not hand-edit. */")
lines.append("object GeoAtlas {")
lines.append("    val centroids: Map<String, Pair<Double, Double>> = mapOf(")
items = []
for code, (lat, lon) in CENTROIDS.items():
    items.append(f'        "{code}" to ({lat} to {lon})')
lines.append(",\n".join(items) + ",")
lines.append("    )")
lines.append("")
lines.append("    /** Centroid for an ISO2 country code, or null if unknown. */")
lines.append("    fun centroid(code: String): Pair<Double, Double>? = centroids[code.uppercase()]")
lines.append("}")
out.write_text("\n".join(lines) + "\n")
print(f"wrote {out} with {len(CENTROIDS)} countries")
