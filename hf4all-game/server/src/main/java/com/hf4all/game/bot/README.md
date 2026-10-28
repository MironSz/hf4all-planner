# HF4A bot (stage 1)

A deterministic, parameterized player for `hf4all-game`, living in the engine's process (no HTTP in the loop). Concept:
`playtests/BOT-KONCEPCJA.md`; starting values of the parameters: `playtests/2026-10-ai-game-3/WNIOSKI-GRA3.md`.

## Run a game of three bots

From `hf4all-game/server` (the planner's sources are compiled in, see `pom.xml`):

```
mvn -q -B compile
java -cp "target/classes;%USERPROFILE%\.m2\repository\com\google\code\gson\gson\2.11.0\gson-2.11.0.jar" com.hf4all.game.bot.BotGame 7 target/bot-game-7.log
```

Arguments: `[seed] [log file] [params file]`; `-Dbot.kind=goal` plays the version-2 `GoalBot` (default: the stage-1 `Bot`). The game is the standard one of the playtests: 3 players (CW, CY, CP), 7 cycles,
Modules 0, 1, 2, 4 and Futures (`BotGame.Config.standard`). The run prints the scores; the decision log goes to the file.
`BotGameTest` plays the same game (seed 7) under JUnit and writes `target/bot-game-7.log`.

## Parameters

One JSON file, `src/main/resources/bot/bot-params.json` (classpath `bot/bot-params.json`), loaded by `BotParams.defaults()`;
any file of the same shape with `BotParams.load(path)` (missing keys keep the defaults). Sections: `weights` (utility
`vp*vp - turns*turn - aquas*aqua - risk*risk + continuation`), `bernal` (the opening), `contract` (the contract loop),
`research`, `hazard`, `hand`, `landing`, `economy`, `politics`, `endgame`, `factory`, `terawatt`, `planner`. Each
section has a `_doc` line in the file.

## Layers (one class each)

| Layer | Class | What it does |
|---|---|---|
| 1 state | `Features` | the ~30 features of a position for one player: cash, cubes, calendar, ships with engines and fuel, timepiece, contract, targets with stock projection, rivals |
| 2 projects | `HomeBernalProject`, `ContractLoopProject`, `SafeTurnProject` | utility + preconditions; `Bot` picks `argmax(utility) + continuation` every Turn and logs every candidate |
| 3 steps | the same classes | state machines: research -> supports -> money -> boost -> fly -> anchor; acquire -> boost -> assemble -> fly legs / announce -> return -> fulfil |
| 4 out of turn | `OutOfTurn` | research and contract auctions (own and rivals'), Budget Cuts, late fees, tallies, legacy, baton, colonists; offers: rejected |
| 5 invariants | `Invariants` | fuel for the liftoff, FINAO with the Crew / last ship, contract only with a route, Hand limit before yellow Event Rolls (soft), the engine's generator never to the Bernal, a Colony only after the parade |
| 6 execution | `Bot.Ctx.exec`, `InProcessChannel`, `LegalActions`, `Flight`, `Engines`, `RoutePlanner` / `InProcessRoutePlanner`, `Routes`, `RoutePlan`, `ContractEvaluator` | commands through the engine's registry with snapshot rollback; legal-action generator on the engine's validators (dry runs on copies, never for dice); flying a planned leg; the planner in process |

`DecisionLog` records every choice with all candidates and scores, every command with the engine's answer and every
invariant hit; `BotGame` is the runner.

## Rules of the implementation

- The bot never forks the game to look at dice: a dry run on a copy is used only for commands without a roll.
- A contract is bid on only with a plan from `ContractEvaluator` (`Invariants` refuse the command otherwise); the plan's
  routes come from the planner (`Pathfinder.traverse`) with the engine model of the game's own activation preview.
- The route planner is behind `RoutePlanner`; a cache (targets x hubs x weight class x season) is a wrapper to add.
- `Bot.act` does one unit of work and keeps a memo of the Turn in progress, so an auction opened mid-Turn resumes the Turn.

## Version 2: goals and the dry simulation

Concept: `playtests/BOT-KONCEPCJA-2.md`. `GoalBot` replaces the projects with `Goal`s: each has an importance, a
distance in the VP-equivalent of `Currency` and proposes `MacroAction`s. `GoalPlanner` tries every proposal on a
`Simulator` (the real engine on a copy: no Event Rolls, best-outcome dice with a risk record, frozen rivals), keeps the
best by `Σ importance × Δdistance + hand scores − riskWeight × ΔP(all rolls succeed) × Σ importance × distance of the
goals served`, and plans `planner.horizon` Turns; the real game executes the first Turn (kept while it validates and no new
card showed on the top of a deck the plan researches, `planner.planMemory`). Both bots run against `GameOps` (the channel or the simulator), both
check the `Invariants`.

### Run GoalBot games

`BotGame.play(config, params, log, maxActs, factory)` takes a `BotFactory`; the default overload still plays the stage-1
`Bot`. A game of three goal bots with the standard goals:

```java
BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()), log, 200_000,
        (seat, params, routes, l) -> new GoalBot(seat, params, routes, l));
```

`BotGame.Config.standard` is 7 cycles with Modules 0-2 and Futures (no Module 4: contracts and Isotope monetization are not
modelled by the bots). `GoalBotTest.standardGoalsAnchorHomeBernals` plays seed 7 this way and writes `target/goal-bot-standard-7.log`: per Turn
each goal's status line, the plan (candidates with every goal's contribution), the commands and the engine's log lines.

### The standard goals (`goals.Goals.standard`; each class's Javadoc holds the full formula)

| Goal | Id | Purpose | Distance (one line) | Importance | Boosts |
|---|---|---|---|---|---|
| `HomeBernalGoal` | home-bernal | the Home Bernal anchored | research + missing-support chain + boost (with the route's fuel money) + flight (risk-aware, the Crew aboard coasts belts) + anchoring; ferries of a support or of fuel to a stranded Bernal | `bernal.priority` × time factor | glitch-repair |
| `HandHygieneGoal` | hand-hygiene | no losses to Budget Cuts / the academia limit | `aquas(3)` per patent over `hand.maxCardsYellowEven` before a yellow Event Roll, `turns(1)` at 4+ patents | `hand.priority` | - |
| `RocketGoal` | better-rocket | one reusable ship, net ≥ 9, low fuel per Burn | min(current ship, target ship + steps ahead: research of the thruster, supports (bonus supports free for a deck top), boost); ET-produced Black-Sides | `rocket.priority` × fade | first-factory (the Black-Side gain), glitch-repair |
| `ClaimsGloryGoal` | claims-glory | glory chits and Claims by round trips | the cheapest target: `turns(out + back (+1)) + aquas(tanks + FINAO + short)` (+ Size Rolls for a Claim) | `claimsGlory.priority` × target VP | glitch-repair |
| `FactoryGoal` | first-factory | a Factory of the wanted type (ET production) or a refuel base | kit research + boost + Site (route, tanks, type and size penalties) + prospect + industrialize | `factory.priority` × time factor | glitch-repair |
| `CrewHomeGoal` | crew-home | the Crew back at the Bank | `turns(back) + aquas(FINAO)` | `crewHome.priority` | glitch-repair |
| `GlitchRepairGoal` | glitch-repair | a glitched stack with no Human there | `turns(route + 1) + aquas(tanks)` per such stack | `glitchRepair.priority` + boosts | - |
| `FlareGoal` | flare | stacks into shelter before a red Event Roll | `aquas(flare.cardValue)` per exposed card | `flare.priority` | glitch-repair |
| `EndgameGoal` | endgame | VP now in the last years | VP of open conversions: Colonies, delegates from free cubes, the Rocket figure | `endgame.priority` rising | claims-glory, glitch-repair |
| `DirtsideBernalGoal` | dirtside-bernal | a second Bernal next to our Factories | research + build at the Home Bernal + flight + anchoring | `dirtside.priority` × hydration / 10 × fade | glitch-repair |
| `FuturesGoal` | futures | Futures' printed VP | `turns(1)` while a Future is ready (FINAO attempt) | `futures.priority` × VP × rising factor | - |
| `AquasGoal` | aquas | money in the Bank | `aquas(max(0, target − aquas − spareCardValue × spare cards))`; proposes the research to sell | `aquas.priority`, × `aboveFactor` above `comfort` | - |

Free actions taken at the start of every Turn (real and simulated, `FreeActions`): contract steps, Glitch repairs with a
Human present. Every goal adds `Glitches.penalty` for a glitched stack it relies on and boosts `glitch-repair`.

**Write-off instead of "unreachable".** A goal that sees no route for one of its stacks prices giving the stack up
(`goals.WriteOff`): `turns(2) + aquas(the cards' boost cost + fuel and FTs lost) + the Crew aboard` (`turns(1) +
writeOff.felony` when a Felony is possible, else `writeOff.strandedCrew`), plus its own stages rebuilt from the Hand. The
write-off is a real macro-action too: voluntary decommissions to the Hand (the Bernal card last), then the Crew's Suicide
when a Felony is possible. `Currency.UNREACHABLE` is left for what is impossible in principle (no cube for a Factory).

**Stuck detection** (`GoalBot.stuckCheck`). A goal whose distance stays unchanged with none of its actions run for
`planner.stuckTurns` real Turns is stuck: it re-targets once (`Goal.retarget`: another Site, orbit or ship); still stuck,
or with no other target, its write-off actions score `writeOff.stuckBonus` more. The log says "stuck: <goal> since Y…". Only
a goal that had proposals counts (a goal with nothing to do is not stuck). A stuck crew-home or claims-glory goal proposes
"write off the Crew" (Suicide when a Felony is possible: the Crew returns to the Bank, a glory chit aboard scores its low side,
priced as a loss); a kit is not boosted again while the Crew cannot reach a Bank.

**Route memory.** A multi-Turn flight (crew-home, claims-glory, the factory kit, the Colony trip, the second Bernal) continues on
the route it was chosen on: `RocketKit.flyTo(ops, ctx, …)` stores the rest of the route after each flown leg in
`GoalContext.remember` (by stack, Space and fuel, valid that Turn and the next), and the goals read it before a new search; a leg
the engine refuses drops it. The way home prefers a one-leg route when one is no riskier. A refuel macro-action also turns the
FTs into Fuel, so the planner scores it by the way home it opens.

**Endgame and second Bernal.** From `endgame.conversionYears` left, spare cards are sold one a Turn and the Colony trip uses the
stored route; the second Bernal's distance includes what it still has to score (figure, dome, hydration, delegate), its supports
are boosted into it in one macro-action, and `dirtside` runs into the last years (`minYearsLeft` 4).

**One kit per card.** The rocket kit is boosted only with the Crew at the Bank, when it beats the Crew's engine by
`rocket.switchMargin`, and never with a card of the factory kit; a factory kit goes to LEO only with the Crew there. The remote
Home Orbits (`bernal.remoteOrbits`, L3) are homes only when the Crew reaches a Site from there within `planner.maxTurns`.

**Never wait while you can buy cards.** A spare Hand card (no goal values it, never a Bernal card) counts as
`aquas.spareCardValue` Aquas, for at most `aquas.spareCardsValued` cards, in the Aquas goal and in the Home Bernal's boost money, so a research to sell (`AquasGoal.researchToSell`: the top card and its
bonus supports, sold on later Turns, a sale being an Operation too) beats a Fundraise. When "nothing" still wins with the
Operation free and `aquas.reserveForResearch` Aquas, `GoalPlanner` takes the best research candidate scored above
`planner.neverWaitFloor` (`planner.neverWait`; the plan line shows "no better move: research instead of waiting"). The
research to sell is proposed only below `aquas.comfort` or while a goal waits for Aquas (`Goal.aquasShort`), and never when
its cards could not all be sold before a yellow Event Roll (Budget Cuts); the hand hygiene sells, it never discards.

### Parameters

`bot-params.json`, one section per goal or concern: `weights`, `bernal`, `contract`, `research`, `hazard`, `hand`,
`landing`, `economy`, `politics`, `endgame`, `factory`, `terawatt`, `planner` (route planner depth and the goal planner:
`horizon`, `planMemory`, `continuationBonus`, `riskWeight`, `stuckTurns`, `neverWait`, `logCandidates`), `goals` (`maxProposals`), `rocket`,
`claimsGlory`, `competition`, `crewHome`, `flare`, `glitchRepair`, `glitch`, `writeOff`, `aquas`, `dirtside`, `futures`. Every key is
tunable except those listed in `notTunable` (configuration, not strategy): `goals.maxProposals`, `planner.horizon`,
`planner.logCandidates`, `planner.planMemory`, `claimsGlory.candidates`, `factory.candidates`; `BotParams.isTunable(key)`.

### The Simulator's hooks

`GameState.sim` (`model.SimHooks`, transient): `skipEventRolls` (no Event Roll; seasons, the Sunspot Cube and seniority
run), `dice` (the best outcome of every roll, with `RiskEntry(label, pFail, what)`), `visible` (the deck tops the player
could see; a card drawn from below is a generic card). `Simulator` runs commands through `Rpc.call` with snapshot
rollback and the invariants, freezes the rivals (they end their Turns, pass auctions, take the first valid choice), wins
our research auctions at 0, and keeps a route cache by season in `GoalContext`.

### Not modelled yet

- Rivals' decisions in the simulation (they are frozen) and their competition beyond a light Site penalty.
- Module 4 goals (contracts), the isobank and isotopes, elevators, Colonists as goals.
- Futures' requirements: only Futures the engine reports ready are attempted.
- The safest-route proposal outside the Home Bernal goal (the other flights take the fastest safe route).
- Budget Cuts and other events inside the simulation (hand hygiene prices them instead).

## Tuning harness (`bot.tune`)

Plan: `playtests/BOT-TUNING.md`. Everything runs from `hf4all-game/server` after `mvn -q -B -o compile`, with the class path
`target/classes;target/gson.jar` (copy `gson-2.11.0.jar` from `~/.m2` to `target/gson.jar`) and `-Dgame.root=<repo>/hf4all-game`.

| Class | Role |
|---|---|
| `TuneGame` | one game: the candidate's `GoalBot` on one seat, the opponents on the others, a wall-clock limit -> `GameMetrics`; `main(seedsCsv, candidate.json, seat, opponent.json..., out.json)` plays in its own JVM |
| `GameMetrics` | per game: setup, commit, pool and parameter hashes, per-seat VP and metrics, costs, `truncated` / `error` |
| `ParamSpace` | the `_tune` section of `bot-params.json`: ranges, `get` / `with` (through the JSON tree), `clamp`, `encode` / `decode` to the unit cube, `hash` |
| `Evaluator` | `J` over (seed x seat), racing, `results.csv` append and cache; the games through a `GameRunner` |
| `ProcessGameRunner` | the `GameRunner` of the real runs: one JVM per game, `tune.parallel` at a time |
| `Optimizer` | screen, coordinate ascent, (1+λ)-ES on an `Evaluator`; `TuneState` (`state.json`) makes each resumable |
| `League` | the opponent pool `tuning/pool/v<N>.json`, the held-out gate, the promotion to `bot-params.json`, the cross-play |
| `Tune` | the command line |

**Commands** (`java ... com.hf4all.game.bot.tune.Tune <command>`):

- `determinism <seed>`: the same game twice in one process; the two decision logs are compared with every `<n> ms` replaced
  (the plan timings) and the first differing entry is printed; both logs go to `tuning/determinism-<seed>-{a,b}.log`.
  `TuneTest.theSameGameTwiceGivesTheSameLog` does the same on a 2-cycle game.
- `baseline <seedsCsv>`: `BotParams.defaults()` as the candidate against a pool of the defaults, every seat of every seed,
  through the process pool; prints the per-game table, `J`, its SE, the between-seed SE and games per hour.
- `screen <seeds> [k1,k2,...]`: per key (default all) two probes - log x0.5 / x2, lin the range's bounds, int -/+ max(1, 25 %),
  clamped - each raced against the parent; `tuning/screen.csv` (`key,lowValue,lowJ,highValue,highJ,deltaJ,games`, sorted by
  `deltaJ` = the larger |ΔJ|) and a ranking with the parent's between-seed SE as the noise line.
- `ascent <seeds> <keys.csv | top:N | k1,k2> [--passes 2]`: coordinate ascent; per key x0.7 / x1.4 (log), -/+ 20 % of the
  range (lin), -/+ 1 (int); the first trial whose `J` beats the parent's by more than its SE is the new parent.
- `es <seeds> <keys> [--lambda 8] [--sigma 0.3] [--maxGen 1000] [--stall 5]`: (1+λ)-ES in the unit cube of the keys
  (`ParamSpace.encode`; a Gaussian step there is log-normal in a log key, int keys rounded by the decoding), the best child
  replaces the parent when its `J` is higher, sigma by the 1/5 success rule (x/÷ 1.22 within 0.01-0.5), stop after `--stall`
  generations without a gain of 0.5.
- `gate <candidate.json>`: the candidate on every seat of the held-out seeds (`tune.heldOut`, default
  `101,103,107,109,113,127`) against the pool; passes with margin >= 0 and no refusal, hard invariant hit or truncated game.
- `promote <candidate.json>`: the gate, then `mvn -o -q -B test` (`tune.mvn`, default the wrapper's Maven 3.9.9) with the
  candidate's numbers written into `bot-params.json` in place (`League.install`: docs, `_tune` and layout kept); a failed suite
  restores the file, a green one adds the candidate to the pool as the next `vN.json` and a row to `tuning/league.md`.
- `league`: every pool version against every other on the held-out seeds (A on each seat, both rivals B); the table replaces
  the `## Cross-play` section of `tuning/league.md` (the promotion rows stay).

The parent of every search is `tuning/best.json` when present, else the defaults; `best.json` is written on every
improvement, every trial is a line of `tuning/generations.log`. The pool is `tuning/pool/` (`v0.json` = the defaults, created
when missing); the opponents of a game are a rotation over it, `pool[(seed + seat + i) mod size]` for the `i`-th opponent.
A killed command resumes: `state.json` holds the command, its arguments, the next key / pass / generation, sigma and the
parent's hash, and every game already in `results.csv` comes back without being played.

**The night script** `hf4all-game/server/tune-night.sh` (Git Bash): `./tune-night.sh [--hours 10] [--seeds <12 training
seeds>] [--screen-seeds 7,11,19,23] [--keys k1,k2,...] [--top 20] [--skip-es] [--dry-run]` compiles, then runs `screen`
(on the screen seeds, only the `--keys` when given) -> `ascent top:N` -> `es top:N` (on the training seeds; not with
`--skip-es`), each phase only while the budget lasts (checked between phases), and ends with `Tune diff best.json` (the
numbers that differ from the defaults, `key: old -> new`) and the `gate` of `best.json`; the log goes to `tuning/night-<date>.log`, `--dry-run` only prints the commands, `TUNE_OPTS` passes
JVM options (`-Dtune.parallel=6`) to the driver.

**System properties**: `tune.dir` (default `tuning`, git-ignored: `results.csv`, the work directory `games/` with the parameter
files and each game's console output), `tune.parallel` (default 6), `tune.timeLimit` (900 s: the time penalty starts; above
a game's 350-650 s on a loaded machine, so the load does not reach the penalty), `tune.hardLimit` (default twice the time
limit: the game is stopped and marked `truncated`), `tune.cycles` (7; a shorter game is played without Futures, which always
last 7 cycles), `tune.childJvmArgs` (default `-Xmx2g -XX:+UseParallelGC`), `tune.commit`.

Throughput (2026-10-28, mains power, 16 logical cores, 34 GB): a game alone takes 270-310 s; 6 at a time with
`-Xmx3g` (G1) 386 s each = 55 games/h, 6 with `-Xmx2g -XX:+UseParallelGC` 348 s = 62 games/h, 8 with `-Xmx2g` (G1) 560-630 s =
45 games/h; 12 at a time nearly filled the memory (a game's JVM takes about 1.6 GB). Memory and the 8 physical cores are the
limit, not the 16 threads.

**Objective** (BOT-TUNING section 1), per game, averaged into `J` with SE = sd / sqrt(n):
`VP(candidate) - mean VP(opponents) + 0.2 x VP(candidate) - 100 x (the candidate's engine refusals + hard invariant hits +
1 for a truncated or failed game) - 1.0 x minutes over tune.timeLimit`. Racing: batches of 4 seeds x all seats; after each
batch a candidate with `J < bestJ - 2 sqrt(2) SE(J)` is dropped.

**Metrics** come from counters, not from the log text: `DecisionLog` counts per seat the refusals, hard / soft invariant hits,
the real Turns `GoalBot` decided and the **frozen Turns** among them (the chosen actions were only the plain Fundraise of
`AquasGoal.FUNDRAISE`, or nothing; a Fundraise that elects a delegate is not frozen), and the year the seat's first Home
Bernal stood (recorded by `BotGame` after every act, with the year before the act). VP, Claims, Factories and Colonies come
from `gameOver.scores` (the live `Events.score` of a truncated game), parades = glory chits brought home, Aquas from the
final state, route searches and their milliseconds from each seat's `InProcessRoutePlanner`.

**`results.csv`**: one row per game, the header once; lists hold one value per seat joined by `;`. Columns: `commit`
(`git rev-parse HEAD`, plus `+<sha1>` of the uncommitted diff and untracked sources when the tree is dirty), `poolHash`,
`candidateHash`, `seed`, `seat`, `cycles`, `modules`, `futures`, `score` (the game's objective), `candidateVp`,
`opponentsMeanVp`, `truncated`, `error`, `millis`, `commands`, `vp`, `paramsHash`, `homeBernalYear` (-1 = never),
`frozenTurns`, `turns`, `aquas`, `factories`, `colonies`, `parades`, `claims`, `refusals`, `hardViolations`, `softViolations`,
`routeSearches`, `routeMillis`. The cache key is (candidate hash, seed, seat, pool hash, commit, cycles): a game in the file is
never replayed, results of another commit are never mixed in.

**`_tune`** (in `bot-params.json`, ignored by `BotParams` like every `_` key): `"section.key": {"min", "max", "scale"}` for every
tunable numeric key (`ParamSpaceTest` checks the coverage, that the defaults lie inside and that exactly the `int` fields
have the `int` scale). `log` for weights, priorities and values (relative steps, min > 0), `lin` for probabilities, factors
and values that may be 0 or negative, `int` for counts and years. The parameter hash covers every value `isTunable` allows,
numeric or not, in a canonical form, and ignores `_doc`, `_tune` and the `notTunable` keys.

## Stage 2 and later

Factory expeditions with the route cache, the harness with seeds and the golden-decision tests, elevators, second
Bernal, isotopes, the endgame conversion, the HTTP adapter and the hybrid mode.
