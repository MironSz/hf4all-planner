---
name: hf4a-planner
description: Using the HF4A route planner (http://localhost:8080, POST /api/traverse) from a hf4all-game position - building the request from the game state, reading routes, the known planner/game mismatches, and keeping a planned route in a route memory file so it is re-used Turn after Turn and re-planned only when something invalidates it. Load before planning any flight, and at the start of every Turn on which a stored route is active.
---

# The route planner - plan once, fly many Turns

The planner (`POST http://localhost:8080/api/traverse`) searches multi-Turn routes for a Rocket: Burns, Pivots,
lander burns, flybys, belts, hazards, synodic windows, afterburn and jettison. Full reference: the planner guide named
in your briefing (`knowledge/planner-guide.md`; request §2-3, response §4-5, Site ids §10, helper `PT\tools\routes.py`).

## 1. Build the request from the game state
| Field | From the game |
|---|---|
| `startNodeId` | the craft's `node` (not a lander burn) |
| `dryMass` | `fuel.dry` of the stack |
| `fuelSteps` | `view.thrustOptions[i].fuelAvail`, or `fuel.wet - step(fuel.dry)` |
| `engines[]` (1-4) | one per usable `view.thrustOptions[i]` (`ok: true`): `baseThrust` = `base` + the wrench (thrust) parts of its chain (+1 if you **will** have a Powersat push) - **not** the weight class, not the solar zone (the planner adds those); `fuelConsumptionNum/Den` = `fuelCons` as a fraction; `solarPowered`; `bonusPivots` = `pivots`; `afterburnFuelCost` = `abSteps` if it can afterburn; `afterburnThrustGain` = 1 (GW: printed X). Keep the mapping engine -> thruster `idx`. |
| `startingYear` | `((state.cyclePos + 2) mod 12) + 1` (planner years 1-4 blue, 5-8 yellow, 9-12 red) |
| `allowFuelJettison` | `true` |

Sanity check: `baseThrust` + weight class (+ solar) must equal `view.thrustOptions[i].net`. **Never put the afterburn
into `baseThrust`** - give it with the afterburn fields; otherwise the burn limit in the plan is 1 too high (a player
got stuck one Space short).

Cost: one engine and the real fuel = under a second; two engines with lots of fuel = 20-75 s and megabytes. Ask only what
you need and **never paste the raw stream into your context** - summarise with `routes.py` (it reads stdin:
`curl ... | python PT\tools\routes.py map.json <turns> <siteId>...`).

## 2. Read the result
- Each leaf in `addedEndpoints[siteId]` is one Pareto route (turns / fuel left / hazards / worst belt roll).
- Split it into Turns (`turns` field); skip decorative nodes; a same-node pair with `turns+1` is a Turn boundary; with
  `afterburnedHere` / `jettisonedHere` it is the turn-start decision; otherwise a Pivot.
- **Truncation is silent**: if the chunk before `done` has `year < maxYear - 1`, the search hit its iteration cap -
  routes arriving later may be missing. Re-ask with fewer engines or less fuel.

## 3. Known planner/game mismatches - check these in the game before trusting the route
The game is the authority. Verify the risky step with the game's queries (`movement.plan`, then
`view.moveOptions` while moving) - they cost nothing. These come from `playtests/PLANNER-ROZJAZDY.md`; some are being
fixed in the planner, so check that file for the current status.
1. **A route through a Site.** In the game, entering a Site always ends the move. Fixed in the planner on 2026-10-27
   (commit 80b36d8); if a route still continues past a Site, cut the leg there.
2. **Powered landing at net = Size.** The game needs net thrust **greater than** the Size, in the weight class of that
   move (Transport -1, Tug -2). Recompute the landing move's net yourself (a ship at net 10 in Transport could not land
   on Mercury, Size 10).
3. **Free direction change mid-move.** A Hohmann turn is free only if you **stop** there and leave next Turn (loiter);
   mid-move it is a Pivot (2 Burns, or a Bonus Pivot / Bonus Burns).
4. **Solar Oberth bonus.** The game gives Bonus Burns = the thruster's **printed base thrust** (+afterburn gain), not
   base + supports. Recount the burns after 1486 with the printed base.
