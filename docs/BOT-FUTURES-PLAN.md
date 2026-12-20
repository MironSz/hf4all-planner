# Futures and contracts in the bot (2026-12-20)

> **Decision of 2026-12-20** (the user agreed): no single generic quest goal. `ContractGoal` and `FuturesGoal` stay separate goals; small
> shared helpers (the place trip, the stage distance, the plan builder's core) are pulled out when Futures first need them, and contracts move
> onto them later, checked by the contract tests. The engine is not changed. The sections below on `QuestGoal` are kept as background.
>
> **Done on branch `claude/futures`:**
> - Q0: `futures.json` per game (HybridBench `--history-dir`) and `scripts/tune_games.py OUT --futures`.
> - Q1: `bot/goals/FutureRecipes` (Tier A recipes).
> - Q3 part: `FuturesGoal` gates (`futures.fromYear` 50, `futures.needsGw`), target (Lab Futures: Protium Fusion, Mass Beam, Aerostat),
>   step distance; the anchorage pull in `DirtsideBernalGoal.anchorages` (`futures.anchorageBonus`).
> - Tests: `FutureRecipesTest`.

## The user's frame

- Futures and Module 4 contracts are very similar mechanisms. Both are served by **one generic mechanism with small differences**.
- **Futures are planned only from year 50**, and only **with an Operational GW thruster of ours** (a promoted TW counts: it is the GW's
  Purple-Side). Before that, or without it, no Future is a target, no pull steers anything, and Future cards get no extra value.
- Assumption taken: a Future the engine already reports ready (no planning needed) is still attempted as it is now (one Operation,
  FINAO). That is not planning. If even that should wait for the gates, it is one condition in `FutureAttemptLeaf`.

## Where we stand

**Futures**
- The engine (`engine/Futures.java`) has everything: requirement checkers, the Epic Hazard, stars, Endgame re-checks, the effects.
- The bot attempts only Futures the engine reports ready (`FuturesGoal`: distance `turns(1)` or `UNREACHABLE`). In the 110 finished games of
  `tuning-hybrid-8seeds`, about 217 Future cards were held and **1 star in 330 seats** came of it.

**Contracts** (CT-01, GT-04)
- `ContractGoal` is a strategic goal with stages:
  1. the card boosted;
  2. the card aboard the Rocket;
  3. one stage per destination step;
  4. "& Return".

  Its distance is `stake / stages x stages left + turns(next flight)`. The stake is VP + new implant kinds + the default avoided + the TW it unlocks.
- `ContractEvaluator` turns destination steps into candidate Spaces with the engine's own checks (`Destinations`) and prices the routes.
- `ContractPlanBuilder` builds the committed project's plan Turn by Turn on the simulator. The project `contract` is in `ProjectDefs`.
- `reservedCards` / `reservedUids` keep the card. `ContractStepLeaf` announces a step that is met.
- Choosing which contract to take (the auction) is priced by the same evaluator.

## What is common and what differs

| | Contract | Future |
|---|---|---|
| Carrier card | contract card (starts in the Hand, boosted) | Purple-Side card already on the map (TW in the Rocket, Freighter, Colonist) |
| "Place" steps | destination steps: a Stack carrying the card at / entering Spaces of a kind | the card (and a Human) at a place of a kind: a Lab of ours, Kreutz, a sunlens |
| "World" conditions | rare (an elevator, a Colony of a kind) | the main part: a Lab with a Dirtside of a kind, N Factories in a zone, a Law, isotopes |
| Completion | announce each step (free action); fulfil at the Bank for "& Return" | one Epic Hazard Operation, FINAO, a Human at the card's Space |
| Reward | VP + implant kinds + TW unlock (GT-01) | printed / formula VP, a lasting effect, Endgame star re-checked at scoring |
| Penalty | default −5 VP, late fee | none with FINAO; Casus Belli Futures may start a war |
| Time | deadline (timepiece), late after it | gate: year 50+ and Operational GW; Endgame stars must still hold at the end |
| Acquisition | auction / open: priced by the evaluator | promoting the card (Colonist, Freighter, GW → TW), taking a GW card: priced by the same evaluator |
| Once | one contract held at a time | once per player per Future; several Future cards at a time |

The skeleton is the same:
1. a carrier card;
2. an ordered list of requirements, each either **"bring the carrier to a kind of place"** or **"make the world look like X"**;
3. a completion action;
4. a reward and a penalty;
5. a time window.

## The generic mechanism: a quest

### The engine is not changed

The engine already supports Futures and contracts fully and correctly, so the work is bot-only (the user's rule: a working engine is not
touched). The bot builds its requirement model on the engine's public API:

- **Contracts**: `Destinations.of(id, side).steps()`. Each `Step.check()` is asked on a `Destinations.Ctx` with the carrying Stack at a
  candidate node, as `ContractEvaluator` does now. "& Return" is the Bank / LEO.
- **Futures**: `Futures.views` / `Futures.evaluate` give the verdict and the requirement lines as text with ok flags. The text is not
  structured, so the bot keeps its own **recipe per Future** (`bot/goals/quest/FutureRecipes`) with the requirement kinds: PLACE (the card and a
  Human at a kind of place) and WORLD (a Lab with a Dirtside of a kind, N Factories in a zone, a Law, isotopes, Aquas).
  - A PLACE test for any Space is asked by moving the card's stack there on a simulator copy (`Sim.copy`) and calling `Futures.evaluate`.
  - Unit tests check, for every Future with a recipe, that "all recipe requirements met" equals the engine's `ok` on built states. A recipe
    that drifts from the engine fails the test instead of misleading the bot.

The engine's verdicts (`Contracts.fulfillOptions`, `Futures.views`) stay the only judge of "ready". Completion uses the existing commands
(`ContractStepLeaf`, `ops.epicFuture`).

### Bot side: `QuestGoal` with two adapters

`bot/goals/quest/`:

- **`Quest`** (record):
  - `id`, `carrier` (where the card is: HAND / BANK / ROCKET / STACK(key) / AWAY), `reqs` (`Quest.Req` in order),
    `completion` (ANNOUNCE_STEPS, FULFIL_AT_BANK or EPIC_HAZARD);
  - `stake` (VP + extras), `penalty`, `window` (from, until / deadline), `needsHuman`.
- **`QuestSource`**: one per kind.
  - **`ContractQuests`**: the held contract, and contracts on offer for the auction choice.
  - **`FutureQuests`**: held Future cards and cards about to carry one (a GW in the Hand or Rocket, a Colonist due for promotion). Gates:
    year ≥ `futures.fromYear` (50) and `GwRocketGoal.operational` or a promoted TW. Before the gates the source returns nothing.
- **`QuestEvaluator`**: the generalized `ContractEvaluator`.
  - PLACE requirements become candidate Spaces through the place test above and get routes, as contract steps do now.
  - WORLD requirements are priced by the goal that would produce them:
    - `DirtsidePath` / `DirtsideBernalGoal` for a Lab of a kind;
    - `NextFactory` / `FactoryNetworkGoal` for a Factory of a kind;
    - `PoliticsGoal` for a Law;
    - the purse and isotopes for spends.
  - It returns `ok`, the Turns, the cost, the utility and the legs. A WORLD requirement that cannot be made in the window makes the quest not ok.
- **`QuestGoal`**: the generalized `ContractGoal`. One instance per source (ids `contract`, `futures`), so priorities and tuning stay apart.
  - **Stages**: carrier preparation (contract: boost, load; Future: the card and a Human together), then one stage per unmet
    requirement, then completion.
  - **Distance**: `stake / stages x stages left + turns(next flight)`, the contract formula unchanged.
  - **Boosts**:
    - PLACE: `flight[to=...]` with the carrier (and a Human when needed), `transfer`, `refuel`;
    - WORLD: an ask to the producing goal (see the pulls below);
    - completion: `contract-step` or `future-attempt`;
    - money: `aquas` for the boost, FINAO or Uplift's 20.
  - `reservedCards` / `reservedUids` cover the carrier, and for Futures also the WORLD requirements already met that must last
    (the Lab, the Endgame-star conditions).
  - Target choice: the contract source has one target (the held contract). The Futures source has `futures.maxTargets` (1-2), chosen by
    utility with hysteresis `futures.switchMargin`.
- **`QuestPlanBuilder`**: the generalized `ContractPlanBuilder`. Project ids `contract` and `future` in `ProjectDefs`. The plan is kept only
  when it reaches done within the horizon. For Futures, done = the attempt made (or only the attempt left).

Contracts move onto it first, with **no behaviour change**: the same stages, distance and boosts. A test compares the old `ContractGoal` and
the new adapter on the contract fixtures already there (ContractBuiltPlanTest and the others). Futures then reuse every part.

### Pulls of WORLD requirements into existing goals

| WORLD requirement | Goal | How |
|---|---|---|
| Lab with a Dirtside of a kind (H, Io/Triton, Aerostat, S, atmo non-Mars, Synodic Comet, Size 5+, Neptune zone, astro) | `DirtsideBernalGoal.anchorages` | sort key `hydration + futures.anchorageBonus x stake` for a matching anchorage (the "promotes" rule stays) |
| Factory / Colony of a kind (H Site for a Lab next to it, Kreutz, Neptune zone) | `FactoryNetworkGoal` site score | `vp(futures.siteBonus x stake x share)`, like `siteAnchorageBonus` |
| Law | `PoliticsGoal` | the target Law's weight `+ stake` |
| Isotopes, Aquas | `IsotopesGoal`, `AquasLeaf` | asks with the amount |
| A Human with the card | `CrewHomeGoal`, Colonist transfers | no Crew return that breaks a ready quest; a Human Colonist flown along |

The same pulls serve contracts with a WORLD-like condition (a Colony of a kind, an elevator Site) when they appear.

## The Futures that matter under the gates (year 50+, Operational GW)

The gates remove early steering (a Factory placed in year 20 for TNO). What stays are Futures that can be finished in the last ~34 years
from where an Operational-GW seat usually stands: Labs being built (the bot makes them in 6-8 of 8 games, often after year 40), a TW, a
Rocket that flies far.

**Tier A: the main target set**

| Future | Card | VP | Needs |
|---|---|---|---|
| Protium Fusion (held 52x) | TW | 10 | Lab with an **H** Dirtside |
| Mass Beam (29x) | TW | 7 | Lab with an **Io / Triton** Dirtside |
| Spacefaring | TW | 7 | non-Home Anchored Bernal with Dirtside hydration 8+ |
| Aerostat | Colonist | 14 | Lab with an **Aerostat** Dirtside |
| Antimatter / Terraform / Beehive Ark | Freighter | 10 / 8 / 7 | Freighter + Human at a Lab with an S / atmo non-Mars / Synodic Comet Dirtside |
| Uplift (x4) | Colonist | 12 | Human at a Lab of ours + 20 Aquas (Casus Belli) |
| Secession 7 / 10 | Colonist | 7 / 10 | 2 promoted Human Colonists at a Lab / at a Bernal with a Size 5+ Dirtside (Casus Belli) |
| Supreme Cult | Colonist | 10 | Law Authority (Endgame star) |

For the TW Futures the TW stands in the Rocket with the Crew aboard. Only the WORLD requirement (the Lab) is missing.

**Tier B: only if the world already almost has it** (the evaluator says ok in the window). No early steering is possible under the gates:
- TNO (2 Neptune Factories), SETI (both trojan camps), ET Life (2 astro Colonies), Golden Apples (Kreutz);
- Exoplanet Hunt (Sedna Claim), Artificial Consciousness, Fusion Candle, Mini-Black Hole, Avatar.

**Tier C: last Turns** (Ad Astra exits take the whole stack, `futures.exitYearsLeft`): Lithiated Ammonia (10 isotope FTs aboard + exit, held
26x), Enzmann, Warden, Exodus; Isotope Cartel, TW Commander, Space Surveillance.

**Not modelled** (stay "attempt if ready"):
- Beanstalk x2, Pan Sapiens, Dyson Bubble, New Venus / Footfall, Star Wisp;
- Vats, Vinge, Exonet, Union War, Nanite Goo, Quantum Entanglement, Interstellar Exploration, LIC Scan, Von Neumann, TNO Lab.

## Risks and rules to check

- **Casus Belli** Futures (Secession, Uplift, Pan Sapiens, Footfall, Union War, Exodus): behind `futures.casusBelli`, off by default, until
  the War of Independence's effect on our seat is checked.
- **FINAO always** (the user's rule). Uplift needs 24 Aquas.
- **Endgame stars** must still hold at scoring: their WORLD requirements go into `reservedUids`.
- **Contract default** stays −5 VP in the stake. A Future has no default, so its penalty is 0.

## Phases

| # | Phase | Changes play? | Proof |
|---|---|---|---|
| Q0 | Audit stat: per seat at the end, the held Futures with unmet requirement lines, and the contract's stage (`GameStats` SeatStat `quests`, column in `tune_games.py`) | no | near-miss table |
| Q1 | Bot-side requirement model: `FutureRecipes` (Tier A-C) and the contract steps through `Destinations`, with the place test on a simulator copy | no | recipe ⇔ engine `ok` tests |
| Q2 | `QuestGoal` / `QuestEvaluator` / `QuestPlanBuilder` with the contract adapter replacing `ContractGoal` 1:1 | no (must not) | contract tests + 16 fresh seeds: same contracts done |
| Q3 | Futures adapter with the gates (year 50, Operational GW), Tier A, Lab anchorage pull, early attempt | yes | stars per seat, 16 fresh seeds, judged by goals |
| Q4 | Freighter / Colonist to the Lab with a Human; promotion choice and `futureGrant` by quest value | yes | same |
| Q5 | Tier B (only when the evaluator says ok), Tier C exits, Laws | yes | same |

New params:
- `futures.fromYear` (50), `futures.needsGw` (true), `futures.maxTargets`, `futures.switchMargin`;
- `futures.anchorageBonus`, `futures.siteBonus`, `futures.casusBelli`, `futures.exitYearsLeft`.

They go into the tuner's keys, except the gates, which are the user's rule. The objective gets a stars term.

## Working while the tuning runs

The tuning games run from `hf4all-game/server/target/classes` of the main checkout, and `after.sh` compiles master for the 16-seed
comparison. So all of this is done in a **separate git worktree on its own branch**. Nothing is compiled in the main checkout, and no
JVM is started while tuning games run (one Java at a time; all slots are taken).
