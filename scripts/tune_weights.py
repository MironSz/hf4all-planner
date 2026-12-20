#!/usr/bin/env python3
"""
Standalone zero-LLM weight tuning script for High Frontier 4 All bots (HybridBot / GoalBot).

Runs parallel JVM simulations via `com.hf4all.game.bot.HybridBench`, normalizes every
candidate through Java's `Normalizer` (so all weight-group invariants hold strictly),
and optimizes a multi-objective fitness function (working TW+iso, 2 upgraded Bernals /
Dirtside Lab + hydration, Colonists, Rocket upgrades, diverse Factories, VP, and 0
refusals/hard violations) using derivative-free black-box search:

  - eval    : evaluate base parameters on the selected seeds and print full KPI table
  - screen  : 1D +/- sensitivity scan over keys -> ranks keys into screen.csv
  - ascent  : multi-pass coordinate ascent with decaying step size
  - es      : (1+lambda) Evolution Strategy with 1/5th success-rule adaptive sigma
  - full    : screen -> ascent -> es within --hours wall-clock budget

Zero external Python dependencies (Python 3.10+ stdlib only).

Examples:
  # Evaluate current HybridBot weights on 4 seeds in parallel:
  python3 scripts/tune_weights.py --method eval --seeds 7,13,23,41 --parallel 4

  # Run an 8-hour (1+lambda)-ES search on development weights with 2-stage screening:
  python3 scripts/tune_weights.py --method es --preset dev --hours 8 \\
      --screen-seeds 7,23 --seeds 7,13,23,41 --parallel 4 --lambda 4 --sigma 0.18

  # Full pipeline (screen -> ascent -> es) overnight:
  python3 scripts/tune_weights.py --method full --preset dev --top 12 --hours 10 \\
      --screen-seeds 7,23 --seeds 7,13,23,41 --parallel 4

  # Compare best_params.json against baseline:
  python3 scripts/tune_weights.py --diff hf4all-game/server/tuning-hybrid/best_params.json
"""

from __future__ import annotations

import argparse
import concurrent.futures
import copy
import csv
import dataclasses
import hashlib
import json
import math
import os
import random
import signal
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path
from typing import Any


REPO_ROOT = Path(__file__).resolve().parent.parent
SERVER_DIR = REPO_ROOT / "hf4all-game" / "server"
GAME_ROOT = REPO_ROOT / "hf4all-game"
BOT_PARAMS_RES = SERVER_DIR / "src" / "main" / "resources" / "bot" / "bot-params.json"
TEST_CP_FILE = SERVER_DIR / "target" / "test-cp.txt"

# High-leverage parameters for the 5 HF4A development pillars + endgame balance.
DEV_PRESET_KEYS = [
    "gwRocket.priority",
    "gwRocket.holdYears",
    "dirtside.priority",
    "dirtside.value",
    "dirtside.stageValue.supported",
    "dirtside.stageValue.aboard",
    "dirtside.stageValue.atAnchorage",
    "dirtside.stageValue.anchored",
    "dirtside.stageValue.promoted",
    "promotions.priority",
    "promotions.value",
    "promotions.twValue",
    "homeLab.promoValue",
    "homeLab.turnCost",
    "homeLab.homeYearValue",
    "homeLab.stayBias",
    "homeLab.minGain",
    "homeLab.minYearsLeft",
    "homeLab.maxTripTurns",
    "homeLab.rocketTurnCost",
    "endgame.priority",
    "factoryNetwork.priority",
    "factoryNetwork.nextFactoryShare",
    "factoryNetwork.duplicateTypePenalty",
    "factoryNetwork.planGwMaker",
    "factoryNetwork.planGwDome",
    "colonies.priority",
    "colonies.prospectorPerYear",
    "colonies.engineerPerFactoryYear",
    "colonies.industrialistPerYear",
    "goodRocket.strongPriority",
    "goodRocket.pickupPriority",
    "freighter.priority",
    "siteMap.wHydration",
    "siteMap.wSpec.M",
]

OBJECTIVE_PRESETS: dict[str, dict[str, float]] = {
    "dev": {
        "tw_iso_seat": 35.0,
        "tw_iso_seed_bonus": 20.0,
        "tw_no_iso_seat": 12.0,
        "gw_op_seat": 8.0,
        "gw_space_seat": 2.0,
        "home_bernal_seat": 4.0,
        "home_lab_seat": 18.0,
        "dirt_bernal_seat": 14.0,
        "dirt_lab_seat": 22.0,
        "dirt_lab_seed_bonus": 20.0,
        "dirt_hyd_point": 4.0,
        "col_promo_seat": 12.0,
        "col_promo_seed_bonus": 10.0,
        "colony_seat": 2.5,
        "free_col_act": 0.6,
        "free_col_cap": 15.0,
        "rocket_black": 2.5,
        "rocket_purple": 5.0,
        "rocket_net": 0.5,
        "rocket_net_cap": 15.0,
        "dead_rocket_penalty": -8.0,
        "factory_count": 2.0,
        "unique_spec": 4.5,
        "et_count": 0.4,
        "et_cap": 16.0,
        "freighter": 2.5,
        "elevator_seed": 4.0,
        "vp_seat": 0.5,
        "refusal_penalty": -500.0,
        "hard_viol_penalty": -1000.0,
        "truncated_penalty": -300.0,
    },
    "balanced": {
        "tw_iso_seat": 25.0,
        "tw_iso_seed_bonus": 15.0,
        "tw_no_iso_seat": 8.0,
        "gw_op_seat": 6.0,
        "gw_space_seat": 1.5,
        "home_bernal_seat": 3.0,
        "home_lab_seat": 12.0,
        "dirt_bernal_seat": 10.0,
        "dirt_lab_seat": 16.0,
        "dirt_lab_seed_bonus": 15.0,
        "dirt_hyd_point": 3.0,
        "col_promo_seat": 9.0,
        "col_promo_seed_bonus": 8.0,
        "colony_seat": 2.0,
        "free_col_act": 0.4,
        "free_col_cap": 15.0,
        "rocket_black": 2.0,
        "rocket_purple": 4.0,
        "rocket_net": 0.4,
        "rocket_net_cap": 15.0,
        "dead_rocket_penalty": -6.0,
        "factory_count": 1.5,
        "unique_spec": 3.5,
        "et_count": 0.3,
        "et_cap": 16.0,
        "freighter": 2.0,
        "elevator_seed": 3.0,
        "vp_seat": 1.5,
        "refusal_penalty": -500.0,
        "hard_viol_penalty": -1000.0,
        "truncated_penalty": -300.0,
    },
    "vp": {
        "tw_iso_seat": 6.0,
        "tw_iso_seed_bonus": 0.0,
        "tw_no_iso_seat": 2.0,
        "gw_op_seat": 2.0,
        "gw_space_seat": 0.0,
        "home_bernal_seat": 2.0,
        "home_lab_seat": 0.0,
        "dirt_bernal_seat": 3.0,
        "dirt_lab_seat": 5.0,
        "dirt_lab_seed_bonus": 0.0,
        "dirt_hyd_point": 1.0,
        "col_promo_seat": 2.0,
        "col_promo_seed_bonus": 0.0,
        "colony_seat": 0.5,
        "free_col_act": 0.1,
        "free_col_cap": 15.0,
        "rocket_black": 0.5,
        "rocket_purple": 1.0,
        "rocket_net": 0.1,
        "rocket_net_cap": 15.0,
        "dead_rocket_penalty": -3.0,
        "factory_count": 0.5,
        "unique_spec": 1.0,
        "et_count": 0.1,
        "et_cap": 16.0,
        "freighter": 0.5,
        "elevator_seed": 1.0,
        "vp_seat": 3.0,
        "refusal_penalty": -500.0,
        "hard_viol_penalty": -1000.0,
        "truncated_penalty": -300.0,
    },
}

