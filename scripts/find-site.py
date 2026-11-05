#!/usr/bin/env python3
"""find-site — match site names from scripts/find-site_input against the
map data and output their canonical name + node id + key attributes.

Input file format (one query per line, blank lines and `# comments` ignored):
    <name-or-substring>       # case-insensitive substring match against siteName

For each query, prints every node whose siteName (or label) contains the
query as a case-insensitive substring. Useful for "what's the ID for
Shackleton?" lookups before feeding find-neighbors_input.
"""
import io
import json
import os
import sys

DATA_PATH = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "data-hf4-v2.json")
INPUT_PATH = os.path.join(os.path.dirname(__file__), "find-site_input")


def load_points():
    with open(DATA_PATH, encoding="utf-8") as f:
        m = json.load(f)
    return m["points"]


def fmt_match(nid, p):
    name = p.get("siteName") or p.get("label") or ""
    bits = [f"{nid} [{p.get('type','?')}] {name}"]
    if p.get("siteSize"):     bits.append(f"size={p['siteSize']}")
    if p.get("siteWater") is not None: bits.append(f"water={p['siteWater']}")
    if p.get("thrustRequired"): bits.append(f"thrustReq={p['thrustRequired']}")
    if p.get("hazard"):       bits.append("HAZ")
    if p.get("solarOberth"):  bits.append("OBERTH")
    return "  ".join(bits)


def main():
    if not os.path.exists(INPUT_PATH):
        print(f"input file not found: {INPUT_PATH}", file=sys.stderr)
        sys.exit(2)

    sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
    points = load_points()

    with open(INPUT_PATH, encoding="utf-8") as f:
        for raw in f:
            query = raw.strip()
            if not query or query.startswith("#"): continue
            q_lower = query.lower()

            print(f"=== {query!r} ===")
            hits = []
            for nid, p in points.items():
                hay = " ".join(filter(None, [
                    p.get("siteName") or "",
                    p.get("label") or "",
                ])).lower()
                if q_lower in hay:
                    hits.append((nid, p))
            if not hits:
                print("  (no match)")
            else:
                # sort: sites first, then by id
                hits.sort(key=lambda x: (x[1].get("type") != "site", x[0]))
                for nid, p in hits:
                    print(f"  {fmt_match(nid, p)}")
            print()


if __name__ == "__main__":
    main()
