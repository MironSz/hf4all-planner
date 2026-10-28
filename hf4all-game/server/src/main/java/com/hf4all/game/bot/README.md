# HF4A bot (stage 1)

A deterministic, parameterized player for `hf4all-game`, living in the engine's process (no HTTP in the loop). Concept:
`playtests/BOT-KONCEPCJA.md`; starting values of the parameters: `playtests/2026-10-ai-game-3/WNIOSKI-GRA3.md`.

## Run a game of three bots

From `hf4all-game/server` (the planner's sources are compiled in, see `pom.xml`):

```
mvn -q -B compile
java -cp "target/classes;%USERPROFILE%\.m2\repository\com\google\code\gson\gson\2.11.0\gson-2.11.0.jar" com.hf4all.game.bot.BotGame 7 target/bot-game-7.log
```

Arguments: `[seed] [log file] [params file]`. The game is the standard one of the playtests: 3 players (CW, CY, CP), 7 cycles,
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
best by `Σ importance × Δdistance − risk`, and plans `planner.horizon` Turns; the real game executes the first Turn
(kept while it validates with `planner.planMemory`). `BotGame.play(..., BotFactory)` runs either bot; the default is
still the stage-1 `Bot`. Both run against `GameOps` (the channel or the simulator), both check the `Invariants`.

The standard goals (`goals.Goals.standard`; each class's Javadoc holds its distance formula):

| Goal | Id | What it pursues | Boosts |
|---|---|---|---|
| `HomeBernalGoal` | home-bernal | research, supports, boost, flight (the Crew aboard), anchoring; the ferry of a support to a Bernal away from LEO | glitch-repair |
| `HandHygieneGoal` | hand-hygiene | at most `hand.maxCardsYellowEven` patents before Budget Cuts, under the academia limit | - |
| `RocketGoal` | better-rocket | the best ship from the owned cards (net thrust, fuel per Burn, mass) | first-factory, glitch-repair |
| `ClaimsGloryGoal` | claims-glory | glory chits and Claims by round trips of the Crew's Rocket | glitch-repair |
| `FactoryGoal` | first-factory | a Factory of the type the best thruster's Black-Side needs (or any) | glitch-repair |
| `CrewHomeGoal` | crew-home | the Crew back at the Bank | glitch-repair |
| `GlitchRepairGoal` | glitch-repair | the Crew's trip to a glitched stack with no Human there | - |
| `FlareGoal` | flare | stacks in open space into shelter before a red-season Event Roll | glitch-repair |
| `EndgameGoal` | endgame | Colonies, delegates from free cubes, the Rocket figure | claims-glory, glitch-repair |

Glitches: a Glitch with a Human of ours on the stack's Space is repaired at once, as a free action at the start of every
Turn (`FreeActions.glitchRepairs`, real and simulated). Every goal adds `Glitches.penalty` (`turns(glitch.penalty)` per
glitched stack it relies on) to its distance and boosts `glitch-repair` by its own importance x `glitch.dependencyFactor`
per such stack, so the repair trip is worth as much as the goals it unblocks.

## Stage 2 and later

Factory expeditions with the route cache, the harness with seeds and the golden-decision tests, elevators, second
Bernal, isotopes, the endgame conversion, the HTTP adapter and the hybrid mode.