5. **Synodic windows** may differ (planner refused 1386-1382 in yellow, the game allowed it): ask the game.
6. **Solar beyond Jupiter**: the planner uses -4 for Saturn/Uranus/Neptune and never switches solar cards off; the game
   uses Uranus -5 and **solar cards are not Operational in the Neptune zone** (unless pushed).
7. **Not modelled**: Powersat push (fold +1 into `baseThrust`), factory-assist landing/liftoff, rocketplanes, elevators,
   Freighters, Mobile Factories, Bernals (approximate a Bernal as a dirt engine 3/3 with its own wrench parts, but check
   `movement.engines` for the Bernal stack), the starship, Operational status at the destination (Therms, solar), FINAO
   cost/availability, a **mandatory afterburn** (a thruster that needs the afterburn's Therm to work must afterburn every
   move - add its fuel to every leg yourself).

## 4. Route memory - do not re-plan every Turn
Store an accepted route in `PT\routes-seat<SEAT>.json` (one record per active route; keep finished ones with
`"status": "done"` for the post-game analysis):
```json
{"id": "R3", "craft": "rocket", "goal": "Ceres Factory + Submersible contract", "status": "active",
 "planned": {"year": 30, "version": 812},
 "request": {"...": "the exact /api/traverse body"},
 "assumes": {"cardUids": [101, 102, 107], "dryMass": 5, "fuelStepsAtStart": 19, "push": false,
             "engines": [{"thrusterIdx": 2, "net": 9}], "mandatoryAfterburn": false},
 "legs": [
   {"year": 31, "season": "blue", "from": "90", "thrusterIdx": 2, "afterburn": false, "jettison": 0,
    "steps": ["91", "95", "96", "7", "33"], "to": "87", "fuelAfter": 15, "hazards": [], "belts": ["95"], "flybys": ["33"]},
   {"year": 32, "season": "blue", "from": "87", "thrusterIdx": 2, "afterburn": false, "jettison": 0,
    "steps": ["122", "51", "49", "44", "105", "218", "357", "355", "356"], "to": "353", "fuelAfter": 7,
    "hazards": [], "belts": [], "flybys": ["44", "105"], "landing": {"site": "353", "size": 6, "needNet": 7}}],
 "nextLeg": 0}
```

**Each Turn with an active route:**
1. Read the craft from the state and compare with the record's expectation for `nextLeg`:
   - [ ] the craft stands on the leg's `from` node;
   - [ ] same cards (uids) in the stack - nothing lost to a Belt Roll, Hazard, Glitch or flare, nothing added;
   - [ ] fuel on board >= what the plan expects at this point (and the same Dry Mass, so the same weight class);
   - [ ] the thrust option still has the planned `net` (`view.thrustOptions`; push / solar zone / supports unchanged);
   - [ ] the season of this year matches the leg's assumption (Venus flyby, synodic windows, red belts);
   - [ ] the goal is still valid (target Site still free, contract still yours, no rival Factory changing your plan).
2. **All true -> execute the leg** without a new search: `actions.jettisonFuel` if planned, `movement.start [thrusterIdx,
   afterburn]`, `movement.step` through `steps` (watch each `view.moveOptions` entry; a step that is not `legal`
   invalidates the rest), `movement.end` / landing. Then `nextLeg += 1`.
3. **Anything false -> re-plan** from the craft's current node and state (a new search; replace the remaining legs,
   keep the id, note the reason in the record and in your journal).
4. After the last leg, set `"status": "done"`.

Re-planning is also due when: an event changes the map for you (a Site busted or claimed, Freedom To Roam lost), you
add a refuel stop, or a better target appears. Do not re-plan just because a new Turn started.

## 5. Typical uses
- **Contract routing** before a bid (hf4a-contract): route from where the contract will be after the boost; turns +
  slack = the safe bid.
- **Expedition** (hf4a-expedition): target Site + return or onward leg; check landing net > Size and the liftoff.
- **Reach scan**: one search answers "which Sites can this ship reach in N Turns" - use `addedEndpoints` keys, filter
  with `state.sites` (free, not busted) and the Site table (size, hydration, type).