STOP_REQUESTED = False


def _handle_signal(signum: int, _frame: Any) -> None:
    global STOP_REQUESTED
    STOP_REQUESTED = True
    print(f"\n[signal {signum}] Graceful stop requested — finishing current active games...", flush=True)


@dataclasses.dataclass(frozen=True)
class ParamRange:
    key: str
    low: float
    high: float
    scale: str  # "log", "lin", "int"

    def clamp(self, val: float) -> float:
        c = max(self.low, min(self.high, val))
        return float(round(c)) if self.scale == "int" else c

    def encode(self, val: float) -> float:
        c = self.clamp(val)
        if self.high <= self.low:
            return 0.0
        if self.scale == "log":
            return math.log(c / self.low) / math.log(self.high / self.low)
        return (c - self.low) / (self.high - self.low)

    def decode(self, u: float) -> float:
        t = max(0.0, min(1.0, u))
        if self.scale == "log":
            return self.clamp(self.low * ((self.high / self.low) ** t))
        return self.clamp(self.low + t * (self.high - self.low))


def get_nested(params: dict[str, Any], key: str) -> float:
    parts = key.split(".")
    cur: Any = params
    for p in parts:
        if not isinstance(cur, dict) or p not in cur:
            raise KeyError(f"Key '{key}' not found in BotParams JSON")
        cur = cur[p]
    return float(cur)


def set_nested(params: dict[str, Any], key: str, value: float, is_int: bool = False) -> None:
    parts = key.split(".")
    cur: Any = params
    for p in parts[:-1]:
        if p not in cur or not isinstance(cur[p], dict):
            raise KeyError(f"Parent of '{key}' not found in BotParams JSON")
        cur = cur[p]
    leaf = parts[-1]
    old = cur.get(leaf)
    if is_int or (isinstance(old, int) and not isinstance(old, bool)):
        cur[leaf] = int(round(value))
    else:
        cur[leaf] = float(value)


