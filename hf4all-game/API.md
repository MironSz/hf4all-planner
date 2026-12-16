# High Frontier 4 All - HTTP API

The game server (`hf4all-game/server`, default `http://localhost:8097`) is the only place where the rules live. The browser client is a renderer on top of the
same JSON API described here: **a game can be played from the first move to the final scores with HTTP requests alone** (no browser, no engine code). The
test `HttpOnlyGamesTest` does exactly that with a small bot for the core game, Modules 0, 1, 2 and 4 (also with Futures), Quick Start and the solitaire games.

All bodies are JSON (`Content-Type: application/json`), all text is UTF-8, there is no authentication (it is a table server: anybody who can reach it can
play any seat). Games are kept on the server and saved after every command; every game has an id (10 characters).

Contents: [Endpoints](#endpoints) - [The response](#the-response) - [Seats, versions and errors](#seats-versions-and-errors) - [The game loop](#the-game-loop-for-an-api-client) -
[State](#state) - [View](#view) - [Pending decisions](#pending-decisions) - [Static data](#static-data) - [Commands and queries](#commands-and-queries)

## Endpoints

| Method and path | Body | Answer |
|---|---|---|
| `GET /api/health` | - | `{ok:true}` |
| `GET /api/rpc` | - | every command and query: `[{name, kind: "command"|"query", args, description}]` - the reference below, machine-readable |
| `GET /api/data/cards` `/map` `/rules` `/fuelrules` | - | the static reference data of the browser client as JSON: the card database (`decks`, `crews`, ids, sides, numbers), the map (nodes, routes), the rule tables (zones, ideologies, spectral types, cycle, exits...), the Fuel Strip table |
| `GET /api/games` | - | saved games `[{id, version, updated, year, totalYears, current, gameOver, players:[{name, faction, color}], bots, botRun?}]`, newest first (`bots`: the seats the server's bot plays, `{"1": "goal"}`, else null; `botRun`: only in a bot game (`POST /api/games/bots`), true while its bots play) |
| `POST /api/games` | `{players:[{name?, crew, face?, bot?}] (1-5), cycles? (default 4), seed?, modules?: ["m0","m1","m2","m4"], quickStart?, futures?, heroism?, noPadExplosion?, noIsobank?, noPromotionImplants?}` | `201` the new game (see [the response](#the-response)). `crew` is a Crew card id (`CW` NASA / ISRO, `CY` UN / B612, `CP` Taikonauts ... see `/api/data/cards` `crews`), `face` 0 or 1. `bot` seats the server's bot of that kind (`"goal"`, see [playing against the bot](#playing-against-the-servers-bot)); `422` for an unknown kind. Module 4 needs Module 0 and 4-5 cycles (6-7 with `futures`, which needs Modules 0, 1, 2); Quick Start needs 3+ cycles. `heroism: false` plays without heroism chits even with 3+ players (none are set up, `config.heroism` is false, `events.awardHeroism` is refused); omitted = heroism with 3+ players. `noPadExplosion: true` is a house rule for test games: an Event Roll of 4 (Pad Explosion / Space Debris) takes nothing (`config.noPadExplosion` is true). `noIsobank: true` plays Module 4 without the isobank (needs `m4`, else `422`; `config.noIsobank` is true): isotope monetization still happens (Isotopes at the Bank are currency, `isobank.exchange` works and a bought Isotope goes to the Bank), but no isobank is ever founded - `isobank` keeps `kind`/`node`/`banker` null, there are no isovaults (`isobank.deposit`, `isobank.withdraw`, isovault deals are refused), no isobanker medallion and no starship (`starship` stays null). FINAO stays in Aquas (`finao.unit` stays `"Aquas"`), never Isotopes. The contracts change as in full Module 4 (the Exodus deck unlocks at monetization, the decks flip to their gold side), but the cards that have to do with the isobank are out of the game: M4N247, M4N249, M4N250 and the Exodus contract M4N254 (Rival Isobank). `noPromotionImplants: true` (needs `m4`, else `422`; `config.noPromotionImplants` is true) waives the augmentation (implant) requirement of a Promotion to the Purple-Side (4C7e) and, with it, the gold-side or Exodus contract a GW thruster needs to become a TW thruster: `ops.promoteOptions` report `need: 0` and no contract `block`; a Bernal still needs a Dirtside promotion Colony; it can be combined with `noIsobank` |
| `POST /api/games/demo` | `{scenario?}` | `201` a demo position (testing aid); `GET /api/scenarios` lists them |
| `POST /api/games/bots` | `{seed?, delayMs? (default 300)}` | `201` a game of two bots (the GoalBot): 2 players, 7 cycles, Modules 0-2 with Futures, no Pad Explosions. The server plays it at once on a thread of its own, pausing `delayMs` after each bot act; the response adds `botRun` (the status of `GET .../bots`, below). A bot game's list entry has `botRun` (true while they play). Its bots' commands go to the [move trace](#the-move-trace) like any other |
| `POST /api/games/import` | `{state}` | `201` a game from a state exported earlier |
| `GET /api/games/{id}` | - | the game (see [the response](#the-response)) |
| `POST /api/games/{id}/commands` | `{cmd, args?, seat?, version?}` or `{batch:[{cmd,args}...], seat?, version?}` | the game after the command(s) plus `events`. A batch is atomic: if one command fails none is applied. See [seats, versions and errors](#seats-versions-and-errors) |
| `POST /api/games/{id}/query` | `{cmd, args?}` | `{result}` - a read-only [query](#commands-and-queries) answered on a copy of the game |
| `POST /api/games/{id}/undo` | `{version?, to?}` | without `to`: the game one step back (within the Turn, until a die was rolled; `canUndo` says whether it is possible). With `to` (a trace record index): back to the position before that command, however far back - the server replays the [move trace](#the-move-trace) to that record; `422` when `to` is not a command on the trace's live line |
| `GET /api/games/{id}/rewinds` | - | the positions the game can go back to: every command of the trace's live line, `[{to, version, seat, who, fn, year, turnNo, pending, turnStart}]` in trace order (`turnStart`: the first command of that seat's Turn; `pending`: the decision the command answered, or null) |
| `GET /api/games/{id}/export` | - | the state as a file (importable) |
| `GET /api/games/{id}/trace` | - | the game's [move trace](#the-move-trace) as JSON lines (`application/x-ndjson`): the newGame config, then every executed command of every seat, the bot's too, and every undo |
| `GET /api/games/{id}/bots` | - | what the bots of a bot game do: `{running, stopping, acts, delayMs, error?, version, year, gameOver}` - a cheap poll for a watching browser. While they play, `commands` and `undo` of the game answer `409` |
| `POST /api/games/{id}/bots/stop` / `/bots/start` | `{}` / `{delayMs?}` | stop the bots after their current act / let new bots (no memory of the game so far) play a stopped bot game on; `409` for a game of people |
| `POST /api/games/{id}/bots/leave` | - | the browser watching a bot game left it (a `navigator.sendBeacon` when its tab closes): the bots stop after their current act and the status says `unwatched: true`. The bots play only while watched: with no `GET .../bots` for 90 s they stop the same way. The client lets new bots play on when it opens an `unwatched` game; a Stop asked for is not `unwatched` and stays |
| `DELETE /api/games/{id}` | - | `{deleted}` |
| `POST /api/stop` | - | stops the server (local requests only) |

## The response

`GET /api/games/{id}`, `create`, `commands` and `undo` answer with the same envelope:

```
{ id, version, canUndo,
  state,   // the whole game position (see State)
  view,    // what the rules say about this position: options, costs, reasons, scores, the open decision (see View)
  events,  // commands only: { rolls: [{seq, label, values...}], lastEvent: {roll, name, text}|null, booms: [...] } - what happened because of this step
  lossSeq, losses } // the human seats' cards lost against their will, in any step (the bot's too): [{seq, player, key, node, card, why, inst}], the last 100
```

`booms` and `losses` list a lost card as `{player, key, node, card, why, inst}`: the stack, its Space, the card's name, the cause (`"hazard"`, `"solar flare"`...)
and `inst`, the card as it was (null for a lost Factory cube). `losses` are numbered by `seq` up to `lossSeq` (kept in the server's memory only, from 1 again
after a restart): a client shows those above the last `lossSeq` it saw.

`version` starts at 1 and grows with every accepted command, undo and import. `state` is everything that is stored; `view` is derived from it by the server on
every response - **a client needs nothing but `state` and `view`** (and the static data) to choose its next command.

A game with a bot seat adds `bots` (seat -> bot kind, `{"1": "goal"}`), `botBusy` (the bot is acting on the server right now) and `botError` (null, or why the
bot stopped - the game cannot go on from there). A bot game (`POST /api/games/bots`, every seat a bot's, played on a thread of its own) adds `botRun`
instead: the status of `GET /api/games/{id}/bots`.

## Seats, versions and errors

- **seat** (optional): the player index (0-based) on whose behalf the command is sent. Hot-seat clients leave it out. When given it must be the player who may decide now,
  otherwise `403`: for most commands the player whose Turn it is (`state.current`); for resolving a pending decision the player the decision waits for (`view.pending.seat`);
  for the seat-by-seat auction commands (`ops.bid`, `ops.pass`, `ops.chooseWinner`, `contracts.*` likewise) the bidder whose turn it is (after a tie the initiator);
  for `negotiation.*` the giver (first argument); `events.awardHeroism` is recorded by the 1st Player. `view.actor` is always the seat that must act next.
- **version** (optional): the version you last saw; a stale one is refused with `409` so that two clients cannot overwrite each other.
- **Errors** are `{"error": "..."}`: `400` malformed request / unknown command or query; `403` wrong seat; `404` unknown game or endpoint; `409` stale version;
  `422` the rules refuse the command - the message is the rule's explanation and the game is unchanged; `500` a server bug.
- Commands are **never half applied**: a refused command (or batch) leaves the game as it was.

## The game loop for an API client

```
create the game                          POST /api/games
loop until state.gameOver != null:
    r = GET /api/games/{id}              (or the answer of your last command)
    if r.view.pending:                   a decision is open: resolve it first
        send view.pending.cmd with view.pending.options[i] as args, seat = view.pending.seat
        (several valid commands: view.pending.choices; an auction: view.pending.auction)
    else if r.state.move:                a Rocket / Bernal / Freighter / starship is moving
        step:  movement.step [to]        for a Space in view.moveOptions with legal = true (read burns, hazards, flags)
        or     movement.end              when view.canEnd.ok
    else:                                it is r.view.actor's Turn (= state.current)
        optional free actions            commands marked "free action" below, any number, any time between the steps
        optional movement                movement.start (view.thrustOptions says which triangles work and what they cost)
        one Operation                    one of the commands marked "Operation" (view.ops says which are possible and why not)
        events.endTurn                   (view.endTurnProblems is empty)
```

Rules of thumb: every list of options in `view` (`thrustOptions`, `moveOptions`, `refuelOptions`, `prospectOptions`, `industrializeOptions`, `etOptions`,
`deliveryOptions`, `promoteOptions`, `anchorOptions`, `homestead`, ...) is computed by the server for the **current player** and the option's index in it is
the first argument of the matching command. `view.ops[name]` and `view.free[name]` are `{ok, why}`: whether the Operation / free action is possible now, and the
rule that forbids it when not. A command that is refused tells you why (`422`); nothing breaks. After the last player's `events.endTurn` the year advances (events,
seniority, the 12-year legacy and final vote in Module 0 games - those open pending decisions), and the game ends by itself: `state.gameOver = {scores, ranking, result?}`.

## Playing against the server's bot

`POST /api/games` with `players[i].bot = "goal"` seats the server's own player (the goal-driven bot of `server/.../bot`, with its default parameters) in seat
`i`; any mix of human and bot seats is possible. The bot needs no client: **whenever the game changes and the seat that must act (`view.actor`) is the bot's, the
bot acts on the server** - its Turn (commands, movement, `events.endTurn`) and its out-of-turn decisions (bids, tallies, event choices) alike - until a human
seat is up or the game is over. Each of its commands is an ordinary step: the version grows, the game is saved, the trace gets a record. A bot's step is never
undoable (`canUndo` is false after it); a bot that fails or makes no progress stops, and every response then carries `botError`.

For the human client this means: after every command, undo or `GET`, look at `view.actor`; while it is a bot seat, poll `GET /api/games/{id}` (the request waits
while the bot is in the middle of a step, so it returns as soon as the bot has moved on) until a human seat is up again. A command for a bot seat - with that
seat, or without a seat when the bot is the one to decide - is refused with `403`; so is the hot-seat one-shot `ops.resolveAuction`: against the bot, auctions are
bid seat by seat (`view.pending.auction`, `ops.bid` / `ops.pass` / `ops.chooseWinner`), and the bot answers each bid by itself. The bot's own decision log is kept
beside the game as `<id>.bot.log` in the saves directory.

## The move trace

Every game (humans only, or with bots) keeps `<id>.trace.jsonl` in the saves directory, served by `GET /api/games/{id}/trace`: one JSON record per line.

```
{"fn":"state.newGame","args":[{seed, cycles, players:[{name, crew, face}], modules, quickStart, futures, heroism}],
 "seats":{"0":"human","1":"bot:goal"}, "t":"2026-10-31T10:31:40Z"}          // the origin: the config as resolved (seed included),
                                                                               // exactly what the engine's TraceReplayTest replays
{"t":"...","seat":0,"who":"human","fn":"ops.fundraise","args":[],"version":2,"year":1,"turnNo":1,"pending":null}  // one record per executed command, in order
{"t":"...","seat":1,"who":"bot","fn":"ops.bid","args":[2],"version":8,"year":1,"turnNo":2,"pending":"auction","label":"raise for a wanted card"}
{"t":"...","who":"human","fn":"undo","version":12}                             // one step back (the last batch)
{"t":"...","who":"human","fn":"undo","to":5,"version":31}                      // back to the position before record #5
```

`year`, `turnNo` and `pending` (the open decision's type) say where the command was sent. **Nothing is ever deleted from the trace**: an undo appends a
record, the abandoned branch stays, and the *live line* - the commands still in force - is what the undo records leave: an undo without `to` drops the last
batch, an undo with `to` drops every record from `to` on. `GameTrace.liveLine` computes it, `GET /api/games/{id}/rewinds` lists it, and the fitting tool
can read both the final line of play and the abandoned branches.

A game imported from a file (and a demo position) starts with `{"fn":"state.import","args":[state], seats, t}` instead. `seat` is the deciding seat (recorded
even for a hot-seat command sent without one); the commands of one batch share the `version` it produced; `label` is the bot's own reading of its command.
When the bot kind explains itself (`BotPlayer.suggest`, none does yet), the first record of every human step also carries `suggested`: `[{label, cmd, args, score,
contributions}]` - what the bot would have done in the human's place, the hook for fitting the bot's weights to the human's decisions. A refused command leaves no
record. `GameTrace.replay` (`server/.../store/GameTrace.java`) runs the live line from the origin; with the same seed it reproduces the game's state exactly
(`HttpBotGameTest` checks it, after an undo as well).

**Undo for training the bot.** `POST /api/games/{id}/undo {to}` takes the game back to the position before any command of the live line, as far back
as the first command (an imported game: its imported position). The state is rebuilt by replaying the trace up to `to`: the bot's recorded commands before
that point are replayed as they were, and from the new position the bot plays afresh (its plan memory is reset) whenever its seat is up. The browser
client offers the human's decision points (the start of each of their Turns, each decision they answered, every other command) in a game with a bot seat.

## State

`state` is the game as the server stores it (the file you can export). The parts a client reads most:

| Key | Meaning |
|---|---|
| `config` | `{cycles, heroism, modules: ["m0",...], futures?, noPadExplosion?, noIsobank?, noPromotionImplants?}`; the game lasts `cycles * 12` years |
| `year`, `cyclePos`, `seniority`, `anarchy`, `war`, `turnNo` | the calendar: year, the Sunspot Cube's space 0-11 (the season comes from `view.season`), Seniority Disks left, Anarchy flag, the War of Independence, a counter of Turns |
| `firstPlayer`, `current` | the 1st Player and the player whose Turn it is (0-based indices) |
| `turn` | what the current player did: `{op, moved, movedCraft, lobbied, contractDone, exchanged, ...}`; `turn.op` is the Operation performed this Turn (null = not yet), `turn.moved` whether the Rocket moved |
| `move` | the movement in progress: `{craft, node, start, path, routes, net, burnLimit, burnsUsed, bonus, bonusPivots, spent, fuelAvail, afterburn, ...}` or null |
| `pending` | the open decision (see [Pending decisions](#pending-decisions)) or null |
| `players[i]` | `{idx, name, color, crew, faction, privilege, aquas, hand: [cardId...], stacks, glories, heroism, isoStd, contract, enterprises, child, ...}`; `stacks` has the keys `leo`, `rocket`, `out1`, `out2`, `freighter`, `kalpana`, `stanford` (and `starship` on the commander) - each `null` or `{node, cards: [{id, side, uid, crew?, aug?...}], fts, isoFts, fuel: {dry, wet, grade}, glitch, anchored}` |
| `decks` | the patent decks (card ids, top first; the top card of each deck is visible to all) |
| `sites[nodeId]` | `{claim, factory, colony, busted, visited}` for every touched Site |
| `assembly`, `contracts`, `colonists`, `spaceborn`, `isobank`, `starship` | Module 0 / 4 state: the political assembly, the contract decks, the Colonist queues, the isobank (kind, node, vaults, speculator) and the desperation starship; null without the module |
| `gameOver` | null, or `{scores: [{player, total, claims, factories, ..., aquas}], ranking: [playerIdx best first], result?}` - `result` is the solitaire verdict (4G4) |
| `log` | the game log: `[{text, player?, kind}]` |

Card ids are the printed numbers (`CT044`, `M1W158`, `M2B170`, `M4N242`); `GET /api/data/cards` has every card's name, deck, sides and numbers. A card instance in a stack is
`{id, side: "w"|"b"|"p"|"f"|"r", uid, ...}` (White, Black, Purple-Side; contracts `f`/`r`). Positions are map node ids (strings); `/api/data/map` has the Spaces and their neighbours, names, types.

## View

`view` is the server's reading of the position for **the current player** (`state.current`), plus facts about everybody. Every field is computed by the rules code; nothing is
derived in the browser.

| `view.` field | Meaning |
|---|---|
| `actor` | the seat that must act next: `pending.seat` if a decision is open, else `state.current` |
| `pending` | the open decision in API terms: `{type, seat, cmd, args, options, choices, auction?, note}` (see below); null when none |
| `ops` | `{income, fundraise, auction, freeMarket, boost, refuel, prospect, industrialize, etProduction, delivery, ... : {ok, why}}` - which Operations are possible now |
| `free` | `{name: {ok, why}}` for the free actions that depend on the position (futureHomestead, seti, swapBigCube, elevatorTransfer, ...) |
| `scores` | per player the VP breakdown now (the projected final score) |
| `players` | per player: `{privileges: [keys in force], privilegeLock, academiaExempt, colonists, colonistLimit, homeBernal, bankNode}` |
| `hand` | the current player's Hand: `[{idx, id, name, deck, contract, mass, boostBlock, sellBlock}]` - why a card cannot be boosted / sold |
| `stacks` | per player and stack key: `{status: [per card "Operational" or why not], ok, therms, mass, node, load?}` (`load` = a Freighter Stack's `{limit, used, factoryOnly}`) |
| `powersat`, `abilityKeys`, `colonistCount`, `boostFactor`, `homeBernal` | rule status per player (Powersat in force, Bernal abilities working, Colonists in play, the boost cost factor, the Home Bernal's key) |
| `stockPrices`, `blackSalePrices`, `season`, `order`, `nextPlayer` | the stock price per spectral type, the sale price of Black-Side cards in your Bank (`"stackKey:idx": price`), the season, the turn order, who plays after the current player (null at the year end) |
| `bidBlocks` | per player: deck -> why they may not initiate or bid in a research auction for it |
| `finao` | the current player's FINAO: `{cost, epicCost, unit: "Aquas"|"Isotopes", purse, epicPurse}` |
| `endTurnProblems` | what blocks `events.endTurn` (empty = you may end the Turn) |
| `canTrade` | `{ok, reason}`: may deals be made now |
| `thrustOptions`, `engines`, `jettisonToLighterClass`, `bernals`, `freighterPlan`, `mobileCubes`, `swapTargets` | movement: the thrust triangles (and saved engines) that can be activated with their net thrust, fuel per burn, burn limit, supports and reasons; the same for each Bernal Stack and the Freighter Stack |
| `moveOptions`, `canEnd`, `thrusterAlive` | while moving: every adjacent Space with `{to, legal, reason, burns, bonusUsed, fuel, flags, hazard, hazardRoll, cantStop, factoryOwner, ...}`, whether the move may end here, whether the thruster still works |
| `refuelOptions`, `prospectOptions`, `prospectTargets`, `industrializeOptions`, `mineRevivalOptions`, `promoteOptions`, `etOptions`, `deliveryOptions`, `epicOptions`, `elevators`, `anchorOptions`, `ascentOptions`, `dirtsides`, `bernalAbilities`, `nanofactureOptions`, `homestead`, `colonistFreeUnused`, `dirtRefuel`, `murderOptions` | the options of the Operations and free actions, as listed; the index in the list is the command's first argument |
| `research` | solitaire only: per patent deck what researching it takes `{cards, cost}` |
| `draftBlocks`, `sellBlocks` | Quick Start: why a deck cannot be drafted / a Hand card cannot be sold |
| `politics` | Module 0: `{cubesInUse, limit, activeLaws, lawHow, fundraiseIncome, electable, lobbyBlock, lobbyable, treaty, grants, freeTrade, baton, solitaire, ...}` |
| `contracts` | Module 4: `{step (the contract auction step of a Fundraise: decks with ok / why / auctionBlock), players (contract, enterprises, portfolio), defaultHolder, fulfill (can the contract be announced), ...}` |
| `spaceborn`, `implant`, `isobank`, `starship` | Module 4: the Colonist queues, the implant places, the isobank (vaults, rate) and the starship (launch requirements `reqs`, `canLaunch`, phase, crew) |
| `futures`, `futureEffects`, `futureKeys` | Futures: the Future cards with their requirement lines, the effects in force |

## Pending decisions

Some events stop the game until a player decides. `state.pending` holds the raw decision; **`view.pending` says everything needed to answer it**:

```
view.pending = { type,      // "budgetCuts", "politicsTally", "contractLate", "auction", ...
                 seat,      // the player who must decide (send commands with this seat)
                 cmd,       // the command that resolves it
                 args,      // what its arguments mean
                 options,   // complete argument lists that are valid now (never empty) - send any one of them
                 choices,   // every valid command with its arguments (when more than one command can answer, e.g. ops.bid / ops.pass)
                 auction,   // open auctions: the lot, bidders, bids, whose turn, the bid range, the tied players
                 note }
```

While a decision is pending no Operation, movement or `events.endTurn` is possible. The decisions and their commands:

| `type` | When | Resolved by |
|---|---|---|
| `auction` | a research auction was started (`ops.startAuction`) | `ops.bid` / `ops.pass` / `ops.chooseWinner` seat by seat (or the hot-seat one-shot `ops.resolveAuction`) |
| `contractAuction` | a contract auction was started (`contracts.startAuction`) | `contracts.bid` / `contracts.pass` / `contracts.chooseWinner` (or `contracts.resolveAuction`) |
| `budgetCuts` | the Budget Cuts event | `events.resolveBudgetCut [handIdx]` |
| `glitchEvent` | a Glitch event tie | `events.resolveGlitch [stackKey]` |
| `padExplosion` | a pad explosion tie | `events.resolvePadExplosion ["stack:index"]` |
| `freighterDecom` | a promoted Freighter was decommissioned | `events.resolveFreighterDecom [cubeKey \| "hand"]` |
| `politicsTally` | a vote tally is tied | `politics.resolveTally [ideology]` |
| `politicsRepresent` | Representation: place a delegate? | `politics.resolveRepresentation [place, discard?]` |
| `politicsMartial` | Martial Law | `politics.resolveMartial [ref \| null]` |
| `politicsInsure` | Mishap Insurance may be lobbied | `politics.resolveInsurance [lobby]` |
| `politicsLegacy` | the 12-year legacy disk | `politics.resolveLegacy [ideology]` |
| `politicsBaton` | the Term Limits Baton Pass | `politics.resolveBaton [playerIdx]` |
| `politicsCubeSwap` | the new 1st Player has no free cube | `politics.resolveCubeSwap [ref]` |
| `contractLate` | a late fee may be paid (Turn start) | `contracts.resolveLate [aquas]` |
| `contractInsure` | Mishap Insurance for a late contract | `contracts.resolveInsurance [lobby]` |
| `contractDelegates` | delegates after a fulfilled contract | `contracts.resolveDelegates [ideology \| null]` |
| `contractColonyTax` | Drug Smuggling | `contracts.resolveColonyTax [payAquas]` |
| `contractChipjack` | Chipjack | `contracts.resolveChipjack [payAquas]` |
| `contractSwap` | Life Support Reconfig Team | `contracts.resolveSwap [swap]` |
| `contractDiscard` | discard a Colonist | `contracts.resolveDiscard [uid \| null]` |
| `contractWarden` | Warden Proving Ground | `contracts.resolveWarden [choice]` |
| `colonistQueue` | exomigration: which queue | `colonists.resolveQueue ["earth" \| "space"]` |
| `colonistRobots` | several Robots drawn | `colonists.resolveRobots [cardId]` |
| `colonistFreeze` | Deep Freeze | `colonists.resolveFreeze [discard]` |
| `colonistAge` | a child comes of age | `colonists.resolveAge [cardId]` |
| `futureGrant` | Interstellar Exploration | `futures.resolveGrant [deck]` |
| `starshipPassenger` | the desperation starship's passengers | `starship.resolvePassenger [uid \| null]` |
| `regimeChange` | solitaire Authority Law after an Event Roll | `events.resolveRegime [change]` |

## Static data

`GET /api/data/cards|map|rules|fuelrules` return the tables the rules use (card database, map, rule tables, Fuel Strip table) so that a client can name things, read card numbers or plan routes;
they never change during a game. Everything that depends on the position (what is possible, what it costs, what a card does *now*) is in `view`.

## Commands and queries

A **command** changes the game (`POST .../commands`); a **query** only reads (`POST .../query`, answered on a copy). Arguments are a JSON array, in order; `?` marks an
optional trailing / nullable argument. "Operation" = at most one per Turn (`view.ops`); "free action" = any number, between steps, not during movement unless stated; a "Resolve ..." command answers the
matching [pending decision](#pending-decisions). Everything is refused with `422` and an explanation when it is not allowed.

<!-- RPC:BEGIN (generated from server/src/main/resources/rpc-docs.tsv by tools/gen_api_md.py - do not edit by hand) -->

### Free actions and cargo (G)

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `actions.transfer` | `[fromKey, toKey, cardIdxs[], fts, isoFts]` | Free action (G1): cargo transfer between two of your stacks on the same Space (stack keys leo, rocket, out1, out2, freighter, kalpana, stanford): the listed card indices, water FTs and gold (isotope) FTs. A missing destination stack is created (Rocket / Outposts); LEO FTs are Aquas at the Bank. |
| `actions.loadFuel` | `[fromKey, n, grade?, toKey?]` | Free action (G1b): n FTs of a Colocated stack (Aquas in LEO) become Wet Mass Fuel of the Rocket (or Bernal Stack toKey). grade is "water" (default) or "isotope". |
| `actions.ftToFuel` | `[n, grade?, stackKey?]` | Free action (G2a): n FT beads carried by the Rocket (or stackKey) become Fuel. |
| `actions.fuelToFt` | `[n, stackKey?]` | Free action (G2b): n Fuel steps become FT beads carried as Cargo. |
| `actions.jettisonFuel` | `[steps, stackKey?]` | Free action (G1f): throw steps of Fuel away. |
| `actions.jettisonFts` | `[stackKey, n, grade?]` | Free action (G1g): throw n FT beads of a stack away ("water" or "isotope"). |
| `actions.voluntaryDecommission` | `[stackKey, cardIdx]` | Free action (G6): a card of a stack goes back to your Hand (a Human Colonist or manned contract cannot, except as a Felony). |
| `actions.radiatorToLight` | `[stackKey, cardIdx, fogg?]` | Free action (G1g): rotate a heavy radiator to light, shedding Mass; fogg = Phileas Fogg (the shed Mass becomes Fuel). |
| `actions.discardFactory` | `[siteId]` | Free action (G6a): discard your Factory cube on a Site; the Claim stays. |
| `actions.discardClaim` | `[siteId]` | Free action (G6a): discard your Claim disk on a Site without a Factory. |
| `actions.phileasFogg` | `[cardIdxs[]]` | Free action (G2c, Phileas Fogg privilege): grind Rocket cards into dirt Fuel. |
| `actions.dirtRefuel` | `[tanks]` | Free action (G1c): dirt-refuel tanks tanks (the most is in view.dirtRefuel). |
| `actions.mooncable` | `[]` | Free action (Mooncable privilege): dirt refuel at LEO. |
| `actions.swapRocket` | `[outKey]` | Free action (G1e): swap the Rocket with Outpost out1 / out2. |
| `actions.swapStacks` | `[keyA, keyB]` | Free action: swap two stacks' places (Rocket, Outposts, Freighter Stack). |
| `actions.buildColony` | `[colonistUid?]` | Free action (G3, 2A7b): build a Colony at your Factory by decommissioning your Crew there, or a Human Colonist of yours (its uid). |
| `actions.claimJump` | `[]` | Free action: your Crew jumps an opponent's Claim on the Space (a Felony). |
| `actions.loadGlory` | `[]` | Free action: your Crew takes the glory chit of the zone it stands in. |
| `actions.glitchRepair` | `[stackKey]` | Free action: repair the Glitch of your stack stackKey (allowed when the rules say so; the response error explains otherwise). |
| `actions.murder` | `[playerIdx, stackKey, cardIdx]` | Free action (Felony, once a Turn): decommission the Human at that card; see view.murderOptions. |
| `actions.discardHand` | `[handIdx]` | Free action: discard a Hand card (to the bottom of its deck) - e.g. to get under the academia limit. |
| `actions.unanchor` | `[bernalKey, dirtTanks, discardUids[]?]` | Free action (2B6): unanchor an Anchored Bernal Stack; dirtTanks = free dirt Fuel to take; discardUids = the Colonists to discard when the new limit is lower. |
| `actions.buildBernal` | `[handIdx, figure?]` | Free action (2A7c): with a Home Bernal anchored, move a Bernal card of the Hand to a new Bernal Stack at its Space for 10 Aquas (figure = kalpana \| stanford). |
| `actions.futureHomestead` | `[stackKey, cardIdx, siteId, colonistUid]` | Free action (Future effect, view.futureKeys has freeHomestead): homesteading as a free action. |
| `actions.seti` | `[stackKey, cardIdx, siteId, colonistUid]` | Free action (Seti Future, view.futureKeys has freeInspirationHomestead): inspiration homesteading. |
| `actions.loadCube` | `[stackKey, cubeKey]` | Free action (1B6a): load the Mobile Factory cube cubeKey (view.mobileCubes) as Cargo into your stack stackKey. |
| `actions.unloadCube` | `[stackKey]` | Free action (1B6a): unload one carried Mobile Factory cube from the stack. |
| `actions.swapBigCube` | `[cubeKey]` | Free action (1B8): the big cube swaps places with a small cube (see view.swapTargets). |
| `actions.elevatorTransfer` | `[fromKey, toKey, cardIdxs[], fts, isoFts, elevatorId, permittingOwner?]` | Free action (1B9c): cargo transfer across a Space Elevator. |
| `actions.elevatorCube` | `[elevatorId, cubeKey, permittingOwner?]` | Free action (1B9c): move a Mobile Factory across a Space Elevator. |
| `actions.roadTransfer` | `[fromKey, toKey, cardIdxs[], fts, isoFts, siteId]` | Free action (Transport contract Ability): cargo transfer along a buggy road / between a Dirtside and its Bernal. |
| `actions.airEaterFree` | `[optionIdx, targetKey, finao]` | Free action (Air-eater): the free aerobrake refuel (see view.refuelOptions). |
| `actions.finaoCost` | `[playerIdx?]` | Query: the FINAO cost of a player now (an Aqua count, or 1 Isotope after monetization). |
| `actions.dirtRefuelInfo` | `[]` | Query: what a dirt refuel can take now (also view.dirtRefuel). |
| `actions.murderOptions` | `[]` | Query: the Humans that could be murdered now (also view.murderOptions). |

### Operations (I) and their queries

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `ops.income` | `[]` | Operation (I1): take 1 Aqua. Not in Module 0 games (use ops.fundraise). Needs no pending decision and no Operation yet this Turn. |
| `ops.fundraise` | `[elect?, moveFrom?, moveTo?, partner?, ...]` | Operation (Module 0, O2b): income, optionally elect a delegate into Ideology elect (see view.politics.electable) and move a delegate moveFrom -> moveTo (adjacent); then a vote tally (may open a politicsTally decision). Trailing arguments: partner enterprise choices (4B8) and extra moves. |
| `ops.startAuction` | `[deck, pick?, cycleDecks[]?]` | Operation (I2): open a research auction for the top card of a patent deck; the table then bids and the initiator sends ops.resolveAuction. Not in a solitaire game (use ops.research). See view.bidBlocks for decks a player may not bid for. |
| `ops.resolveAuction` | `[bids{playerIdx: aquas}, tieWinner?]` | Resolve the pending research auction in ONE command (the hot-seat table's way: send it WITHOUT a seat - with a seat it is refused with 403): final bids of every bidder {playerIdx: Aquas}; the initiator must bid (0 or more); the highest wins; tieWinner breaks a tie. API clients can instead bid seat by seat with ops.bid / ops.pass. |
| `ops.bid` | `[amount]` | Research auction played seat by seat (API play): the player whose turn it is (view.pending.seat, view.pending.auction.turn) bids Aquas: the initiator opens with 0 or more (never more than their funds), then each bidder raises (more than the best bid), matches it or holds a matched bid, within view.pending.auction.minBid..maxBid. The auction ends when every player still in has acted since the last raise. |
| `ops.pass` | `[]` | Research auction played seat by seat: the player whose turn it is drops out (the initiator cannot pass before opening). |
| `ops.chooseWinner` | `[playerIdx]` | Research auction played seat by seat: when the bidding ended in a tie the initiator does not win and no Marketeer decides, the initiator names the winner among view.pending.auction.tied. |
| `ops.research` | `[deck, supports[]?]` | Operation (solitaire research, V4c): take the top card of a deck with its bonus supports for 1 Aqua per card. Solitaire Equality Law: supports lists the bonus support decks to take (first free, second 2 Aquas). |
| `ops.sellHand` | `[handIdx, secondHandIdx?]` | Operation (I3): sell a Hand card for 3 Aquas; with the Free Trade Act in force secondHandIdx sells two together for 5. |
| `ops.sellBlack` | `[stackKey, cardIdx]` | Operation (I3b): sell a Black-Side card of a stack in your Bank at its stock price (see view.blackSalePrices). |
| `ops.sellMany` | `[handIdxs[]]` | Operation (Artificial Consciousness Future): sell any number of Hand cards for 3 Aquas each. |
| `ops.sellTwo` | `["h:IDX" \| "b:STACK:IDX", same]` | Operation (solitaire Freedom Law, Free Trade Act II): sell two cards, Hand or Black-Side, in one Free Market Operation. |
| `ops.boost` | `[[{handIdx, orient?}], figure?, toHome?, use?]` | Operation (I4): boost Hand cards to LEO for their Mass in Aquas (see ops.boostCost / view.hand). figure = kalpana \| stanford for a Bernal card; toHome boosts to the Home Bernal at double cost; use = "permission" or "beo:KEY". Free action under the solitaire Individuality Law. |
| `ops.refuel` | `[optionIdx, targetKey, finao, use?]` | Operation (I5): refuel with view.refuelOptions[optionIdx] into your stack targetKey; finao pays FINAO for an air-eater's Hazard Roll; use = "permission" \| "hijack" at an opponent's Factory. |
| `ops.prospect` | `[optionIdx, siteIds[], lunaPermission, vacate[]?, rerollFirst[]?, free?]` | Operation (I6): prospect with view.prospectOptions[optionIdx] the Sites siteIds (from that option's targets; view.prospectTargets gives the size-roll modifier, Hydration and whether it is on Luna). lunaPermission = the 1st Player agreed to a Luna prospect. vacate = your unindustrialized Claims whose disks may move when you have none left; rerollFirst = Sites for a Nanites re-roll; free = a Prospector Colonist's free action (the Operation stays unused). |
| `ops.industrialize` | `[optionIdx, roboIdx?, refIdx, chain?]` | Operation (I7): industrialize your Claim with view.industrializeOptions[optionIdx]: the robonaut card index (null for the default) and the refinery index of the option's lists; chain = {"k:gen": cardIdx, "k:reactor": cardIdx} picks the supports decommissioned with them (as for an engine), unpicked slots take the automatic provider. |
| `ops.etProduce` | `[node, handIdx, targetKey, orient?, use?, extraHandIdxs[]?]` | Operation (I8): ET production at the Factory on node: Hand card handIdx is made into a Black-Side card in your stack targetKey (a new Outpost or Rocket slot, see view.etOptions); orient = "light" for a radiator; use = "permission" \| "hijack" at an opponent's Factory; extraHandIdxs = Engineers' extra cards (2C1d). |
| `ops.deliver` | `[optionIdx]` | Operation (I9, core game only): deliver FTs / cards with view.deliveryOptions[optionIdx]; the cost is view.deliveryOptions[].cost (also query ops.deliveryCost). |
| `ops.mineRevival` | `[optionIdx, vacate[]?]` | Operation (card ability): remove a busted disk from a Colocated Site of Size 2+ and claim it (view.mineRevivalOptions). |
| `ops.promote` | `[optionIdx, use?, free?]` | Operation (1A5): promote view.promoteOptions[optionIdx] (the card turns to its Purple-Side for good); use = "permission" when the Colony is an opponent's (N6); free = a Colonist's free action. |
| `ops.epicHazard` | `[elevatorId, unitKey, finao]` | Operation (1A6): Epic Hazard to build a Space Elevator (view.epicOptions). |
| `ops.epicFuture` | `[stackKey, cardIdx, humanStackKey, humanIdx, finao]` | Operation (1D): Epic Hazard for a Future - the Future card at cardIdx of stackKey, with your Human at humanIdx of humanStackKey (view.futures lists the candidates and requirements). |
| `ops.anchor` | `[bernalKey, push, free, finao]` | Operation (2A5): anchor your Bernal Stack bernalKey (view.anchorOptions says which can and why not); push = a Powersat push; free = an Industrialist's free action; finao = pay FINAO instead of the Epic Hazard roll of a Lofstrom / GEO Bernal in a Home Orbit. |
| `ops.dirtsideAscent` | `[fromStackKey, bernalKey, cardIdxs[]?, fts, isoFts]` | Operation (2A7f): move cards (null = all) and FTs of your stack on a Dirtside Site into the Bernal Stack bernalKey (view.ascentOptions). |
| `ops.homestead` | `[stackKey, cardIdx, siteId, colonistUid]` | Operation (2A4): homesteading - the Black-Side card at cardIdx of your Bank stack goes back to its deck, a Colony dome goes on your Factory at siteId, the Human Colonist colonistUid is decommissioned (view.homestead lists the choices). |
| `ops.nanofacture` | `[bernalKey, stackKey, roboIdx, refIdx, free]` | Operation (1A7): decommission the robonaut roboIdx and refinery refIdx (and supports) in stackKey to create a Mobile Factory cube at the Bernal bernalKey (view.nanofactureOptions). |
| `ops.implant` | `[node, owner?, permission, free?, removeChits[]?, placeChits[]]` | Operation / free action (4C4): implant augmentation chits on your Colonists at node (an Anchored Bernal or BEO Colony; owner = the Bernal owner when it is not yours, with permission). placeChits = ["colonistUid:shape:face"]; removeChits = ["colonistUid:shape"] for juggling; free = "free" to use a free source (view.implant). |
| `ops.boostCost` | `[[{handIdx, orient?}], toHome?, use?]` | Query: the Aquas a boost would cost now (the same figure ops.boost charges). |
| `ops.deliveryCost` | `[nodeId]` | Query: the FT cost of a delivery to a Site. |
| `ops.isLuna` | `[nodeId]` | Query: is the Site on Luna (needs the 1st Player's permission to prospect)? |
| `ops.canBid` | `[playerIdx, deck?]` | Query: may the player take part in an auction (academia limit, card limits). |
| `ops.researchOffer` | `[deck]` | Query: the solitaire research offer of a deck (also view.research). |
| `ops.refuelOptions` | `[]` | Query: the refuel options (also view.refuelOptions). |
| `ops.prospectOptions` | `[]` | Query: the prospect options (also view.prospectOptions). |
| `ops.industrializeOptions` | `[]` | Query: the industrialize options (also view.industrializeOptions). |
| `ops.etOptions` | `[]` | Query: the ET production options (also view.etOptions): per Factory the Hand cards (cards: {cid, i}), the cards of your stacks that could be produced there once voluntarily decommissioned to the Hand (stackCards: {cid, key, idx} - send actions.voluntaryDecommission in the same batch first; the card lands at the end of the Hand) and the Engineers present (engineers: extra cards, 2C1d). |
| `ops.deliveryOptions` | `[]` | Query: the delivery options (also view.deliveryOptions). |
| `ops.mineRevivalOptions` | `[]` | Query: the mine revival options (also view.mineRevivalOptions). |
| `ops.promoteOptions` | `[]` | Query: the promotion options (also view.promoteOptions). |
| `ops.epicOptions` | `[]` | Query: the Space Elevators that could be built (also view.epicOptions). |

### Quick Start (Appendix V1)

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `qs.draft` | `[deck]` | Quick Start draft (Appendix V1): take the top card of a patent deck into your Hand. |
| `qs.pass` | `[]` | Quick Start draft: pass (when you cannot take a card). |
| `qs.sell` | `[handIdx]` | Quick Start bonus round: sell a Hand card. |
| `qs.done` | `[]` | Quick Start bonus round: finish selling. |

### Movement (H)

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `movement.start` | `[thrusterIdx, afterburn, opts?, craftKey?]` | Begin moving: activate the thrust triangle on card thrusterIdx of your Rocket (or of the Bernal Stack craftKey) - see view.thrustOptions (idx, ok, net thrust, fuel per burn) - afterburn on/off; opts = {push?: bool, chain?: {slot: cardIdx}, beltSkip?: bool}. Needs: no pending decision, the craft has not moved this Turn. |
| `movement.startEngine` | `[engineId, afterburn, opts?, craftKey?]` | Begin moving with a saved engine (view.engines). |
| `movement.saveEngine` | `[thrusterIdx, chain{slot:idx}, craftKey?]` | Save a built engine (thruster plus chosen supports). |
| `movement.deleteEngine` | `[engineId, craftKey?]` | Delete a saved engine. |
| `movement.startFreighter` | `[{push?}]` | Begin moving the Freighter Stack (1B4; view.freighterPlan). |
| `movement.startMobile` | `[cubeKey, {push?}]` | Begin moving a Mobile Factory cube (1B6; view.mobileCubes). |
| `movement.startStarship` | `[afterburn]` | Begin flying the desperation starship (4D3): only its commander, on their Turn; afterburn expends 1 Isotope of their isovault. |
| `movement.step` | `[toNodeId, {finao?, tophat?, permission?, hijack?, payer?, assist?}?]` | Move one step to a Space listed in view.moveOptions with legal=true. finao / payer decide a Hazard Roll (a starship Hazard is skipped by payer = a player who pays 1 Isotope); permission / hijack concern an opponent's Factory; assist lifts off with factory-assist where a move option says canAssist (a powered liftoff is possible, H6c). |
| `movement.end` | `[]` | End the move at the current Space (view.canEnd.ok). |
| `movement.cancel` | `[]` | Leave movement mode before the first step. |
| `movement.engines` | `[craftKey?]` | Query: engines with previews (also view.engines). |
| `movement.thrustOptions` | `[opts?, craftKey?]` | Query: the thrust options (also view.thrustOptions). |
| `movement.plan` | `[thrusterIdx, afterburn, opts?, craftKey?]` | Query: the activation preview of one thrust triangle with the given options. |
| `movement.options` | `[]` | Query: the step options of the current move (also view.moveOptions). |
| `movement.canEnd` | `[]` | Query: may the move end here (also view.canEnd). |
| `movement.aeroSafe` | `[]` | Query: the card that makes aerobrakes safe for the moving craft. |
| `movement.thrusterAlive` | `[]` | Query: is the activated thruster still Operational. |
| `movement.freighterPlan` | `[{push?}]` | Query: the Freighter Stack's move plan. |
| `movement.mobilePlan` | `[cubeKey, {push?}]` | Query: a Mobile Factory's move plan. |

### Turn, events and scoring

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `events.endTurn` | `[]` | End your Turn (no pending decision, no move in progress; view.endTurnProblems lists what blocks it). The next player begins; after the last player the year advances (events, seniority, game end). |
| `events.resolveBudgetCut` | `[handIdx]` | Resolve a budgetCuts decision: discard a patent Hand card. |
| `events.resolveGlitch` | `[stackKey]` | Resolve a glitchEvent decision. |
| `events.resolvePadExplosion` | `[stack:index]` | Resolve a padExplosion decision. |
| `events.resolveFreighterDecom` | `[cubeKey \| "hand"]` | Resolve a freighterDecom decision. |
| `events.resolveRegime` | `[change]` | Resolve a regimeChange decision (solitaire Authority Law). |
| `events.awardHeroism` | `[chitId, playerIdx]` | Award a heroism chit by the table's vote (not seat-checked). |
| `events.endTurnProblems` | `[]` | Query: what blocks events.endTurn (also view.endTurnProblems). |
| `events.score` | `[playerIdx]` | Query: the current VP breakdown of a player (also view.scores). |

### Module 0 - Politics

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `politics.resolveTally` | `[ideology]` | Resolve a politicsTally decision: where the Active Law moves. |
| `politics.resolveRepresentation` | `[place, discard?]` | Resolve a politicsRepresent decision. |
| `politics.resolveMartial` | `[ref?]` | Resolve a politicsMartial decision. |
| `politics.resolveInsurance` | `[lobby]` | Resolve a politicsInsure decision (Mishap Insurance). |
| `politics.resolveLegacy` | `[ideology]` | Resolve a politicsLegacy decision: where the Seniority Disk goes. |
| `politics.resolveBaton` | `[playerIdx]` | Resolve a politicsBaton decision: the new 1st Player. |
| `politics.resolveCubeSwap` | `[ref]` | Resolve a politicsCubeSwap decision. |
| `politics.lobby` | `[ideology]` | Free action (O4, once a Turn): pay 1 Aqua (0 under solitaire Sol Unification) and discard a delegate to put that Ideology's Law in force for the rest of your Turn. |
| `politics.discardDelegate` | `[ideology]` | Free action: discard one of your delegates; a vote tally follows. |
| `politics.discardPartner` | `[enterpriseId]` | Free action (4B8): remove your partner delegate from an enterprise. |
| `politics.cubesInUse` | `[playerIdx]` | Query: cubes in use out of 7 (also view.politics.cubesInUse). |

### Module 4 - contracts

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `contracts.discardTop` | `[deck]` | Free action (4B3d): Proposal Review - move the top card of a contract deck to the bottom, once, in the auction step of a Fundraise. |
| `contracts.startAuction` | `[deck]` | Free action (4B3f): start the contract auction for the top card of a contract deck (view.contracts.step lists the decks you may choose). Solitaire: no bidding, the contract is yours with a flat 6 years. |
| `contracts.resolveAuction` | `[bids{playerIdx: years}, tieWinner?]` | Resolve the pending contract auction in ONE command (hot-seat way: send it WITHOUT a seat - refused with 403 when a seat is given): bids {playerIdx: years} at most the opening bid, the LOWEST bid wins; tieWinner breaks a tie. API clients can instead bid seat by seat with contracts.bid / contracts.pass. |
| `contracts.bid` | `[years]` | Contract auction played seat by seat (API play): the initiator opens at the starting bid automatically (when it is the only eligible bidder it must still hold with contracts.bid or pass to close the auction); then each bidder in turn lowers (fewer years, 0 at least), matches the lowest bid or holds - the LOWEST bid wins (4B3f). Limits in view.pending.auction.minBid..maxBid. |
| `contracts.pass` | `[]` | Contract auction played seat by seat: the player whose turn it is drops out. |
| `contracts.chooseWinner` | `[playerIdx]` | Contract auction played seat by seat: the initiator breaks a tie among view.pending.auction.tied. |
| `contracts.abandon` | `[]` | Free action: give up the contract auction of this Fundraise. |
| `contracts.fulfill` | `[stackKey, cardIdx]` | Free action (4B4): announce the next destination step of your contract card in a stack (view.contracts.fulfill says whether it is reached); the last step fulfills it. |
| `contracts.resolveLate` | `[aquas]` | Resolve a contractLate decision: pay part of the late fee. |
| `contracts.resolveInsurance` | `[lobby]` | Resolve a contractInsure decision. |
| `contracts.resolveDelegates` | `[ideology?]` | Resolve a contractDelegates decision. |
| `contracts.resolveColonyTax` | `[payAquas]` | Resolve a contractColonyTax decision. |
| `contracts.resolveChipjack` | `[payAquas]` | Resolve a contractChipjack decision. |
| `contracts.resolveSwap` | `[swap]` | Resolve a contractSwap decision. |
| `contracts.resolveDiscard` | `[uid?]` | Resolve a contractDiscard decision. |
| `contracts.resolveWarden` | `[choice]` | Resolve a contractWarden decision. |
| `contracts.partnerOptions` | `[playerIdx?]` | Query: the partner enterprise choices (also view.contracts.partners). |
| `contracts.portfolio` | `[playerIdx?]` | Query: the cybernetics icons of a player's portfolio. |

### Module 4 - Colonists

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `colonists.resolveQueue` | `["earth" \| "space"]` | Resolve a colonistQueue decision. |
| `colonists.resolveRobots` | `[cardId]` | Resolve a colonistRobots decision. |
| `colonists.resolveFreeze` | `[discard]` | Resolve a colonistFreeze decision. |
| `colonists.resolveAge` | `[cardId]` | Resolve a colonistAge decision. |

### Futures

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `futures.resolveGrant` | `[deck]` | Resolve a futureGrant decision. |

### Module 4 - isobank

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `isobank.deposit` | `[stackKey, n]` | Free action (4D2e): deliver n Isotope FTs of a stack at the isobank into your isovault. Refused in a game without the isobank (config.noIsobank). |
| `isobank.withdraw` | `[stackKey, n]` | Free action (4D2e): withdraw Isotopes to fuel a GW/TW thruster of your isostandard in a stack at the isobank. Refused in a game without the isobank (config.noIsobank). |
| `isobank.exchange` | `["sell" \| "buy"]` | Free action (4D1d, once a Turn): sell 1 Isotope at your Bank for the exchange rate, or buy a speculator's Isotope (into your isovault; to your Bank in a game without the isobank). |
| `isobank.rival` | `[stackKey]` | Free action (Rival Isobank enterprise): exchange 1 Isotope for 6 Aquas. |

### Module 4 - starship

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `starship.launch` | `[]` | Free action (4D3): launch the desperation starship; opens the passenger decisions (view.starship.reqs lists the requirements). |
| `starship.resolvePassenger` | `[uid?]` | Resolve a starshipPassenger decision. |
| `starship.load` | `[stackKey, cardIdx?, isoFts]` | Free action (4D3d): load Isotopes (to your isovault) and one augmented Colonist from a stack Colocated with the starship. |

### Deals between players (N)

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `negotiation.giveAquas` | `[from, to, aquas]` | Deal (N): transfer Aquas between players (not seat-checked against the current Turn; `from` is the seat). |
| `negotiation.giveIsotopes` | `[from, to, n]` | Deal (N): transfer Isotopes at the Bank. |
| `negotiation.giveVault` | `[from, to, n]` | Deal (N): transfer isovault Isotopes (4D2e). |
| `negotiation.giveHandCards` | `[from, to, handIdxs[]]` | Deal (N): give Hand cards. |
| `negotiation.giveStackItems` | `[from, stackKey, cardIdxs[], fts, to, toKey, isoFts]` | Deal (N): give cards / FTs of a stack into the same Space of another player's stack. |
| `negotiation.giveStack` | `[from, stackKey, to, toKey]` | Deal (N): give a whole stack. |
| `negotiation.giveSite` | `[from, siteId, to]` | Deal (N): give a Claim. |
| `negotiation.canTrade` | `[]` | Query: may deals be made now (also view.canTrade). |
| `negotiation.tradeLock` | `[cardId]` | Query: the lock on a traded Hand card. |
| `negotiation.stackTargets` | `[from, key, to]` | Query: where cards of a stack could go in another player's mat. |
| `negotiation.freeSlots` | `[playerIdx]` | Query: the free Rocket / Outpost slots of a player. |
| `negotiation.ownedSites` | `[playerIdx]` | Query: the Sites a player has a Claim on. |

### State queries

| Name | Arguments | What it does and when it is allowed |
|---|---|---|
| `state.humansAt` | `[nodeId]` | Query: the players with a Human at a Space. |
| `state.crewLocation` | `[playerIdx]` | Query: where a player's Crew is. |
| `state.felonyAt` | `[playerIdx, nodeId, aboard]` | Query: could the player commit a Felony at the Space. |
| `state.hasPowersat` | `[playerIdx]` | Query: does the player have the Powersat Ability. |
| `state.counts` | `[playerIdx]` | Query: Claims / Factories / Colonies of a player. |
| `state.stockPrice` | `[spec]` | Query: the stock price of a spectral type. |
| `state.factoryCount` | `[spec]` | Query: Factories of a spectral type. |
| `state.season` | `[]` | Query: the current season. |
| `state.order` | `[]` | Query: the player indices in turn order. |
| `state.nextPlayer` | `[]` | Query: the player after the current one, or null at the year end. |
| `state.stacksAt` | `[nodeId]` | Query: every stack at a Space. |

<!-- RPC:END -->
