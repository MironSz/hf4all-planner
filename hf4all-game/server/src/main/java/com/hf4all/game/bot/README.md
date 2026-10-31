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
| `HomeBernalGoal` | home-bernal | the Home Bernal anchored | coarse stages `kit, money, atOrbit, anchored` (`homeBernal.stageValue`); the price (research, chain, boost, risk-aware flight, ferries) chooses the asks | `homeBernal.priority` × time factor | `bernal-kit`, `transport`, `anchor`, `glitch-repair` HIGH, `aquas` MID, transfers |
| `GoodRocketGoal` (v3 name, a helper: created by the boosts) | good-rocket | one reusable ship, net ≥ 9, low fuel per Burn | min(current ship, target ship + steps ahead: research of the thruster, supports (bonus supports free for a deck top), boost); ET-produced Black-Sides | `goodRocket.priority` × fade | research, `support-chain`, `boost`, `glitch-repair` |
| `ClaimsGloryGoal` | claims-glory | glory chits and Claims by round trips | the chased target's VP × the shares of `reach, score` left (`claimsGlory.stageShare`); the price (round trip, tanks, FINAO, Size Rolls) chooses the target | `claimsGlory.priority` × target VP | `flight` HIGH, `good-rocket[net]`, `crew-home`, `claim` MID, the Prospector's `transport` LOW/MID, `glitch-repair` |
| `FactoryNetworkGoal` | factory-network | Factories on the most wanted Sites (the site map) | coarse stages `kit, money, atSite, claimed, built` (`factoryNetwork.stageValue`); the price (kit, boost, Site ranked by price + `vp(wantedTypeBonus × (1 − want / best want))`, prospect, industrialize) chooses the Site | `factoryNetwork.priority` × time factor | `factory-kit`, `good-rocket[net]`, `robonaut[isru]`, `transport[kit]`, `transport[colonist:industrialist]`, `industrialize` HIGH, `claim`, `aquas` MID; the Engineer's transport by `producePlan` |
| `CrewHomeGoal` (created by the boosts) | crew-home | the Crew at its own Bank node (`StateOps.bankNode`: the Home Bernal once anchored, else LEO) | `turns(back) + aquas(tanks + FINAO)` on the one stored route there (`RocketKit.returnToBank`; LEO sells the fuel for the last hop) | `crewHome.priority` | `flight[to=Bank node]`, `refuel`, `write-off` |
| `GlitchRepairGoal` (created by the boosts) | glitch-repair | a glitched stack with no Human there | `turns(route + 1) + aquas(tanks)` per such stack | `glitchRepair.priority` + boosts | - |
| `EndgameGoal` | endgame | VP now in the last years | vp(delegates from free cubes in the delegates' window, the Rocket figure in the last year) | `endgame.priority` rising | `cubes`, `rocket-figure` HIGH, `discard` (the sale) MID, `claims-glory` MID, `colonies`, `dirtside-bernal` LOW |
| `ColoniesGoal` | colonies | a Colony on each bare Factory | per bare Factory vp(Colony VP × the shares of `atSite, founded` left) (`colonies.stageShare`) | `colonies.priority` rising over `colonies.years` | `colony[site]`, the Crew's `transport` HIGH |
| `PoliticsGoal` | politics | our ideology among the leaders (Module 0) | turns(delegates our ideology trails by) | `politics.priority` (0: off) | `cubes[n]` |
| `DirtsideBernalGoal` | dirtside-bernal | a second Bernal next to our Factories | coarse stages `card, built, atAnchorage, anchored` (`dirtside.stageValue`) | `dirtside.priority` × hydration / 10 × fade | `acquire-card[bernal]` MID, `build-bernal`, `transport`, `anchor` HIGH, transfers (supports, the Industrialist) MID |
| `FuturesGoal` | futures | Futures' printed VP | `turns(1)` while a Future is ready (FINAO attempt) | `futures.priority` × VP × rising factor | `future-attempt[future]` HIGH |
| `FreighterGoal` | freighter | a Freighter working for our Factories (M1) | stages `card, boosted, working` (`freighter.stageValue`) | `freighter.priority` | `acquire-card[freighter]`, `et-produce[freighter]` MID (a freighter enters by ET production only) |
| `ElevatorGoal` | elevator-goal | a Space Elevator at our Factory (M1 1B9) | vp(stock price) per Factory at an unbuilt elevator end | `elevator.priority` × such Factories | `elevator[site]` HIGH, `cubes[1]` LOW |
| `PowersatGoal` | powersat | Factories where a Powersat beams for a solar Rocket (M1) | vp(`powersatGoal.value`) until a Factory of ours in a Powersat zone | `powersatGoal.priority` / net thrust | `factory-network[powersat=yes]` (the site map applies `wPowersat`) |
| `GwRocketGoal` | gw-rocket | a GW thruster with its isotopes (M1) | stages `card, isotopes` (`gwRocket.stageValue`) | `gwRocket.priority` | `good-rocket[gw=yes]` HIGH, `isotopes[n]` MID, `factory-network[type=H]` LOW |
| `PromotionsGoal` | promotions | cards of ours promoted (M1/M2) | vp(`promotions.value`) per card with a dome | `promotions.priority` × such cards | `promote[card, at]` HIGH where offered, else `factory-network[type=dome type]` MID |
| `AquasLeaf` | aquas | money in the Bank | `aquas(max(0, target − aquas − spareCardValue × spare cards))`; proposes the research to sell | `aquas.priority`, × `aboveFactor` above `comfort` | - |

**Fragment 6.** `Goals.standard` lists only the layer-1 goals and the standing `aquas` leaf; the capability goals are created by
the boosts (the standing good rocket is also a planner helper for card values and the site map's reach, `GoalPlanner.setHelpers`).
v2's hand hygiene and flare goals are filters now: no research right before Budget Cuts that leaves more than
`hand.maxCardsYellowEven` patents (`AcquireCardLeaf`), no leg that leaves a sheltered stack in open space before a red Event Roll
(`FlightLeaf`, `FlareShelter`) and the soft invariant `flare-exposed`. The factory kit's rendezvous: while the Crew is away from
the Bank node the kit stays in the Hand, the transport asks `crew-home` HIGH; a kit boosted that waits more than
`transport.maxWaitTurns` real Turns (`Goal.realTurn`) is written off to the Hand (`write-off[cards=only, uids]`). No hoarding: the
`aquas` leaf's own importance is 0 above `aquas.comfort` + the open demands, the never-wait rule takes a research over a Fundraise
above comfort, and from `endgame.conversionYears` the endgame asks every free cube as a delegate and the construction of a Bernal
card in the Hand (`build-bernal`, its figure's VP).

Free actions taken at the start of every Turn (real and simulated, `FreeActions`): contract steps, Glitch repairs with a
Human present, the free prospects; after every flight the glory chit where the Crew stands (`FreeActions.gloryPickup`). Every capability goal adds `Glitches.penalty` for a glitched stack it relies on; every goal boosts `glitch-repair` for it (the strategic distances leave it to that boost).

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
`goodRocket.switchMargin`, and never with a card of the factory kit; a factory kit goes to LEO only with the Crew there. The remote
Home Orbits (`homeBernal.remoteOrbits`, L3) are homes only when the Crew reaches a Site from there within `planner.maxTurns`.

**Never wait while you can buy cards.** A spare Hand card (no goal values it, never a Bernal card) counts as
`aquas.spareCardValue` Aquas, for at most `aquas.spareCardsValued` cards, in the Aquas goal and in the Home Bernal's boost money, so a research to sell (`AcquireCardLeaf.researchToSell`: the top card and its
bonus supports, sold on later Turns, a sale being an Operation too) beats a Fundraise. When "nothing" still wins with the
Operation free and `aquas.reserveForResearch` Aquas, `GoalPlanner` takes the best research candidate scored above
`planner.neverWaitFloor` (`planner.neverWait`; the plan line shows "no better move: research instead of waiting"). The
research to sell is proposed only below `aquas.comfort` or while a goal waits for Aquas (an `aquas[amount]` boost above the Aquas held), and never when
its cards could not all be sold before a yellow Event Roll (Budget Cuts); the hand hygiene sells, it never discards.

### Parameters

`bot-params.json`, one section per goal or concern: `weights`, `homeBernal`, `contract`, `research`, `hazard`, `hand`,
`landing`, `economy`, `politics`, `endgame`, `colonies`, `factoryNetwork`, `siteMap`, `terawatt`, `planner` (route planner depth and the goal planner:
`horizon`, `planMemory`, `continuationBonus`, `riskWeight`, `stuckTurns`, `neverWait`, `logCandidates`), `goals` (`maxProposals`), `rocket`,
`claimsGlory`, `competition`, `crewHome`, `flare`, `glitchRepair`, `glitch`, `writeOff`, `aquas`, `dirtside`, `futures`, `dag` (v3: `boostCap`,
`strength.low/mid/high`, `edges` (the strength of each `from->to` edge), `defaultStrength`, `instanceTtlTurns`). Every key is
tunable except those listed in `notTunable` (configuration, not strategy): `goals.maxProposals`, `planner.horizon`,
`planner.logCandidates`, `planner.planMemory`, `claimsGlory.candidates`, `factoryNetwork.candidates`; `BotParams.isTunable(key)`.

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

## Version 3: the goal DAG (in progress)

Concept: `playtests/BOT-KONCEPCJA-3.md` (diagram `playtests/BOT-DAG-v3c.png`). Big goals no longer propose actions: they boost
smaller, parameterized goals, and only the leaves propose macro-actions. The core (fragment 1):

- `GoalId` (name + canonical params, printed `name[k=v, ...]`), `Boost` (from, to, params, strength `LOW`/`MID`/`HIGH`, note),
  `Goal.boosts(g, me, ctx)`, `Goal.boostsTo()` (the declared edges), `Goal.satisfies(g, me, params)` (a boost of what already
  works is ignored), `Goal.layer()` (1 strategic, 2 capability, 3 leaves), `Goal.params()`, `Goal.isLeaf()`.
- `GoalRegistry`: the instances `name[params]`, built by the `GoalFactory` of the name on the first boost, dropped after
  `dag.instanceTtlTurns` real Turns without one (`GoalPlanner.startRealTurn`).
- `BoostGraph`: checked in `GoalPlanner.begin`; an edge to a higher layer (smaller number) or a cycle inside a layer throws with
  the edge or the cycle named; the propagation order is by layer, then topological.
- `Importances`: one propagation per decision: `imp = max(0, own) + min(dag.boostCap, Σ_source max weight × imp(from))`,
  boosts merged per source goal name by max, summed over the sources. The decision log prints, at the start of every plan,
  "importances:" with one line per goal split by source (`leaf[deck=reactor]: 2.1 = own 0 + factory-kit 1.5 + good-rocket 0.6`).
- Every edge is a weighted boost: its strength is the spec's, set in `dag.edges` (`"from->to": "low" | "mid" | "high"`, else
  `dag.defaultStrength`). `GoalPlanner` throws when a goal that is not a leaf proposes.

The leaves (fragment 2, `goals/leaf`, each with a `GoalFactory` registered by `Goals.registerFactories`; `Leaf` is their base:
own importance 0, `receive` keeps the position's boosts - the note is the label of the action asked for, the payload the
booster's plan - and every proposal carries the boosters' ids, `MacroAction.serving`, for the stuck detection, the continuation
and the stuck write-off bonus):

| Leaf | Instance | Distance | Proposals |
|---|---|---|---|
| `AcquireCardLeaf` | `acquire-card[deck, card \| not, cycle]` | `card(1, research.assumedCost)` until the card (or one more of the deck) is ours | the research of the deck; a cycle (research to sell) only when its cards can be sold before Budget Cuts |
| `AquasLeaf` | `aquas` (standing in the goal list) | `aquas(max(target, Σ amount) − aquas − spare value)` | Fundraise, research to sell (below comfort or a booster waits), sale of a spare card |
| `BoostLeaf` | `boost[cards, to, into]` (+ `reserve`) | `aquas(quote) + turns(1)` while the cards are in the Hand | the boost, then the transfer into `into` |
| `FlightLeaf` | `flight[stack, to, back, route]` (+ `risk`) | `turns(route) + aquas(tanks + FINAO) + belt risk`; the write-off without a route | the next leg: the booster's `FlightLeaf.Plan` (route, engines, tanks, assembly, FTs, the Crew boarding), else the remembered route, else its own search |
| `RefuelLeaf` | `refuel[stack, steps \| fts \| from]` | the tanks / FTs still missing; 0 for a refuel where the stack stands | tanks at the Bank, FTs as cargo, FTs handed over, the refuels on the spot |
| `DiscardCardLeaf` | `discard[card, discard]` (+ `n`) | `turns(1) × min(n, cards of the kind in the Hand)` | the sale (two with the Free Trade Act), a discard only with `discard=yes` |
| `CubesLeaf` | `cubes` (+ `n`) | `turns(1) × (n − delegates)` | a Fundraise that elects a delegate |
| `WriteOffLeaf` | `write-off[stack \| crew, cards]` | 0 (the boosters score it) | the decommissions, the Crew's Suicide |
| `AnchorLeaf` | `anchor[stack, at]` | 0 anchored or ready there, else `turns(1)` | `ops.anchor` (no push) |
| `ClaimLeaf` | `claim[stack, site]` | 0 claimed or a prospect possible there, else `turns(1)` | the prospect (lowest ISRU option, Luna only as 1st Player), the Claim Jump where legal |
| `IndustrializeLeaf` | `industrialize[site]` | 0 our Factory or possible there, else `turns(1)` | `ops.industrialize` (v2's pair without an engine clash), `ops.nanofacture` |
| `ColonyLeaf` | `colony[site]` | 0 with the Colony or a founder there, else `turns(1)` | the Colony by the Crew (no glory chit aboard) or a Human Colonist, Homesteading |
| `PromoteLeaf` | `promote[card=uid, at]` | 0 promoted or possible there, else `turns(1)` | `ops.promote` at our Colony / Lab |
| `ElevatorLeaf` | `elevator[site]` | 0 built or possible, else `turns(1)` | `ops.epicHazard` with the first cube offered |
| `EtProduceLeaf` | `et-produce[site, card \| deck]` | 0 produced or possible, else `turns(1)` | `ops.etProduce` with one extra card per Engineer (2C1d), `ops.deliver` without Module 1 |
| `TransferLeaf` | `transfer[from, to, cards]` | 0 (the booster scores it) | `actions.transfer` of the cards between two stacks on one Space |
| `BuildBernalLeaf` | `build-bernal[card]` | 0 | `actions.buildBernal` at the Home Bernal (2B1b) |
| `RocketFigureLeaf` | `rocket-figure` | 0 | the Crew into a Rocket at the Bank (the final Rocket VP) |
| `FutureAttemptLeaf` | `future-attempt[future]` | 0 | `ops.epicFuture` with FINAO while the engine reports the Future ready (1D) |

The Colonists (2C1, `goals.ColonistUse`): a Colocated Industrialist with its free action unused makes the anchoring, the
industrialization and the nanofacture free actions, a Prospector the prospect and the promotion - the leaves send the free flag
and propose them with the Operation used too. A free prospect always runs: `FreeActions.freeProspects` at the start of every
Turn (real and simulated), outside the scoring, like the Glitch repairs.

The capability goals (fragment 4, layer 2, `goals`, base `Capability`, factories in `Goals.capabilities`; no proposals, their
`satisfies` is "this already works"):

| Goal | Instance | Distance | Boosts |
|---|---|---|---|
| `SupportChainGoal` | `support-chain[card]` | `card(1)` per support deck still missing (owned supports count) | `acquire-card[deck, card=top]` HIGH when the top helps, else `acquire-card[deck, cycle]` LOW |
| `GoodRocketGoal` | `good-rocket` (standing, v2 better rocket) / `good-rocket[net \| mass]` | v2's ship quality / the net still short | research, `support-chain[thruster]`, the kit's boost or a sale |
| `FactoryKitGoal` | `factory-kit[type]` | v2 FactoryGoal stages 1-2 (kit research, boost) | `robonaut`, `acquire-card` HIGH, `boost` / `discard` MID |
| `RobonautGoal` | `robonaut[isru]` | `card(1)`, or the owned one's support chain | `acquire-card[robonaut, feature=isru<=Y]`, `support-chain` HIGH |
| `BernalKitGoal` | `bernal-kit[card]` | the missing chain (v2 bundle choice, validated by the route home) | a generator MID, `support-chain[bernal]` HIGH |
| `TransportGoal` | `transport[cargo, stack, to, route]` | the cargo's boost + the route's Turns | `boost` MID, `flight` HIGH, `refuel` MID, `glitch-repair` MID, `good-rocket[mass]` MID |
| `CrewHomeGoal` | `crew-home` (standing) | v2 | `flight[bank]`, `refuel`, `write-off` once stuck |
| `GlitchRepairGoal` | `glitch-repair` (standing) / `glitch-repair[stack]` | v2, per stack | `flight` LOW |
| `IsotopesGoal` | `isotopes[n]` | `aquas(n - isotope FTs)` | a GW thruster / a refinery of the iso-standard MID |

`HomeRoutes` holds the Bernal Stack's engines and routes home (shared by the Home Bernal, the Bernal kit and the transport).

The strategic goals (fragment 5, layer 1: Home Bernal, factory network, claims and glory, Colonies, second Bernal, endgame,
politics, Futures, plus the hand hygiene and the flare) propose nothing: each has its own importance (in time) and distance (in its
own units) and asks the capability goals and the leaves (`goals.Asks`) for every step.

**Coarse strategic distances** (fragment 5b, BOT-KONCEPCJA-3 section 2): the distance of the Home Bernal, the factory network,
claims and glory, the Colonies and the second Bernal is the sum of fixed VP-equivalents of the stages not yet done (the
`stageValue` / `stageShare` table of each section, the reasoning in its `_doc`); a stage is done when the capability or leaf behind
it delivers. No card price, Aquas, route Turns or belt risk enters a layer-1 distance: those are the capability goals' and the
leaves', which inherit the importance by the boosts. The Home Bernal and the factory network keep the v2 stage reading as their
price (`Assessment.price`), which only chooses the asks (the Site, the write-off) and is printed in the status line.

| Goal | Stages (value) |
|---|---|
| `HomeBernalGoal` | kit 3 (a bundle that flies home owned) · money 1 (its boost and fuel money in hand) · atOrbit 4 (ready to anchor in a free Home Orbit) · anchored 2 - sum 10 = `homeValue` |
| `FactoryNetworkGoal` | kit 1.5 · money 0.5 · atSite 2 · claimed 1 · built 1 - sum 6 |
| `ClaimsGloryGoal` | the target's VP × reach 0.5 (on the Site / the chit aboard) · score 0.5 (the parade / the Claim) |
| `ColoniesGoal` | each bare Factory's Colony VP × atSite 0.4 (a founder there) · founded 0.6 |
| `DirtsideBernalGoal` | card 0.5 · built 1.5 · atAnchorage 1 · anchored 2 - sum 5 |

**One owner per cost.** Every cost is priced by one goal; the planner counts a distance gain once. A leaf of no own importance
boosted by a capability goal is that capability's *executor* (`Importances.executor`, "(executor: …)" in the importances log):
it proposes, but its distance gain is not scored - the capability's own distance moves by the same step. A capability boosted
by another capability keeps its gain (it is the specialist for its part).

| Cost | Owner | Not priced by |
|---|---|---|
| a Bernal's support decks, deck by deck (the generator included) | `support-chain[card=bernal]` (boosted HIGH by `bernal-kit`) | the Home Bernal (coarse), `bernal-kit`, `acquire-card` under it (executor) |
| the Bernal card, the boost's cost and the fuel money; a generator that makes a supported Bernal fly (no support missing, every set rejected by its route) | `bernal-kit` | the Home Bernal (coarse), `acquire-card` under it (executor) |
| a factory kit's cards but the robonaut (refinery, supports), its boost quote | `factory-kit` | the factory network (coarse), `acquire-card` / `boost` / `discard` under it (executors) |
| the engine gap of the good rocket (thruster, supports, the boost's cost) | `good-rocket` | `acquire-card`, `boost`, `discard` under it (executors) |
| a robonaut card (asked by the front or the kit) | `robonaut` | `factory-kit` (it counts no robonaut deck), `acquire-card` under it (executor) |
| a robonaut's supports | `support-chain[card=robonaut]` (boosted by `robonaut`) | `robonaut` (0 once one is owned) |
| a cargo's boost and its flight (Turns, tanks, FINAO, belt risk) | `transport` | the strategic booster (coarse), `boost` / `flight` / `refuel` under it (executors) |
| the Crew's way home | `crew-home` | `flight` / `refuel` under it (executors) |
| a glitched stack's repair trip | `glitch-repair` | the goals that boost it (no penalty in the coarse distances) |
| a flight a strategic goal asks directly (claims and glory) | `flight` | the claims goal (coarse) |
| the Aquas in hand (short of a target) | `aquas` (own importance: never an executor) | `factory-kit` and `good-rocket` (they price the boost's cost, not the money short of it) |
| a research a strategic goal asks directly (a Bernal card, the second Bernal) | `acquire-card` | the Home Bernal / second Bernal (coarse) |
| delegates, a Colony, a Claim, an industrialization, an anchoring | the leaf (`cubes`, `colony`, `claim`, `industrialize`, `anchor`) | the strategic booster (its stage moves only when the leaf delivers) |

**Plan memory.** A stored plan's next Turn is re-validated on the real state before it runs (`GoalBot.dryRun`): every
macro-action is checked and dry-run in order on a `Simulator`, and one that hits a hard `Invariants` rule fails the Turn even
when it carries on (a flight whose landing would break the liftoff reserve stops early in the dry run); the log says
"stored plan dropped: invariant <rule>: …" and the bot re-plans.

**The site map** (`FactoryNetworkGoal.siteMap`, section `siteMap`): `Site -> want` for every Site free for us, the product of the
body's weight (`wType`: Mars, Ceres, Vesta 3), the wanted type (`factoryNetwork.wantedTypeBonus`), the far zones' reach
(`wZone`), the hydration against our best robonaut's ISRU (`wHydration`, double when it works), our cards of the Site's type
(`wCards`), the Powersat privilege (`wPowersat`), a rival's stack near (`/ (1 + wCompetition)`) and Size 2 or less (`wSafety`).
Its first `factoryNetwork.targets` Sites set the robonaut's ISRU and the good rocket's net the network asks for.

## Stage 2 and later

Factory expeditions with the route cache, the harness with seeds and the golden-decision tests, elevators, second
Bernal, isotopes, the endgame conversion, the HTTP adapter and the hybrid mode.
