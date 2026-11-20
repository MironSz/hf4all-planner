# HF4A bot

A deterministic, parameterized player for `hf4all-game`, living in the engine's process (no HTTP in the loop). The current bot
is the **v3 `GoalBot`**: a DAG of goals with delegation (concept `playtests/BOT-KONCEPCJA-3.md`, diagram
`playtests/BOT-DAG-v3c.png`) on top of the dry simulation of `playtests/BOT-KONCEPCJA-2.md`. The stage-1 `Bot` (projects,
`playtests/BOT-KONCEPCJA.md`) is kept as a baseline (section "The stage-1 bot"). Starting values of the parameters:
`playtests/2026-10-ai-game-3/WNIOSKI-GRA3.md`.

## Run a game of three bots

From `hf4all-game/server` (the planner's sources are compiled in, see `pom.xml`):

```
mvn -q -B compile
java -cp "target/classes;%USERPROFILE%\.m2\repository\com\google\code\gson\gson\2.11.0\gson-2.11.0.jar" com.hf4all.game.bot.BotGame 7 target/bot-game-7.log
```

Arguments: `[seed] [log file] [params file]`. The v3 `GoalBot` plays by default (`-Dbot.kind=goal`); `-Dbot.kind=stage1` plays the
stage-1 `Bot`. The game is the standard one of the playtests (`BotGame.Config.standard`): 3 players (CW, CY, CP), 7 cycles,
Modules 0-2 and Futures, no Module 4 (contracts, the isobank and Isotope monetization are not modelled by the bots). The run prints
the scores; the decision log goes to the file. In code, `BotGame.play(config, params, log, maxActs, factory)` takes a `BotFactory`:

```java
BotGame.play(BotGame.Config.standard(7), List.of(BotParams.defaults()), log, 200_000,
        (seat, params, routes, l) -> new GoalBot(seat, params, routes, l));
```

`GoalBotTest.standardGoalsAnchorHomeBernals` plays seed 7 this way and writes `target/goal-bot-standard-7.log`: per real Turn each
goal's status line and the importances (once per Turn, each split by source), per plan the candidates of every decision (the best
`planner.logCandidates`, 3, with every goal's contribution), the commands and the engine's log lines.

To try the current bots from the middle of a game, dump its state and resume from it:

```
java -cp <as above> com.hf4all.game.bot.DumpState 7 46 target/y46.json target/dump.log
java -cp <as above> com.hf4all.game.bot.ResumeGame target/y46.json 60 target/resume.log
```

`DumpState` replays the 2-seat test game (`BotGame.Config.twoSeats`) from its seed to the start of a year, `[seed] [year] [state.json] [log file] [params file]`. The replay
gives the same game only with the code and parameters that played it. `ResumeGame` plays real commands from the state to the start of a year, `[state.json] [until year] [log file]
[rng or -] [params file]`; another rng rolls other dice from the same position. Its bots start with no memory of the game (stored plans and routes, stuck counters).

## How a decision is made

`GoalBot` holds the `Goal`s (`goals.Goals.standard`: the strategic goals of layer 1 and the standing `aquas` leaf). Each goal has an
importance and a distance in the VP-equivalent of `Currency`; only the leaves propose `MacroAction`s. `GoalPlanner` tries every
proposal on a `Simulator` (the real engine on a copy: no Event Rolls, best-outcome dice with a risk record, frozen rivals), keeps
the best by `Σ importance × Δdistance + hand scores − riskWeight × ΔP(all rolls succeed) × stake` (the stake: `Σ importance ×
distance` of the goals served; only the gain for an action whose failed roll costs the attempt, `GoalPlanner.EV_GAIN_AT_STAKE` - a
prospect), rejects an action that hits a hard invariant on the way, and plans `planner.horizon` Turns; the real game executes the
first Turn (kept while it validates and no new card showed on the top of a deck the plan researches, `planner.planMemory`; dropped when
a strategic or capability goal woke up or went away, when a strategic goal completed or lost a whole stage since the last Turn, or when
a goal got stuck - the simulation past such a point is the least reliable part of a plan). The
commands run against `GameOps` (the channel or the simulator) and pass the `Invariants`.

**Change 253: the progress watchdog** (`ProgressWatch`, HUB-05; the user, 2026-11-11: a bot that only buys water should do anything
that moves toward a better Rocket or more Factories). Each seat keeps a ledger of its real Turns: progress is an executed action that
serves mainly the goals outside aquas, hand-hygiene, cubes, politics and endgame and moves or changes a stack of ours (or our Sites);
water, Fundraise, sales, a research to sell and spares boosted for room in the Hand are maintenance. With the Home Bernal
ours, no Aquas short of what the last plan asked for and more than `progress.minYearsLeft` years left, a seat is stalled after
`progress.waterTurns` water Turns followed by a Turn without water (the tank filled, the ship idle) or after `progress.stallTurns` Turns
without progress. A stalled seat plans anew every Turn and its first planned Turn adds `min(bonusCap, bonus × k) ×` the decision's largest
importance (`k` = the stalled Turns) to each progress candidate - in full for the watered stack's move or change, `otherShare` of it for
the rest - until one is taken (replay g59 state-y66: stalled Y72, the Crew parked as out1 at Telesto Y73, a new Rocket with the kit flown
Y74; the base sold cards to Y77). A fill followed by its flight (g58 P0 Y46-Y48) never stalls.
Change 254 (g67-s73125 P0 Y42-Y56: the Rocket at its isotope Factory with 1 Fuel, each refuel 1 FT; every plan put the four refuels the
trip home needed behind a sale, a Fundraise or a boost for room in the Hand, and the Y48 research took the push and reset the ledger):
a research is neither progress nor a stall Turn and gets no push (a card in the Hand moves nothing until it is boosted), and a stalled
seat pulls forward the steps serving progress that its last plan put off to later Turns (`ProgressWatch.plannedLater`): they get the push
too, in full when they water the watered stack. Change 287 (g81-s24236 P1 Y20): only a put-off step that waters some stack is pulled
forward - a sale or a Fundraise crediting factory-network with the kit's money is not progress and gets no push.

## The goal DAG

Concept: `playtests/BOT-KONCEPCJA-3.md` (diagram `playtests/BOT-DAG-v3c.png`). Big goals no longer propose actions: they boost
smaller, parameterized goals, and only the leaves propose macro-actions. The core:

- `GoalId` (name + canonical params, printed `name[k=v, ...]`), `Boost` (from, to, params, strength `LOW`/`MID`/`HIGH`, note),
  `Goal.boosts(g, me, ctx)`, `Goal.boostsTo()` (the declared edges), `Goal.satisfies(g, me, params)` (a boost of what already
  works is ignored), `Goal.layer()` (1 strategic, 2 capability, 3 leaves), `Goal.params()`, `Goal.isLeaf()`.
- `GoalRegistry`: the instances `name[params]`, built by the `GoalFactory` of the name on the first boost, dropped after
  `dag.instanceTtlTurns` real Turns without one (`GoalPlanner.startRealTurn`).
- `BoostGraph`: checked in `GoalPlanner.begin`; an edge to a higher layer (smaller number) or a cycle inside a layer throws with
  the edge or the cycle named; the propagation order is by layer, then topological.
- `Importances`: one propagation per decision: `imp = (max(0, own) + min(dag.boostCap × max_source imp(from), Σ_source max weight ×
  imp(from))) / S`, boosts merged per source goal name by max, summed over the sources; `S` is the sum of the numerators over the goals
  taking part, so the importances of a decision sum to 1 (`Importances.unitSum` keeps `S`). The decision log prints, at the first plan
  of every real Turn, "importances:" with one line per goal split by source (`leaf[deck=reactor]: 0.457 = own 0 + factory-kit 0.326 +
  good-rocket 0.13`) and the raw sum `S`.
- Every edge is a weighted boost: its strength is the spec's, set in `dag.edges` (`"from->to": "low" | "mid" | "high"`, else
  `dag.defaultStrength`). `GoalPlanner` throws when a goal that is not a leaf proposes.

### The leaves (layer 3)

The leaves (`goals/leaf`, each with a `GoalFactory` registered by `Goals.registerFactories`; `Leaf` is their base:
own importance 0, `receive` keeps the position's boosts - the note is the label of the action asked for, the payload the
booster's plan - and every proposal carries the boosters' ids, `MacroAction.serving`, for the stuck detection, the continuation
and the stuck write-off bonus):