def params_hash(params: dict[str, Any]) -> str:
    """Stable SHA-1 hash of normalized parameter dict (ignoring notTunable metadata)."""
    clean = copy.deepcopy(params)
    not_tunable = set(clean.pop("notTunable", []) or [])
    for k in not_tunable:
        parts = k.split(".")
        cur: Any = clean
        for p in parts[:-1]:
            if isinstance(cur, dict) and p in cur:
                cur = cur[p]
            else:
                cur = None
                break
        if isinstance(cur, dict):
            cur.pop(parts[-1], None)
    payload = json.dumps(clean, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return hashlib.sha1(payload).hexdigest()[:12]


def load_param_space(base_params: dict[str, Any]) -> dict[str, ParamRange]:
    raw = json.loads(BOT_PARAMS_RES.read_text(encoding="utf-8"))
    tune = raw.get("_tune", {})
    gauges = set(tune.get("_gauges", []))
    not_tunable = set(raw.get("notTunable", []))
    space: dict[str, ParamRange] = {}
    for k, spec in tune.items():
        if k.startswith("_") or k in gauges or k in not_tunable:
            continue
        try:
            base_val = get_nested(base_params, k)
        except KeyError:
            continue
        low = float(spec["min"])
        high = float(spec["max"])
        scale = str(spec["scale"]).lower()
        # Expand bounds if HybridBot defaults intentionally sit beyond GoalBot's _tune box.
        if base_val < low:
            low = base_val * 0.5 if scale == "log" and base_val > 0 else min(low, base_val)
        if base_val > high:
            high = base_val * 2.0 if scale != "int" else max(high, base_val * 1.5)
        if scale == "log" and low <= 0:
            low = max(1e-4, base_val * 0.25)
        space[k] = ParamRange(k, low, high, scale)
    return space


class JavaBridge:
    """Handles Maven compile, classpath resolution, Java Normalizer calls, and HybridBench runs."""

    def __init__(self, bot_kind: str, xmx: str, skip_compile: bool = False) -> None:
        self.history_root: Path | None = None
        self.bot_kind = bot_kind
        self.xmx = xmx
        self.cp = self._prepare_classpath(skip_compile)

    def _prepare_classpath(self, skip_compile: bool) -> str:
        if not skip_compile:
            print("[build] Compiling hf4all-game/server (mvn -q -B test-compile)...", flush=True)
            subprocess.run(
                ["mvn", "-q", "-B", "test-compile"],
                cwd=SERVER_DIR,
                check=True,
            )
        if not TEST_CP_FILE.exists() or TEST_CP_FILE.stat().st_size == 0:
            print("[build] Exporting test classpath to target/test-cp.txt...", flush=True)
            subprocess.run(
                [
                    "mvn",
                    "-q",
                    "-B",
                    "dependency:build-classpath",
                    f"-Dmdep.outputFile={TEST_CP_FILE}",
                    "-DincludeScope=test",
                ],
                cwd=SERVER_DIR,
                check=True,
            )
        deps = TEST_CP_FILE.read_text(encoding="utf-8").strip()
        sep = os.pathsep
        return f"target/classes{sep}target/test-classes{sep}{deps}"

    def _base_cmd(self, xmx: str | None = None) -> list[str]:
        return [
            "java",
            f"-Xmx{xmx or self.xmx}",
            f"-Dgame.root={GAME_ROOT}",
            f"-Dbot.kind={self.bot_kind}",
            "-cp",
            self.cp,
            "com.hf4all.game.bot.HybridBench",
        ]

    def dump_defaults(self) -> dict[str, Any]:
        with tempfile.NamedTemporaryFile(suffix=".json", delete=False) as tf:
            tmp = Path(tf.name)
        try:
            subprocess.run(
                self._base_cmd("512m") + ["--bot", self.bot_kind, "--dump-defaults", str(tmp)],
                cwd=SERVER_DIR,
                check=True,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.PIPE,
                text=True,
            )
            return json.loads(tmp.read_text(encoding="utf-8"))
        finally:
            tmp.unlink(missing_ok=True)

    def normalize(self, params: dict[str, Any]) -> dict[str, Any]:
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as f_in:
            json.dump(params, f_in)
            in_path = Path(f_in.name)
        with tempfile.NamedTemporaryFile(suffix=".json", delete=False) as f_out:
            out_path = Path(f_out.name)
        try:
            res = subprocess.run(
                self._base_cmd("512m") + ["--normalize", str(in_path), str(out_path)],
                cwd=SERVER_DIR,
                capture_output=True,
                text=True,
            )
            if res.returncode != 0:
                raise RuntimeError(f"Java Normalizer failed:\n{res.stderr}")
            return json.loads(out_path.read_text(encoding="utf-8"))
        finally:
            in_path.unlink(missing_ok=True)
            out_path.unlink(missing_ok=True)

    def run_seed(
        self,
        params_path: Path,
        seed: int,
        cycles: int,
        seats: int,
        time_limit: int,
        until_year: int | None,
    ) -> dict[str, Any]:
        with tempfile.NamedTemporaryFile(suffix=".json", delete=False) as tf:
            out_path = Path(tf.name)
        cmd = self._base_cmd() + [
            "--bot",
            self.bot_kind,
            "--params",
            str(params_path.resolve()),
            "--cycles",
            str(cycles),
            "--seats",
            str(seats),
            "--time-limit",
            str(time_limit),
            "--no-log-file",
            "--quiet",
            "--json-out",
            str(out_path),
        ]
        if self.history_root is not None:
            # stats.json of every game (history.GameStats): read with scripts/tune_games.py
            cmd += ["--history-dir", str(self.history_root / params_path.stem.replace("cand-", ""))]
        cmd.append(str(seed))
        if until_year is not None:
            cmd.extend(["--until-year", str(until_year)])
        t0 = time.monotonic()
        try:
            proc = subprocess.run(
                cmd,
                cwd=SERVER_DIR,
                capture_output=True,
                text=True,
                timeout=max(60, time_limit + 120),
            )
            if proc.returncode != 0 or not out_path.exists() or out_path.stat().st_size == 0:
                return {
                    "seed": seed,
                    "ms": int((time.monotonic() - t0) * 1000),
                    "cmds": 0,
                    "refusals": 0,
                    "hardViol": 1,
                    "softViol": 0,
                    "truncated": True,
                    "elevators": 0,
                    "sumOpTwIso": 0,
                    "sumDirtB": 0,
                    "sumDirtLab": 0,
                    "sumHomeLab": 0,
                    "sumColPromo": 0,
                    "sumFreeColActs": 0,
                    "seats": [],
                    "error": (proc.stderr or proc.stdout or f"exit {proc.returncode}")[-400:],
                }
            data = json.loads(out_path.read_text(encoding="utf-8"))
            return data["seeds"][0]
        except subprocess.TimeoutExpired:
            return {
                "seed": seed,
                "ms": int((time.monotonic() - t0) * 1000),
                "cmds": 0,
                "refusals": 0,
                "hardViol": 0,
                "softViol": 0,
                "truncated": True,
                "elevators": 0,
                "sumOpTwIso": 0,
                "sumDirtB": 0,
                "sumDirtLab": 0,
                "sumHomeLab": 0,
                "sumColPromo": 0,
                "sumFreeColActs": 0,
                "seats": [],
                "error": "subprocess timeout",
            }
        finally:
            out_path.unlink(missing_ok=True)


def score_seed(
    seed_data: dict[str, Any],
    w: dict[str, float],
    ignore_trunc: bool = False,
) -> tuple[float, dict[str, float]]:
    """Compute scalar fitness J and component breakdown for one seed summary."""
    parts = {
        "tw_iso": 0.0,
        "gw": 0.0,
        "bernal": 0.0,
        "colonists": 0.0,
        "rocket": 0.0,
        "factories": 0.0,
        "vp": 0.0,
        "safety": 0.0,
    }

    seats = seed_data.get("seats", [])
    n_seats = max(1, len(seats))
    has_tw_iso = False
    has_dirt_lab = False
    has_col_promo = False

    for s in seats:
        op_tw_iso = s.get("opTwIso", 0)
        op_tw = s.get("opTw", 0)
        op_gw = s.get("opGw", 0)
        gw_sp = s.get("gwInSpace", 0)
        if op_tw_iso > 0:
            has_tw_iso = True
        parts["tw_iso"] += op_tw_iso * w["tw_iso_seat"]
        parts["gw"] += max(0, op_tw - op_tw_iso) * w["tw_no_iso_seat"] + op_gw * w["gw_op_seat"] + gw_sp * w["gw_space_seat"]

        dirt_lab = s.get("dirtLab", 0)
        if dirt_lab > 0:
            has_dirt_lab = True
        parts["bernal"] += (
            s.get("homeB", 0) * w["home_bernal_seat"]
            + s.get("homeLab", 0) * w.get("home_lab_seat", 0.0)
            + s.get("dirtB", 0) * w["dirt_bernal_seat"]
            + dirt_lab * w["dirt_lab_seat"]
            + s.get("dirtHyd", 0) * w["dirt_hyd_point"]
        )

        col_p = s.get("colPromo", 0)
        if col_p > 0:
            has_col_promo = True
        parts["colonists"] += (
            col_p * w["col_promo_seat"]
            + s.get("colonies", 0) * w["colony_seat"]
            + min(s.get("freeColActs", 0), w["free_col_cap"]) * w["free_col_act"]
        )

        r_net = s.get("rocketBestNet", 0)
        r_dry = s.get("rocketDry", 0)
        parts["rocket"] += (
            s.get("rocketBlk", 0) * w["rocket_black"]
            + s.get("rocketPurp", 0) * w["rocket_purple"]
            + min(r_net, w["rocket_net_cap"]) * w["rocket_net"]
        )
        if r_net == 0 and r_dry <= 1:
            parts["rocket"] += w["dead_rocket_penalty"]

        specs_str = s.get("specs", "")
        unique_specs = len([x for x in specs_str.split(",") if x.strip()])
        parts["factories"] += (
            s.get("factories", 0) * w["factory_count"]
            + unique_specs * w["unique_spec"]
            + min(s.get("etCnt", 0), w["et_cap"]) * w["et_count"]
            + s.get("freighters", 0) * w["freighter"]
        )
        parts["vp"] += s.get("vp", 0) * w["vp_seat"]

    # Average per-seat components across seats so 2-seat and 3-seat games share scale,
    # then add seed-level milestone coverage bonuses.
    for k in ("tw_iso", "gw", "bernal", "colonists", "rocket", "factories", "vp"):
        parts[k] /= n_seats

    if has_tw_iso:
        parts["tw_iso"] += w["tw_iso_seed_bonus"]
    if has_dirt_lab:
        parts["bernal"] += w["dirt_lab_seed_bonus"]
    if has_col_promo:
        parts["colonists"] += w["col_promo_seed_bonus"]
    parts["factories"] += seed_data.get("elevators", 0) * w["elevator_seed"]

    penalize_trunc = seed_data.get("truncated", False) and (not ignore_trunc or bool(seed_data.get("error")))
    parts["safety"] += (
        seed_data.get("refusals", 0) * w["refusal_penalty"]
        + seed_data.get("hardViol", 0) * w["hard_viol_penalty"]
        + (w["truncated_penalty"] if penalize_trunc else 0.0)
    )
    return sum(parts.values()), parts


class EvalCache:
    """Thread-safe persistent JSONL cache keyed by (params_hash, bot, cycles, seats, until_year, seed)."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self.lock = threading.Lock()
        self.data: dict[str, dict[str, Any]] = {}
        if path.exists():
            for line in path.read_text(encoding="utf-8").splitlines():
                if not line.strip():
                    continue
                rec = json.loads(line)
                self.data[rec["cache_key"]] = rec["result"]

    @staticmethod
    def make_key(p_hash: str, bot: str, cycles: int, seats: int, until_year: int | None, seed: int) -> str:
        return f"{p_hash}:{bot}:c{cycles}:s{seats}:y{until_year or 'full'}:seed{seed}"

    def get(self, key: str) -> dict[str, Any] | None:
        with self.lock:
            return self.data.get(key)

    def put(self, key: str, result: dict[str, Any]) -> None:
        with self.lock:
            self.data[key] = result
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8") as f:
                f.write(json.dumps({"cache_key": key, "result": result}, separators=(",", ":")) + "\n")


@dataclasses.dataclass
class EvalResult:
    p_hash: str
    params: dict[str, Any]
    seeds: list[int]
    seed_results: dict[int, dict[str, Any]]
    score: float
    breakdown: dict[str, float]
    wall_sec: float
    cached_hits: int
    label: str = ""

    def summary_stats(self) -> dict[str, Any]:
        n = max(1, len(self.seeds))
        tw_seeds = sum(1 for s in self.seed_results.values() if s.get("sumOpTwIso", 0) > 0)
        dl_seeds = sum(1 for s in self.seed_results.values() if s.get("sumDirtLab", 0) > 0)
        gw_op = sum(sum(seat.get("opGw", 0) for seat in s.get("seats", [])) for s in self.seed_results.values())
        col_p = sum(s.get("sumColPromo", 0) for s in self.seed_results.values())
        free_c = sum(s.get("sumFreeColActs", 0) for s in self.seed_results.values())
        ref = sum(s.get("refusals", 0) for s in self.seed_results.values())
        hard = sum(s.get("hardViol", 0) for s in self.seed_results.values())
        trunc = sum(1 for s in self.seed_results.values() if s.get("truncated", False))
        all_seats = [seat for s in self.seed_results.values() for seat in s.get("seats", [])]
        mean_vp = sum(seat.get("vp", 0) for seat in all_seats) / max(1, len(all_seats))
        mean_fact = sum(seat.get("factories", 0) for seat in all_seats) / max(1, len(all_seats))
        return {
            "seeds": n,
            "tw_seeds": tw_seeds,
            "dl_seeds": dl_seeds,
            "gw_op": gw_op,
            "col_promo": col_p,
            "free_col": free_c,
            "mean_vp": round(mean_vp, 2),
            "mean_fact": round(mean_fact, 2),
            "refusals": ref,
            "hard_viol": hard,
            "truncated": trunc,
        }


class WeightTuner:
    def __init__(
        self,
        bridge: JavaBridge,
        space: dict[str, ParamRange],
        weights: dict[str, float],
        out_dir: Path,
        args: argparse.Namespace,
    ) -> None:
        self.bridge = bridge
        self.space = space
        self.weights = weights
        self.out_dir = out_dir.resolve()
        self.out_dir.mkdir(parents=True, exist_ok=True)
        self.args = args
        self.cache = EvalCache(self.out_dir / "cache.jsonl")
        self.history_path = self.out_dir / "history.jsonl"
        self.best_path = self.out_dir / "best_params.json"
        self.leaderboard_path = self.out_dir / "leaderboard.md"
        self.state_path = self.out_dir / "state.json"
        self.start_time = time.monotonic()
        self.deadline = self.start_time + args.hours * 3600.0 if args.hours > 0 else float("inf")
        self.leaderboard: list[EvalResult] = []
        self.rng = random.Random(args.rng_seed)
        self.phase = 1
        self.used_seeds: set[int] = set()

    def time_left(self) -> float:
        return self.deadline - time.monotonic()

    def should_stop(self) -> bool:
        return STOP_REQUESTED or self.time_left() <= 0

    def evaluate(
        self,
        params: dict[str, Any],
        seeds: list[int],
        label: str = "",
        record_history: bool = True,
    ) -> EvalResult:
        p_hash = params_hash(params)
        t0 = time.monotonic()
        seed_results: dict[int, dict[str, Any]] = {}
        to_run: list[int] = []
        hits = 0

        for s in seeds:
            ck = self.cache.make_key(p_hash, self.args.bot, self.args.cycles, self.args.seats, self.args.until_year, s)
            cached = self.cache.get(ck)
            if cached is not None:
                seed_results[s] = cached
                hits += 1
            else:
                to_run.append(s)

        if to_run:
            param_file = self.out_dir / "tmp" / f"cand-{p_hash}.json"
            param_file.parent.mkdir(parents=True, exist_ok=True)
            param_file.write_text(json.dumps(params, indent=2), encoding="utf-8")
            workers = min(self.args.parallel, len(to_run))
            with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
                fut_map = {
                    ex.submit(
                        self.bridge.run_seed,
                        param_file,
                        s,
                        self.args.cycles,
                        self.args.seats,
                        self.args.time_limit,
                        self.args.until_year,
                    ): s
                    for s in to_run
                }
                for fut in concurrent.futures.as_completed(fut_map):
                    s = fut_map[fut]
                    res = fut.result()
                    seed_results[s] = res
                    ck = self.cache.make_key(p_hash, self.args.bot, self.args.cycles, self.args.seats, self.args.until_year, s)
                    # Do not cache transient subprocess timeouts/errors so restarts can retry them.
                    if not res.get("error"):
                        self.cache.put(ck, res)

        total_score = 0.0
        agg_parts: dict[str, float] = {}
        ignore_trunc = self.args.until_year is not None
        for s in seeds:
            sc, pts = score_seed(seed_results[s], self.weights, ignore_trunc=ignore_trunc)
            total_score += sc
            for k, v in pts.items():
                agg_parts[k] = agg_parts.get(k, 0.0) + v
        n = max(1, len(seeds))
        mean_score = total_score / n
        agg_parts = {k: round(v / n, 3) for k, v in agg_parts.items()}
        wall = time.monotonic() - t0

        ev = EvalResult(
            p_hash=p_hash,
            params=params,
            seeds=list(seeds),
            seed_results=seed_results,
            score=round(mean_score, 4),
            breakdown=agg_parts,
            wall_sec=round(wall, 1),
            cached_hits=hits,
            label=label,
        )
        if record_history:
            self._append_history(ev)
            self.leaderboard.append(ev)
            self.leaderboard.sort(key=lambda x: x.score, reverse=True)
        self._print_eval_line(ev)
        return ev

    def evaluate_batch(
        self,
        items: list[tuple[str, dict[str, Any]]],
        seeds: list[int],
        record_history: bool = True,
    ) -> list[EvalResult]:
        """Evaluate multiple (label, params) candidates across `seeds` sharing one parallel JVM pool."""
        t0 = time.monotonic()
        hashes: list[str] = [params_hash(p) for _, p in items]
        seed_maps: list[dict[int, dict[str, Any]]] = [{} for _ in items]
        hits_per_item: list[int] = [0 for _ in items]
        jobs: list[tuple[int, int, Path, str]] = []  # (item_idx, seed, param_file, cache_key)
        queued_keys: dict[str, list[tuple[int, int]]] = {}

        for idx, (_lbl, params) in enumerate(items):
            p_hash = hashes[idx]
            param_file = self.out_dir / "tmp" / f"cand-{p_hash}.json"
            wrote = False
            for s in seeds:
                ck = self.cache.make_key(p_hash, self.args.bot, self.args.cycles, self.args.seats, self.args.until_year, s)
                cached = self.cache.get(ck)
                if cached is not None:
                    seed_maps[idx][s] = cached
                    hits_per_item[idx] += 1
                elif ck in queued_keys:
                    queued_keys[ck].append((idx, s))
                else:
                    if not wrote:
                        param_file.parent.mkdir(parents=True, exist_ok=True)
                        param_file.write_text(json.dumps(params, indent=2), encoding="utf-8")
                        wrote = True
                    queued_keys[ck] = [(idx, s)]
                    jobs.append((idx, s, param_file, ck))

        if jobs:
            workers = min(self.args.parallel, len(jobs))
            with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
                fut_map = {
                    ex.submit(
                        self.bridge.run_seed,
                        pf,
                        s,
                        self.args.cycles,
                        self.args.seats,
                        self.args.time_limit,
                        self.args.until_year,
                    ): ck
                    for (_idx, s, pf, ck) in jobs
                }
                for fut in concurrent.futures.as_completed(fut_map):
                    ck = fut_map[fut]
                    res = fut.result()
                    if not res.get("error"):
                        self.cache.put(ck, res)
                    for i_idx, s_val in queued_keys[ck]:
                        seed_maps[i_idx][s_val] = res

        wall = time.monotonic() - t0
        ignore_trunc = self.args.until_year is not None
        out: list[EvalResult] = []
        for idx, (lbl, params) in enumerate(items):
            total_score = 0.0
            agg_parts: dict[str, float] = {}
            for s in seeds:
                sc, pts = score_seed(seed_maps[idx][s], self.weights, ignore_trunc=ignore_trunc)
                total_score += sc
                for k, v in pts.items():
                    agg_parts[k] = agg_parts.get(k, 0.0) + v
            n = max(1, len(seeds))
            ev = EvalResult(
                p_hash=hashes[idx],
                params=params,
                seeds=list(seeds),
                seed_results=seed_maps[idx],
                score=round(total_score / n, 4),
                breakdown={k: round(v / n, 3) for k, v in agg_parts.items()},
                wall_sec=round(wall, 1),
                cached_hits=hits_per_item[idx],
                label=lbl,
            )
            if record_history:
                self._append_history(ev)
                self.leaderboard.append(ev)
                self.leaderboard.sort(key=lambda x: x.score, reverse=True)
            self._print_eval_line(ev)
            out.append(ev)
        return out

    def evaluate_two_stage(
        self,
        params: dict[str, Any],
        screen_seeds: list[int],
        full_seeds: list[int],
        incumbent_screen_score: float,
        label: str = "",
    ) -> EvalResult:
        """Fast-reject on screen_seeds; confirm on full_seeds if within margin."""
        if not screen_seeds or set(screen_seeds) == set(full_seeds):
            return self.evaluate(params, full_seeds, label=label)
        ev_screen = self.evaluate(params, screen_seeds, label=f"{label}[screen]", record_history=False)
        if ev_screen.score < incumbent_screen_score - self.args.screen_margin:
            self._append_history(ev_screen)
            return ev_screen
        return self.evaluate(params, full_seeds, label=f"{label}[confirm]")

    def _append_history(self, ev: EvalResult) -> None:
        rec = {
            "ts": time.strftime("%Y-%m-%dT%H:%M:%S"),
            "label": ev.label,
            "hash": ev.p_hash,
            "seeds": ev.seeds,
            "score": ev.score,
            "breakdown": ev.breakdown,
            "stats": ev.summary_stats(),
            "wall_sec": ev.wall_sec,
            "cached_hits": ev.cached_hits,
        }
        with self.history_path.open("a", encoding="utf-8") as f:
            f.write(json.dumps(rec, separators=(",", ":")) + "\n")

    def _print_eval_line(self, ev: EvalResult) -> None:
        st = ev.summary_stats()
        print(
            f"  [{ev.label or ev.p_hash}] J={ev.score:7.2f} | "
            f"TW+iso={st['tw_seeds']}/{st['seeds']} GW={st['gw_op']} DirtLab={st['dl_seeds']}/{st['seeds']} "
            f"ColP={st['col_promo']} Free={st['free_col']} VP={st['mean_vp']:.1f} Fact={st['mean_fact']:.1f} | "
            f"ref={st['refusals']} hard={st['hard_viol']} trunc={st['truncated']} | "
            f"{ev.wall_sec:.1f}s (cache {ev.cached_hits}/{len(ev.seeds)})",
            flush=True,
        )

    def print_detailed_table(self, ev: EvalResult) -> None:
        print(f"\n=== Szczegółowa tabelka [{ev.label or ev.p_hash}] (J={ev.score:.2f}) ===")
        print(
            f"{'Seed':>4} {'Czas':>6} {'Gracz':<20} {'VP':>3} {'Aq':>3} "
            f"{'TW(i)':>5} {'GW(s)':>5} {'Home':>4} {'Dirt(L,H)':>9} {'Col(p)':>6} "
            f"{'Kol':>3} {'Free':>4} {'Rkt(B/P/D/N)':>12} {'Fact[typy]':<14} {'ET':>3} {'Pr':>2} {'Fr':>2} {'R/H':>4}"
        )
        for s in ev.seeds:
            sr = ev.seed_results[s]
            mins = sr.get("ms", 0) / 60000.0
            for seat in sr.get("seats", []):
                rkt = f"{seat['rocketBlk']}/{seat['rocketPurp']}/{seat['rocketDry']}/{seat['rocketBestNet']}"
                fact = f"{seat['factories']}[{seat['specs']}]"
                dirt = f"{seat['dirtB']}({seat['dirtLab']},{seat['dirtHyd']})"
                print(
                    f"{s:>4} {mins:>5.1f}m P{seat['seat']} {seat['name'][:17]:<17} "
                    f"{seat['vp']:>3} {seat['aquas']:>3} "
                    f"{seat['opTw']}({seat['opTwIso']}) {seat['opGw']}({seat['gwInSpace']}) "
                    f"{seat['homeB']:>4} {dirt:>9} {seat['colCount']}({seat['colPromo']})   "
                    f"{seat['colonies']:>3} {seat['freeColActs']:>4} {rkt:>12} {fact:<14} "
                    f"{seat['etCnt']:>3} {seat['promoCnt']:>2} {seat['freighters']:>2} "
                    f"{sr['refusals']}/{sr['hardViol']}"
                )
        print(f"Składniki J: {ev.breakdown}\n", flush=True)

    def update_best(self, ev: EvalResult, base_params: dict[str, Any]) -> None:
        if ev not in self.leaderboard:
            self.leaderboard.append(ev)
            self.leaderboard.sort(key=lambda x: x.score, reverse=True)
        self.best_path.write_text(json.dumps(ev.params, indent=2), encoding="utf-8")
        self._write_leaderboard(base_params)
        print(f"  >>> NEW BEST! J={ev.score:.2f} saved to {self.best_path}", flush=True)
        diffs = format_diff(base_params, ev.params, list(self.space.keys()))
        for line in diffs[:15]:
            print(f"      {line}", flush=True)
        if len(diffs) > 15:
            print(f"      ... (+{len(diffs) - 15} more changed keys)", flush=True)

    def _write_leaderboard(self, base_params: dict[str, Any]) -> None:
        lines = [
            f"# Weight Tuning Leaderboard ({self.args.bot}, objective={self.args.objective})",
            "",
            "| Rank | Label | Hash | J | TW+iso | GW | DirtLab | ColPromo | Free | Mean VP | Mean Fact | Ref/Hard/Trunc | Seeds |",
            "|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|",
        ]
        seen: set[str] = set()
        rank = 0
        for ev in self.leaderboard:
            if ev.p_hash in seen:
                continue
            seen.add(ev.p_hash)
            rank += 1
            st = ev.summary_stats()
            lines.append(
                f"| {rank} | `{ev.label}` | `{ev.p_hash}` | **{ev.score:.2f}** | "
                f"{st['tw_seeds']}/{st['seeds']} | {st['gw_op']} | {st['dl_seeds']}/{st['seeds']} | "
                f"{st['col_promo']} | {st['free_col']} | {st['mean_vp']:.1f} | {st['mean_fact']:.1f} | "
                f"{st['refusals']}/{st['hard_viol']}/{st['truncated']} | `{','.join(map(str, ev.seeds))}` |"
            )
            if rank >= 25:
                break
        if self.leaderboard:
            lines.extend(["", "## Best Parameter Diff vs Baseline", "```text"])
            lines.extend(format_diff(base_params, self.leaderboard[0].params, list(self.space.keys())))
            lines.append("```")
        self.leaderboard_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    def mutate_single(self, base: dict[str, Any], key: str, delta_u: float) -> dict[str, Any]:
        r = self.space[key]
        u = r.encode(get_nested(base, key))
        new_val = r.decode(u + delta_u)
        cand = copy.deepcopy(base)
        set_nested(cand, key, new_val, is_int=(r.scale == "int"))
        return self.bridge.normalize(cand)

    def mutate_es(self, parent: dict[str, Any], keys: list[str], sigma: float, mutate_prob: float) -> dict[str, Any]:
        cand = copy.deepcopy(parent)
        chosen = [k for k in keys if self.rng.random() < mutate_prob]
        if not chosen:
            chosen = [self.rng.choice(keys)]
        for k in chosen:
            r = self.space[k]
            u = r.encode(get_nested(parent, k))
            step = self.rng.gauss(0.0, sigma)
            new_val = r.decode(u + step)
            set_nested(cand, k, new_val, is_int=(r.scale == "int"))
        return self.bridge.normalize(cand)

    def run_screen(
        self,
        base_params: dict[str, Any],
        keys: list[str],
        seeds: list[int],
        step: float,
    ) -> tuple[EvalResult, list[str]]:
        print(f"\n=== PHASE: SCREEN ({len(keys)} keys, step=+/-{step:.2f}, seeds={seeds}) ===", flush=True)
        best = self.evaluate(base_params, seeds, label="baseline")
        self.update_best(best, base_params)
        base_score = best.score
        rows: list[tuple[str, float, float, float, float]] = []

        for idx, k in enumerate(keys, 1):
            if self.should_stop():
                print("[screen] Stopping early (budget/signal reached).", flush=True)
                break
            c_plus = self.mutate_single(base_params, k, +step)
            c_minus = self.mutate_single(base_params, k, -step)
            ev_p = self.evaluate(c_plus, seeds, label=f"scr-{idx}/{len(keys)}:{k}+") if params_hash(c_plus) != best.p_hash else best
            if self.should_stop():
                break
            ev_m = self.evaluate(c_minus, seeds, label=f"scr-{idx}/{len(keys)}:{k}-") if params_hash(c_minus) != best.p_hash else best
            impact = max(abs(ev_p.score - base_score), abs(ev_m.score - base_score))
            gain = max(ev_p.score, ev_m.score) - base_score
            rows.append((k, ev_p.score, ev_m.score, impact, gain))
            for ev in (ev_p, ev_m):
                if ev.score > best.score:
                    best = ev
                    self.update_best(best, base_params)

        rows.sort(key=lambda r: (r[4], r[3]), reverse=True)
        screen_csv = self.out_dir / "screen.csv"
        with screen_csv.open("w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["key", "score_plus", "score_minus", "max_abs_delta", "best_gain"])
            for row in rows:
                w.writerow([row[0], f"{row[1]:.4f}", f"{row[2]:.4f}", f"{row[3]:.4f}", f"{row[4]:.4f}"])
        print(f"[screen] Saved sensitivity ranking to {screen_csv}", flush=True)
        ranked_keys = [r[0] for r in rows] if rows else list(keys)
        return best, ranked_keys

    def run_ascent(
        self,
        start_ev: EvalResult,
        base_params: dict[str, Any],
        keys: list[str],
        screen_seeds: list[int],
        full_seeds: list[int],
        passes: int,
        init_step: float,
    ) -> EvalResult:
        print(f"\n=== PHASE: COORDINATE ASCENT ({len(keys)} keys, passes={passes}, seeds={full_seeds}) ===", flush=True)
        best = start_ev
        if set(best.seeds) != set(full_seeds):
            best = self.evaluate(best.params, full_seeds, label="ascent-start")
            self.update_best(best, base_params)

        step = init_step
        for p_idx in range(1, passes + 1):
            improved_in_pass = False
            print(f"\n--- Ascent pass {p_idx}/{passes} (step={step:.3f}) ---", flush=True)
            for k in keys:
                if self.should_stop():
                    return best
                inc_screen = self._sub_score(best, screen_seeds)
                best_dir: EvalResult | None = None
                for sign, tag in ((+step, "+"), (-step, "-")):
                    cand = self.mutate_single(best.params, k, sign)
                    if params_hash(cand) == best.p_hash:
                        continue
                    ev = self.evaluate_two_stage(
                        cand, screen_seeds, full_seeds, inc_screen, label=f"asc-p{p_idx}:{k}{tag}"
                    )
                    if set(ev.seeds) == set(full_seeds) and ev.score > best.score:
                        if best_dir is None or ev.score > best_dir.score:
                            best_dir = ev
                if best_dir is not None:
                    best = best_dir
                    improved_in_pass = True
                    self.update_best(best, base_params)
            if not improved_in_pass:
                step *= 0.5
                print(f"[ascent] No improvement in pass {p_idx}; halving step -> {step:.3f}", flush=True)
                if step < 0.025:
                    break
        return best

    def run_es(
        self,
        start_ev: EvalResult,
        base_params: dict[str, Any],
        keys: list[str],
        screen_seeds: list[int],
        full_seeds: list[int],
        lam: int,
        sigma: float,
        max_gen: int,
        stall_limit: int,
        mutate_prob: float,
    ) -> EvalResult:
        print(
            f"\n=== PHASE: (1+{lam})-ES ({len(keys)} keys, sigma={sigma:.3f}, mutate_prob={mutate_prob:.2f}, "
            f"screen={screen_seeds}, full={full_seeds}) ===",
            flush=True,
        )
        best = start_ev
        if set(best.seeds) != set(full_seeds):
            best = self.evaluate(best.params, full_seeds, label="es-start")
            self.update_best(best, base_params)

        stalled = 0
        recent_successes: list[int] = []
        reseed_sec = self.args.reseed_hours * 3600.0 if self.args.reseed_hours > 0 else 0.0
        phase_start = time.monotonic()

        for gen in range(1, max_gen + 1):
            if self.should_stop():
                print("[es] Stopping (budget/signal reached).", flush=True)
                break
            if reseed_sec and (time.monotonic() - phase_start >= reseed_sec or stalled >= stall_limit):
                full_seeds, screen_seeds = self.new_seed_phase(full_seeds, len(screen_seeds), base_params)
                best = self.evaluate(best.params, full_seeds, label=f"es-reseed{self.phase}")
                self.update_best(best, base_params)
                phase_start = time.monotonic()
                stalled = 0
                if self.should_stop():
                    break
            print(f"\n--- ES Gen {gen}/{max_gen} | best J={best.score:.2f} | sigma={sigma:.3f} | left={self.time_left()/60:.1f}m ---", flush=True)
            inc_screen = self._sub_score(best, screen_seeds)
            gen_best: EvalResult | None = None
            successes = 0
            tried = 0

            offspring: list[tuple[str, dict[str, Any]]] = []
            seen_hashes = {best.p_hash}
            for child_idx in range(1, lam + 1):
                cand = self.mutate_es(best.params, keys, sigma, mutate_prob)
                h = params_hash(cand)
                if h in seen_hashes:
                    continue
                seen_hashes.add(h)
                offspring.append((f"es-g{gen}-c{child_idx}", cand))

            tried = len(offspring)
            if offspring:
                two_stage = bool(screen_seeds) and set(screen_seeds) != set(full_seeds)
                if two_stage:
                    screen_evs = self.evaluate_batch(
                        [(f"{lbl}[screen]", p) for lbl, p in offspring],
                        screen_seeds,
                        record_history=False,
                    )
                    to_confirm: list[tuple[str, dict[str, Any]]] = []
                    for (lbl, p), sev in zip(offspring, screen_evs):
                        if sev.score >= inc_screen - self.args.screen_margin:
                            to_confirm.append((f"{lbl}[confirm]", p))
                        else:
                            self._append_history(sev)
                    confirm_evs = (
                        self.evaluate_batch(to_confirm, full_seeds, record_history=True)
                        if to_confirm and not self.should_stop()
                        else []
                    )
                    evals = confirm_evs
                else:
                    evals = self.evaluate_batch(offspring, full_seeds, record_history=True)

                for ev in evals:
                    if set(ev.seeds) == set(full_seeds) and ev.score > best.score:
                        successes += 1
                        if gen_best is None or ev.score > gen_best.score:
                            gen_best = ev

            if tried > 0:
                recent_successes.append(1 if successes > 0 else 0)
                if len(recent_successes) > 5:
                    recent_successes.pop(0)
                rate = sum(recent_successes) / len(recent_successes)
                # Rechenberg 1/5th success rule
                if rate > 0.25:
                    sigma = min(0.45, sigma * 1.18)
                elif rate < 0.15 and len(recent_successes) >= 3:
                    sigma = max(0.03, sigma * 0.85)

            if gen_best is not None:
                best = gen_best
                stalled = 0
                self.update_best(best, base_params)
            else:
                stalled += 1
                print(f"[es] Gen {gen}: no improvement (stall {stalled}/{stall_limit})", flush=True)
                if stalled >= stall_limit and reseed_sec:
                    print("[es] Stall limit: new seeds early instead of stopping.", flush=True)
                elif stalled >= stall_limit:
                    print("[es] Early stop due to stall limit.", flush=True)
                    break

            self._save_state({"gen": gen, "phase": self.phase, "seeds": full_seeds, "screen_seeds": screen_seeds, "sigma": sigma,
                              "stalled": stalled, "best_hash": best.p_hash, "best_score": best.score})
        return best

    def log_seeds(self, full_seeds: list[int], screen_seeds: list[int]) -> None:
        with (self.out_dir / "SEEDS.txt").open("a", encoding="utf-8") as f:
            f.write(f"{time.strftime('%Y-%m-%d %H:%M')} phase {self.phase}: seeds={','.join(map(str, full_seeds))} "
                    f"screen={','.join(map(str, screen_seeds))}\n")

    def new_seed_phase(self, old: list[int], n_screen: int, base_params: dict[str, Any]) -> tuple[list[int], list[int]]:
        """Archives this phase's leaderboard and draws fresh random seeds; scores of different seed sets are not compared."""
        if self.leaderboard_path.exists():
            self.leaderboard_path.replace(self.out_dir / f"leaderboard-phase{self.phase}.md")
        self.leaderboard = []
        self.used_seeds.update(old)
        self.phase += 1
        full = random_seeds(len(old), self.used_seeds)
        screen = full[:n_screen]
        self.log_seeds(full, screen)
        print(f"\n=== NEW SEED PHASE {self.phase}: seeds={full} screen={screen} (the incumbent is re-evaluated) ===", flush=True)
        return full, screen

    def _sub_score(self, ev: EvalResult, seeds: list[int]) -> float:
        ignore_trunc = self.args.until_year is not None
        vals = [score_seed(ev.seed_results[s], self.weights, ignore_trunc=ignore_trunc)[0] for s in seeds if s in ev.seed_results]
        return sum(vals) / len(vals) if vals else ev.score

    def _save_state(self, payload: dict[str, Any]) -> None:
        self.state_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")


def format_diff(old: dict[str, Any], new: dict[str, Any], keys: list[str]) -> list[str]:
    out: list[str] = []
    for k in keys:
        try:
            a = get_nested(old, k)
            b = get_nested(new, k)
        except KeyError:
            continue
        if abs(a - b) > 1e-9:
            out.append(f"{k}: {a:.6g} -> {b:.6g}")
    return out or ["(no parameter differs from baseline)"]


def random_seeds(n: int, avoid: set[int] | None = None) -> list[int]:
    """n fresh random game seeds (never the old fixed 7,13,23,41 or any seed in avoid)."""
    sysrng = random.SystemRandom()
    taken = set(avoid or ()) | {7, 13, 23, 41}
    out: list[int] = []
    while len(out) < n:
        s = sysrng.randint(10000, 99999)
        if s not in taken:
            taken.add(s)
            out.append(s)
    return out


def parse_seeds(csv_str: str) -> list[int]:
    """Comma-separated seeds, or 'random:N' for N fresh random seeds."""
    csv_str = csv_str.strip()
    if csv_str.startswith("random:"):
        return random_seeds(int(csv_str.split(":", 1)[1]))
    return [int(x.strip()) for x in csv_str.split(",") if x.strip()]


def select_keys(args: argparse.Namespace, space: dict[str, ParamRange], out_dir: Path) -> list[str]:
    if args.keys:
        if args.keys.startswith("top:"):
            top_n = int(args.keys.split(":", 1)[1])
            screen_csv = out_dir / "screen.csv"
            if screen_csv.exists():
                with screen_csv.open(encoding="utf-8") as f:
                    rows = list(csv.DictReader(f))
                return [r["key"] for r in rows[:top_n] if r["key"] in space]
        return [k.strip() for k in args.keys.split(",") if k.strip() in space]
    if args.preset == "dev":
        return [k for k in DEV_PRESET_KEYS if k in space]
    if args.preset == "priorities":
        return [k for k in space if k.endswith(".priority") or k.endswith("Priority")]
    return list(space.keys())


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        description="Zero-LLM parallel weight tuner for HF4A bots (HybridBot / GoalBot).",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    p.add_argument("--method", choices=["eval", "screen", "ascent", "es", "full"], default="es")
    p.add_argument("--bot", choices=["hybrid", "goal"], default="hybrid")
    p.add_argument("--objective", choices=["dev", "balanced", "vp"], default="dev")
    p.add_argument("--weights-json", type=Path, default=None, help="Optional JSON overriding objective weights.")
    p.add_argument("--preset", choices=["dev", "priorities", "all"], default="dev")
    p.add_argument("--keys", type=str, default=None, help="Comma-separated keys or 'top:N' from screen.csv.")
    p.add_argument("--top", type=int, default=12, help="Top-K keys kept after screen in --method full.")
    p.add_argument("--base-params", type=Path, default=None, help="Starting BotParams JSON (else bot defaults or resume best_params.json).")
    p.add_argument("--resume", action="store_true", help="Resume starting from <out-dir>/best_params.json if present.")
    p.add_argument("--out-dir", type=Path, default=SERVER_DIR / "tuning-hybrid")
    p.add_argument("--seeds", type=str, default="random:8", help="Full evaluation seeds: comma-separated, or random:N (default 8 fresh random seeds).")
    p.add_argument("--screen-seeds", type=str, default="", help="Fast-reject seeds before full evaluation: comma-separated, or a count N = the first N full seeds (default: half).")
    p.add_argument("--reseed-hours", type=float, default=0.0, help="ES: draw fresh random seeds every H hours (and on a stall instead of stopping); 0 = never.")
    p.add_argument("--screen-margin", type=float, default=8.0, help="Allowed J drop on screen-seeds before skipping full confirmation.")
    p.add_argument("--cycles", type=int, default=7, help="Game cycles (7 = full standard game).")
    p.add_argument("--seats", type=int, choices=[2, 3], default=3)
    p.add_argument("--until-year", type=int, default=None, help="Optional year cap for fast smoke tests.")
    p.add_argument("--parallel", type=int, default=4, help="Parallel JVM workers.")
    p.add_argument("--xmx", type=str, default="3g", help="JVM heap per worker.")
    p.add_argument("--time-limit", type=int, default=3600, help="Per-game wall-clock limit in seconds.")
    p.add_argument("--hours", type=float, default=6.0, help="Total wall-clock budget in hours (0 = unlimited).")
    p.add_argument("--step", type=float, default=0.18, help="Step size in [0,1] encoded space for screen/ascent.")
    p.add_argument("--passes", type=int, default=2, help="Max passes for coordinate ascent.")
    p.add_argument("--lambda", dest="lam", type=int, default=4, help="Offspring per generation in (1+lambda)-ES.")
    p.add_argument("--sigma", type=float, default=0.16, help="Initial mutation sigma in [0,1] encoded space for ES.")
    p.add_argument("--mutate-prob", type=float, default=0.25, help="Per-key mutation probability in ES offspring.")
    p.add_argument("--max-gen", type=int, default=40, help="Max ES generations.")
    p.add_argument("--stall", type=int, default=6, help="Stop ES after N generations without improvement.")
    p.add_argument("--rng-seed", type=int, default=42)
    p.add_argument("--no-history", action="store_true", help="Do not keep each game's events and stats.json under <out-dir>/games/<hash>/seed-<seed>.")
    p.add_argument("--skip-compile", action="store_true", help="Skip mvn test-compile.")
    p.add_argument("--dry-run", action="store_true", help="Print plan, search space, and exit without running games.")
    p.add_argument("--diff", type=Path, default=None, help="Compare a params JSON file against baseline defaults and exit.")
    return p


def main() -> int:
    signal.signal(signal.SIGINT, _handle_signal)
    signal.signal(signal.SIGTERM, _handle_signal)

    args = build_parser().parse_args()
    bridge = JavaBridge(args.bot, args.xmx, skip_compile=args.skip_compile)
    default_params = bridge.dump_defaults()
    space = load_param_space(default_params)

    if args.diff is not None:
        other = json.loads(args.diff.read_text(encoding="utf-8"))
        for line in format_diff(default_params, other, list(space.keys())):
            print(line)
        return 0

    if args.base_params is not None:
        base_params = bridge.normalize(json.loads(args.base_params.read_text(encoding="utf-8")))
    elif args.resume and (args.out_dir / "best_params.json").exists():
        print(f"[resume] Loading starting point from {args.out_dir / 'best_params.json'}", flush=True)
        base_params = bridge.normalize(json.loads((args.out_dir / "best_params.json").read_text(encoding="utf-8")))
    else:
        base_params = default_params

    keys = select_keys(args, space, args.out_dir)
    if not keys:
        print("Error: no tunable keys selected.", file=sys.stderr)
        return 2

    full_seeds = parse_seeds(args.seeds)
    ss = args.screen_seeds.strip()
    if ss.isdigit():
        screen_seeds = full_seeds[: int(ss)]
    elif ss:
        screen_seeds = parse_seeds(ss)
    else:
        screen_seeds = full_seeds[: max(1, len(full_seeds) // 2)]

    weights = dict(OBJECTIVE_PRESETS[args.objective])
    if args.weights_json is not None:
        weights.update(json.loads(args.weights_json.read_text(encoding="utf-8")))

    print(
        f"=== HF4A Zero-LLM Weight Tuner ===\n"
        f"  bot={args.bot} | method={args.method} | objective={args.objective} | cycles={args.cycles} | seats={args.seats}\n"
        f"  seeds={full_seeds} | screen_seeds={screen_seeds} | parallel={args.parallel} (-Xmx{args.xmx}) | budget={args.hours}h\n"
        f"  tunable keys ({len(keys)}): {', '.join(keys[:8])}{' ...' if len(keys) > 8 else ''}\n"
        f"  out_dir={args.out_dir}",
        flush=True,
    )

    if args.dry_run:
        print("\n[dry-run] Selected search ranges:")
        for k in keys:
            r = space[k]
            cur = get_nested(base_params, k)
            print(f"  {k:<38} cur={cur:<10.4g} range=[{r.low:.4g}, {r.high:.4g}] ({r.scale})")
        return 0

    tuner = WeightTuner(bridge, space, weights, args.out_dir, args)
    if not args.no_history:
        bridge.history_root = tuner.out_dir / "games"
    tuner.log_seeds(full_seeds, screen_seeds)

    if args.method == "eval":
        ev = tuner.evaluate(base_params, full_seeds, label="eval")
        tuner.print_detailed_table(ev)
        return 0

    if args.method == "screen":
        best, _ = tuner.run_screen(base_params, keys, screen_seeds, args.step)
        tuner.print_detailed_table(best)
        return 0

    if args.method == "ascent":
        start = tuner.evaluate(base_params, full_seeds, label="baseline")
        tuner.update_best(start, base_params)
        best = tuner.run_ascent(start, base_params, keys, screen_seeds, full_seeds, args.passes, args.step)
        tuner.print_detailed_table(best)
        return 0

    if args.method == "es":
        start = tuner.evaluate(base_params, full_seeds, label="baseline")
        tuner.update_best(start, base_params)
        best = tuner.run_es(
            start,
            base_params,
            keys,
            screen_seeds,
            full_seeds,
            args.lam,
            args.sigma,
            args.max_gen,
            args.stall,
            args.mutate_prob,
        )
        tuner.print_detailed_table(best)
        return 0

    # full pipeline: screen -> ascent -> es
    best, ranked = tuner.run_screen(base_params, keys, screen_seeds, args.step)
    top_keys = ranked[: args.top]
    if not tuner.should_stop():
        best = tuner.run_ascent(best, base_params, top_keys, screen_seeds, full_seeds, args.passes, args.step)
    if not tuner.should_stop():
        best = tuner.run_es(
            best,
            base_params,
            top_keys,
            screen_seeds,
            full_seeds,
            args.lam,
            args.sigma,
            args.max_gen,
            args.stall,
            args.mutate_prob,
        )
    tuner.print_detailed_table(best)
    return 0


if __name__ == "__main__":
    sys.exit(main())
