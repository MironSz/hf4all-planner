#!/usr/bin/env python3
"""Every game of a tune_weights.py run, one row per seat (the user's table of 2026-12-20).

usage: tune_games.py OUT_DIR [--csv FILE] [--futures]

--futures: instead, every seat's Future cards at the end (OUT_DIR/games/*/seed-*/futures.json, HybridBench) with the requirements still
unmet, and a count per Future: held, ready, done.

Reads OUT_DIR/games/<hash>/seed-<seed>/stats.json (HybridBench --history-dir, history.GameStats) and the candidate labels of
OUT_DIR/history.jsonl. Columns per seat: VP, the Factories held (types), all its Burns, Burns on a GW thruster and on a TW thruster (gw deck,
white / purple side), the mean Fuel steps per Burn of all its moves, the Colonists' free actions, Black-Side cards ET-produced and
Black-Side cards aboard at take-offs (card-flights). The game row adds the mean Fuel steps per Burn over all seats.
"""
import csv
import json
import sys
from pathlib import Path


def labels(out: Path) -> dict:
    lab = {}
    h = out / "history.jsonl"
    if h.exists():
        for line in h.open(encoding="utf-8"):
            try:
                r = json.loads(line)
            except ValueError:
                continue
            lab.setdefault(r["hash"], r["label"].split("[")[0])
    return lab


def rows(out: Path):
    lab = labels(out)
    for st in sorted((out / "games").glob("*/seed-*/stats.json"), key=lambda p: p.stat().st_mtime):
        cand = st.parent.parent.name
        s = json.loads(st.read_text(encoding="utf-8"))
        seats = s["seats"]
        burns = sum(x.get("burns", {}).get("burns", 0) for x in seats)
        fuel = sum(x.get("burns", {}).get("fuelSteps", 0) for x in seats)
        game = {"cand": cand, "label": lab.get(cand, ""), "seed": s["seed"], "endYear": s["endYear"], "over": s["gameOver"],
                "fuelPerBurn": round(fuel / burns, 2) if burns else None}
        out_seats = []
        for x in seats:
            b = x.get("burns", {})
            out_seats.append({
                "seat": x["seat"], "crew": x.get("crew"),
                "vp": x["summary"]["vp"],
                "factories": x["factories"]["types"], "nFact": x["factories"]["final"],
                "burns": b.get("burns"), "gwBurns": b.get("gwBurns"), "twBurns": b.get("twBurns"), "fuelPerBurn": b.get("fuelPerBurn"),
                "colFree": x["colonistFree"]["actions"],
                "blackMade": x["blackSides"]["made"], "blackFlown": x["blackSides"]["blackSideCardFlights"],
            })
        yield game, out_seats


def futures(out: Path) -> int:
    files = sorted((out / "games").glob("*/seed-*/futures.json"), key=lambda p: p.stat().st_mtime)
    if not files:
        print(f"no futures.json under {out / 'games'}")
        return 1
    count = {}
    for f in files:
        d = json.loads(f.read_text(encoding="utf-8"))
        print(f"{f.parent.parent.name} {f.parent.name} Y{d['year']}")
        for s in d["seats"]:
            for x in s["futures"]:
                c = count.setdefault(x["future"], [0, 0, 0])
                c[0] += 1
                c[1] += bool(x["ok"])
                c[2] += bool(x["done"])
                state = "DONE" if x["done"] else "ready" if x["ok"] else f"{len(x['unmet'])} unmet"
                print(f"  P{s['seat']} {x['future']:<30} {x['vp']:>2} VP {state:<9} {'; '.join(x['unmet'])}")
    print(f"\n{len(files)} games\n{'Future':<30} held ready done")
    for k, (h, r, d) in sorted(count.items(), key=lambda kv: -kv[1][0]):
        print(f"{k:<30} {h:>4} {r:>5} {d:>4}")
    return 0


def main() -> int:
    if "--futures" in sys.argv:
        return futures(Path(sys.argv[1]))
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    out = Path(sys.argv[1])
    csv_path = Path(sys.argv[sys.argv.index("--csv") + 1]) if "--csv" in sys.argv else None
    table = list(rows(out))
    if not table:
        print(f"no games under {out / 'games'} (runs before 2026-12-20 kept no history)")
        return 1
    fmt = "{:<7} {:<14} {:>3} {:>5}  {:<4} {:>3}  {:<12} {:>5} {:>4} {:>4} {:>8} {:>5} {:>6} {:>6}"
    print(fmt.format("Seed", "Candidate", "End", "F/B", "Seat", "VP", "Factories", "Burns", "GW-B", "TW-B", "Fuel/Brn", "ColFr", "BlkMade", "BlkFlw"))
    for g, ss in table:
        for i, x in enumerate(ss):
            head = (g["seed"], (g["label"] or g["cand"])[:14], g["endYear"], "-" if g["fuelPerBurn"] is None else g["fuelPerBurn"]) if i == 0 else ("", "", "", "")
            print(fmt.format(*head, f"P{x['seat']}", x["vp"] if x["vp"] is not None else "-", x["factories"] or "-",
                             x["burns"], x["gwBurns"], x["twBurns"], "-" if x["fuelPerBurn"] is None else x["fuelPerBurn"],
                             x["colFree"], x["blackMade"], x["blackFlown"]))
    print(f"\n{len(table)} games")
    if csv_path:
        with csv_path.open("w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["seed", "candidate", "label", "endYear", "gameFuelPerBurn", "seat", "vp", "factories", "burns", "gwBurns", "twBurns",
                        "fuelPerBurn", "colonistFree", "blackMade", "blackFlown"])
            for g, ss in table:
                for x in ss:
                    w.writerow([g["seed"], g["cand"], g["label"], g["endYear"], g["fuelPerBurn"], x["seat"], x["vp"], x["factories"],
                                x["burns"], x["gwBurns"], x["twBurns"], x["fuelPerBurn"], x["colFree"], x["blackMade"], x["blackFlown"]])
    return 0


if __name__ == "__main__":
    sys.exit(main())
