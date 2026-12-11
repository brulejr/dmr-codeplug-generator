#!/usr/bin/env python3
#
# Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.

"""Converts a CPEditor channel export (CSV) into the CSV import format (PLAN.md §6.4).

CPEditor exports one channel per talkgroup. Channels sharing receive and transmit
frequencies become one repeater whose talkgroup plan lists each channel's talkgroup on its
timeslot. Channels on one frequency become simplex channels. A zone such as "VT Burke"
gives region VT and city Burke. Callsigns are taken from channel names where one appears
(e.g. "K1JAY VHF"); otherwise they are left blank to be added in the pool.

Usage: scripts/cpeditor-to-csv.py EXPORT.csv [OUTPUT.csv] [--network NAME]
The output defaults to EXPORT-import.csv beside the export. Standard library only.
"""

import argparse
import csv
import re
import sys
from collections import Counter, defaultdict
from decimal import Decimal
from pathlib import Path

CALLSIGN = re.compile(r"\b[AKNW][A-Z]?[0-9][A-Z]{1,3}\b")
ZONE = re.compile(r"^([A-Z]{2}) (.+)$")
US_STATES = set(
    "AL AK AZ AR CA CO CT DE FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO MT NE NV NH NJ NM NY "
    "NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY DC".split()
)
# Zones that collect channels from elsewhere rather than naming a place.
NON_PLACE_ZONES = {"testing", "favorites", "favourites", "scan"}
COLUMNS = [
    "kind", "name", "callsign", "rx_mhz", "tx_mhz", "mode", "color_code", "ctcss_tx", "ctcss_rx",
    "dcs_tx", "dcs_rx", "city", "region", "country", "network", "talkgroups", "key",
]


def mhz(hz: int) -> str:
    text = str((Decimal(hz) / Decimal(1_000_000)).normalize())
    if "." not in text:
        return text + ".0"
    return text


def band(hz: int) -> str:
    if 144_000_000 <= hz <= 148_000_000:
        return "VHF"
    if 222_000_000 <= hz <= 225_000_000:
        return "220"
    if 420_000_000 <= hz <= 450_000_000:
        return "UHF"
    return mhz(hz)


def place(zone: str):
    """(city, region, country) from a zone name such as "VT Burke"."""
    m = ZONE.match(zone.strip())
    if not m:
        return None, None, None
    region, city = m.group(1), m.group(2)
    return city, region, "US" if region in US_STATES else None


def tones(row: dict, warn) -> dict:
    """CTCSS and DCS columns from one analog channel."""
    out = {}
    for direction, type_col, value_col in (("tx", "Tx Tone Type", "Tx Tone"), ("rx", "Rx Tone Type", "Rx Tone")):
        kind, value = row.get(type_col, "OFF").upper(), row.get(value_col, "").strip()
        if kind == "CTCSS" and value not in ("", "0"):
            out[f"ctcss_{direction}"] = value
        elif kind == "DCS" and value not in ("", "0"):
            m = re.match(r"^D?([0-7]{1,3})([NI])?$", value.upper())
            if m:
                out[f"dcs_{direction}"] = f"D{int(m.group(1)):03d}{m.group(2) or 'N'}"
            else:
                warn(f"channel {row['Channel Name']!r}: DCS tone {value!r} not understood, left out")
    return out


def convert(rows, network: str, warn):
    by_pair = defaultdict(list)
    for row in rows:
        rx, tx = int(row["Rx Frequency"]), int(row["Tx Frequency"])
        by_pair[(rx, tx)].append(row)

    out = []
    for (rx, tx), channels in sorted(by_pair.items(), key=lambda kv: (kv[1][0]["Zone"], kv[0])):
        if rx == tx:
            for ch in channels:
                digital = ch["Type"].upper() == "DIGITAL"
                city, region, country = place(ch["Zone"])
                out.append({
                    "kind": "simplex", "name": ch["Channel Name"].strip(), "rx_mhz": mhz(rx),
                    "mode": "DMR" if digital else "FM", "color_code": ch["Rx CC"] if digital else "",
                    **({} if digital else tones(ch, warn)),
                    "key": f"cpeditor-{ch['Channel Name'].strip()}-{rx}",
                })
            continue

        zones = [c["Zone"] for c in channels]
        zone = next((z for z in zones if z.strip().lower() not in NON_PLACE_ZONES), zones[0])
        city, region, country = place(zone)
        digital = [c for c in channels if c["Type"].upper() == "DIGITAL"]
        analog = [c for c in channels if c["Type"].upper() != "DIGITAL"]
        mode = "MIXED" if digital and analog else ("DMR" if digital else "FM")

        callsigns = [m.group(0) for c in channels for m in [CALLSIGN.search(c["Channel Name"].upper())] if m]
        # An analog channel names the repeater; a DMR-only one is named for its place, e.g. "Burke UHF DMR".
        name = analog[0]["Channel Name"].strip() if analog else f"{city or zone} {band(rx)} DMR"

        row = {
            "kind": "repeater", "name": name, "callsign": callsigns[0] if callsigns else "",
            "rx_mhz": mhz(rx), "tx_mhz": mhz(tx), "mode": mode,
            "city": city or "", "region": region or "", "country": country or "",
            "key": f"cpeditor-{rx}-{tx}",
        }
        if digital:
            codes = Counter(c["Rx CC"] for c in digital)
            row["color_code"] = codes.most_common(1)[0][0]
            if len(codes) > 1:
                warn(f"{name} {mhz(rx)}: channels use color codes {sorted(codes)}; using {row['color_code']}")
            plan = defaultdict(list)
            for c in digital:
                tg = c.get("Contact DMR ID", "0").strip()
                if c.get("Contact Type", "Group").lower() == "group" and tg not in ("", "0") and tg not in plan[c["Rx Timeslot"]]:
                    plan[c["Rx Timeslot"]].append(tg)
            row["talkgroups"] = ";".join(f"{slot}:{','.join(tgs)}" for slot, tgs in sorted(plan.items()))
            row["network"] = network if row["talkgroups"] else ""
        if analog:
            row.update(tones(analog[0], warn))
        if len(set(zones)) > 1:
            warn(f"{name} {mhz(rx)} appears in zones {sorted(set(zones))}; placed in {zone}")
        out.append(row)
    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("export", type=Path)
    parser.add_argument("output", type=Path, nargs="?")
    parser.add_argument("--network", default="BrandMeister", help="network of every talkgroup (default BrandMeister)")
    args = parser.parse_args()
    output = args.output or args.export.with_name(args.export.stem + "-import.csv")

    with args.export.open(encoding="utf-8-sig", newline="") as f:
        rows = list(csv.DictReader(f))
    required = {"Zone", "Channel Name", "Rx Frequency", "Tx Frequency", "Type", "Rx CC", "Rx Timeslot", "Contact DMR ID"}
    missing = required - set(rows[0].keys() if rows else ())
    if missing:
        print(f"not a CPEditor channel export: no {', '.join(sorted(missing))} column", file=sys.stderr)
        return 1

    warnings = []
    converted = convert(rows, args.network, warnings.append)
    with output.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=COLUMNS, extrasaction="ignore")
        writer.writeheader()
        for row in converted:
            writer.writerow({c: row.get(c, "") for c in COLUMNS})

    kinds = Counter(r["kind"] for r in converted)
    blank = sum(1 for r in converted if r["kind"] == "repeater" and not r["callsign"])
    print(f"{len(rows)} channels -> {kinds['repeater']} repeaters ({blank} without a callsign), "
          f"{kinds['simplex']} simplex channels: {output}")
    for w in warnings:
        print(f"  note: {w}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