| Leaf | Instance | Distance | Proposals |
|---|---|---|---|
| `AcquireCardLeaf` | `acquire-card[deck, card \| not, cycle]` | `card(1, research.assumedCost)` until the card (or one more of the deck) is ours | the research of the deck; a cycle (research to sell) only when its cards can be sold before Budget Cuts |
| `AquasLeaf` | `aquas` (standing in the goal list) | `worth(target) − worth(aquas − Σ amount + spare value)` | Fundraise (not when it pays 0: the Paleoconservative Directive without glory chits), research to sell (below `aquas.high`, a booster waits, or no paying Fundraise), sale of a spare card ; the sale of a Black-Side card in a stack of ours at the Bank at its stock price (I3b, `AquasLeaf.blackSales`, change 178: the card returns to the Hand, so the action carries `GoalPlanner.EV_LOSES` and every goal counting on the Black-Side weighs it); change 281 (EXP-06): the least-valued sales (no income, research barred) skip a card some goal holds (`reservedCards`) - the research-barred one never takes it, the no-income one only when every sellable card is held |
| `BoostLeaf` | `boost[cards, to, into]` (+ `reserve`) | `aquas(quote) + turns(1)` while the cards are in the Hand | the boost, then the transfer into `into` |
| `FlightLeaf` | `flight[stack, to, back, route]` (+ `risk`) | `turns(route) + aquas(tanks + FINAO) + belt risk`; the write-off without a route | the next leg: the booster's `FlightLeaf.Plan` (route, engines, tanks, assembly, FTs, the Crew boarding), else the remembered route, else its own search; at the Bank the FTs carried as cargo go back to the purse first when with them the stack cannot fly (Dry Mass over 23, no room for the tanks: change 290) |
| `RefuelLeaf` | `refuel[stack, steps \| fts \| from]` | the tanks / FTs still missing; 0 for a refuel where the stack stands | tanks at the Bank, FTs as cargo, FTs handed over, the refuels on the spot |
| `DiscardCardLeaf` | `discard[card, discard]` (+ `n`) | `turns(1) × min(n, cards of the kind in the Hand)` | the sale (two with the Free Trade Act, any number with the Artificial Consciousness Future), a discard only with `discard=yes` |
| `CubesLeaf` | `cubes` (+ `n`) | `turns(1) × (n − delegates)` | a Fundraise that elects a delegate |
| `WriteOffLeaf` | `write-off[stack, cards, uids]` | 0 (the boosters score it) | the decommissions, the Crew's Suicide (asked with the Crew only by `stuck-ship`) |
| `AnchorLeaf` | `anchor[stack, at]` | 0 anchored or ready there, else `turns(1)` | `ops.anchor` (no push); the first Home Bernal takes along a Crew that would be stranded in LEO (2B3a); an anchoring with an Epic Hazard (Lofstrom Loop / GEO Elevator in a Home Orbit, 2B4f/2B4i) pays FINAO or waits for it (`EpicHazards`, change 202) |
| `ClaimLeaf` | `claim[stack, site]` | 0 claimed or a prospect possible there, else `turns(1)` | the prospect (lowest ISRU option, Luna only as 1st Player; its risk priced on the gain), the Claim Jump where legal |
| `IndustrializeLeaf` | `industrialize[site]` | 0 our Factory or possible there, else `turns(1)` | `ops.industrialize` (the robonaut + refinery pair, and its providers via the `choice` map, that leave a thruster of the stack supported - change 262; else the first pair), `ops.nanofacture` |
| `ColonyLeaf` | `colony[site, homestead]` | 0 with the Colony or a founder there (or Homesteading possible with `homestead=yes`), else `turns(1)` | the Colony by the Crew (no glory chit aboard) or a Human Colonist, Homesteading (as a Future's free action when one grants it): one proposal per Black-Side card in the Bank and Colonist given up, at most 4 × 3, so the planner keeps the card whose loss costs least (change 173) |
| `PromoteLeaf` | `promote[card=uid, at]` | 0 promoted or possible there, else `turns(1)` | `ops.promote` at our Colony / Lab |
| `ElevatorLeaf` | `elevator[site]` | 0 built or possible, else `turns(1)` | `ops.epicHazard` with the first cube offered, with FINAO (or waiting for it, `EpicHazards`, change 202) |
| `EtProduceLeaf` | `et-produce[site, card \| deck]` | 0 produced or possible, else `turns(1)` | `ops.etProduce` with one extra card per Engineer (2C1d), `ops.deliver` without Module 1; a production into the Crew's Rocket away from the Bank is refused when it is what leaves the Crew alone a way home (change 167; change 270: not where that is so already, g71 P0 Y60-Y71 at our Factory Dione) |
| `RescueLeaf` | `rescue[out, step=park \| rendezvous]` | 0 (the stuck-ship goal scores it) | the park (the Fuel into FTs, `actions.swapRocket`), the rendezvous (the relief ship's cards and FTs into the Outpost, the swap back, the FTs into Fuel) |
| `TransferLeaf` | `transfer[from, to, cards]` | 0 (the booster scores it) | `actions.transfer` of the cards between two stacks on one Space |
| `BuildBernalLeaf` | `build-bernal[card]` | 0 | `actions.buildBernal` at the Home Bernal (2B1b) |
| `RocketFigureLeaf` | `rocket-figure` | 0 | the Crew into a Rocket at the Bank (the final Rocket VP) |
| `FutureAttemptLeaf` | `future-attempt[future]` | 0 | `ops.epicFuture` with FINAO while the engine reports the Future ready (1D); rolled only where `EpicHazards` allows (War, the end of the game, change 202) |

### The Colonists

The Colonists (2C1, `goals.ColonistUse`): a Colocated Industrialist with its free action unused makes the anchoring, the
industrialization and the nanofacture free actions, a Prospector the prospect and the promotion - the leaves send the free flag
and propose them with the Operation used too. A free prospect always runs: `FreeActions.freeProspects` at the start of every
Turn (real and simulated), outside the scoring, like the Glitch repairs.

colonists-01 (2026-11-10): in 29 loop games every seat kept its one Colonist on the Home Bernal for ~60 years (301 of 310
state snapshots), and none founded a Colony. Change 186: a Human Colonist of ours at the Bank rides with the factory kit
(`FactoryNetworkGoal.riderAtBank`, in the kit ships' cargo - an Industrialist first, then a Prospector, then any; the plain kit
when no Site is in reach with it; `factoryNetwork.colonistRides`). The old separate `transport[colonist:industrialist]` ask is
gone: the flight leaf took the kit's plan first, so the Industrialist never boarded, and the transport read the Rocket's arrival
as its own. Change 187: the network's price counts the prospect's and the industrialization's Operation as free with a
Prospector / Industrialist riding with the kit or standing on the Site with its free action unused (`siteShare`,
`industrializeShare`, `prospectShare`). Change 188: a Human Colonist of ours on a bare Factory of ours founds its Colony any year
(`ColoniesGoal.colonistFounder`, `colony[site, founder=colonist]`: never the Crew before its window; Homesteading while possible, change 172) -
the dome, the Colony's delegate and the exomigration's, and a fresh Colonist at the Bank for the next kit (G3, 2A6).
Change 189 (the user's rule of 2026-11-10: an Engineer speeds ET production up, a Miner the refuels - wait, or never found, when
the gain is large): a Colonist founds only when the Colony is worth more than keeping it, `ColonistUse.founds`: vp(Colony VP) >=
`keepValue` = turns(max(0, now + (rate - mean rate) x years left)) - now: the Engineer's extra ET cards in `producePlan` (the
Factory where it saves most), the Industrialist's free industrializations of our open Claims and a kit aboard; the rates
`colonies.engineerPerFactoryYear` (x our Factories), `minerPerYear`, `industrialistPerYear`, `prospectorPerYear`, less their mean (the
replacement exomigrated at the founding). Both `ColoniesGoal` (`founderSites`) and `ColonyLeaf` apply it. Change 190: the crewless kit
ship without the Colonist is priced too when its mass moves the Dry Mass to another Fuel Strip step (any ship the mass grounds too), and the Site choice counts the
Colonist's credit on the trip (`riderCredit`: an Industrialist or a Prospector turns(1), a Miner turns(0.5)); the price's prospect
and industrialization follow the choice's cargo (`siteShare(.., choice)`). Change 191: a write-off never decommissions a Human
Colonist (a Felony the engine refuses, 2C2b); with no Crew aboard and a Felony possible its Murder/Suicide returns it to the Bank. Change 232
(colonists-02, HUB-03): a Colonist with the noAerobrake icon aboard (2C4: Calypso 2 Seed Sail and two Module 4 Colonists) keeps the craft
out of aerobrake hazards - `RocketKit.Ship.noAero` (read from the stack's cards, the assembled cards and the kit ship's cargo) and
`Routes.withoutAerobrake` (the planner does not tell an aerobrake from a crash hazard); the flight leaf drops a booster's or remembered
route through one. Seed 3327 loop g40 P0: the kit with Calypso aboard stood at #1184 from Y43 to Y84, its leg ending at the aerobrake.

### The capability goals (layer 2)

The capability goals (layer 2, `goals`, base `Capability`, factories in `Goals.capabilities`; no proposals, their
`satisfies` is "this already works"):

| Goal | Instance | Distance | Boosts |
|---|---|---|---|
| `SupportChainGoal` | `support-chain[card]` | `card(1)` per support deck still missing (owned supports count) | `acquire-card[deck, card=top]` HIGH when the top helps, else `acquire-card[deck, cycle]` LOW; change 258: a Hand support counts on its Black-Side too when a Factory of ours makes it, and a deck top helps on the side that helps (the user's rule of 2026-11-11, `SupportChainGoal.fielded` / `plus`) |
| `GoodRocketGoal` | `good-rocket` (the whole ship, created by the boosts, no importance of its own) / `good-rocket[net \| mass]` (instances of their own) | both parts of the ship / the net still short | research, `support-chain[thruster]`, the kit's boost (to the Bank, not before the Home Bernal) or a sale |
| `CruiseEngineGoal`, `LanderEngineGoal` | `cruise-engine`, `lander-engine` (listed: they work from the start) | the cruise / the lander part of the one ship, half its steps each | as `good-rocket`; only `lander-engine` answers for the Rocket's Glitch |
| `FactoryKitGoal` | `factory-kit[type]` | the kit's research, then its boost; or the kit made on its Black-Sides at a Factory of ours into the Rocket (`etKits`: the ET productions there, plus the Rocket's route from elsewhere); a kit card made on its Black-Side counts its quality against the kit on its White-Sides (`vp(kitIsruValue x ISRU + kitMassValue x Mass - etAbilityBonus x Black-only abilities)`), so the ET production that betters the kit where the Rocket stands at a Factory of ours (`etUpgrade`, change 160: Hand cards of the kit's decks made into the Rocket, the rest boosted as before) gains the whole upgrade, and the credit stays on the map (the distance may be below 0, change 161: clamped, the last card of a made kit gained nothing); one not made yet is no credit; before a pair is in sight the boost quote counts the visible top of each missing deck at its real cost (`CARD_COST` 3 only for an unseen card or a useless top's next one) and a useless top's cycle whichever deck it is (change 225: a refinery top heavier than 3 Aquas made its research read as a loss, seed 3327 g27 P1 Y24-Y33); change 261 (HUB-06): a pair that takes a generator / reactor of the Rocket's engine (its stack's thruster chains, the ship the Crew flies) gives way to a kit with supports of its own - its missing support from a visible deck top - when that costs less than the shared kit plus the engine lost; change 263 (HUB-07, the user's three options): the engine lost is the cheaper of a refit (a Hand generator / reactor whose Black-Side the Factory on a Claim of ours makes into the Rocket and that works a thruster again: the ET Turn and the card) and a rebuild (the Rocket written off, the catalog's cheapest new ship of the cards the kit does not take: its real research, making and boost over its chance, `RocketCatalog.rebuildPrice`); neither in sight, change 261's flat card + 3 Aquas per support and a Turn; change 264: the refit card is held (`FactoryNetworkGoal.reservedCards` -> `refitHeld`, never sold) while the kit shares the engine and a Claim of ours makes it, and after the industrialization while the Rocket stands dead on our Factory and the card flies it from there (GoodRocketGoal's Black-Side asks make it) | `robonaut`, `acquire-card` HIGH (also a robonaut / refinery deck top whose Black-Side a Factory of ours makes and works with no supports, when holding it lowers factory-kit + factory-network distance, change 208), `boost` / `discard` MID, `et-produce[into=rocket]` (the made kit, the upgrade), `flight` to that Factory |
| `RobonautGoal` | `robonaut[isru]` | `card(1)`, or the owned one's support chain | `acquire-card[robonaut, feature=isru<=Y]`, `support-chain` HIGH |
| `BernalKitGoal` | `bernal-kit[card]` | the missing chain (the bundle chosen by weight class, validated by the route home) | a generator MID, `support-chain[bernal]` HIGH |
| `TransportGoal` | `transport[cargo, stack, to, route]` | the cargo's boost + the flight leaf's distance from where the stack stands (the Turns left on the route, tanks, FINAO, belt risk), so every leg along the route gains; a stack gone from the map still has the asked route ahead (a write-off delivers nothing), a kit the Crew flew away from the way home on top | `boost` MID, `flight` HIGH, `refuel` MID, `aquas[amount]` MID (tanks and FINAO beyond the purse), `glitch-repair` MID, `good-rocket[mass]` MID (also without a route), `crew-home` HIGH (the kit's rendezvous) |
| `CrewHomeGoal` | `crew-home` (standing) | `turns(back) + aquas(tanks + FINAO)` on the stored route to the Bank node; with no way for the whole ship even after the refuels where it stands, the Crew alone with its cargo decommissioned to the Hand (`dropped`, played on a copy, change 167): `turns(1 + cards + refuels + route)` | `flight[bank]`, `refuel`, `write-off[cards=only]` for that drop (never with a factory kit or a GW card aboard), `write-off` once stuck |
| `GlitchRepairGoal` | `glitch-repair` (standing) / `glitch-repair[stack]` | `turns(route + 1) + aquas(tanks)` per glitched stack | `flight` LOW |
| `IsotopesGoal` | `isotopes[n]` | `aquas(n - isotope FTs)` | a GW thruster / a refinery of the iso-standard MID |

`HomeRoutes` holds the Bernal Stack's engines and routes home (shared by the Home Bernal, the Bernal kit and the transport).

### The strategic goals (layer 1)

The strategic goals (layer 1) propose nothing: each has its own importance (in time) and distance (in its
own units) and asks the capability goals and the leaves (`goals.Asks`) for every step.

| Goal | Id | Purpose | Distance (one line) | Importance | Boosts |
|---|---|---|---|---|---|
| `HomeBernalGoal` | home-bernal | the Home Bernal anchored | coarse stages `kit, money, atOrbit, anchored` (`homeBernal.stageValue`); the price (research, chain, boost, risk-aware flight, ferries) chooses the asks | `homeBernal.priority` × time factor | `bernal-kit`, `transport`, `anchor`, `glitch-repair` HIGH, `aquas` MID, transfers; a spare card's sale (`discard[card=spare]`) whenever the stage waits for Aquas, also ready to fly short of the tanks and short of a support's boost (opening-01) |
| `GoodRocketGoal` (a helper: created by the boosts; the plain instances and the cruise / lander / strong engine goals inactive until a Home Bernal is anchored with Module 2, opening-01) | good-rocket | one reusable ship, on one engine or two: a thrifty one for the way, a strong one for the landing | current ship - the soft maximum of the target ships' expected gains (change 206, the user's rule of 2026-11-10: a target's gain over the current ship x the chance of every card it lacks - `rocketCatalog.pTop` on top of its deck, `pDeep` less per card above, `pGeneric` for a support named only by its deck; a held card counts as certain, no card not held is ever planned as had); a target = its quality + steps ahead: research of the thruster, supports (bonus supports free for a deck top), boost; a card's value is how much holding it lowers this distance, so a card many good ships need - a strong modifier above all - outweighs one that completes a single ship; ET-produced Black-Sides of the Hand's cards (the factory kit's too: made into the Rocket, they fly the kit as well, change 160) and of the Rocket's own (decommissioned at the Factory and remade), up to 3 together, deck tops valued for them too; change 267 (SS-02): the set asked at the Factory where the Rocket stands must fly the Rocket from there, with all it carries (an engine of net 1 on that node: a solar generator rated at the Bank may give none in the belt); change 271 (EXP-12): a set the leaf would refuse where the Rocket stands (made, only the Crew gets home while the whole ship did before: `makeable`, played on a copy) is no target, no ask and no RocketPickup stop | `goodRocket.priority` × fade | research, `support-chain`, `boost`, `glitch-repair` |
| `CruiseEngineGoal`, `LanderEngineGoal` | cruise-engine, lander-engine | a thrifty engine (fuel per Burn below `goodRocket.thriftyFuel`, near 0 is better), a strong one (net rising from `goodRocket.targetNet` to `goodRocket.finalNet` over the game) | the part of the best ship each reads, or of its own target ship with the steps ahead; importance `goodRocket.cruisePriority`, `landerPriority` x the fade |
| `StrongEngineGoal` | strong-engine | one engine both strong and thrifty on the ship as it flies: net `goodRocket.strongNet` or more at `strongFuel` fuel per Burn or less, by `strongByYear` (the fifth cycle) | the shortfall of the best single engine, or of its target ship with the steps ahead; importance `strongPriority` rising to the year | research, deck cycling when rich, the factory kit's better robonaut, Black-Sides |
| `RocketPickupGoal` | rocket-pickup | the upgrades bought for a Rocket that is elsewhere fetched | with the Rocket away, no factory kit aboard and the ship it could have better than the ship aboard by `goodRocket.significantDrop`: the Turns to the Bank or to a Factory making a Black-Side (from the Bank too, by a one-target search; the gain is not netted against the trip: the planner weighs the Turns against the other goals), plus one; the Factory where the Rocket stands is a stop too (one Turn, change 160); none while a factory kit waits on the map for the Rocket; importance `pickupPriority` x fade x rich factor x the upgrade's share of `pickupFullGain` | refuel, flight |
| `FactoryNetworkGoal` | factory-network | Factories on the most wanted Sites (the site map) | coarse stages `kit, money, atSite, claimed, built` (`factoryNetwork.stageValue`); the price (kit, boost, Site ranked by price + `vp(wantedTypeBonus × (1 − want / best want))`, prospect, industrialize) chooses the Site; no limit but the free cubes, each next Factory times `nextFactoryShare`, the drop fading linearly to none over the last 4 cycles; the Rocket's way home before the next kit counts the refuels where it stands and the Crew's drop of the cargo (`rocketHome`, change 167: then no "stranded" reading, so each refuel gains); in the planner's search the crewless kit ships are not priced once a crewed one has priced a Site, unless the seat's last real pricing chose a crewless one (change 226, `crewlessInSearch` off; they took 63% of priceSites' searches); the laser's prospect from where the Rocket stands counts only the Sites a route on the fuel aboard lands it on, and a hub with none is no hub (change 227: g45 P0 Y65-Y72, 8 years on Radiation Belt #95 asking for a Luna prospect it could not land after); the prospect from a hub that is no Site prices the landing after it as stage 3 prices it on our Claim, one way included (change 234: g51 P0 Y51-Y80, 30 years at Lagrange #1061 with 0 fuel, the Claim's one-way landing read as a loss); with the Rocket away without the kit the kit's trip is priced from the Bank it comes home to, with the fuel its way home leaves (change 246: g57 P0 Y52-Y60, 8 years on our Factory at Elara, the flat estimate cheaper than the real price at home); a remembered laser hub reached with no landing on the fuel left keeps its trip when the step after the prospect there flies on to the Claim or refuels for it, priced in (change 268: g69 P0 Y45-Y50, the hub #646 read Q 0, the fresh search chose another hub year by year and the flight paid its route switch); a kit ship the Rocket's whole load grounds (F2a: the Dry Mass over the limit, every engine refused) flies lean - the kit, the good rocket's kit and the Colonists - the Rocket's other cards unloaded onto the Home Bernal (or the LEO Stack) at the Bank first, `transfer` (change 273: g70 P0 Y56-Y75 "the kit waits for a ship", Dry Mass 25 over 23; g66 P1 Y62-Y84 with the GW aboard, B050); inactive below `minYearsLeft` unless finishing: on an own open Claim or beside one, or the kit aboard away from the Bank with 4 years or more left (change 167) | `factoryNetwork.priority` × `nextShare` (no fade with the years left), × `beforeHomeShare` while the Home Bernal goal is active | `factory-kit`, `good-rocket[net]`, `robonaut[isru]`, `transport[kit]` (a Human Colonist at the Bank in its cargo, change 186), `industrialize` HIGH, `claim`, `aquas` MID; `transport[ship]` a Rocket left away without the Crew home; `crew-home` HIGH the Crew's Rocket away without a kit while the next kit is short of cards (stage 1, change 169: nothing else creates crew-home there); the Engineer's transport by `producePlan`; holds (`reservedCards`, change 282, EXP-06) the Hand cards of a complete kit (stage 2) beside change 264's refit card; the wanted type (the rocket goal's vote over the specs of the cards it values) breaks a tie by the cards' summed value, then by the type letter, never by the cards' order (change 296, PRG-03) |
| `CrewHomeGoal` (created by the boosts) | crew-home | the Crew at its own Bank node (`StateOps.bankNode`: the Home Bernal once anchored, else LEO) | `turns(back) + aquas(tanks + FINAO)` on the one stored route there (else the refuels first, else the Crew alone with the cargo dropped to the Hand, change 167) (`RocketKit.returnToBank`; fuel is bought only where the Bank is, `RocketKit.sellsFuel`: never in LEO once a Home Bernal is anchored, 2B3a) | `crewHome.priority`, 0 while the Crew carries a kit: the way home is in that trip's price (inactive while the Rocket is stuck: `stuck-ship` owns it) | `flight[to=Bank node]`, `refuel` |
| `GlitchRepairGoal` (created by the boosts) | glitch-repair | a glitched stack with no Human there | `turns(route + 1) + aquas(tanks)` per such stack | `glitchRepair.priority` + boosts | - |
| `EndgameGoal` | endgame | VP now in the last years | vp(delegates from free cubes in the delegates' window, the Rocket figure in the last year) | `endgame.priority` rising | `cubes`, `rocket-figure` HIGH, `discard` (the sale) MID, `colonies`, `dirtside-bernal` LOW |
| `ColoniesGoal` | colonies | a Colony on each bare Factory | per bare Factory vp(Colony VP × the shares of `atSite, founded` left) (`colonies.stageShare`); before the Crew's window only the bare Factories a Human Colonist of ours stands on, or all of them while Homesteading is possible (change 188) | `colonies.priority` rising over `colonies.years`; at least × `colonies.idleShare` earlier while nothing else is left for the Crew or while Homesteading is possible (a Black-Side card in the Bank, a Colonist, a bare Factory: no founder flies, change 172); the full `colonies.priority` before that window while a Human Colonist of ours stands on a bare Factory (change 188) | `colony[site, homestead=yes]` (change 172), the Crew's `transport` HIGH; in the window, with no Black-Side card in the Bank, `transport[ship]` home for the Rocket left away without the Crew with Black-Side cards aboard (change 174); before the window `colony[site, founder=colonist]` only (+ `homestead=yes` while possible: never the Crew, change 188) |
| `PoliticsGoal` | politics | our ideology among the leaders (Module 0) | turns(delegates our ideology trails by) | `politics.priority` (0: off) | `cubes[n]` |
| `DirtsideBernalGoal` | dirtside-bernal | a second Bernal next to our Factories | coarse stages `card, built, supported, aboard, atAnchorage, anchored, promoted` (`dirtside.stageValue`; `supported` = Operational on an anchorage and lean - no spare support aboard while it stands with the Home Bernal; `promoted` the Lab, change 170, not under Module 4) | `dirtside.priority` × (hydration + dome + Colonist + promotion bonus) / value × fade; once anchored × (promotion bonus + Colonist) / value | `acquire-card[bernal]` MID, `build-bernal`, `transport`, `anchor`, `support-chain[bernal]` HIGH (change 170: a Hand support boosted only where it lowers what it lacks on the anchorage, else its chain), transfers (the fewest Home Bernal supports that make it Operational, the spares back, the Industrialist) MID; anchored: `promote` (the Lab, 2A5e) or `colony` on the Adjacent Factory of its dome + the Crew's `transport` HIGH (change 170) |
| `FuturesGoal` | futures | Futures' printed VP | `turns(1)` while a Future is ready (FINAO attempt) | `futures.priority` × VP × rising factor | `future-attempt[future]` HIGH |
| `FreighterGoal` | freighter | a Freighter working for our Factories (M1) | stages `card, boosted, working` (`freighter.stageValue`) | `freighter.priority` | `acquire-card[freighter]`, `et-produce[freighter]` MID (a freighter enters by ET production only) |
| `ElevatorGoal` | elevator-goal | a Space Elevator at our Factory (M1 1B9) | vp(stock price) per Factory at an unbuilt elevator end | `elevator.priority` × such Factories | `elevator[site]` HIGH, `cubes[1]` LOW |
| `PowersatGoal` | powersat | Factories where a Powersat beams for a solar Rocket (M1) | vp(`powersatGoal.value`) until a Factory of ours in a Powersat zone | `powersatGoal.priority` / net thrust | `factory-network[powersat=yes]` (the site map applies `wPowersat`) |
| `GwRocketGoal` | gw-rocket | a GW thruster made, Operational and with its isotopes (M1) | stages `card, made, operational, isotopes` (`gwRocket.stageValue`) | `gwRocket.priority` | `good-rocket[gw=yes]` HIGH, the support chain, the ET production and the isotope refuel; `factory-network[type=X, gw=yes]` MID for the Factory the GW waits for (change 160: the Hand GW's Black-Side type, or with no GW card and no Factory of a GW type the deck's best type; the network takes it before its own wish, weighed by `blackSideTypeBonus`); the GW's supports also as one transfer of a whole support chain from a stack of ours, the Rocket flying to a Bernal of ours for it (change 164: a pulsed generator that needs a reactor; the Bernal's own chain stays); a GW Rocket marooned on a Site (`StuckShipGoal.marooned`) counts its made, operational and isotopes stages again, and a free GW/TW with an afterburn wants one isotope FT for it (change 165); `FuelPump` sheds the water FTs that lift a stack flying on isotopes above the F2a Dry Mass limit (change 166); the iso Factory pulls (the isotopes stage's trip) only once the GW is Operational (change 168: a non-op GW on our iso Factory never left it for its supports); the Rocket's trips take the cheapest route the invariant fuel-for-return lets fly (`RocketKit.landsSafely`) with no leg over a shut season gate (change 192: a trip to Titan: Ontario Lacus over a stop on Titan Aerostat was refused ten years); the GW path's cards are kept from other goals: a promoted card (its Purple-Side TW) is never remade on its Black-Side (`GoodRocketGoal.remakeable`, `EtProduceLeaf`, change 193), the chain of an Operational GW/TW (`gwChain`) is never in the waiting kit's write-off (change 195), and no flight takes the Crew with a glory chit to a bare Factory for a Colony before the parade (`ColonyLeaf.crewMayFound`, promotions and colonies, change 194); the commitment to the Operational GW holds only while the GW has a way home: a Rocket whose GW alone has none reads as its water ship when that one has it, and in Space also when the water's way home is clearly cheaper (`RocketKit.shipOf`, `WATER_MARGIN_TURNS`, the user's rule of 2026-11-11; change 196: g26 P0 stood 18 years at #1141 after leaving Titan on water); the planner's engine model reads a GW/TW afterburn as its printed +X (`Engines.afterburnGain`, change 197: every afterburn was +1, the Crossfire TW, +9, read as unable to lift off Titan); the GW in the Rocket at the Bank takes its TW's Purple-Side supports from the Hand along (`GwRocketGoal.twAlong`, a BoostLeaf ask of the promotions, change 228: g37 P1's TW stood non-Operational on Friederike, the pulsed generator in the Hand); a maker where the GW made into the Crew's Rocket strands the Crew does not price "made" at 1 Turn and asks no ET there (`strandsAtMaker`, change 256, PRG-01: g59 P0 Telesto 20 years); the operational stage is `min(vp × opShare, fixTurns + vp × opShare × OP_NEXT_SHARE)` (`opShare` = what the GW lacks over what it lacks alone, change 259, B043: g37 P1 never moved the exotic reactor aboard) and 0 for a promoted TW (PromotionsGoal owns it, change 257); once the GW is made it holds the Hand supports its whole Hand set needs (`reservedCards`, change 260: `Goal.reservedCards`, never spare in `AquasLeaf.spareCards` - the user's rule that an advanced goal hard-blocks the sale of its cards; g37 r37d sold the TW's radiators), and the stack supports at its place - where it stands, or at each Factory of ours that makes the Hand GW - its set needs there, for its side and its TW to be (`reservedUids`, change 265: `Goal.reservedUids`, no `WriteOffLeaf` write-off takes them; g69 P1 wrote off at Phoebe the reactors its TW made there needed); the made stage reads a Rocket the GW would push past Wet Mass 32 as not made there (change 266: `strandsAtMaker` threw out of the planner); on a Site that refuels it the Rocket's trip reads the refuels there that open it (`RocketKit.afterRefuels`) and asks them first (`tripAsk`, change 272: g75 P0's GW stood 30 years on our Factory, 5 fuel steps short of the radiator's Factory); `FuelPump` leaves the water as the Fuel when no isotope FTs are aboard to fill the tank (change 286, B052: g66 P1's GW afterburn leg was refused, 'afterburn needs 1 fuel steps'); the isotope FTs short (and the trip to the iso Factory) count only once the GW is Operational (change 295, ECO-07: g87 P0's Rocket clung to its iso Factory 28 years); the held stack supports (change 265) take the GW card itself and count a Hand support only as a Factory at that node makes it (change 298, B053: stuck-ship wrote off g87's Operational GW); an Operational GW is not promoted into a TW no support of ours works while more than `PromoteLeaf.TW_ANYWAY_YEARS` (3) years are left (`PromoteLeaf.deadTw`, change 301, B054: g84's first TW was dead on promotion); at the Bank with no isotope FTs a GW that burns nothing per Burn is previewed on water, so no afterburn (`RocketKit.withFuel`, change 302, B055), and so on a Site whose refuel gives no isotopes of ours (`Operations.isotopeRefuelOn`, change 304, B056: g66's Rocket read a GW afterburn on the water Ceres gives and never refuelled); the industrialization keeps a working GW/TW supported, not only a thruster (`IndustrializeLeaf.keepsGw`, change 311), and a shared factory kit that takes a working GW/TW's support costs at least `TW_SUPPORT_SHARE` of `promotions.twValue` (`FactoryKitGoal.gwChain`, change 312) - HUB-16: g98's Factory on Enceladus took the TW's generator; a Hand GW neither our Factories nor the plan's types (`planTypes`) make, while the GW deck holds one they do, is the card the cycle drew to sell: worth nothing, the cycle goes on (`toSell`, change 317, B049); with the Rocket away from the maker the Hand GW is ET-produced into a new Outpost there (`outpostMaker`), an Outpost GW is not yet the working engine - its operational stage is its take-over by the Rocket (`fetchTurns`, the leaf `ship-swap`: the Rocket hands the Outpost its FTs and cards - the old engine too on a Site - and the two swap, G1e; change 318); `planTypes` reads `TypePlan.target` when the type plan is on (change 319); `PromoteLeaf.deadTw` also blocks a GW our supports would make work (change 321, HUB-17) |
| `PromotionsGoal` | promotions | cards of ours promoted (M1/M2) | vp(`promotions.value`) per card with a dome (a GW: vp(`twValue`) × the steps left; change 163: the GW with the Crew on our bare Factory of the dome is "there") | `promotions.priority` × such cards, `gwRocket.priority` per GW (change 163) | `promote[card, at]` HIGH where offered, else the flight to our own Colony of the dome (change 160: a rival's needs its permission, never asked), else `factory-network[type=dome type]` MID (`gw=yes` for a GW's TW); change 257 (the user's rule: a working TW at least 10 VP): `promotions.twValue` 10, a GW's half its promotion steps, half its Purple-Side supports (`supportShare`), and a promoted TW not at work keeps that half (`idleTws`) |
| `StuckShipGoal` | stuck-ship[stack=K] (one per Rocket and Bernal Stack) | a stuck stack freed (section 9) | stake × `stuckShip.stageShare` left (`plan, help, free`) | `stuckShip.priority` × stake, once stuck for more than `stuckShip.confirmTurns` real Turns | the cheapest variant HIGH, the others LOW: `rescue[out, step]`, `transport[cargo=fts, stack=rocket, to=Space]` and `good-rocket[mass]` (LOW) for the relief ship, `flight[stack, to=water Site]`, `write-off[stack]` |
| `AquasLeaf` | aquas | money in the Bank | `worth(target) − worth(aquas − demand + spareCardValue × spare cards)`, `worth` the integral of `Currency`'s curve; proposes the research to sell | `aquas.priority` | - |

A purse above `aquas.richAbove` with a Home Bernal is rich: the rocket goals count `goodRocket.richFactor` times, `strong-engine` cycles the decks while no top helps, and A Hand card's Black-Side that betters the ship is made into the Rocket standing at the Factory (`et-produce[into=rocket]`); only Hand cards, never a card that flies. The rocket goals price a Hand card as if it flew, so they buy wherever the Rocket is; `rocket-pickup` orders the way to it. A research that lowers a rocket goal's distance by `significantDrop` or more may discard useless Hand cards when the Academia limit bars it (`acquire-card[clear=yes]`): one above `discardFromAquas` Aquas, one more per `discardPerAquas`.

**Coarse strategic distances** (BOT-KONCEPCJA-3 section 2): the distance of the Home Bernal, the factory network,
the Colonies and the second Bernal is the sum of fixed VP-equivalents of the stages not yet done (the
`stageValue` / `stageShare` table of each section, the reasoning in its `_doc`); a stage is done when the capability or leaf behind
it delivers. No card price, Aquas, route Turns or belt risk enters a layer-1 distance: those are the capability goals' and the
leaves', which inherit the importance by the boosts. The Home Bernal and the factory network keep a fine stage reading as their
price (`Assessment.price`), which only chooses the asks (the Site, the write-off) and is printed in the status line. One exception
in the factory network: a kit with no way on and no way home flies to a Site that refuels it, a Busted one too (I6.5), and refuels until our
Claim or the Bank is in reach; those Turns (`Assessment.refuelTurns`) count in its distance, as no single refuel changes a stage.

| Goal | Stages (value) |
|---|---|
| `HomeBernalGoal` | card 2 (the Bernal card owned) · kit 1 (a bundle that flies home owned) · money 1 (its boost and fuel money in hand) · atOrbit 4 (ready to anchor in a free Home Orbit) · anchored 2 - sum 10 = `homeValue` |
| `FactoryNetworkGoal` | kit 1.5 · money 0.5 · atSite 2 · claimed 1 · built 1 - sum 6 |
| `ColoniesGoal` | each bare Factory's Colony VP × atSite 0.4 (a founder there) · founded 0.6 |
| `DirtsideBernalGoal` | card 0.5 · built 1.1 · supported 0.4 · aboard 0.3 · atAnchorage 0.7 · anchored 2 · promoted 1.5 (change 170) - sum 6.5 = `value`; the importance divides by `value - promoted` (5) |

**One owner per cost.** Every cost is priced by one goal; the planner counts a distance gain once. A leaf of no own importance
boosted by a capability goal is that capability's *executor* (`Importances.executor`, "(executor: …)" in the importances log):
it proposes, but its distance gain is not scored - the capability's own distance moves by the same step. A capability boosted
by another capability keeps its gain (it is the specialist for its part). Instances that are alternatives (`Goal.alternatives`:
the flights of one stack, the robonaut readings) count only their largest gain: a leg toward three destinations is one leg.
**What counts for an action.** A gain counts on the goals the action serves (`MacroAction.servedIds`), the goals above them in the
decision's DAG (`Importances.withSources`) and the resources (`Goal.resource`: the purse, room in the Hand). A loss counts on the goals it serves and
the resources; on every goal only when the action leaves us without a card we owned. Moving away from another goal is what the Turn was
not spent on, not a loss: taxing it made "nothing", the one candidate nothing could tax, win with money and a kit in hand (seed 7 P1
Y42-Y71). "Nothing" costs `planner.idleTurns × turns(1) ×` the decision's largest importance while the Operation is free, and an action
beats it with a negative score only when some goal gains from it, or when it is the Fundraise. The plan memory does not keep a stored
Turn that does nothing or was planned with another Hand (`GoalBot.stale`).
A cost stays in a distance until it is paid: it does not appear or vanish when the last card of a kit arrives.

| Cost | Owner | Not priced by |
|---|---|---|
| a Bernal's support decks, deck by deck (the generator included) | `support-chain[card=bernal]` (boosted HIGH by `bernal-kit`) | the Home Bernal (coarse), `bernal-kit`, `acquire-card` under it (executor) |
| the Bernal card; a generator that makes a supported Bernal fly (no support missing, every set rejected by its route) | `bernal-kit` (the bundle's boost is `transport`'s, the money `aquas`') | the Home Bernal (coarse), `acquire-card` under it (executor) |
| a factory kit's cards but the robonaut (refinery, supports), its boost quote, the quality it gains by ET production where the Rocket stands (change 160) | `factory-kit` | the factory network (coarse), `acquire-card` / `boost` / `discard` under it (executors) |
| the engine gap of the good rocket (thruster, supports, the boost's cost) | `good-rocket` | `acquire-card`, `boost`, `discard` under it (executors) |
| a robonaut card (asked by the front or the kit) | `robonaut` | `factory-kit` (it counts no robonaut deck), `acquire-card` under it (executor) |
| a robonaut's supports | `support-chain[card=robonaut]` (boosted by `robonaut`) | `robonaut` (0 once one is owned) |
| a cargo's boost and its flight (Turns, tanks, FINAO, belt risk) | `transport` | the strategic booster (coarse), `boost` / `flight` / `refuel` under it (executors) |
| the Crew's way home | `crew-home` | `flight` / `refuel` under it (executors) |
| a stuck stack: its rescue or its write-off (the cards, the Crew's Suicide) | `stuck-ship[stack]` | `crew-home` (inactive while the Rocket is stuck), every other goal (they ask cards-only write-offs at most) |
| a glitched stack's repair trip | `glitch-repair` | the goals that boost it (no penalty in the coarse distances) |
| the Aquas in hand (short of a target) | `aquas` (own importance: never an executor) | `factory-kit` and `good-rocket` (they price the boost's cost, not the money short of it) |
| a research a strategic goal asks directly (a Bernal card, the second Bernal) | `acquire-card` | the Home Bernal / second Bernal (coarse) |
| delegates, a Colony, a Claim, an industrialization, an anchoring | the leaf (`cubes`, `colony`, `claim`, `industrialize`, `anchor`) | the strategic booster (its stage moves only when the leaf delivers) |

**The site map** (`FactoryNetworkGoal.siteMap`, section `siteMap`): `Site -> want` for every Site free for us, the product of the
body's weight (`wType`: Mars, Ceres, Vesta 3), the spectral type's weight (`wSpec`: V, S 2, M 0.5), the wanted type
(`factoryNetwork.wantedTypeBonus`; `blackSideTypeBonus` for the type of a Factory we lack whose Black-Sides of our cards better the
ship, `GoodRocketGoal.blackUpgradeType`), the type of a Factory we lack that makes the kit's robonaut or refinery on its Black-Side
(`factoryNetwork.kitBlackTypeBonus` per card, doubled when that Black-Side needs no supports, `FactoryKitGoal.blackTypePull`), a push Site with a thruster of ours that can be pushed (`wPushSite`), the far zones' reach
(`wZone`), the hydration against our best robonaut's ISRU (`wHydration`, double when it works), the Powersat privilege (`wPowersat`)
and a rival's stack near (`/ (1 + wCompetition)`).
In the rank a Site's want counts times its chance of a Claim (`1 / tries` of its prospect reading, change 161): the type's worth comes only with the Claim (seed 139 P0 Y36: the kit's D pull of 8 sent it to a Size 1 Site at 1 in 6, the roll failed and the Factory went C).
A kit route counts only when every leg passes the season gates of the Turn it is flown in (`GoalContext.legsOpen`, change 162: seed 23 P1 Y38, the last blue year, a 3-Turn route on fuel 0 whose later leg needed the Venus flyby stranded the kit in yellow; the search runs for the season's first year).
Its first `factoryNetwork.targets` Sites set the robonaut's ISRU and the good rocket's net the network asks for.

**The prospect** (`goals.ProspectOdds`, the user's formula of 2026-11-04): what one Operation of the kit is worth from a Space. Only the
Sites the engine offers enter it (`Operations.prospectOptions` on the kit's stack standing there, so the ISRU, Hydration, Size Roll modifiers
and rerolls are the engine's, with what flies along counted as Colocated):

```
s = clamp((Size - mod) / 6, 0, 1)                 1 when the Site cannot fail
P = 1 - (1 - s)^(1 + r)                           r: a buggy's reroll; a card's reroll and the Blink Telescope on the best target that can fail
S = 1 + (6 - Size) / 5, up to Size 6, else 1
T = (1 + our cards of its type) / (1 + our cards of the most numerous type)
V = S x T, 0 when no engine of the ship can land there
Q = sum over V descending of V x P x product(1 - P before it)
X = sum(P) - P(at least one Claim)
rank = flight price + misses + vp(factoryNetwork.prospectStake x (1 - Q)) - vp(X) + want penalty
misses = turns(factoryNetwork.missTrips x (tries - 1) x the trip's Turns), tries = 1 / P(a Claim) up to 6
```

The misses (change 218, opening-02): a missed Size Roll Busts the Site and the kit flies on to another, so each expected miss costs a trip like this one
(seed 92919 P1 flew to two Size 1 Sites in a row, both missed, first Claim Y51). A term of the rank only (the sort of the Sites and the merge of the ships), not of the stage price.

A Size 1 Site at an even chance gives Q = 1, as a sure Size 6 does. The `factoryNetwork.candidates` cut is made on this rank, so a far cluster
and a well-typed Site get priced. A Claim of ours has Q = S. Below an even chance of a Claim to land on, a trip needs the way home.

**The type plan** (`goals.TypePlan`, change 313, the user's rule of 2026-11-12): one shared score per Factory type, so the Factory we go for and the
cards we buy follow the same type. A Factory is never built to have one: a type is worth what it makes on Black-Sides and for the GW, less how hard
its easiest Site is. `TypePlan.scores` per type with an open Site: for a type we lack, the ship's gain by our cards made there
(`GoodRocketGoal.blackUpgradeGains`) + the kit's robonaut/refinery pull (`FactoryKitGoal.blackTypePull`) + `planCardWeight` per card of ours and its
`CardSideValue.upgradeGain` + `planDeckWeight` per deck card + `planGwMaker` / `planGwDome` for our GW's maker and dome type (`planGwDeck` per GW deck
card with none of ours; a Hand GW only while its maker has an easy Site, so a GW drawn to sell does not hold the plan); a type we have scores only
`- planSiteCost x (1 - ease)`. `TypePlan.target` (the readers' entry: the factory network, the GW choice, card buying) is
`FactoryNetworkGoal.planType`: the best type, the one kept from the last real Turn unless another beats it by `planMargin`. With
`factoryNetwork.typePlan` the network's wanted type is the plan's (after the GW's own ask, change 160), and it pulls the site map as a Black-Side
upgrade (`blackSideTypeBonus`). Seed 54290 g94 from Y12, A/B on ef5f990: 42/44 VP and 3/3 Factories without it, 52/49 and 5/3 with it.

**A card's sides** (`goals.CardSideValue`, the user's rule of 2026-11-12, changes 313-314): what making a card of ours on its Black-Side
gains, for the type plan's choice of the next Factory type. The first step (change 315, the user's word): `upgradeGain` is `FLAT_GAIN` = 5 for
every card with a White- and a Black-Side, 0 for one with no White-Side (GW, Freighter, robot Colonist) - the plan counts the Black-Sides a type
makes. The next step reads the rated gain, `ratedGain = max(0, value(b) - value(w))`. `value` rates a side in VP-equivalents by its deck's role (only differences are read; the roles share one support price):

```
supports  = 0.5 per support card needed (a generator, each reactor) + 0.15 per therm needed
mass      = (aquas(1) + factoryNetwork.kitMassValue) x Mass
thruster  = the good rocket's rating of a ship on it (GoodRocketGoal.estimated: fuel per Burn, net against the wanted net, Dry Mass, the water)
            against no engine + afterburn, pivots, push - supports
robonaut  = 5 x open(ISRU) - kitIsruValue x ISRU + 0.3 per raygun / buggy + etAbilityBonus x ET abilities - mass - supports
            + 1.0 when it works alone (FactoryKitGoal.alone) + 0.5 x what its thrust beats a reference thruster (t4, 3 fuel) by
            open(r) = the share of the map's Sites of Hydration r or more (all at ISRU 0, 0.85 at 1, 0.74 at 2, 0.60 at 3, 0.45 at 4)
refinery  = etAbilityBonus x ET abilities + 1.0 alone - mass - supports
generator,
reactor   = 0.25 per support subtype provided + its movement modifier (the reference thruster's rating with and without it)
            - 0.2 solar-powered - mass - supports
radiator  = the better orientation of 0.15 x therms - mass
gw        = thruster (no White-Side: no gain; the type plan weighs the GW maker type itself); freighters, colonists, the rest: 0
```

The gains over the decks: robonauts 0.5-3.5 (Quantum Cascade Laser, ISRU 0 at Mass 1: 1.75; Electrophoretic Sandworm, alone at ISRU 1: 3.3),
refineries 0.2-1.8 (alone with an ET ability ~1.7), thrusters 0.2-1.2, generators and reactors 0-1.3, radiators 0-0.45.

### Behaviours across the goals

**The second Bernal's path (DP-01 / DP-02, `dirtside.pathEnabled`, off by default; the user's order of 2026-11-17).** Rounds m1 and m2 of
the merged master (24 seats) anchored no second Bernal. With the switch on:
- *Anchorages by the glossary's Adjacent* (`DirtsideBernalGoal.anchorSpaces`): every Space a Factory of ours is Adjacent to as the engine reads
  the Dirtsides (`GameMap.adjacentSites`: through lander burns, crash hazards and decorative points). The goal read only the Factory's own
  neighbours - 67 of the 188 Sites had an anchorage (182 have one), none of the 10 Atmospheric Sites; 22 of the 24 seats had a Mars Factory.
- *The Lab stage without implants* (`labStage`): `promoted` is pursued in a Module 4 game played with `noPromotionImplants` (never under
  Module 4 before); with Module 4's augmentations project `dirtside` ends with the anchoring (`endsAnchored`).
- *After the first Factories*: a second Bernal not begun waits for `dirtside.pathMinFactories` (2) Factories of ours; projects `dirtside` /
  `dirtside-up` no longer need the promotions goal active (it is only with a Black-Side Module 1 card or a Colonist on the map), and `dirtside`
  does not start while a GW of ours is on its way to Operational (`ProjectDefs.gwOnItsWay`).
- *The card step* (`DirtsidePath`): the Bernal deck's top researched when a Factory of ours promotes it, the deck cycled (researched to sell)
  while at least `pathCycleShare` of the cards under the top do, a Hand Bernal no Factory promotes sold when it bars the research (2A7c), a
  spare card sold for the Hand's room (I2a). It takes the Turn's Operation where the Turn's actions leave it unused or spend it on money
  alone - a plain Fundraise, a spare card's sale, a research to sell (`GoalBot.withDirtsideCard`; the committed plan's rest must still
  play); after `pathCardWait` Turns with the card still not ours it is committed as project `dirtside`'s first step (one action, planned
  anew after it). Not started with fewer than `pathCardYearsLeft` years left.
- *The Site of the next Factories* (DP-02, its own switch `dirtside.pathSiteWant` > 0): the site map's factor `1 + pathSiteWant x share` for
  a Site of a Bernal's dome with a free anchorage beside it - share 1 for a Bernal card in our Hand no Factory of ours promotes, else the
  share of the deck's Bernals of the Site's dome; 0 before our first Factory and while our Factories already give the deck a way. The
  pull counts only for a priced Site within `dirtside.pathSiteTurns` (3) Turns of the cheapest priced Site's price (the user's rule of
  2026-11-18: only where the Factory is feasible in a sensible window; round d1 with the pull everywhere: 2.6 Factories per seat
  against 3.2 in the paired base games).
- *The way after the card* (DP-03, its own switch `dirtside.pathBuilt`): built from the goal's own asks, never searched for by the greedy
  planner (replay a5-s16148: built Y52 / Y57, "no concrete plan to its end" at every try of 1-130 s, never anchored). A step is a proposal
  working for the second Bernal (`GoalPlanner.proposalsFor`: its asks down to their leaves) that is no money action; the first that plays
  is taken.
  - *Before the trip* (the construction, the supports): one step at a time, as the card - beside the Turn's actions or instead of a
    money-only one (`GoalBot.withDirtsideCard`), and after `pathCardWait` Turns at the stage as a committed one-Turn plan (the next one
    after half the wait again). No plan waits for the boosts' Aquas with the Rocket held (replay a7-s16148-y58 P0: one 17-Turn plan from
    the supports to the anchoring, "fly the factory kit left out" every Turn, two Factories against five).
  - *The trip* (the Rocket to the second Bernal, the lean carrier's parking, the loading, the flight, the unloading, the anchoring): one
    committed plan built on a simulator (`DirtsidePath.build`, a Fundraise in a Turn's free Operation, pruned as every plan), of
    `dirtside.pathTripTurns` Turns at most - a longer one is tried again later. It must leave the carrier a way home: where the Rocket
    would stand at the anchorage with no route to the Bank on the fuel left, the trip is built again with 3, 6, 10 tanks more loaded at the
    Bank, and not taken when none does (game c1-s94188 P1: anchored Y59, promoted Y60, "rocket no way home" for the 24 years left). A
    trip under way (the Bernal aboard) is not dropped for a GW on its way.
  - The project ends with the anchoring (the Lab promotion is project `dirtside-up`'s). A support the second Bernal lacks on its
    anchorage is researched by the goal's own count - its stack and the Home Bernal's spares - where `support-chain` counted every support
    we own and read "supported". The lean carrier may fly on a robonaut's engine, keeps the supports its own engine needs, and the
    unloading leaves them aboard (probe from a5b-s16148 Y58: the Nuclear Drill ran on the Bernal's generator and stood dead at the anchorage).
  - *A carrier in sight* (`DirtsideBernalGoal.carrierInSight`): the supports - and the card as a committed step - wait until the Rocket
    as it is, whole or as a lean set of its cards, would lift the second Bernal on an engine of its own of at most 2 fuel per Burn (net
    thrust 1 or more on the Home Bernal's Space; no route searched). Replay a8-s16148-y58: both seats supported it (Y65, Y74), neither
    Rocket could lift it. The Hand support it takes next is held (`reservedCards`, never a spare sale) and the lightest such card is
    boosted (the stack is the carrier's Cargo).
  - *The carrier from the Home Bernal* (DP-04, its own switch `dirtside.pathHomeCarrier`): the carrier is looked for in the Rocket's and
    the Home Bernal's cards together (`DirtsideBernalGoal.homeCarrier`: the Crew, one thruster or card with a thrust triangle, at most
    three supports, fewest Home cards first); the Rocket standing with the second Bernal takes those cards from the Home Bernal (a
    transfer, before `good-rocket[fuel=2]` is asked), and the lean carrier tries that set first. Rounds d4 / d5: nine seats read "no
    carrier in sight" for up to 29 Turns with such an engine parked at their Home Bernal (probe d4-s99457 Y66 P0: De Laval Nozzle with
    Bubble Membrane and D-T Fusion Tokamak, 2 fuel per Burn, net 6).
  - *A Factory plan set aside for one Turn* (DP-05, `dirtside.pathSetAside`, 0 = off): after that many Turns of the way before the trip
    (card, construction, supports) with no Operation of its own, a committed `factory` / `factory-up` plan gives one Turn to the second
    Bernal's step (`GoalBot.dirtsideSetsAside`) and is resumed after it - its rest played again from the real position, planned anew
    if it no longer plays. GW / TW, ship-trip and contract plans are never set aside. Round d6: seven second Bernals built, none
    anchored; the supports waited up to 22 Turns while every Turn's Operation went to a committed plan (refuels, ET production,
    industrializations).
  - *The Fundraise for the way's paid step* (DP-06, `dirtside.pathFundraise`): before the trip, with no step proposed and the way's
    cheapest paid step (the construction, a support's boost into it) short of Aquas (`DirtsideBernalGoal.aquasShort`), the money
    leaf's Fundraise is the way's step - beside the Turn, committed, or on a Turn set aside (DP-05). Round d7-s64369 P0 Y54-Y60: the
    generator's boost asked with 5 Aquas held, "no step" for 7 Turns.

**The second Bernal anchored (change 170).** An anchored second Bernal is the goal's own (`DirtsideBernalGoal.anchoredSecond`): its distance is
the Lab promotion left, not all the stages again (loop g26-s87247 P1 Y76: the anchoring read as a loss, 2 -> 5, and was never chosen). A second
Bernal standing on one of its anchorages is never stuck (`StuckShipGoal`: g26 P1 Y77 wrote it off the Turn after its unloading).
The lean carrier (B030, the user's choice of 2026-11-10): when the whole Rocket cannot carry the Operational second Bernal (g24-s92919
P0 Y75: Dry Mass 23 + 9 = the 32 limit, no engine at all, while `good-rocket[fuel=2]` read satisfied), `leanKeep` finds the fewest of
the Rocket's cards (a thruster among them) that fly it to an anchorage on at most 2 fuel per Burn, and the goal asks the other cards
and all the Rocket's FTs parked at the Home Bernal (`TransferLeaf` `fts=all`); the carrier counts the FTs aboard as Cargo
(`RocketKit.enginesOfExactly` with FTs: 7 water FTs had made the lean Plug Nozzle net 0). Half the `aboard` stage counts once the
Rocket standing with it can carry it (`carrierReady`), so the parking scores. The flight goes on the Rocket as it stands
(`asItStands`: nothing assembled at the Bank, the Crew left unless aboard) - else `FlightLeaf` priced the Rocket at the Bank as the
Crew's best ship, the parked TW kit, and the real flight scored 0. The goal status shows the engines and the lean set while no carrier
flies it. Replay of g24-s92919 state-y76 to Y84: parked, loaded, flown and anchored at Lagrange #424 in Y77, P0 51 VP (45 without).

The second Bernal's tank money (change 330, DB-01): the transport priced the flight's tanks the same with the money in the purse or
not, so spending it cost the second Bernal nothing - g103-s57649 P0 Y63-Y72 and g105-s98415 P1 Y75-Y76 (replays on 9df65b6): the
Bernal aboard at the Bank, "the leg needs 6 tanks, the Bank pays for 4" every Turn, the Aquas went into TW boosts and research, and the
boosts into the Rocket left it net 0 with the Bernal aboard. Now the goal's distance adds `flightPrice`: while the Bernal is Operational
and lean on a Bank's node, or aboard, `PURSE_SHARE` (0.5) of `vp(atAnchorage + anchored)` pro rata the tanks the purse cannot pay
(`flightTanks`: the carrier as it stands where the Bernal waits, or lean), and with the Bernal aboard a Rocket that no longer carries it
(at the Bank, or away from it with no route on its fuel) costs `DEAD_CARRIER_SHARE` (0.5) more besides the whole purse share. The price counts only from a position already priced (`distanceAfter`): reaching
the stage is not charged the money short (g105 P1 Y73: else the lean support set scored below 0). So an
Aqua spent, or a card boosted into the carrier, is weighed against the Bernal's flight, and a Fundraise or a sale scores for it. A
Rocket too heavy for the Bernal aboard parks its other cards and FTs at the Home Bernal (`leanKeep` among the Rocket's cards but the
Bernal's, `bernalAboard`); until then `PARK_SHARE` (0.25) more counts, so the parking scores. The status shows "flight N tanks, purse M" or "no carrier for the Bernal aboard".

`Goals.standard` lists only the layer-1 goals and the standing `aquas` and `hand-hygiene` leaves; the capability goals are created by
the boosts (the standing good rocket is also a planner helper for card values and the site map's reach, `GoalPlanner.setHelpers`).
Room in the Hand: `hand-hygiene` (`HandHygieneLeaf`) is active while the academia limit (I2a, 4 patents in the Hand) bars research.
The goals that collect cards keep asking at the limit (`AcquireCardLeaf.available`) and each blocked `acquire-card` boosts it, so its
importance follows the strongest collector. Its distance is a Turn per patent over 3, which a spare card's sale (`aquas`) earns; it
proposes the boost of a card someone needs (to the Home Bernal once anchored, else LEO), scored `handHygiene.boostBonus` per blocked
research (at most `handHygiene.collectorsCounted`) less the cost. Before a Home is anchored only the cards of a chosen kit go up (the
rocket goals' `kitIds`, the factory kit's `countsOn`): a thruster merely valued toward a target ship is not boosted while the Bernal
waits for the Aquas; never a card of the Bernal's decks while a Bernal card waits in the Hand for its Home. With a Home only a chosen kit's
cards and the cards a goal values go up, not every card of a kit deck (opening-01: a spare generator went to the Home at double cost instead of
its sale). Before a yellow Event Roll a lone Bernal card in the Hand lets a research through the hand limit (`AcquireCardLeaf.shieldsABernal`):
Budget Cuts take the new card, not the Bernal. When that leaves nothing to
boost and no spare card to sell, the valued cards go up after all, or the Hand stays locked (`HandHygieneLeaf.valued`). Pad Explosions are not
priced yet.
**Epic Hazards** (`EpicHazards`, change 202, the user's rule of 2026-11-10): at every Epic Hazard Roll (anchoring a Lofstrom Loop / GEO
Elevator Bernal in a Home Orbit, a Space Elevator, a Future) the bot pays FINAO and never rolls, except during War (FINAO forbidden) and at the
end of the game when the shortfall cannot be raised in the Turns left (1 Aqua a Turn). The anchoring of a Bernal has no exception
(`EpicHazards.chooseAnchoring`, the user's rule: the Home Bernal never takes the risk): it pays or waits, and a Lofstrom Loop / GEO Elevator
Bernal flies to a Home Orbit only with the tanks and the FINAO in the purse. Short of the money otherwise the leaf (`AnchorLeaf`,
`ElevatorLeaf`, `FutureAttemptLeaf`) proposes nothing and its goal asks for the FINAO (the Home Bernal at stage 5 with a spare card's sale,
`ElevatorGoal`); seed 91215 P0 Y15 rolled a 1 anchoring at 91 and anchored in Y82.
A Bernal Stack away from the Bank short of a support (stage -1: an anchoring Hazard took its generator, say) is ferried by the Crew, else by a
ship without the Crew (`HomeBernalGoal.crewlessFerry`); with no thruster of ours for that ship, the thruster deck's visible top is priced as if
in the Hand and researched when it flies the ferry, else the deck is cycled (change 203; a thruster in the Hand then counts 50, above a support
of the lacked deck, so Budget Cuts and sales take a second generator first); short of the ferry's money a Hand card it does not take is sold
(change 205); with no ferry of any kind the write-off and rebuild is asked even one card from Home (change 204): the goal never asks for nothing
(seed 91215 P0 Y16-Y80: the Crew aboard the fuel-less Bernal at 91, no thruster owned, 64 years of Fundraise).
The Bernal comes first (`BernalKit.reserved`): until a Home is anchored the Bernal's support chain in the Hand (its generator and
reactor; every radiator when its Therms are short; the deck an unanchored Bernal Stack lacks) is not an owned card of the rocket
(`GoodRocketGoal.owned`), the factory kit (`FactoryKitGoal.owned`) or another card's support chain (`SupportChainGoal.ownedSupports`).
When the Bernal's own cards fill the Hand at the limit (stage 2, or the bundle at stage 3) and the Aquas are short of their boost by
`homeBernal.sellForRoomShort` or more, the kit is no delivered stage (`bundleBlocksTheHand`: the sale costs the coarse distance nothing) and the Home Bernal goal asks the sale of the least needed of them (`leastNeeded`: the shortest missing chain without it, then the
lowest card value) instead of saving for years (seed 7 P0 Y4-Y13). When the Aquas pay for the Bernal and some of its supports but
not all, the Bernal goes up with as many as they pay for (`partialBoostAsks`, the cheapest first) once that opens the research; the
rest follows into the stack at LEO (stage -1). A support never goes up without the Bernal: a Bernal in the Hand is assessed from the Hand.
The Budget Cuts limit and the flare are filters, not goals: no research right before Budget Cuts that leaves more than
`hand.maxCardsYellowEven` patents (`AcquireCardLeaf`), no money sale right before Budget Cuts that leaves patent cards in the Hand but no spare one, so Budget Cuts take the cheap card and not a kit card (`AquasLeaf.budgetCutsShield`, change 233; goal-asked sales unchanged), no leg that leaves a sheltered stack in open space before a red Event Roll
(`FlightLeaf`, `FlareShelter`), a leg that would end exposed offered with this Turn's leg to a shelter a Turn away, a stack that has flown paying this year's flare where it stands in its route price (`RoutePrice.flareNow`, sim-vs-real 04), and the soft invariant `flare-exposed`. The Kreutz Sungrazer melts its Factory and every stack on it when the yellow season ends (`Sungrazer`, change 171; the user's rule of 2026-11-10: the lowest weight, a huge penalty for its effect): the lowest want of the site map, and while a perihelion comes before the game's end vp(`Sungrazer.PENALTY` 30) on its rank (a Claim of ours there not first, no refuels toward it) and on a claim tour's landing there; a landing on it in the year of a perihelion is the hard invariant `kreutz-perihelion`, and a stack ending the Turn there in that year the soft one. The factory kit's rendezvous: one Rocket flies at a time, so while it is away from
the Bank node without the kit, the kit stays in the Hand and the transport asks `crew-home` HIGH with the Crew aboard, else the Rocket's flight home (once the kit is aboard the
Rocket it flies on leg by leg, `FactoryNetworkGoal.kitAboard`); a kit boosted that waits more than
`transport.maxWaitTurns` real Turns (`Goal.realTurn`) is written off to the Hand (`write-off[cards=only, uids]`) only when the Rocket has
no way home - no route on its fuel, none after its refuels, none for the Crew alone with its cargo dropped (`FactoryNetworkGoal.rocketWayHome`, change 198, the drop change 167: while it can come home the
kit waits at the Bank, the write-off would throw its boost away and the Hand's room-making boosts it again; seed 37553 g28 P1 Y43-Y66,
twice written off, three times boosted again). No hoarding: the
`aquas` leaf's curve is nearly flat above `aquas.high` free Aquas, the never-wait rule takes a research over a Fundraise
above `aquas.high`, and from `endgame.conversionYears` the endgame asks every free cube as a delegate and the construction of a Bernal
card in the Hand (`build-bernal`, its figure's VP).

Free actions taken at the start of every Turn (real and simulated, `FreeActions`): contract steps, Glitch repairs with a
Human present, the free prospects; after every flight the glory chit where the Crew stands (`FreeActions.gloryPickup`). Every capability goal adds `Glitches.penalty` for a glitched stack it relies on; every goal boosts `glitch-repair` for it (the strategic distances leave it to that boost).

**A Bernal's belt risk.** A home flight prices its Belt Rolls roll by roll (`HomeBernalGoal.beltLoss`, the average over the six rolls,
`× planner.riskWeight`): a card comes back to the Hand and a heavy radiator ablates (`Actions.decommission`, played on a copy), so a
stack that still flies loses nothing, one without power pays the ferry of the missing support to the belt (`ferryAssessment`), at most
the rebuild, and the Bernal card pays the rebuild. `homeBernal.maxBeltLossP` is a limit for the Bernal card alone. A stack in repair is
written off only when the repair costs more than the rebuild: its coarse distance alone favours giving up (seed 7 P0 Y36).

**Write-off instead of "unreachable".** A goal that sees no route for one of its stacks prices giving the stack up
(`goals.WriteOff`): `turns(2) + aquas(the cards' boost cost + fuel and FTs lost) + the Crew aboard` (`turns(1) +
writeOff.felony` when a Felony is possible, else `writeOff.strandedCrew`), plus its own stages rebuilt from the Hand. The
write-off is a real macro-action too: voluntary decommissions to the Hand (the Bernal card last), then the Crew's Suicide
when a Felony is possible. `Currency.UNREACHABLE` is left for what is impossible in principle (no cube for a Factory).

**Stuck detection** (`GoalBot.stuckCheck`). A goal whose distance stays unchanged with none of its actions run for
`planner.stuckTurns` real Turns is stuck: it re-targets once (`Goal.retarget`: another Site, orbit or ship); still stuck,
or with no other target, its write-off actions score `writeOff.stuckBonus` more. The log says "stuck: <goal> since Y…". Only
a goal that had proposals counts (a goal with nothing to do is not stuck). A kit is not boosted again while the Crew cannot
reach a Bank. A stuck *stack* is the stuck-ship goal's alone (below): no other goal asks a write-off that takes the Crew.

**The stuck-ship goal** (`StuckShipGoal`, BOT-KONCEPCJA-3 section 9, section `stuckShip`). A stack (the Rocket, a flying Bernal) is
stuck when it stands away from the Bank node, our Factories and any Space where it refuels now, and no route of the planner's budget
takes it, nor the Crew alone with the cargo dropped, to one of them with the fuel aboard (`StuckShipGoal.stuck`, memoised per
position). Once it was in trouble (stuck, or parked for its rescue) at the start of more than `stuckShip.confirmTurns` real Turns in a
row, `stuck-ship[stack=K]` is active with importance `stuckShip.priority × stake` (the stake: the write-off cost, a Turn per card to
research again, the Crew stranded, `writeOff.strandedCrew` 0.5). It prices three variants and boosts the cheapest HIGH, the others LOW:
the **rescue** (the Rocket only: park it as an Outpost where it stands with `actions.swapRocket`, its Fuel changed into FTs first; a
relief Rocket built at the Bank from the Hand's cards, without the Crew, carrying the FTs the merged ship needs, flown there as a
`transport`; the rendezvous: the relief ship's cards and FTs into the Outpost, the swap back, the FTs into Fuel - priced by the relief
route's Turns, the FTs, tanks, the boost and FINAO, absent when no relief ship from the Hand reaches the Space within
`planner.maxTurns`); the flight to a **water** Site in reach where an Operational ISRU card aboard refuels (no Claim needed, I5b; the
landing keeps the liftoff reserve; there it is no longer stuck); the **write-off** (the cards to the Hand, the Crew's Suicide when a
Felony is possible), whose cost is its hand score so the stake nets against it. While the Crew is in a parked Outpost, crew-home leaves
it to this goal, and the relief Rocket (`FlightLeaf.craftNode`, `RocketKit.assemble`) is assembled at the Bank without the Crew.
While the rescue with its relief flight still ahead is the cheapest variant, the Rocket flies nowhere else (`StuckShipGoal.reliefDue`,
checked in `FlightLeaf.propose`, change 161): the relief ship is the only Rocket, and the factory kit flown "without the Crew" in its
place left the Crew in the Outpost for 20 years (seed 139 g05 P1 Y55-Y75); after the rendezvous the merged ship flies the trips.
A Rocket with the Crew aboard on a Factory of ours is stuck too when no fuel takes it to the Bank - not on the fuel aboard, not after the
refuels there, not for the Crew alone (`StuckShipGoal.crewMarooned`, change 199: seed 3327 g27 P0 Y58-Y79, the Crew's Rocket on our
Factory at Prospero with an empty tank and no way home after the refuels held the Rocket slot for 21 years); its **outpost** variant parks
it there as an Outpost (`writeOff.strandedCrew + turns(1)`: the Crew left behind is a small minus next to the next Factory), so the next kit
flies on a Rocket assembled at the Bank without the Crew.
**Change 235: a refuel where the ship stands.** It puts all its FTs aboard as cargo first, and the engine refuses it when the Wet Mass chit
would pass 32 on the red line (F3a). `RocketKit.stepsAfterRefuels` stops at the first refuel that does not fit, where `stepsAfter` (the
Bank load) only caps the chit. `afterRefuels` and the factory network's refuels to a Site read it (seed 91215 g42 P1 Y58-Y76: Wet Mass 26
and a 7-FT Factory refuel. "1 refuel, then home" was read while the engine refused every refuel, and the Crew alone, 2.5 Turns from home,
was never asked to drop its cargo; the kit waited 18 years).

**Change 237: the dead Rocket holds the Rocket slot.** A Rocket without the Crew, stuck away from the Bank with no engine or no fuel
that lifts it home, keeps the boosted kit "waiting for a ship". `FactoryNetworkGoal.deadView` is the position after its write-off (its
cards in the Hand, the slot free). While it holds, the network prices the kit no better than that position plus the write-off
(`WriteOff.cost`), counts the write-off in `rocketHome` whoever is current (the planner reads its distances after the Turn), and asks the
write-off (`write-off[stack=rocket]`, the stuck-ship goal's) so the planner counts the network's gain beside the rocket goals' losses
(seed 28137 g62 P0 Y28-Y40: the industrialization took the Pulsed Inductive's generator and reactor at Eichsfeldia; the wait read 6.11,
the write-off 7.23, and the kit waited 13 years; with the change the Rocket is written off Y34 and the Factory on Vesta comes Y41, not Y43).

**Change 238: the dead GW Rocket is parked on its Factory** (B027). Change 136 kept a Rocket holding our GW on our Factory from ever
being stuck (a write-off only sent the GW to the Hand to be made again), so a GW Rocket without the Crew and with no engine held the
Rocket slot for good. `StuckShipGoal.gwParkSlot` lifts that exemption for such a Rocket while an Outpost slot is free and no Hand support
of the GW is ET-produced at that Factory. Its cheapest variant is then the park (`rescue[step=park, drop=gw]`, a Turn): the kit's cards
(robonauts, refineries: `gwParkDrop`) go to the Hand, and the GW with its supports and Colonists stays on the Factory as an Outpost.
Change 306 (B057) lifts it too for a Rocket no fuel takes home (`crewMarooned`, change 199) while no support of its GW is ET-produced
there (`gwFixHere`): it waits for nothing and holds the Rocket slot. Seed 54290 g94 P0 Y68-Y84, the Operational TW Dusty Plasma on our
Factory at Enceladus with no route home was never stuck, and the kit in the Hand waited 16 years for a ship.
The factory network's `deadView` reads that position and asks the same park. `GoalPlanner.leavesFactory` no longer counts a swap in place
as leaving the Factory, so the rocket goals' losses do not sink the park (seed 1451 g69 P1 Y58-Y76: the non-Operational Crossfire,
a robonaut and a Colonist in the Rocket on our Factory at Titan, the kit at the Home Bernal waiting 18 years; network 6.02 -> 4.21).

**Change 239: a refuel is priced on the grade it leaves in the tank** (SS-03). `RocketKit.gradeAfterRefuel` follows `RefuelLeaf`:
water into an isotope tank with Fuel left stays FTs (no Fuel), into an empty one it is the Fuel and the tank is water. `bestRefuel` takes the
option with the most FTs that adds Fuel. `afterRefuels` routes the ship that burns it (`onGrade`: a GW that burns only isotopes has no
thrust on water). The factory network's `refuelToSite` plays the refuels on a copy as the leaf does. `refuelFirst` reads the Site after
the refuels whenever there is one: after them the position reads that flight, never the way home on the estimate of the way out.
Seed 73125 g67 P1 Y61-Y76: the Crew's Rocket with the Operational Amat-catalyzed GW and the kit on our Factory at Dione, the isotope tank
empty. "1 refuel, then the kit to Oberon" (1.36) was read on the GW, but the Factory's water left only Hyperion (2.28), so the refuel
scored a loss every year (61 Aquas hoarded). With the change P1 refuels Y66, prospects Hyperion and #1148, and has its 4th Factory in Y71.

**Change 240: each refuel toward our Claim saves its Turn** (HUB-09). `refuelForClaim` priced "n refuels, then our Claim" from its own
terms, and the flight stage after the refuels could cost the same: then the last refuel gained nothing. Its price is now no lower than the
refuels' Turns plus the network's reading of the position after them, played on a copy (`refuelOnce`, shared with `refuelToSite`). Seed
14375 g74 P0 Y33-Y84: the Crew and the laser kit on Busted Minerva, our Claim on Ceres one ISRU refuel away; "1 refuel, then Ceres" and,
after the refuel, "fly the kit to Ceres (out 1 Turns)" both read 0.50, so the refuel scored 0.000 for 51 years (0 Factories, 90 Aquas).

**Change 283: a failed rescue is no rescue** (HUB-11). The relief ship standing beside the parked Outpost is the "rendezvous due" variant
only while the merged ship reaches a help point: its best engine there on the FTs and Fuel of both stacks (`mergedReachesHelp`). Otherwise
there is no rescue variant, and the stranded relief Rocket's write-off (change 95) and the Outpost's come back. `rescueBy` now reads the
merged ship's engines at the stuck Space, not at the Bank. Seed 83235 g78 P0 Y61-Y69: the relief ship (Dumbo) reached the Crew at
Lagrange #354 with 1 fuel step on a plan of "0 FTs"; the rescue read 0, the rendezvous -0.06, and the kit waited for the Rocket slot 10 years.

**Change 284: no relief ship in flight that cannot take the merged ship on** (HUB-11). The Rocket on its way to the parked Outpost is the
"relief ship in flight" (and `reliefDue` holds every other flight of it) only while the merged ship reaches a help point on the Fuel the
Rocket has left on arrival (change 283's check, read at the route's end). Seed 83235 g78 P0 Y58-Y61: the Rocket left with the kit for
Aegis moonlet (8 tanks), was turned to the Crew's Outpost at Lagrange #354 as the relief ship, arrived with 1 fuel step and was written
off; the kit's trip was lost. Fragment9Test's valuable Crew is priced 5 (the write-off at 2.5 now beats the rescue, 4.02 to 5.31).

**Change 285: a parked Outpost does not hide the dead Rocket.** `FactoryNetworkGoal.deadView` reads the Rocket with `stuck` unshielded:
the shield reads a Rocket beside a parked Outpost as its relief ship, so an engineless Rocket on our Factory never held the slot while the
Crew waited in an Outpost elsewhere (seed 83235 g78 replay from Y54: the kit industrialized on #350 Y59, the next kit "waited in the Hand" to Y71).

**Change 299: the Crew's Outpost keeps only the Crew** (HUB-12). When the Crew's Rocket marooned on our Factory becomes an Outpost there
(change 199), `rescue[step=park, drop=crew]` swaps it and then decommissions from the Outpost to the Hand every card but the Crew, Colonists, contract cards and a GW (the swap first: a decommission may open a decision that holds the rest of the macro)
(`StuckShipGoal.crewParkDrop`): the Crew waiting there needs none, the next kit may. Seed 60211 g88 P1 Y29: the factory kit had made its
robonaut and generator into that Rocket (SS-06, et-rocket), out1 took them with the radiator, and the kit read "missing [robonaut]" for 50
years with no Rocket built (1 Factory, 79 Aquas). With the change the kit is boosted Y37, flies Y39, and the 2nd Factory comes Y41.

**Route memory.** A multi-Turn flight (crew-home, the factory kit, the Colony trip, the second Bernal) continues on
the route it was chosen on: `RocketKit.flyTo(ops, ctx, …)` stores the rest of the route after each flown leg in
`GoalContext.remember` (by stack, Space and fuel, valid that Turn and the next), and the goals read it before a new search; a leg
the engine refuses drops it. The way home prefers a one-leg route when one is no riskier. A refuel macro-action also turns the
FTs into Fuel, so the planner scores it by the way home it opens.

**Endgame and second Bernal.** From `endgame.conversionYears` left, spare cards are sold one a Turn and the Colony trip uses the
stored route; the second Bernal's distance includes what it still has to score (figure, dome, hydration, delegate), its supports
are boosted into it in one macro-action, and `dirtside` runs into the last years (`minYearsLeft` 4).

**The Crew is an engine like any other.** No Rocket, prospect or Factory needs a Human (E5, I6, I7): the factory kit is checked
without the Crew, and its ship (`FactoryNetworkGoal.kitShips`: the kit with the good rocket's kit on the map at the Bank) is priced both
ways, with the Crew (its mass in the routes, its triangle one more engine) and without it plus `vp(factoryNetwork.crewBonus)` (the Glitch
repair, the Colony, the second engine on a heavy Site). A ship's routes may change engines leg by leg (`RocketKit.Ship.engines`, at most
three; a leg finds its engine by the spec it was planned on, `Ship.engineOf`). The way home is priced, not required: the cheaper of its
tanks and, where the kit refuels (wherever it can prospect, I6.2), one Operation of refuelling, with no fuel kept for the liftoff
(`RocketKit.needsNoReserve`); elsewhere `vp(factoryNetwork.noWayHome)` and the reserve. A Rocket left away without the Crew comes home
(`transport[ship]`), or is written off when it no longer flies. The kit's cards lying in LEO with the Bank elsewhere
(`FactoryNetworkGoal.leoCards`) load at no Bank: their recall (decommissioned to the Hand for free, then one Operation and the Aquas of the
boost) and their fetch (the Rocket flies to LEO without them, a transfer, the flight on, on one load of tanks) are priced with the whole trip,
Site by Site, and the cheaper one is taken (`LeoCards`, a note in the log gives both). `FactoryKitGoal` asks the free action of the way
chosen, as it prices them. Not modelled yet: a Glitch on a Rocket with no Human aboard waits for
the Crew's visit, and a Rocket slot held by a crewless trip keeps the Crew at the Bank (no parking by `swapRocket`).

**The two engines.** A ship may fly a thrifty engine on the way and land on a strong one (`RocketKit.Ship.engines`). `GoodRocketGoal.bestKit` weighs the Crew alone, each thruster
with its supports and the thriftiest thrusters paired with the strongest, by the sum of the parts and the steps ahead, so a second engine's mass
counts against what it brings. `cruise = thriftiest fuel per Burn x wFuel + what is above thriftyFuel x wFuelOver + Dry Mass x wMass`;
`lander = max(0, wanted net - strongest net) x wNet`. One engine good at both fills both. The Crew's triangle is one of the engines: a Crew with a strong, thirsty
engine fills the lander part until the wanted net passes it, and the cruise goal asks to replace it.

**The route's price.** A Rocket's route is chosen and enters the distances by one price in Turns (`RoutePrice`): `routePrice.flightTurn x Turns + water burnt / water per Turn
+ FINAO Aquas + P(belt loss) x (the whole ship's mass x riskMass + its black and purple cards x riskRareCard)`. Water per Turn: 1 at a Bank; on a Site the FTs of the stack's best
water refuel; elsewhere the rate of the last source it stood at (`GoalContext.waterRate`, moved on the real game only), so a leg off a watered Site never looks dearer than
staying. A trip's way back is priced at the rate where the trip starts (the refuel on a Site not reached yet is not known). Aquas short of the trip still count on top and real
purchases still check the purse. Not on this price: Bernal Stacks and their routes (`HomeRoutes`, `BeltRisk.riskAware`), contract trips (`ContractEvaluator`, deadlines), and the
route length: `planner.maxTurns` still bounds the search.

**One kit per card.** The rocket kit is boosted only with the Rocket free at the Bank, when it beats the Crew's engine by
`goodRocket.switchMargin`, and never with a card of the factory kit; a factory kit goes to the Bank only when a ship there can fly it at
once. Before the Home Bernal neither is boosted (LEO has no fuel once a Home Bernal is anchored, 2B3a), the research goes on. The remote
Home Orbits (`homeBernal.remoteOrbits`, L3) are homes only when the Crew reaches a Site from there within `planner.maxTurns`.

**Money turned into VP (economy-01, changes 176-179).** Loop games (26, bot-loop 8ac4803) ended with 41 unspent Aquas per seat (20 at Y72),
every research bid 0 or 1 and no Black-Side ever sold. Over the last `aquas.fadeYears` (24) years the free Aquas fade
(`Currency.fade`: `endShare + (1 − endShare) × clamp(yearsLeft / fadeYears, 0, 1)`, frozen with the Turn's purse; a shortfall below 0 keeps its full
price), so a Fundraise is worth less than any step that spends (change 176); a stored Turn that only fundraises is planned anew in those years
(`GoalBot.stale`: replay g24 Y76-Y79 kept a stored Fundraise plan where a fresh plan flew the Colony trip). With a Home Bernal and a free purse above `aquas.high` a wanted card is bid
up to `research.maxBidRich` (`OutOfTurn.bidCap`: the old cap + `richBidShare ×` the free Aquas above high, divided by the fade, never above the free
purse; `GoalBot.freeAquas` = what no goal asked for; change 177). A Black-Side at the Bank is sold at its stock price (change 178, above). In the last
`factoryNetwork.minYearsLeft` years the factory network stays active while its Turns ahead (`FactoryNetworkGoal.turnsAhead`: research, boost, flight,
refuels, prospect tries, industrialization) plus one fit in the years left, never with fewer than `minYearsFit` (`FactoryNetworkGoal.fits`, change 179: at Y71 nearly every seat held a ready kit and the goal went away at Y72).

**Never wait while you can buy cards.** A spare Hand card (no goal values it, never a Bernal card) counts as
`aquas.spareCardValue` Aquas, for at most `aquas.spareCardsValued` cards, in the Aquas goal and in the Home Bernal's boost money, so a research to sell (`AcquireCardLeaf.researchToSell`: the top card and its
bonus supports, sold on later Turns, a sale being an Operation too) beats a Fundraise. When "nothing" still wins with the
Operation free and `aquas.reserveForResearch` Aquas, `GoalPlanner` takes the best research candidate scored above
`planner.neverWaitFloor` (`planner.neverWait`; the plan line shows "no better move: research instead of waiting"). The
research to sell is proposed only below `aquas.high` or while a goal waits for Aquas (an `aquas[amount]` boost above the Aquas held), and never when
its cards could not all be sold before a yellow Event Roll (Budget Cuts).

**Pruning of the search** (`PlanPruning`, PRUNING-PLANERA-2026-11-04). The planner builds no tree: every proposal is tried on the live
copy, so what it wastes are trials that undo a step of the same plan (boost, take back, boost again; a flight out and back) and their
cost (a trial is a snapshot of the whole state). Three mechanisms, each behind a `planner` flag (not tunable): `pruneRevisits` - a
summary of the player's state (the goals' distances, Aquas, Isotope FTs, the owned cards, every stack's Space, fuel and cargo, the own
Claims, Factories, Colonies and anchored Bernals, the visible deck tops) is kept for the plan's start and the end of every Turn, and a
trial whose state is no better than one of an earlier Turn (every goal no nearer, no more Aquas, the cards a subset, each stack on
the same Space with no more fuel and no card it did not hold - a boost into a stack is progress - or elsewhere with no more fuel and the
same cargo, no new holding or top) scores −∞ ("pruned: no better than Turn k";
never against the current Turn's start, so a cost like the Aqua of a boost is scored normally); `skipUndo` - a registry of what the plan
did (the cards it boosted, took back to the Hand, sold and bought; where each stack stood at the end of a Turn with its cargo, fuel and
the Site's state) refuses a proposal before the trial ("skipped: undoes Turn k") when it boosts a card the plan took back, sells or
decommissions a card it boosted, sells a card it bought (the `aquas` goal's research to sell excepted) or flies a stack back to a Space
it stood on with the same cargo and no more fuel while the Site is as it was - a supply loop that changed the cargo or the Site is
legal; the proposals declare what they do in their evidence (`GoalPlanner.EV_BOOSTS`, `EV_DISCARDS`, `EV_FLIGHT_STACK`, `EV_FLIGHT_TO`);
`pruneFromStart` (off by default) - against the plan's start only, a trial after which no goal is nearer, Aquas or a stack's fuel are
lower and no resource grew scores −∞. The plan line of the decision log carries the time split (`Profile`): snapshots, restores, route
searches and cache hits, Bernal bundle trials, the goals' distances, and the trials made, skipped and pruned. That split showed the route
searches at 77 % of a plan's time, so the route cache (`GoalContext.routes`) keeps one entry per weight class (`planner.routeFuelBands`: the
thrust at the start is the same within a class) - the search made with the most fuel asked so far answers every lower fuel of the class,
`Routes.withFuel` cutting the answer to the routes that burn no more than the fuel asked and reading their fuel for that load; more fuel searches anew and replaces the entry.

**Plan memory.** A stored plan's next Turn is re-validated on the real state before it runs (`GoalBot.dryRun`): every
macro-action is checked and dry-run in order on a `Simulator`, and one that hits a hard `Invariants` rule fails the Turn even
when it carries on (a flight whose landing would break the liftoff reserve stops early in the dry run); the log says
"stored plan dropped: invariant <rule>: …" and the bot re-plans.

### The Simulator's hooks

`GameState.sim` (`model.SimHooks`, transient): `skipEventRolls` (no Event Roll; seasons, the Sunspot Cube and seniority
run), `dice` (the best outcome of every roll, with `RiskEntry(label, pFail, what)`), `visible` (the deck tops the player
could see; a card drawn from below is a generic card). `Simulator` runs commands through `Rpc.call` with snapshot
rollback and the invariants, freezes the rivals (they end their Turns, pass auctions, take the first valid choice), wins
our research auctions at 0, and keeps a route cache by season in `GoalContext`, bounded by `planner.routeCacheNodes` (change 175, memory-01: `Routes` keeps the planner's tree flattened into arrays, about 64 bytes a node instead of ~300, so the 1.5M-node budget of a seat is about 100 MB, not 450 MB; the answers are the same, so are the decisions); an answer that went through a Venus flyby or a Synodic Comet shut in the query's own years (`Routes.shutAt`) is searched again for the query's own Sunspot space (sim-vs-real 03).

### Speed of the route searches (speed-01)

A loop game spends about 98% of its time planning and 80-90% of that in the planner's searches (`Pathfinder.traverse`), most of it in a
few hundred plain searches from the Bernal spaces taking 1-20 s each. Change 213 makes the search itself cheaper with the same answers,
in the same order: a state evicted from its frontier bucket carries a flag (no bucket scan per poll), a thrust-boost alternative is spawned
once per turn-start state and needed thrust (a repeat is always refused), neighbor lists are kept per search by node and lane with the
destination index and the one-way flag, the frontier buckets hold the dominance fields in flat arrays and compare 7 of them at once
(`SearchState.dom`, one byte each) in one pass instead of two, the output Pareto of `finalPrune` compares distinct cost vectors only,
synodic gates are looked up per node index and a Site's thrust requirement is parsed once. The answer's order hangs on the exact history
of `bestFound` (a `HashMap`: an insert with `put` instead of `computeIfAbsent` resizes at another moment and reorders the endpoints), so
the map is used exactly as before. Change 214: the bot's deep copies (`Sim.copy`, the probe copies of `RocketKit` and `ProspectOdds`) go
through Gson's JSON tree (`Json.copy`) instead of a JSON string. Change 212: `-Dbot.routeTrace=FILE` writes one line per planner search
(`RouteTrace`: request, CPU time, tree size, digest of the answer; change 215: the asking call site and whether the search is for the season's first year or the departure year), and `tools-loop/ReplayRoutes.java` runs a trace's searches again with
no game, for timing a planner change in CPU time and checking its answers (`--canonical` compares what the bot reads, not the order of
siblings in the tree, which follows identity hashes in `buildResponse`). Seed 3327, full game, byte-identical to the base: about 40% less
search CPU; with `-XX:+UseParallelGC -XX:ParallelGCThreads=2` instead of the default G1 the whole JVM uses about 40% less CPU again
(the game thread pays G1's barriers, and G1's own threads compete with the other games of a loaded machine).

## Parameters

One JSON file, `src/main/resources/bot/bot-params.json` (classpath `bot/bot-params.json`), loaded by `BotParams.defaults()`; any
file of the same shape with `BotParams.load(path)` (missing keys keep the defaults). One section per goal or concern, each with a
`_doc` line that holds its formula and the reasoning behind its values (`BotParamsTest` checks that every section has one):

| Section | What it sets |
|---|---|
| `weights` | the currency: VP, Turn, Aqua and risk weights |
| `dag` | the goal DAG: `boostCap`, `strength.low/mid/high`, `edges` (`"from->to"`), `defaultStrength`, `instanceTtlTurns` |
| `planner` | the route planner's depth and the goal planner: `horizon`, `planMemory`, `continuationBonus`, `riskWeight`, `logCandidates`, `stuckTurns`, `routeSwitchTurns`, `neverWait`, `neverWaitFloor`, the pruning flags `pruneRevisits`, `skipUndo`, `pruneFromStart`, the route cache's `routeFuelBands`, `routeTargets` (a caller reading one target searches for it alone, `GoalContext.routesTo`) |
| `goals` | `maxProposals` per goal and decision |
| `homeBernal`, `factoryNetwork`, `siteMap`, `colonies`, `dirtside`, `endgame`, `politics`, `futures`, `freighter`, `elevator`, `powersatGoal`, `gwRocket`, `promotions` | the strategic goals (layer 1): priority, stage values, targets |
| `goodRocket`, `transport`, `crewHome`, `glitchRepair` | the capability goals (layer 2) |
| `aquas`, `research`, `hand`, `handHygiene`, `economy` | money, research bids, the Hand limit before Budget Cuts, room in the Hand at the academia limit, the reserve |
| `hazard`, `landing`, `flare`, `glitch`, `writeOff`, `competition` | risks and penalties: Hazard Rolls, the liftoff reserve, the Solar Flare shelter, glitches, the write-off, rivals |
| `contract`, `terawatt` | the stage-1 bot's contract loop and GW mode (Module 4 is not played by the v3 bot) |

Every key is tunable except `notTunable` (configuration, not strategy): `goals.maxProposals`, `planner.horizon`,
`planner.logCandidates`, `planner.planMemory`, `factoryNetwork.candidates`; `BotParams.isTunable(key)`.

### Weight groups and normalization

Every weight belongs to a group with an invariant (BOT-KONCEPCJA-3, section 7a); `Normalizer.normalize(BotParams)` restores the
invariants at the end of `BotParams.parse` (so on every load) and is the step to call after a tuning step or a match of human moves.
Tuning changes `log w`; the normalization is idempotent, defined for any positive values, and the bundled file is already
normalized (a section's `"_group"` maps its keys to their groups; `NormalizerTest`, `BotParamsTest.everyWeightIsInExactlyOneGroup`).

| Group | Keys | Invariant | Changes behaviour? |
|---|---|---|---|
| `priority` | every goal's own importance constant `*.priority` (19, the leaf `aquas` and the standing capabilities included) | sum = their number (mean 1) | no: the importances of a decision are a unit sum |
| `decision` | `planner.continuationBonus`, `writeOff.stuckBonus`, `planner.neverWaitFloor`, `dag.boostCap` | signs (bonus, stuck bonus >= 0, floor <= 0, cap > 0); each a share of an importance of the decision: the continued goal's own, the stuck goal's, the largest one (the floor), the strongest parent's (the cap) | the values do |
| `stage` | `*.stageValue`, `*.stageShare` | sum = the goal's VP-equivalent (`homeBernal.homeValue`, `*.value`), shares sum to 1, ratios kept | no, until a stage changes |
| `currency` | `weights.*`, `planner.riskWeight` | VP = 1 (every utility weight divided by `weights.vp`), turn and aqua in (0, 1], riskWeight >= 0 | no |
| `siteMap` | `siteMap.w*` | shape only: `wType` > 0, `wZone` in (0, 1], the others >= 0 (the want is a product read by its order and by want / the best want: a factor's scale cannot matter, so the spec's median = 1 is moot) | no |
| `edges` | `dag.strength.*`, `dag.edges` | the strongest level = 1; per source of `dag.edges` its strongest edge is at the strongest level | yes, recomputed |

The decision constants come from the seed-7 game at fragment 7 (raw units), chosen so the median decision sees the old values: the
continued goal's importance had median 7.56, so the continuation bonus 1 became 1 / 7.56 = 0.1323 of the continued goal's importance
and the stuck bonus 0.5 became 0.0661 of the stuck goal's; the largest importance of a decision had median 14.6, so the never-wait
floor -1 became -0.0685 of it; the cap 15 over the median strongest parent (12.15) became `boostCap` 1.25 (it never bound). Outside every group, as values and not weights: VP constants
(`*.value`, `homeValue`, `claimVp`), prices in the currency's units (VP-, Turn- and Aqua-equivalents such as `writeOff.felony`,
`glitch.penalty`, `goodRocket.wNet`), probabilities (`hazard.maxPWithoutFinao`, `homeBernal.maxBeltLossP`), shape factors inside one
goal's importance (`homeBernal.importanceAtAbandon`, `aquas.floor`), and every integer (counts, years, limits, Aquas).

## Action coverage

Every command of `api/Rpc.java` with what decides it in the v3 bot (BOT-KONCEPCJA-3, section 3, layer 4). Left out: Module 4
(`contracts.*`, `isobank.*`, `starship.*`, `movement.startStarship`, `ops.implant`, `colonists.resolveAge` / `resolveRobots`,
`politics.discardPartner`, `actions.roadTransfer`, `actions.airEaterFree`), `futures.resolveGrant`, `negotiation.*`, `qs.*`.

| Command | Decided by |
|---|---|
| `actions.transfer` | `TransferLeaf`; the assembly, the FTs and the Crew boarding of `FlightLeaf`; `BoostLeaf` (into a stack); `RefuelLeaf` (FTs as cargo, the hand-over); `AnchorLeaf` (the Crew into the LEO Stack); `RocketFigureLeaf` |
| `actions.loadFuel` | `RocketKit.loadFuel` (`FlightLeaf`'s tanks, `RefuelLeaf`), `BernalKitGoal` / `HomeRoutes` plans; `LegalActions` |
| `actions.ftToFuel` | `RefuelLeaf` |
| `actions.jettisonFuel` | `Flight` (down to a lighter weight class when the leg asks for it) |
| `actions.voluntaryDecommission` | `WriteOffLeaf` (`goals.WriteOff`), `AnchorLeaf` (a Rocket left in LEO) |
| `actions.swapRocket` | `RescueLeaf` (the stuck-ship goal's rescue): the park and the swap back. Legal (G1e, `Actions.swapRocket`) on our own Turn as a free action (no Operation), anywhere on the map: the Rocket slot and Outpost slot `out1`/`out2` exchange their stacks (cards, the Crew, Glitches, FTs); the Fuel Strip is flushed (G2b: changed into FTs first), an Outpost becoming the Rocket gets its Dry and Wet Mass from its cards; one of the slots may be empty; at most 2 Outposts |
| `actions.fuelToFt` | `RescueLeaf`: the Fuel into FTs before a swap (G2b) |
| `actions.murder` | `WriteOffLeaf` (the Crew's Suicide) |
| `actions.buildColony` | `ColonyLeaf` |
| `actions.claimJump` | `ClaimLeaf` |
| `actions.loadGlory` | `FreeActions.gloryPickup` |
| `actions.glitchRepair` | `FreeActions.glitchRepairs` |
| `actions.discardHand` | `DiscardCardLeaf` (`discard=yes`) |
| `actions.buildBernal` | `BuildBernalLeaf` |
| `actions.futureHomestead`, `actions.seti` | `ColonyLeaf` (Homesteading as the Future's free action) |
| `ops.startAuction`, `ops.bid`, `ops.pass`, `ops.chooseWinner` | `AcquireCardLeaf`, `AquasLeaf` (research to sell); the bids and ties `OutOfTurn` |
| `ops.research` | `Simulator` (a research in the simulation) |
| `ops.sellHand` | `AquasLeaf`, `DiscardCardLeaf` (one card, two with the Free Trade Act) |
| `ops.sellMany` | `DiscardCardLeaf` (the Artificial Consciousness Future) |
| `ops.fundraise` | `AquasLeaf`, `CubesLeaf` (with an election) |
| `ops.boost` | `BoostLeaf` |
| `ops.anchor` | `AnchorLeaf` |
| `ops.refuel` | `RefuelLeaf` (the refuels on the spot) |
| `ops.prospect` | `ClaimLeaf`, `FreeActions.freeProspects` |
| `ops.industrialize`, `ops.nanofacture` | `IndustrializeLeaf` |
| `ops.homestead` | `ColonyLeaf` |
| `ops.etProduce`, `ops.deliver` | `EtProduceLeaf` |
| `ops.promote` | `PromoteLeaf` |
| `ops.epicHazard` | `ElevatorLeaf` |
| `ops.epicFuture` | `FutureAttemptLeaf` |
| `movement.start`, `movement.step`, `movement.end`, `movement.cancel` | `Flight` (the legs of `FlightLeaf`) |
| `events.endTurn` | `GoalBot`, `Simulator` |
| `events.resolveBudgetCut`, `resolveGlitch`, `resolvePadExplosion`, `resolveFreighterDecom`, `resolveRegime`; `politics.resolveTally`, `resolveRepresentation`, `resolveMartial`, `resolveInsurance`, `resolveLegacy`, `resolveBaton`, `resolveCubeSwap`; `colonists.resolveQueue`, `resolveFreeze` | `OutOfTurn.decide` (the open decision's view, `api.Pendings`) |
| queries: `actions.dirtRefuelInfo`, `murderOptions`, `finaoCost`; `ops.canBid`, `boostCost`, `deliveryCost`, `isLuna`, `researchOffer`, `*Options`, `sizeRollMod`, `siteWater`; `movement.engines`, `thrustOptions`, `plan`, `options`, `canEnd`, `aeroSafe`, `thrusterAlive`, `freighterPlan`, `mobilePlan`; `events.endTurnProblems`, `score`; `politics.cubesInUse`, `tally`; `state.*` | read through the engine's Java methods (`Operations.prospectOptions`, `Movement.options`, ...), not as commands |
| internal: `actions.decommission`, `politics.addDelegate`, `removeDelegate`, `moveDelegate` | test primitives |

**Deliberately not** (no game of m0+m1+m2 needs them from the bot):

| Command | Why |
|---|---|
| `ops.resolveAuction` | the sealed resolution of a research auction; the bot plays the open auction (`ops.bid` / `ops.pass`) |
| `ops.sellTwo` | the solitaire Freedom Law (4G3h); the bot plays no solitaire |
| `movement.saveEngine`, `deleteEngine`, `startEngine` | conveniences of the UI; `movement.start` takes the engine card directly |
| `actions.jettisonFts` | FTs thrown away: FTs carried are always for a hand-over |
| `actions.discardFactory`, `actions.discardClaim` | give up a Factory or a Claim (G6a): a VP loss with no gain the goals model (the cubes for delegates come from the free ones) |
| `events.awardHeroism` | the table's vote for a heroism chit, not a player's action |

**Deliberately not (for now)** - for the user's acceptance:

| Command | Why not yet |
|---|---|
| `actions.phileasFogg` | cards fed to the hopper (G2c): the Dry Mass falls, the Wet Mass stays, and all the Fuel becomes dirt grade; a stuck Rocket's last reach, but only a dirt thruster burns it, which the route search would have to price per engine (no quick win) |
| `actions.dirtRefuel`, `actions.mooncable` | dirt refuel (G1c) on a Site with a Factory or an ISRU card / in LEO with the Mooncable privilege: every Fuel aboard becomes dirt grade, which the route search would have to price per engine; the Bank's water and `ops.refuel` cover the goals' flights |
| `actions.radiatorToLight` | a heavy radiator rotated to light (G1g) to shed mass: the route search assumes the boosted side; needs an engine variant per radiator side |
| `actions.swapStacks`, `movement.startFreighter` | moves of the Freighter Stack (1B4): the Freighter goal stops at a Freighter ET-produced at our Factory; Freighter delivery runs are a goal of their own |
| `movement.startMobile`, `actions.loadCube`, `unloadCube`, `swapBigCube` | Mobile Factories (1B6, 1B8): no goal moves a Factory cube yet |
| `actions.elevatorTransfer`, `actions.elevatorCube` | cargo and cubes up a Space Elevator (1B9): the Elevator goal builds it for its VP; using it is not modelled |
| `ops.dirtsideAscent` | Dirtside cards railgunned into the Bernal (2A7f): the second Bernal takes its supports by `actions.transfer` at the anchorage |
| `actions.unanchor` | a Home Bernal is never moved again (2B6d: the Bank returns to LEO) |
| `ops.prospect` (laser) | a raygun robonaut prospects every Site in reach of its Space in one Operation: the factory network targets the map's hubs (`GameMap.raygunHubs`: every Space with more than one Site in a raygun's reach, a fixed table in `data/raygunhubs.js`; `FactoryNetworkGoal.isHub`, priced by `ProspectOdds`, the way home as for its best Site) and `ClaimLeaf` sends all the targets, the best that can fail first (the rerolls go there); the Claims made are the next trip's targets (own open Claims rank first, the landing a quarter stage) |
| `ops.mineRevival` | a Busted Site revived as a Claim (I6.4): the site map skips Busted Sites |
| `ops.sellBlack` | a Black-Side card sold from a stack at the Bank (I3b): the Aquas leaf sells Hand cards only |
| `politics.lobby`, `politics.discardDelegate` | a Law in force for one Turn for a delegate (O4) / a delegate discarded: needs a valuation of the Laws per Turn |

## Rules of the implementation

- The bot never forks the game to look at dice: a dry run on a copy is used only for commands without a roll.
- A contract is bid on only with a plan from `ContractEvaluator` (`Invariants` refuse the command otherwise); the plan's
  routes come from the planner (`Pathfinder.traverse`) with the engine model of the game's own activation preview.
- The route planner is behind `RoutePlanner`; a cache (targets x hubs x weight class x season) is a wrapper to add.
- `Bot.act` does one unit of work and keeps a memo of the Turn in progress, so an auction opened mid-Turn resumes the Turn.

## The stage-1 bot

`Bot` (`-Dbot.kind=stage1`; `BotGameTest` plays seed 7 with it and writes `target/bot-game-7.log`), the baseline the v3 bot replaced.

### Layers (one class each)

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

## Not modelled yet

- Rivals' decisions in the simulation (they are frozen) and their competition beyond a light Site penalty.
- Module 4 (contracts, the isobank and isotope monetization) in the v3 bot; Futures' requirements (only Futures the engine reports
  ready are attempted).
- The safest-route proposal outside the Home Bernal goal (a Rocket's other flights take the cheapest route by `RoutePrice`).
- Budget Cuts and other events inside the simulation (the `hand.maxCardsYellowEven` filter prices them instead).
- The stuck-ship goal (BOT-KONCEPCJA-3 section 9) and the weight normalization (section 7a): later fragments.

## Tuning harness (`bot.tune`)

Plan: `playtests/BOT-TUNING.md`. Everything runs from `hf4all-game/server` after `mvn -q -B -o compile`, with the class path
`target/classes;target/gson.jar` (copy `gson-2.11.0.jar` from `~/.m2` to `target/gson.jar`) and `-Dgame.root=<repo>/hf4all-game`.

| Class | Role |
|---|---|
| `TuneGame` | one game: the candidate's `GoalBot` on one seat, the opponents on the others, a wall-clock limit -> `GameMetrics`; `main(seedsCsv, candidate.json, seat, opponent.json..., out.json)` plays in its own JVM |
| `GameMetrics` | per game: setup, commit, pool and parameter hashes, per-seat VP and metrics, costs, `truncated` / `error` |
| `ParamSpace` | the `_tune` section of `bot-params.json`: ranges, `get` / `with` (through the JSON tree, every result normalized by `Normalizer`), `clamp`, `encode` / `decode` to the unit cube, `hash`, the `_gauges` |
| `Evaluator` | `J` over (seed x seat), racing, `results.csv` append and cache; the games through a `GameRunner` |
| `ProcessGameRunner` | the `GameRunner` of the real runs: one JVM per game, `tune.parallel` at a time; a child past the hard limit + `tune.killGrace` is killed and counted as a failed (truncated) game |
| `Optimizer` | screen, coordinate ascent, (1+λ)-ES on an `Evaluator`; `TuneState` (`state-<command>.json`) makes each resumable |
| `League` | the opponent pool `tuning/pool/v<N>.json`, the held-out gate, the promotion to `bot-params.json`, the cross-play |
| `Tune` | the command line |

**Commands** (`java ... com.hf4all.game.bot.tune.Tune <command>`):

- `determinism <seed>`: the same game twice in one process; the two decision logs are compared with every `<n> ms` replaced
  (the plan timings) and the first differing entry is printed; both logs go to `tuning/determinism-<seed>-{a,b}.log`.
  `TuneTest.theSameGameTwiceGivesTheSameLog` does the same on a 2-cycle game.
- `baseline <seedsCsv>`: `BotParams.defaults()` as the candidate against a pool of the defaults, every seat of every seed,
  through the process pool; prints the per-game table, `J`, its SE, the between-seed SE and games per hour.
- `screen <seeds> [k1,k2,...]`: per key (default all) two probes - log x0.5 / x2, lin the range's bounds, int -/+ max(1, 25 %),
  clamped - each raced against the parent. A probe whose candidate has more faults per game (refusals, hard invariant hits,
  truncated games) than the parent is **faulty**: its J is the fault penalty, so it is reported, not ranked. `deltaJ` = the
  larger |ΔJ| of the clean probes, `noise` = 2 SE of that difference (the probe's and the parent's SE over their games),
  `significant` = `deltaJ > noise`. `tuning/screen.csv` (`key,lowValue,lowJ,lowFaults,highValue,highJ,highFaults,deltaJ,noise,significant,games`)
  is ordered significant keys first, then the ones within the noise, then the keys with no clean probe (their range needs
  narrowing), `deltaJ` down in each - so `top:N` takes significant, fault-free keys first. (The parent's between-seed SE is
  no noise line: in self-play against the pool's copy of itself a seed's mean margin is 0 by symmetry.)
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
A killed command resumes: `state-<command>.json` holds the command, its arguments (with the pool's hash and the commit), the next
key / pass / generation, sigma and the parent's hash, and every game already in `results.csv` comes back without being played.
A `screen` or `ascent` that finished with the same arguments does nothing, even when a later phase moved `best.json`, so a night
started again goes straight to the phase it was killed in; to screen a new parent, delete `state-screen.json`.

**The night script** `hf4all-game/server/tune-night.sh` (Git Bash): `./tune-night.sh [--hours 10] [--seeds <12 training
seeds>] [--screen-seeds 7,11,19,23] [--keys k1,k2,...] [--top 20] [--skip-es] [--dry-run]` compiles, then runs `screen`
(on the screen seeds, only the `--keys` when given) -> `ascent top:N` -> `es top:N` (on the training seeds; not with
`--skip-es`) while the budget lasts - inside a phase too: the searches get `-Dtune.deadline` (epoch ms) and stop, their
state saved, before the first trial that would start after it, so a night ends at most one trial late - and ends with `Tune diff best.json` (the
numbers that differ from the defaults, `key: old -> new`) and the `gate` of `best.json`; the log goes to `tuning/night-<date>.log`, `--dry-run` only prints the commands, `TUNE_OPTS` passes
JVM options (`-Dtune.parallel=6`) to the driver. A killed night started again with the same `--hours` keeps its budget
(`tuning/night-budget`, removed when the night ends; delete it, or give other `--hours`, for a new budget).

**System properties**: `tune.dir` (default `tuning`, git-ignored: `results.csv`, the work directory `games/` with the parameter
files and each game's console output), `tune.parallel` (default 6), `tune.timeLimit` (900 s: the time penalty starts; above
a game's 350-650 s on a loaded machine, so the load does not reach the penalty), `tune.hardLimit` (default twice the time
limit: the game is stopped and marked `truncated`, `interrupted`), `tune.cycles` (7; a shorter game is played without Futures, which always
last 7 cycles), `tune.seats` (3; fewer seats take their crews by rotation over the seeds), `tune.killGrace` (300 s: a game process still running this long after the hard limit - an act that never
ends, a machine that slept - is killed, every seat 0 VP, `truncated`, `interrupted`, the `error` names the kill), `tune.deadline` (epoch ms,
none by default: the searches stop before a trial that would start after it), `tune.childJvmArgs` (default
`-Xmx2g -XX:+UseParallelGC`), `tune.commit`.

Throughput (2026-10-28, mains power, 16 logical cores, 34 GB): a game alone takes 270-310 s; 6 at a time with
`-Xmx3g` (G1) 386 s each = 55 games/h, 6 with `-Xmx2g -XX:+UseParallelGC` 348 s = 62 games/h, 8 with `-Xmx2g` (G1) 560-630 s =
45 games/h; 12 at a time nearly filled the memory (a game's JVM takes about 1.6 GB). Memory and the 8 physical cores are the
limit, not the 16 threads.

**Objective** (BOT-TUNING section 1), per game, averaged into `J` with SE = sd / sqrt(n):
`VP(candidate) - mean VP(opponents) + 0.2 x VP(candidate) - 100 x (the candidate's engine refusals + hard invariant hits +
1 for a truncated or failed game) - 1.0 x minutes over tune.timeLimit`. Racing: batches of 4 seeds x all seats; after each
batch a candidate with `J < bestJ - 2 sqrt(2) SE(J)` is dropped.

An **interrupted** game (the wall clock stopped it, or its process was killed or failed: as likely the machine as the parameters) is
played once more at once and the second result stands; interrupted again it counts as a fault in this evaluation but never goes to
`results.csv`, so a restart plays it again. A game whose **bot crashed** (an act threw or made no progress) stays in `results.csv`
with the seat to blame: the candidate's own crash is a fault, a rival's is left out of `J`, of the faults and of the gate.

**Metrics** come from counters, not from the log text: `DecisionLog` counts per seat the refusals, hard / soft invariant hits,
the real Turns `GoalBot` decided and the **frozen Turns** among them (the chosen actions were only the plain Fundraise of
`AquasLeaf.FUNDRAISE`, or nothing; a Fundraise that elects a delegate is not frozen), and the year the seat's first Home
Bernal stood (recorded by `BotGame` after every act, with the year before the act). VP, Claims, Factories and Colonies come
from `gameOver.scores` (the live `Events.score` of a truncated game), parades = glory chits brought home, Aquas from the
final state, route searches and their milliseconds from each seat's `InProcessRoutePlanner`.

**`results.csv`**: one row per game, the header once; lists hold one value per seat joined by `;`. Columns: `commit`
(`git rev-parse HEAD`, plus `+<sha1>` of the uncommitted diff and untracked sources when the tree is dirty), `poolHash`,
`candidateHash`, `seed`, `seat`, `cycles`, `modules`, `futures`, `score` (the game's objective), `candidateVp`,
`opponentsMeanVp`, `truncated`, `error`, `millis`, `commands`, `vp`, `paramsHash`, `homeBernalYear` (-1 = never),
`frozenTurns`, `turns`, `aquas`, `factories`, `colonies`, `parades`, `claims`, `refusals`, `hardViolations`, `softViolations`,
`routeSearches`, `routeMillis`, `crashSeat` (-1 = none). The cache key is (candidate hash, seed, seat, pool hash, commit, cycles): a game in the file is
never replayed, results of another commit are never mixed in.

**`_tune`** (in `bot-params.json`, ignored by `BotParams` like every `_` key): `"section.key": {"min", "max", "scale"}` for every
tunable numeric key, the leaves of the tables included (`homeBernal.stageValue.kit`, `siteMap.wType.mars`,
`dag.strength.low`), 141 keys (`ParamSpaceTest` checks the coverage, that the defaults lie inside and that exactly the `int`
fields have the `int` scale). `log` for weights, priorities, values, stage values and shares (relative steps, min > 0),
`lin` for probabilities, the decision constants (`planner.continuationBonus`, `writeOff.stuckBonus` in [0, 0.5],
`planner.neverWaitFloor` in [-0.5, 0]) and values that may be 0, `int` for counts and years. Every candidate is normalized
(`Normalizer.normalize`, as `BotParams.parse` does) after a step, so a weight moves in log space against the rest of its
group (raising one priority lowers the others; a stage value keeps the table's sum) and the group's scale never drifts;
`_tune._gauges` (`weights.vp`, `dag.strength.high`) are the keys the normalization pins to 1, so a step there would only
rescale their group: they are tunable for `isTunable` but not searched. A range with `min` = `max` holds a key still. A value the normalization moves outside its range is
clamped at the next `encode` / `decode`. The parameter hash covers every value `isTunable` allows,
numeric or not, in a canonical form, and ignores `_doc`, `_tune` and the `notTunable` keys.
