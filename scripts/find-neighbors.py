#!/usr/bin/env python3
"""find-neighbors — BFS to a given radius from each node listed in
scripts/find-neighbors_input.

Input file format (one query per line, blank lines and `# comments` ignored):
    <node_id>             # radius defaults to 1
    <node_id> <radius>    # explicit radius

Output: for each query, the start node's metadata followed by every node
reachable within `radius` hops (organised by BFS level), with edge labels
on each transition. Useful for "what's around node X?" investigations.
"""
import io
import json
import os
import sys

DATA_PATH = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "data-hf4-v2.json")
INPUT_PATH = os.path.join(os.path.dirname(__file__), "find-neighbors_input")


def load_map():
    with open(DATA_PATH, encoding="utf-8") as f:
        m = json.load(f)
    points = m["points"]
    edges = m.get("edges", [])
    labels = m.get("edgeLabels", {})
    adj = {nid: [] for nid in points}
    for e in edges:
        a, b = e.split(":", 1)
        if a in adj: adj[a].append(b)
        if b in adj: adj[b].append(a)
    return points, adj, labels


def label_pair(labels, a, b):
    return labels.get(f"{a}:{b}"), labels.get(f"{b}:{a}")


def fmt_node(nid, points):
    p = points.get(nid, {})
    name = p.get("siteName") or p.get("label") or ""
    bits = [f"{nid} [{p.get('type','?')}]"]
    if name: bits.append(name)
    if p.get("siteSize"): bits.append(f"size={p['siteSize']}")
    if p.get("thrustRequired"): bits.append(f"thrustReq={p['thrustRequired']}")
    if p.get("landing"): bits.append(f"landing={p['landing']}")
    if p.get("flybyBoost"): bits.append(f"flybyBoost={p['flybyBoost']}")
    if p.get("solarMod"): bits.append(f"solarMod={p['solarMod']}")
    if p.get("hazard"): bits.append("HAZ")
    if p.get("solarOberth"): bits.append("OBERTH")
    return "  ".join(bits)


def bfs(start, radius, points, adj, labels):
    if start not in points:
        print(f"  ERROR: node {start} not in map")
        return
    print(fmt_node(start, points))
    seen = {start}
    frontier = [start]
    for hop in range(1, radius + 1):
        next_frontier = []
        if not frontier: break
        print(f"--- hop {hop} ---")
        for from_id in frontier:
            for to_id in adj.get(from_id, []):
                if to_id in seen: continue
                seen.add(to_id)
                next_frontier.append(to_id)
                lf, lb = label_pair(labels, from_id, to_id)
                arrow = f"{from_id} -> {to_id}"
                lab = ""
                if lf or lb:
                    lab = f"  [{from_id}->{to_id}={lf}, {to_id}->{from_id}={lb}]"
                print(f"  {arrow}{lab}  {fmt_node(to_id, points).split('  ', 1)[1] if '  ' in fmt_node(to_id, points) else fmt_node(to_id, points)}")
        frontier = next_frontier


def main():
    if not os.path.exists(INPUT_PATH):
        print(f"input file not found: {INPUT_PATH}", file=sys.stderr)
        sys.exit(2)

    sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
    points, adj, labels = load_map()
    with open(INPUT_PATH, encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if not line or line.startswith("#"): continue
            parts = line.split()
            node_id = parts[0]
            radius = int(parts[1]) if len(parts) > 1 else 1
            print(f"=== {node_id} radius={radius} ===")
            bfs(node_id, radius, points, adj, labels)
            print()


if __name__ == "__main__":
    main()
