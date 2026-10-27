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
into `baseThrust`** - give it with the afterburn fields; otherwise the burn limit in the plan is 1 too high whenever you
start without the afterburn (a player got stuck one Space short).

Supports folded into `baseThrust` inflate the **Solar Oberth** bonus: the game gives Bonus Burns at 1486 = the printed
`base` (+ the afterburn gain), not base + supports (H8e). For a route through 1486, recount with the printed base.

Cost: one engine and the real fuel = under a second; two engines with lots of fuel = 20-75 s and megabytes. Ask only what
you need and **never paste the raw stream into your context** - summarise with `routes.py` (it reads stdin:
`curl ... | python PT\tools\routes.py map.json <max routes> <nodeId>...`; any Space can be a target).

## 2. Read the result
- Each leaf in `addedEndpoints[nodeId]` is one Pareto route (turns / fuel left / hazards / worst belt roll). The keys are
  **every Space where a move can end**, not only Sites (Cycler 91, L5 152, a Lagrange to wait on) - except **lander burns**
  (`landing` in `/api/map`, also 1486): the planner lists them, but the game never lets a move end there.
- Split it into Turns (`turns` field); skip decorative nodes. Two consecutive nodes on the same Space:
  - `turns` + 1 -> a Turn boundary. **From Turn 2 on, the boundary node itself carries that Turn's `afterburnedHere` /
    `jettisonedHere`** - read them there;
  - same `turns` with `afterburnedHere` / `jettisonedHere` -> the turn-start decision (Turn 1, right after the root);
  - same `turns` otherwise -> a Pivot.
- **If the route afterburns in a Turn, start that move with `afterburn: true`**, or the route is void (net and burn limit
  1 lower). In game 1 a ship planned a Mercury landing with afterburn (net 11 > Size 10), started without it and could not
  land; the old `routes.py` hid the afterburn at Turn boundaries (fixed: it now prints `(turn start) [afterburn +1]`).
- A route holds only **exactly as planned**: same Spaces, same split into Turns, same engine / afterburn / jettison per
  Turn. A free direction change exists only at a Turn start; changing lanes on a Hohmann mid-move is a paid Pivot (the
  planner counts it so too). Deviate or stop elsewhere -> plan again from there.
- **Truncation is silent**: if the chunk before `done` has `year < maxYear - 1`, the search hit its iteration cap -
  routes arriving later may be missing. Re-ask with fewer engines or less fuel.

## 3. Known planner/game mismatches - check these in the game before trusting the route
The game is the authority. Verify the risky step with the game's queries (`movement.plan`, then
`view.moveOptions` while moving) - they cost nothing. Source: `playtests/PLANNER-ROZJAZDY.md`, verified against the code
and the saved planner answers on 2026-10-27.
1. **A route through a Site.** In the game, entering a Site always ends the move (H2b). Fixed in the planner on
   2026-10-27 (commit 80b36d8); if a route still continues past a Site, cut the leg there.
2. **Weight class at class borders.** Fixed in the planner on 2026-10-27 (commit 7ef6c1a): the planner now takes the
   class from the exact strip step, as the game does (H3c). Answers from before that commit had net thrust **1 too high**
   with the Wet chit at **strip step 21 or 30** at the start of a move - re-plan such a stored route. With an afterburn
   the planner still takes the class before the afterburn cost and the game after it - there the planner errs on the
   safe side.
3. **Solar Oberth bonus** = the printed base (+ afterburn gain), not base + supports (section 1).
4. **Heliocentric zones.** Fixed in the planner and the game on 2026-10-27: every node's zone was re-read from the
   board (the Venus band, nodes on band edges, Uranus -5, Neptune switches solar cards off). Answers from before that
   fix used -4 for Saturn/Uranus/Neptune, let solar engines burn in the Neptune zone and put many Venus-band and
   band-edge nodes one zone off - re-plan stored routes of solar engines. A Powersat push in the Neptune zone (-6) is
   still not modelled.
5. **Bernals**: not modelled, and no fixed approximation works (a Bernal with a solar support had net 1 in the Mars zone,
   not ~3). Build its engine from the game's `movement.thrustOptions` for the Bernal's stack key (`base`, `fuelCons`,
   supports, `net`) like any thrust option.
6. **Mandatory afterburn** (a thruster Operational only when it afterburns, e.g. Dumbo + Pebble Bed): the planner may plan
   Turns without it. Plan one Turn at a time with `baseThrust` + the gain, `fuelSteps` minus the afterburn cost,
   `afterburnFuelCost` 0, `afterburnThrustGain` 0, and start with `afterburn: true`.
7. **Not modelled**: Powersat push (fold +1 into `baseThrust`), factory-assist landing/liftoff, rocketplanes, elevators,
   Freighters, Mobile Factories, the starship, Operational status at the destination (Therms, solar), FINAO
   cost/availability.

Reported in the AI games but **not confirmed**: a free Hohmann turn mid-move (the planner charges the Pivot like the game)
and synodic windows (the planner and the game use the same season gate). If you meet such a case, record the exact
request and the refused command in your journal.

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

Fill each leg's `afterburn` / `jettison` from that Turn's start node: the root (or the node after it) for the first leg,
the Turn-boundary node for every later leg (section 2) - `routes.py` prints them there.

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
- **Fly to a Space and stop** (Cycler 91, L5 152, a staging Lagrange): it is an `addedEndpoints` key like a Site -
  `routes.py ... 91` prints its routes; no tree walking needed.
- **Reach scan**: one search answers "which Sites can this ship reach in N Turns" - use `addedEndpoints` keys, filter
  with `state.sites` (free, not busted) and the Site table (size, hydration, type).
