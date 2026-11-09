# High Frontier 4 All - hot-seat browser table

A playable browser version of the **High Frontier 4 All core game** (with the optional Modules 0, 1 and 2) for
several players sharing one screen: every player takes their turn at the same browser
window, one after another.

This directory is a **separate project** with its own Java game server (`server/`). The
server holds every game and runs every rule; the browser only renders the state and sends
commands. The server reuses the mission planner by compiling its sources into its own
build:
- the map graph (`SolarMap`, `MapLoader`, `MapNode`, `SiteData`) and seasons (`Season`);
- the movement rules (`planner.rules.MoveRules`, shared with the planner's `Pathfinder`):
  net thrust, burn and fuel costs (H5), lanes, Pivots and U-turns (H4), flyby / Oberth /
  Mag Sail bonuses (H8), Venus and synodic gates, powered / aerobrake landing and liftoff
  (H6), where a move may stop, and the Belt Roll (H10). Where the game applies a rule
  differently from the planner, `MoveRules` takes the variant as a parameter and the game
  passes its own (the constants at the top of `Movement`): no thrust gate on lander burns,
  the Europa / Io aerobrake fix, a one-way path keeps the Bonus Burns, sails burn up in
  aerobrakes only, an actual die for the Belt Roll. Pivots are paid the same way in both:
  the Bonus Pivot if one is left (always spent), else the move's Bonus Burns, else paid
  burns;
- the engine model (`EngineSpec`): the activated thruster of a move is built as one;
- the Fuel Strip (`FuelStrip`): geometry, chit position, weight classes and the jettison
  ladder (the "jettison N steps for the lighter class" hint). The browser gets the same
  table from the server (`data/fuelrules.js`, generated from `FuelStrip`);
- exact fractions (`Fraction`).

The planner was changed only by moving those rules out of `Pathfinder` into `MoveRules`; its
results, search statistics and tests are unchanged. Planner-only parts stay out of the
game: the route search itself and its turn-start boost menu (`ThrustBoost`: afterburn and
jettison chosen automatically), and the solar shut-down threshold (the game reads it from
its zones: no solar number in the Neptune zone, while Uranus' -5 is an ordinary modifier).

---

## Running it

Start the game server (Java 21+, Maven) inside `hf4all-game/server`:

```
mvn exec:java@run                    # http://localhost:8097/
mvn exec:java@run -Dexec.args=9000   # another port
```

and open **http://localhost:8097/**. The server serves the browser client from this
directory and keeps the games as JSON files in `server/games/` (not in git), so a game
survives a restart; the title screen lists them (*Continue a game*). `POST /api/stop`
(local requests only) stops the server. The page no longer works from `file://`.

From the title screen choose **New hot-seat game**, or **🎬 Demo scenarios…** (also in the
in-game Menu) to land straight in a year-9 position with factories, outposts, glories and a
fuelled rocket - either the plain mid-game demo or one of the scenarios below.

### Demo scenarios (testing the flows by hand)

Each scenario is the demo position (Amelia to play, Bo the 1st Player, Clara) changed so that
one decision or flow of the game is one click away; it opens with a short note on what to do.
Where dice decide, the die is loaded: the RNG state is set so the next rolls are known, and
the note says so. The server builds them (`server/.../engine/Scenarios.java`) and
`ScenariosTest` checks that each one really reaches its decision.

| Group | Scenarios |
|---|---|
| Operations | income (Module 0: Fundraise instead); research auction with a tie (equal Aquas, the initiator picks); free market (Hand card / Black-Side card in LEO); boost with a radiator orientation (Launch Fees); site refuel - ISRU or an opponent's Factory with permission; Air-Eater refuel with FINAO or the Hazard Roll; raygun prospect of several Sites with the Nanites re-roll; prospecting Luna with the 1st Player's permission; industrialize choosing a robonaut and a refinery; ET production at your own or an opponent's Factory; delivery; Mine Revival (Termite Nest, a card Operation); industrializing as a free action (Solid Flame JELLYBOTS) |
| Movement | the engine builder with a support choice; aerobrake Hazard with FINAO or a loaded roll of 1 (the Rocket explodes); a radiation belt roll that fries weak cards; liftoff with an opponent's Factory (permission + Hazard Roll); a factory-assisted liftoff from a high-gravity Site (Psyche: Hazard Roll, the crash Hazard next to it ignored); an acetylene rocketplane liftoff from the Venus Aerostat-Xity to Low Venus Orbit (the rulebook example); a negotiated Powersat push |
| Module 1 - Terawatt (`m1-*`) | `m1-promote` Promotion at your own or an opponent's Colony (1A5); `m1-gw` a GW thruster with isotope refuel, loading gold Fuel and a GW afterburn (1C); `m1-freighter` ET production into a new Freighter Stack and the Load Limit (1B); `m1-freighter-move` moving the Freighter Stack (1 Burn, a push for 2, a Bonus Pivot, landing at a Size 1 Site, 1B4); `m1-mobile` a promoted Freighter turns the cubes into Spacecraft - lift a Factory cube off its Claim, land a cube on a free own Claim, the big cube swap, the 1B7a decision after the Freighter's loss (1B6-1B8); `m1-elevator` the Epic Hazard building the Mars Space Elevator (FINAO or a loaded die), then crossing it as a free action (1A6, 1B9) |
| Free actions | fuel and cargo (load, FT ↔ fuel, jettison, light radiator, swap); take a glory chit; build a colony; claim jump and Murder/Suicide (Bo, Felonious); glitch repair (Clara); dirt refuel; Mooncable; heroism vote; discarding your Factory / Claim |
| Year end & events | the end of the Sunspot Cycle (a Seniority Disk goes, the 1st Player starts the year - the 1st Player does not change in the core game); Glitch event tie; pad explosion ties (Clara, then Amelia, choose the lost card); budget cuts; solar flare; Anarchy; the Kreutz sungrazer melting; the end of the game |
| Negotiation | a deal with both Rockets in LEO |

### Original card art and game graphics (one-time setup)

The cards are shown with their original artwork when `assets/cards/` exists, and the
playmat, Fuel Strip, Dry/Wet chits, map pieces, beads, dice, glory chits and faction logos
use the original graphics when `assets/gfx/` exists. The images
are © ION Game Design / Sierra Madre Games and are **not stored in git**
(`.gitignore`); recreate them locally from the official Vassal module ("High Frontier 4
All" by Stefano Tine', released with permission from ION/SMG):

```
python tools/extract_cards.py --download
```

This downloads `High_frontier4_1.6.1.vmod` (75 MB) from the Vassal module library into
`.cache/`, checks its SHA-256, and writes 194 card images (77 patent cards x 2 sides + 14
Module 1 cards x 2 sides (Black and Purple) + 6 Crew cards x 2 factions) plus 92 graphics
into `assets/gfx/`. If you already have the
module file: `python tools/extract_cards.py path/to/High_frontier4_1.6.1.vmod`. Without the
images the game draws everything itself; *Menu → Original game graphics* switches between
the two.

`data/playmat.js` (in git: coordinates only, no artwork) says where each stack slot (and,
unused since the playmat switched strips, each Fuel Strip position and Net Thrust space)
sits on those graphics. It was generated by
`python tools/build_playmat.py <module>` from the module's Playmat board definition.

The Fuel Strip on the playmat, in the ship dock and in the fuel dialogs is the planner's cut-out of the
rulebook's strip (`assets/fuel-strip.png`, the planner's `static/docs/fuel-strip-transparent.png`)
with the position of every one of its 57 black-line steps (`data/fuelstrip.js`, from the
planner's chit-editor data `static/data/chits-edited.json`). Both are in git, like the
planner's own copies, and are refreshed with `python tools/build_fuelstrip.py` (reads the
planner, writes only into `hf4all-game/`). The Dry and Wet Mass chits sit on those steps.

Developer shortcuts (URL parameters):

| URL | Opens |
|---|---|
| `?demo=1` | a new copy of the demo position (made by the server) |
| `?demo=<scenario id>` (e.g. `ev-pad`, `mv-hazard`, `op-et`) | a demo scenario with its note; ids from `GET /api/scenarios` |
| `?demo=1&tab=hand` (`patents`, `players`, `log`, `help`; `mat` opens the playmat) | demo on a side-panel tab |
| `?demo=1&open=move` | demo with a movement in progress (move options on the map) |
| `?demo=1&open=movePrep` / `auction` / `boost` / `card` / `site` / `score` / `setup` / `library` / `spaces` / `negotiate` | demo with that dialog or screen open |
| `?demo=1&open=move2` | two steps into a movement, with the "after this step" preview on the next Space |
| `?demo=1&open=handover` / `keys` | hand-over screen with the "since your last turn" digest / keyboard help |
| `?demo=1&open=playmat` (`&p=1`) | the playmat of the active player (of player 1) |
| `?demo=1&...&gfx=0` | any of the above with the original graphics switched off (drawn fallbacks) |
| `?demo=1&open=murder` | Murder/Suicide dialog (turns on Anarchy and parks Amelia's Rocket on Nereus first) |

Tests: `mvn test` in `server/`:

- **golden-trace parity**: about 8,000 engine calls recorded from the original browser
  rules engine (seeded random games with 2-5 players, the demo position with Anarchy
  switched on and off, and the scripted checks of the former smoke test) are replayed on
  the Java engine from the same state with the same arguments; the resulting state
  (including every log line), return value or rule-error message must be identical;
- **map parity**: the map built on the planner's `SolarMap` gives the same nodes, names,
  routes, lane labels, synodic gates and Adjacent Sites as the browser's `mapgraph.js`;
- **demo parity** and an **HTTP test** of the API (new game, commands, 409 / 422 / 403,
  undo, dice making undo final, queries, export / import, restart persistence);
- **rule fixes** (`RuleFixesTest`): rules the first port got wrong, found in a later review
  of the whole rulebook - one scenario each (lander burns before an aerobrake, no
  aerobrake on Europa / Io, factory refuel into a new Outpost, no fuel lost past Wet 32,
  Glitch Roll on all Colocated stacks, Glitch event with Colocated Humans and ties,
  cycler flare shielding, Air-Eater rounding, J5d modifiers) and `MinorRuleFixesTest`
  for the smaller ones (Neptune push, Powersat in Anarchy, the Luna Felony, the kreutz
  sungrazer's Claim, Claim disks and Factory cubes, raygun range, pad explosion ties,
  Nanites re-roll choice, heroism timing, selling from the Bank, ET production into a
  glitched Rocket, Fogg's heavy radiators, Heatsink Fountains in Operations); one **house rule**
  replaces a printed one: a Bernal keeps its Fuel across Turns while it is the player's flying Bernal
  (2B2d forfeits it at the end of the Turn; here moving another Bernal or anchoring does, `RuleFixesTest`);
- **card Abilities** (`CardAbilitiesTest`): the review of every printed Ability - Mine
  Revival, Jellybots, the Magnetoshell's industrialization ban, flare / belt immunity
  only while Operational, Divining Nubots and Scoop on Colocated ISRU cards, the
  Atmospheric Scoop's Adjacent Sites, Scavenging on ISRU and Factory refuels, Project
  Valkyrie's Felony, the Magnetocaloric
  Refrigerator cooling its own generator;
- **the player's choices** (`PlayerChoicesTest`): the supports decommissioned with an industrialization
  are picked (a pick that cannot support is refused), an ET production offers the cards of the stacks
  (decommissioned to the Hand first);
- **water as Cargo and as Fuel** (`WaterMassTest`): Aquas as Cargo move both chits, as Fuel only the
  Wet chit, Cargo FTs <-> Fuel only the Dry chit, a jettison only the Wet chit;
- **isotope fuel and GW/TW thrusters** (`IsotopeTest`): gold FTs as cargo (transfer, load, jettison,
  Fuel <-> FT, mass), fuel mixing, the iso-standard, isotope factory refuel, the additive refuel
  count, the GW afterburn "+X" and its Oberth bonus, no movement-modifying supports, TW Synodic
  Comets, Colliding FRC's two reactors;
- **Module 1 Freighter Stack** (`FreighterStackTest`): creation by transfer / ET production / stack swap, dissolution when the
  Freighter card leaves (Cargo to an Outpost), no Fuel and minimum Mass 1, the Load Limit (cards, blue and gold FTs, the Freighter
  card excluded, the Purple-Side's larger limit), Factory loading only, ANY Freighters not sellable, on-board nuclear supports,
  unpromoted decommission, deals into the stack;
- **Module 1 Freighter movement** (`FreighterMovementTest`): net thrust 1 / 2 pushed, one Burn then coasting, Pivots (a push or a
  Bonus Pivot), flyby Bonus Burns, Factory / belt-start thrust, landing and liftoff (Size 1, Size 3 refused, factory-assist but
  not through a lander burn, `landBelow`, thrust above the Size), the rocketplane price (2 x Mass) and the look-ahead through lander
  burns, the solar-heated zone limit, Hazards, Belt Rolls with net thrust 1, a failed Cargo card glitching the stack (belt and
  flare), the Freighter card failing, H1b per craft and per card, the Rpc and the view;
- **Module 1 Mobile Factories** (`MobileFactoryTest`): a promoted Freighter makes every cube a Spacecraft that moves like it (net thrust
  1 / 2 pushed, its Bonus Pivots and Abilities, once per Turn each, H1b), and not before; lifting a Factory cube off its Claim abandons
  the Factory (the last of a type: stock price 10), landing on a free own Claim establishes one, on an opponent's or an industrialized
  Claim it stands next to the disk; a cube uses itself as the Factory on a Claim of Size 5 or less; a colonized cube cannot move; a
  small cube failing a belt / flare is discarded; pad-explosion immunity; cubes as Cargo (the Freighter card's Mass, the Load Limit);
  the big cube swap (1B8); the decision after a promoted Freighter's decommission (1B7a: replace a small cube with the big cube or
  return the card to the Hand); token VP without stock VP off a Claim (1E2); the seven-cube limit; a core game untouched; a Mobile Factory's acetylene rocketplane liftoff from an Atmospheric Claim and the refusal to land on a Size 6+ Claim by itself;
- **Module 1 Epic Hazard and Space Elevators** (`ElevatorTest`): the board's eight elevators in `data/rules.js` (`elevators`, ids and ends),
  building with FINAO or a rolled success, a 1 decommissioning the unit (Factory cube, Mobile Factory, the Freighter: 1B7) and building
  nothing, the requirements (a Factory at one end, your cube at the other, an elevator that exists and is not built yet), the automatic
  Claim of an unclaimed (also Busted) end, cargo transfer across an elevator by a Factory owner and by another player with a Factory
  owner's permission, destruction at the end of a Turn with no industrialized end, the doubled stock price in the endgame scoring, a
  core game untouched;
- **Module 1 scoring and the scripted game** (`Module1ScoringTest`, `Module1IntegrationTest`): a three-player one-cycle Module 1 game played to its end through `endTurn` with
  the full breakdown checked (Claims, Factories, Colony, Rocket, Mobile Factories and the big cube as token VP, elevator-doubled stock, Colony bonus, heroism), a 5-cycle
  game ending after 60 years, and a single-player scripted game through `Rpc.call` only: two research auctions (GW and Freighter), ET production of both, an isotope
  refuel, a GW move with afterburn, Promotion at a Colony, a Freighter move, a Mobile Factory move and an Epic Hazard with FINAO;
- **acetylene rocketplane** (`RocketplaneTest`): the price (2 x the Wet Mass before the
  afterburn), FTs burnt not loaded, Outposts paying before the craft's cargo, too few FTs,
  no rocketplane from an airless Site.

**Planner cross-check** (`server/src/test/java/.../engine/PlannerCrossCheck.java`, a
program, not part of `mvn test`): Rockets are assembled in the game, their engines typed
into the planner (`EngineSpec`, Dry Mass, fuel steps, start Space, season) and every route
the planner returns is replayed in the game step by step - the planner's engine,
afterburn and jettison per turn, the same route through the bend points, each move ending
where the planner ends a turn, the same fuel at the end. Hazards are passed with FINAO,
dice are loaded to 1, a new turn just advances the Sunspot Cube (no events), and fuel the
game saved is jettisoned at a turn start (a free action) to match the planner's weight
class. Belt Rolls do not decide whether a route works: the planner reports only the worst
roll a route can meet (`worstRadRoll`, by design), so cards a Belt Roll destroys are put
back, and the planner's `worstRadRoll` is compared with the game's worst roll (a 6) on the
same route instead. It prints, per case, how many routes work and, for the rest, the root
cause.
After `mvn -q test-compile`, from `server/`:

```bash
java -Xmx8g -Dplanner.search.max.turns=4 -cp "target/classes;target/test-classes;../../src/main/resources;$HOME/.m2/repository/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar" com.hf4all.game.engine.PlannerCrossCheck
```

The fixtures live in `server/src/test/resources/fixtures/` (`map.json`, `demo.json`,
`traces/*.json.gz`). They were recorded once from the original browser engine, which has
since been removed: the Java server is the only implementation of the rules, and the
fixtures stay as frozen regression tests. A trace record is
`{fn, args, before, after, result, error}` (`before` = `"$prev"` for the previous
`after`, `after` = `"$same"` when nothing changed). The 30 records whose outcome changed
on purpose with those rule fixes are listed, with the reason, in
`TraceReplayTest.RULE_FIXES`: they are still replayed but not compared.

---

## Project layout

```
hf4all-game/
  index.html            entry point (loads everything below in order)
  css/game.css          the whole look: dark "mission control" theme, cards, modals, HUD
  assets/board.jpg      the HF4A map image (same file the planner uses)
  assets/cards/         original card images - NOT in git, made by tools/extract_cards.py
  assets/gfx/           original playmat / chit / piece / logo graphics - NOT in git, same tool
  assets/fuel-strip.png the Fuel Strip cut out of the rulebook (same file the planner uses)
  data/
    map.js              GENERATED graph: 1486 nodes, edges, Hohmann lane labels, zones
    cards.js            the 77 core patent cards + 14 Module 1 cards + 6 Crew cards, transcribed (strict JSON)
    playmat.js          GENERATED positions on the original playmat graphics (Fuel Strip steps etc.)
    fuelstrip.js        GENERATED positions of the 57 steps on assets/fuel-strip.png (from the planner)
    fuelrules.js        (served by the game server, not a file) the strip's intervals and weight classes from FuelStrip
    rules.js            zones, glory/heroism chits, sunspot cycle, stock prices, privileges
    raygunhubs.js       the Spaces a raygun prospects more than one Site from, with those Sites (server only)
  js/
    util.js             namespace, formatting helpers
    fuelstrip.js        Fuel Strip geometry for drawing (labels, positions, classes)
    mapgraph.js         map geometry and names for drawing (routes through bend points)
    cards.js            card faces and stats for display
    state.js            read-only helpers over the state (stack positions, cargo mass, ...)
    net/api.js          HTTP client of the game server
    net/remote.js       the engine as seen by the browser: commands are recorded and sent
                        to the server, queries answer from the server's view
    ui/*.js             app controller, board, side panel, dialogs, negotiation screen, setup, cards, demo,
                        ship dock + drag and drop (dock.js), minimap, turn assistant (assist.js),
                        live auction (auction.js), playmat view (playmat.js), original graphics (gfx.js)
  UI-DESIGN.md          interface audit, design decisions and further UI proposals
  tools/
    build_map.py        regenerates data/map.js from the planner data (read-only access)
    extract_cards.py    recreates assets/cards/ and assets/gfx/ from the official Vassal module
    build_playmat.py    regenerates data/playmat.js from the module's Playmat board
    build_fuelstrip.py  copies the planner's Fuel Strip image + step positions (read-only access)
  server/               the Java game server (Maven project, see below)
    pom.xml             compiles the planner's sources (../../src/main/java) into the build
    src/main/java/com/hf4all/game/
      Main.java         starts the server (port 8097)
      data/             Rules (data/rules.js), CardDb (data/cards.js),
                        GameMap = the planner's SolarMap + game overlay (zones, site flags, routes)
      model/            the game state, field for field the JSON the client renders
      engine/           the rules: FuelTrack (on the planner's FuelStrip), Dice (mulberry32),
                        Cards (J), Isotope (Module 1 iso-standard), FreighterStack (Module 1 Freighter Stack, 1B), MobileFactory (Module 1 Mobile Factories,
                        big cube swap and the promoted Freighter's loss, 1B6-1B8), Elevators (Module 1 Epic Hazard and
                        Space Elevators, 1A6, 1B9),
                        StateOps, Actions (G), Movement (H, Fraction fuel),
                        Operations (I), Events (D, K, M), Negotiation (N), DemoFactory,
                        Scenarios (the demo scenarios, with loaded dice)
      api/              Rpc (commands and queries by name), ViewModel, GameService
                        (versions, undo, persistence)
      server/           GameServer (JDK HttpServer), ApiHandler, StaticHandler
      store/            GameStore: one JSON file per game, written atomically
    src/test/           parity tests (golden traces, map, demo), rule-fix and scenario tests, the HTTP API test
```

### Architecture

- **The server holds the game.** The whole game is one JSON object `G` (players, stacks,
  Fuel Strips, decks, sites, RNG state, log) - in Java the `model/` classes, serialized
  field for field as before, so saved files and the client's renderers are unchanged.
  The server keeps a version number per game (optimistic concurrency) and the undo
  history, and writes the game to disk after every command.
- **The browser sends commands.** `HF.app.act(fn)` runs `fn` against stand-ins of the
  engine (`js/net/remote.js`): the commands it issues (`ops.boost`, `movement.step`, ...)
  are sent as one step to `POST /api/games/{id}/commands`; the answer is the new state plus
  a *view* (scores, card statuses, which Operations and free actions are possible and why,
  thrust and move options, ...) computed by the server. A rule violation comes back as
  `422 {error}` with the rule reference ("burn limit 4 reached (H5c)") and is shown as a
  toast; nothing changes. Dialog previews with choices (support chain, afterburn) ask
  `POST /api/games/{id}/query`.
- **Hot-seat now, seats ready.** Every command may carry `seat` (the acting player); the
  server then checks that it is that player's decision. The hot-seat client omits it.
- **Dice are final.** All randomness goes through a seeded RNG stored in `G` (mulberry32,
  the same sequence as the former browser engine); an action that rolls a die clears the undo
  history. Undo is otherwise unlimited within a turn (Ctrl+Z, and "Step back" during movement).
- **Movement is priced, not searched.** `Movement.evaluate()` is a pure function that
  prices one route from the current move state (burns, bonus burns, pivots, fuel,
  landing method, hazards, belts, flybys, synodic gates, lander-burn look-ahead) with the
  planner's `MoveRules`. The map shows every neighbouring Space with its cost; the player
  clicks the next Space. The planner's route search is deliberately not part of the game.

### Game server API

The complete HTTP API - endpoints, seats and errors, the game loop for a client without the browser, the `state` / `view` JSON, every pending decision, every command and query - is in **[API.md](API.md)** (also machine-readable at `GET /api/rpc`). `HttpOnlyGamesTest` plays complete games through HTTP only; `ApiDocsTest` fails when a command, query or view field is missing from the documentation.


| Request | Does |
|---|---|
| `GET /api/games` | the saved games, most recent first |
| `POST /api/games` `{players:[{name,crew,face,bot?}], cycles, seed, modules?}` | new game; `modules` lists the expansion modules in play (any of `["m0","m1","m2"]` = Module 0 Politics, Module 1 Terawatt, Module 2 Colonization; omitted = core game, `G.config.modules` stays null); `bot: "goal"` seats the server's bot, which then plays that seat by itself whenever it is up (the reply and every `GET` carry `bots`, `botBusy`, `botError`) |
| `POST /api/games/demo` `{scenario?}` | a new copy of the demo position, or of a demo scenario (the reply adds `scenario`: id, group, title, text) |
| `GET /api/scenarios` | the demo scenarios: id, group, title, what to do |
| `POST /api/games/bots` `{seed?, delayMs?}` | a game of two bots, played by the server at once (title screen: "Bot vs bot game"; the reply and every `GET` carry their status as `botRun`); `GET /api/games/{id}/bots` polls them, `POST .../bots/stop` and `.../bots/start` stop them and let them play on; they play only while a tab watches the game (`.../bots/leave` when it closes, or 90 s without a poll) and play on when it is opened again |
| `POST /api/games/import` `{state}` | a saved game file becomes a new game |
| `GET /api/games/{id}` | `{id, version, canUndo, state, view}` |
| `POST /api/games/{id}/commands` `{version?, seat?, cmd, args}` or `{batch:[{cmd,args}]}` | run commands as one step; `422 {error}` on a rule violation, `409` on a stale version, `403` when the seat may not decide; the reply adds `events`: new dice `rolls`, the sunspot `lastEvent` and `booms` (cards lost against their owner's will, for the explosion effect - never stored in the state) |
| `POST /api/games/{id}/undo` `{version?, to?}` | undo the last step of the turn (not past a die roll); with `to` (a trace record index) back to the position before that command, however far - the trace is replayed, nothing is deleted from it (for training the bot) |
| `GET /api/games/{id}/rewinds` | the positions the game can go back to: every command of the trace's live line with `year`, `turnNo`, `pending`, `turnStart` |
| `POST /api/games/{id}/query` `{cmd, args}` | a read-only question, e.g. `movement.plan` with a support chain |
| `GET /api/games/{id}/export` / `DELETE /api/games/{id}` | download / delete a game |
| `GET /api/games/{id}/trace` | the move trace (`<id>.trace.jsonl` beside the save): the newGame config, then every executed command of every seat - the bot's too - and every undo; replayable with `GameTrace.replay` |

Command and query names are `module.function` (`movement.step`, `ops.prospect`,
`negotiation.giveSite`, ...) with positional arguments; the full list is
`server/.../api/Rpc.java`. Module 1 adds (all `COMMAND`s unless marked): `ops.promote`, `ops.epicHazard` (+ query `ops.epicOptions`), `movement.startFreighter`, `movement.startMobile`
(+ queries `movement.freighterPlan`, `movement.mobilePlan`), `actions.swapStacks`, `actions.swapBigCube`, `actions.loadCube`, `actions.unloadCube`, `actions.elevatorTransfer`,
`actions.elevatorCube` and `events.resolveFreighterDecom` (the pending Freighter decision of 1B7a, decided by the first player of `pending.queue`); `actions.transfer`,
`actions.loadFuel`, `actions.jettisonFts` and `negotiation.giveStackItems` take the trailing isotope / grade arguments. The view carries `freighterPlan`, `mobileCubes`,
`swapTargets`, `epicOptions`, `elevators` and `promoteOptions` (null in a core game).

### Map data

`tools/build_map.py` reads the planner's `data-hf4-v2.json` and writes `data/map.js`:

- node types (burn, hohmann, lagrange, site, radhaz, flyby, venus, decorative), landing
  burns with thrust requirements, flybys, Solar Oberth, synodic comets, site size /
  spectral type / hydration / flags;
- Hohmann **lane labels** (same lane = straight through, different lane = Pivot) and
  one-way **aerobrake** edges;
- hazards are split into *aerobrake* (on one-way paths) and *crash* hazards;
- **heliocentric zones**: Mercury-Jupiter come from the planner's solar modifiers; the
  planner stores -4 for everything beyond Jupiter, so Saturn / Uranus / Neptune are told
  apart by sampling the board image's background band colour around each node.
  Zone modifiers follow the printed board: Saturn -4, Uranus -5, Neptune no solar power.

Decorative nodes (route bend points) are collapsed into routes between real Spaces, so a
Spacecraft can never stop on them and the drawn path follows the printed curves.

---

## The experience (screens)

1. **Title** - new game, continue a game the server keeps, load a file, demo scenarios, rules summary.
2. **Setup** - 1-5 players; each is dealt a Crew card and picks one of its two faction
   sides (privilege, clout, crew thruster shown); game length 4 / 2 / 1 sunspot cycles (and 5, a 60-year game,
   with the "Module 1 - Terawatt" toggle on, 1A2b); seed; optional "pass the device" screen. The best clout becomes 1st Player.
3. **Game table**
   - **Top bar** - the head of the right column (the map uses the whole height on the
     left; on narrow screens the bar sits on top): sunspot-cycle dial (seasons, event spaces,
     cube in the 1st Player's colour, seniority disks in the centre), year / season / Anarchy,
     🤝 Deal (the Negotiation screen), Undo, Save and Menu as icons, and the turn order with
     live VP (a chip opens that player's playmat).
   - **Board** - the printed map with pan / zoom (wheel, drag, arrow keys, buttons, "centre on me",
     "centre on Earth"). Overlays: Rockets and Outpost chits in player colours, Claim disks,
     Factory cubes, Colony domes, Busted markers, glory chits still on the map (centred on
     the printed glory circles), glitch markers; the heroism chits are the medals printed on
     the map (hover one for its name). Hovering any Space explains it (type, zone, hazards, ownership, stacks
     there, and - while moving - exactly what moving there costs or why it is illegal).
     A "Spaces" toggle colour-codes every Space by type with a legend.
     Rockets, Outposts, Claims (the Factory cube standing on the disk, the Colony dome on the
     cube) and Busted
     markers stand exactly on their Space - the planner map's position, i.e. the hex centre;
     only when several pieces share a Space are they fanned out around it. Figures grow when zoomed out, carry the player's initial,
     and the current player's Rocket has a halo. A **minimap** (top right) shows the whole board and the viewport;
     click or drag it to pan.
     **Explosions**: cards lost against their owner's will (hazard roll, radiation belt, solar
     flare, glitch, pad explosion, sail burn-up, ...) blow up on the map in a comic-book burst
     at their stack's Space - a shouted word by cause (KABOOM!, ZAP!, FRZZT!, BZZT!), debris,
     smoke, a shaking map and a caption naming the lost cards (`HF.ui.fx.demo('hazard')` in
     the console shows one). Then a human seat gets the **list of its losses** (each card's
     picture, the cause, the stack and Space) with only an OK button - also for the losses of
     the bot's steps (the server numbers them: `losses` / `lossSeq` in every response).
   - **Playmat** (`P`, the dock, the player chips or the **Mat** button of the side panel) -
     a view over the whole map column (the side panel stays) of a
     player's mat as on the table, with the original graphics: the rulebook's Fuel Strip with
     the Dry Mass chit (player colour) and the Wet Mass chit (blue water, black dirt, gold
     isotope) on their printed steps and the fuel on board highlighted between them (net
     thrust is in the caption under it, the dock and the movement HUD); the LEO slot with Aquas beads and glory
     chits, the Rocket, Outpost 1 and Outpost 2 slots with their cards cascading as real
     stacks, and the Hand. Drag cards and FT beads between stacks on the same Space (cargo
     transfer, free action), onto an empty slot to create it (a Freighter slot, with Module 1: the Freighter card only), onto the Fuel Strip to load
     fuel, or a stack card onto the Hand to decommission it; drag a Hand card onto LEO to
     boost it, onto *Sell* (Free Market) or *Discard*; click a Hand card for Boost / Sell /
     Discard / both sides; click FT beads to jettison them; drag the Wet Mass chit left along
     the black line to jettison Fuel (the dock's strip too). Hovering a card shows it large
     with its Operational status. Other players' mats are read-only (player chips at the
     top). It also opens during a movement, read-only (no free actions mid-move, H1c), with
     the movement's numbers and a ghost Wet chit for the fuel the move will burn. `Esc`
     returns to the map.
   - **Ship dock** - a strip under the board with the active player's Rocket: the full Fuel
     Strip (large, with the Dry and Wet chits) and, in the empty corner under its curve, the
     weight class, Dry/Wet mass, fuel steps, the engines that can fire (net thrust, burns of
     fuel; "🔧 Build an engine" while a thruster needing supports has none) and the Move /
     Load fuel / Unload (Fuel -> FT Cargo) / Jettison / engine builder / Playmat buttons; card-art
     thumbnails with Operational dots, **every own stack wherever it is** (those away from the Rocket
     say where; LEO always, empty too), a "New outpost" slot and the Hand. The sections are **packed** with as little empty
     space as possible, in any order (`Dock.pack`: bottom-left on a skyline; the given order and the
     tallest / widest / largest first are tried, then two sections swap while the dock gets lower),
     never sideways; a new dock width packs them again. A stack shows at most 5 cards in a row and
     3 rows, then scrolls down. The **◂ Fuel** handle beside the Rocket's and each Bernal's Fuel Strip
     hides / shows that strip (saved per stack in the settings); a hidden strip leaves its numbers,
     engines and buttons, still a place to drop FTs on as fuel.
     Cards and FT chips are **dragged** between stacks; FTs dropped on the Fuel Strip are loaded as fuel.
     On a bot seat's Turn the side panel's Turn buttons, the dock and the playmat show that player's
     position read-only: their buttons are dimmed and a click says whose Turn it is (looking around,
     the log and negotiating stay open).
     Collapsible (`D`). During a movement it stays available, collapsed by default and
     read-only (the movement HUD sits above it).
   - **Card names show their cards** - a card name anywhere in the page's text (the log, the turn
     report, events, hints, toasts, dialog texts) is dotted-underlined and shows the card on hover
     (Alt: the other side); a list (select) of cards shows the chosen card as a thumbnail beside it.
     One MutationObserver does it for everything rendered (`UI.cardRefs`, `js/ui/cardview.js`); text
     that already shows its card (thumbnails, full cards, picture tips) and the map are skipped. Crew
     cards are left out: their names are the factions, the players' names. Pointing at a toast keeps it.
   - **Site inspector** - click a Site: size, spectral type, hydration, flags, landing and
     prospect thresholds, delivery cost, stock price, owner, every stack there.
   - **Movement HUD** - while moving: activated thruster, burn pips (used / limit), bonus
     burns and pivots, a fuel bar, fuel per burn, weight class, Step back (`Backspace`),
     Cancel (`Esc`), End movement (`Enter`); hovering a Space previews "after this step"
     burns and fuel; entered Spaces are numbered on the map. Legal next Spaces pulse on the map with cost badges
     (`1B` burn, `b` bonus burn, ✦ bonus pivot, ☠ hazard, ☢ belt, `+2` flyby, ⬇ landing);
     illegal neighbours are marked and explain why on hover.
   - **Side panel tabs**
     - *Turn* - player header (privilege, Aquas, hand, VP), clickable **Next steps** hints
       computed from the position (move with which thruster, empty tanks, jettison to a
       lighter class, site Operations possible here, glory, glitches, flare exposure), the turn checklist: Movement,
       the nine Operations (each greyed out with the reason when impossible; Research only
       lightly, it still opens the decks to look at, nothing can be bought), contextual
       free actions (take glory, build colony, claim jump, Murder/Suicide, dirt refuel,
       Mooncable, glitch repair, heroism vote), End turn, recent log.
     - *Mat* - not a tab: the button opens the playmat (above), as do `2` and `P`.
     - *Hand* - full cards, White/Black-Side toggle, discard.
     - *Patents* - the six decks (with Module 1 also the GW/TW and Freighter decks) with the always-visible top card and Auction buttons.
     - *Players* - a stacked **VP race** with the game clock, all factions, VP breakdowns, stack locations, exploitation tracks,
       glory chits, heroism chits; "Negotiate a deal" and a Deal button per opponent.
     - *Log* - filterable (all / dice / events / current player).
     - *Help* - how to use the app: a turn, moving, cards / cargo / fuel, Operations and
       auctions, deals, the map, undo / saving / settings, and the keyboard table. (The core
       rules summary stays on the title screen.)
   - **Other side of every card** - hold `Alt`: every card on the screen (Hand, stacks,
     dock, playmat, tooltips, dialogs) shows its other side (White ↔ Black, Crew faction
     sides) until the key is released.
   - **Dialogs** - movement preparation (only the player's **engines**, one line each: name, net
     thrust, fuel per burn, burns, what is special - the thrust breakdown and the supports are in
     tooltips - afterburn and the negotiated push; a 🗑 deletes a built engine),
     the **engine builder** (pick a thrust-triangle card of the Rocket and one support per
     requirement, recursively - J1c; the player adds every support: the stack's cards stand next to the engine, those that can meet the current requirement are highlighted, a click or a drag onto the requirement adds one, a wrong drop says why, ✕ takes one out; nothing fills itself; the
     engine is saved with the Rocket until one of its cards leaves it; thrust triangles that
     need no supports - Crew, sails, plain thrusters - are always available and need no
     building), another player's **permission** as an orange tick box that starts unticked
     every time (an opponent's Factory, prospecting Luna, a Powersat push; a Factory Hijack
     is the alternative tick) and FINAO-or-roll before using an opponent's Factory or
     entering hazards; a liftoff with too little thrust from a Site with a Factory asks first
     ("Thrust too low: factory-assisted liftoff?", with its cost and risk); cargo transfer, fuel
     loading with a live Fuel Strip preview and a "Load all" button (from the Home Bernal's Bank
     when there is one), jettison preview, the nine operations (auction with every player's bid and
     tie-break, free market, boost with radiator orientation and running cost, site refuel,
     prospect with success odds, industrialize with the supports to decommission picked by the
     player and a preview of what is decommissioned, ET production (Hand cards and the cards of
     every own stack - decommissioned to the Hand first - up to 1 + the Engineers present), delivery - refuel and ET production also at an opponent's Factory with
     permission or a hijack), Murder/Suicide, budget cuts, sunspot events, dice, heroism
     vote, card details, card library, final scores.
   - **Negotiation screen (N)** - pick a giver and a receiver (any two players, on anyone's
     Turn) and carry out the deal item by item: Aquas (N1); Hand cards (N2) with the
     academia re-trade lock shown on locked cards; stack cards and FTs into the receiver's
     stack on the same Space or a new Rocket / Outpost there, including a Crew that stays
     under its owner's control (N3d); a whole Rocket / Outpost; a Claim with its Factory and
     Colony (N3, with the disk / cube limits). Paused during movement and pending decisions.
   - **Live auction** - the lot shows the patent and the bonus supports the winner also
     takes (I2g: the open top card of each support deck it needs). The device goes round the
     table: open, Raise / Match / Hold / Pass,
     automatic I2e tie-breaks (initiator, Marketeer, otherwise the initiator picks), undo
     bid; "Enter final bids instead…" keeps the quick form.
   - **Keyboard** - `M` move, `E` end turn (asks first if the move or Operation is unused),
     `Z`/`Ctrl+Z` undo, `1`-`7` tabs, `D` dock, arrows pan (Shift: farther), `F` fit, `C` centre,
     `+`/`-` zoom, `N` deal, `?` Help tab,
     hold `Alt` for the other side of every card.
4. **Turn report** - when a human seat's Turn begins (after the bot's Turn, or between turns of a
   hot-seat game, where it also says "pass the device to Bo"): the player's Aquas / Hand / VP / Rocket,
   the events since their last Turn, the cards they lost (pictures), the Glitches they got, and per
   other player only the main action and its effects (Operations and Colonists' free actions,
   claims, Factories, purchases - no movement, bids or cargo).
5. **Game over** - ranking with the full M2 breakdown (claims, factories, colonies, rocket,
   stock price, colony bonus, glory, heroism, Aqua tiebreak).

---

## Rules coverage (core game and Module 1)

Implemented:

- **Setup (C)**: Crew deal & faction side, 6 Aquas (+2 Secretary-General), clout → 1st
  Player, shuffled decks, glory chits, heroism chits with 3+ players.
- **Year (D)**: turns clockwise from the 1st Player; sunspot cube advance; events;
  seniority disks; game end after 4 cycles (configurable).
- **Quick Start (Appendix V1)**, a setup option for 2+ players and 4+ cycles: 0 Aquas; a
  12-year draft where each Turn is taking the top card of a patent deck into the Hand (no
  bonus supports, no academia hand limit, Module card limits kept; no events, no other
  commands - the server refuses them); a bonus round selling Hand cards for 1 Aqua each to
  the bottom of their decks; then the first Seniority Disk is discarded and year 13 starts
  with the sunspot cube on the start slot (`engine/QuickStart.java`, `G.quickStart` phase).
- **Stacks (E)**: LEO / Rocket / 2 Outposts, creation by transfer, empty stacks removed,
  decommission rules (Crew back to LEO, ablating heavy radiators, lost FTs and fuel).
- **Mass & fuel (F)**: the printed non-linear Fuel Strip, Dry ≤ 23 to move, red-line mass
  adjustments, fuel grades and mixing, weight classes.
- **Free actions (G)**: cargo transfer (with infectious glitches), load fuel, FT↔fuel,
  jettison fuel / FTs / cards, radiator to light, Phileas Fogg (also Fogg's heavy radiators
  once the Wet Mass chit is gray: the shed mass becomes fuel), dirt refuel, swap
  Rocket/Outpost, build colony, claim jump (Felony), take glory, glitch repair, discard
  Hand cards, discard your own Factory cube or Claim disk (G6a, from the Site inspector;
  a colonized Factory is permanent).
- **Felonies** (Felonious privilege, or everyone during Anarchy): claim jump; prospecting
  Luna without the 1st Player's permission (your Human on the Site, no enemy Human); Murder /
  Suicide once per Turn (your Crew anywhere outside LEO, or an opponent's Crew riding in
  your stack while your own Human is there; the Crew returns to its owner's LEO and a
  carried glory chit scores its low side); Factory Hijack - factory-assisted landing or
  liftoff, factory refuel and ET production at an opponent's Factory without permission
  when your Human is on the Site (aboard the landing Rocket counts) and no enemy Human is.
  Without a hijack, using an opponent's Factory needs the owner's permission (N5 / N6),
  ticked in the dialog every time.
- **Movement (H)**: activation of any Operational thrust triangle (crew, thrusters,
  robonauts), net thrust = base + afterburn + weight class + solar + push + wrench
  supports, fuel multipliers, burn limit, coasting, Hohmann pivots / bonus pivots, free
  turns, no U-turn, aerobrake one-way paths, lander burns (no stop, no bonus burns,
  half-burns, and no fixed thrust requirement: the look-ahead checks the move can be
  completed, e.g. a powered landing below or an aerobrake path), powered / aerobrake (only
  along one-way aerobrake paths) / factory-assisted landing and liftoff (a Hazard Roll
  unless colonized or Powersat, the first Space's Hazard ignored on liftoff, never into or
  out of a lander burn), the **acetylene rocketplane liftoff** (H6c: from an Atmospheric
  Site with a Factory, factory-assist may enter one lander burn for water FTs equal to twice
  the Wet Mass at the start of the move, burnt from the player's stacks on the Site -
  Outposts first, then the craft's cargo - and not loaded; the lander burns after it are
  ordinary lander burns: paid, no stop),
  hazard rolls with FINAO, sail burn-up, flybys, Venus flyby in blue only, Solar Oberth,
  Solar-Powered cards in the Neptune zone only when pushed by a Powersat (-6),
  radiation belts (+2 in red), Mag Sail belt bonus, flyby glitch trigger, synodic comets,
  fractional fuel rounded up at the end of the move.
- **Operations (I)**: income (Module 0: Fundraise instead), research auction (academia limit, initiator rules, ties,
  Marketeer, bonus supports), free market (hand card 3 / Black-Side card at stock price
  from any of your stacks in the Bank, e.g. a Rocket in LEO),
  boost (radiator orientation, Launch Fees), ISRU / factory (also into a new Outpost at a
  Factory where you have no stack, E6c) / air-eater refuel, prospect
  (raygun adjacency - an Atmospheric Site only at range zero -, buggy re-roll, Blink
  Telescope, Nanites re-roll on the failed Site the player puts first, Luna permission,
  busting, Taxes; with no Claim disk left a success can take the disk from one of your
  unindustrialized Claims), industrialize (support chains decommissioned, radiators exempt),
  ET production (into an Outpost; choosing the Rocket is a cargo transfer, a Glitch
  Trigger for a glitched Rocket), delivery (2 FT per zone, +1 for Size 7+).
- **Supports (J)**: generator / reactor subtypes, support chains, mutual pulsed support,
  cooling Therms, afterburn Therm, solar cards dead in the Neptune zone unless pushed,
  heatsink fountains (they flip to light the first time their Therm is needed, in a move
  or an Operation). For movement the player builds **engines** (J1c): a thrust-triangle
  card with one explicitly chosen support per requirement, recursively, priced live
  (thrust modifiers, fuel multipliers, solar power and the cooling the chain needs). Engines
  are kept per Rocket (`Stack.engines`, by card uid, so they survive reordering) and dropped
  automatically when one of their cards leaves the Rocket; a move starts only with a built
  engine or a thrust triangle that needs no supports.
- **Negotiation (N)**: Aquas (N1), Hand cards with the academia re-trade restriction
  (N2a, lifted when the original holder's next Turn starts), stack cards / FTs, whole
  stacks and Claims with Factories and Colonies (N3) with component limits (N3b), Crew
  in an opponent's stack stays under its owner's control (N3d: still their Human for
  felonies, glory, parades and decommissioning, and the host's for glitch repair and
  thrust activation), negotiated push (N4a), factory-assist / on-site Factory use with
  permission (N5, N6).
- **Events (K)**: inspiration, glitch (stacks with Colocated Humans are skipped; a tie is
  the player's choice), pad explosion (a tie between the heaviest cards is the player's
  choice), anarchy, budget cuts (each player chooses), solar
  flare with zone modifiers and LEO / cycler / site / planetary-belt shielding. A Glitch
  Roll hits the matching cards in all of the player's stacks on the Glitch's Space.
- **Glory & heroism (L)** (heroism votes only before the last year) and **scoring (M)**.
- **Card Abilities** - each works only while its card is Operational (J2e); "Colocated"
  means any of the player's own stacks on the same Space: Nanites re-roll; the size-roll
  modifiers (Thorium Breeder, Foamed Nickel, Comet Lichen, Superlens); Power Girdle /
  Ionosat (permanent Powersat); Arcology; **Mine Revival** (Termite Nest: a card
  Operation, in the Operation grid only while the player has the card in play - removes
  the busted disk from a Site of Size 2+ and places a Claim); **Jellybots** (Solid Flame:
  industrializing on its Space is a free action, also after the Turn's Operation);
  Divining Nubots (-1) and Scoop (-2 at Aerostat Sites) for every Colocated ISRU card;
  Atmospheric Scoop (Aerostat Sites on or Adjacent to its Space have Hydration 2);
  Scavenging (one more refuel on every Site refuel - ISRU and Factory); MagBeam push; Air-Eaters; aerobrake-safe generators;
  the Magnetoshell Plasma Parachute supports nothing during industrialization; sails are
  immune to flares and Belt Rolls (not in the Neptune zone unless pushed - there they are
  not Operational); Mag Sail belt Bonus Burns; Heatsink Fountains; the Magnetocaloric
  Refrigerator cools its own supports; Project Valkyrie, when activated, decommissions the
  cards with Rad-Hard < 4 in all the player's stacks on the Rocket's Space (LEO stack
  included when it starts in LEO) - killing a Human that way is a Felony (J1c), so the
  engine cannot start without the Felonious privilege or Anarchy.
- All twelve faction privileges (a Powersat gained from a card is an Ability and survives
  Anarchy). The kreutz sungrazer loses its Factory at perihelion but keeps the Claim.

Simplified or not yet implemented (candidates for the next iteration):

- Buggy-road multi-site prospecting and Crew buggy movement (the map data has no buggy
  roads).
- Module 1 isotope fuel: factory refuel at a Bernal's Dirtside Factory (1C1, Module 2) and the Futures' "double
  isotope refuel" are not modelled; the refuel count (`Operations.refuelCount`) is where they plug in.
- Negotiation: promises and permissions are the table's word (the permission choices
  are confirmed by the active player); a whole stack can only be handed over into a free
  Rocket / Outpost slot (the temporary third Outpost of N3b is not modelled); a Claim and
  its Factory always share one owner (the split colours of G6a are not modelled); the
  negotiated privileges N4b-N4e, ability sharing (N7) and N8 glitch repair are not
  implemented.
- Industrialize still decommissions the automatic support chains (only movement has the
  hand-picked chain).

### Module 1 - Terawatt

Opt-in at setup (`modules: ["m1"]`, `G.config.modules`; a game of 5 Sunspot Cycles = 60 years is offered with it). Every Module 1 field of the state is
nullable and stays null in a core game, so core games, saved files and the golden traces are unchanged. The Module 1 rules live in `engine/Promotion`,
`Isotope`, `FreighterStack`, `MobileFactory`, `Elevators` and the Freighter branch of `Movement`; tests: `Module1CardsTest`, `PromotionTest`, `IsotopeTest`,
`FreighterStackTest`, `FreighterMovementTest`, `MobileFactoryTest`, `ElevatorTest`, `Module1ScoringTest` and the scripted `Module1IntegrationTest` (see Tests).

**Implemented**
- 1A: the two new patent decks (GW/TW thrusters, Freighters) and their card limits; entry by ET production only; the Delivery operation is not used (1A8);
  **Promotion** (1A5); **Epic Hazard** (1A6) for Space Elevators.
- 1B: the **Freighter Stack** (big cube, Load Limit, movement without Fuel, belts and flares), **Mobile Factories** (every cube moves like a promoted
  Freighter, Factory establish / abandon), the promoted Freighter's decommission (1B7a), the **big cube swap** (1B8) and **Space Elevators** (1B9).
- 1C: **isotope fuel** (gold FTs, grades, the iso-standard, isotope Factory refuel) and **GW/TW thrusters** (afterburn "+X", TW Synodic Comets).
- 1E: scoring (Mobile Factories as Factory cubes without stock VP off a Claim, elevator-doubled stock prices) and the game length (4 / 5 cycles, D2b).

**Not implemented / hooks left**
- **Futures** (1D): the Purple-Side `future` texts are display only - no stars, no Epic Hazard for a Future, no endgame Future checks; the 84-year game
  length of 1E1 is therefore not offered.
- **Module 2** is implemented apart from Futures - see **Module 2 - what is and is not in** below; the Modules 1+2 shared rules are in as well (the 1B6c `MobileFactory.abandonBlock` rule - a Dirtside Factory of an Anchored Bernal cannot be abandoned by a Mobile Factory lifting off if that leaves the Bernal without a Dirtside - is in). **Module 0** has its own section below.
- Smaller interpretations: carried Mobile Factories are not rad-checked (lost with their carrier); an elevator never Claim-Jumps a foreign Claim (the
  Claim Jump free action stays separate).
**Module 1 cards** (`"module": "m1"`, decks `gw` and `freighter`, 7 cards each, ids `M1W156`-`M1W162` and
`M1F163`-`M1F169`) have no White-Side: a Black-Side `b` and a Purple-Side `p`. Their *front* side - what
a Hand card shows and an auction offers - is the Black-Side (`CardDef.front()` on the server,
`HF.cards.front(id)` in the browser); the Alt key and "both sides" views flip Black <-> Purple. They carry
extra fields (title bar `kind`, promotion `dome`, Freighter `load` / `pivots` / `factoryOnly`, the GW
afterburn `abGain`, `req.reactors`, the Futures text) described in the header of `data/cards.js`. In a
Module 1 game the two decks are created after the core decks (the core decks fall as in a core game), take
part in the Inspiration event and in research auctions (the Patents tab and the auction dialogs list
them). Implemented so far: they are researched like patents but enter the map only via ET production -
a Boost is refused (1A2a) - and a player may own only one Freighter and one GW/TW card, so cannot start or
join a research auction for another while one is in their Hand or any stack (1A4; the server's view says
why per player and deck in `bidBlocks`; Hand-card deals that would break the limit are refused too).
**Promotion** (1A5, `engine/Promotion.java`, the Promote button of the Operation grid in a Module 1 game): as the
Operation, a Freighter or GW thruster on its Black-Side in one of your stacks flips to its Purple-Side for good when the
stack stands on a Site with a Colony of the type its dome icon shows - a Site of the given spectral type, or a Site with
the push, submarine (waves), astrobiology (leaf) or atmospheric (cloud) icon, read from the planner map's Site flags. The
Colony is your own, or an opponent's with their permission (N6, an orange tick box). A Purple-Side card cannot be sold
on the Free Market nor handed over in a stack transfer (1A5d); decommissioned it returns to the Hand as a normal patent
card and re-enters play Black-Side up. Hook left for Module 2: the Lab (a promoted, anchored Bernal).
**Isotope fuel and GW/TW thrusters** (1C, F4; `engine/Isotope.java`, `Operations.refuelOptions`, `Movement.plan`):
- *Gold FTs.* `Stack.isoFts` (null when none; a core game never has the field set) counts the isotope FTs of a
  stack beside the water FTs `Stack.fts`; each has Mass 1 and is cargo. A Spacecraft carries both colours (F4d).
  Cargo transfer (`actions.transfer`, a 6th argument), loading Fuel (`actions.loadFuel` / `ftToFuel`, a trailing
  grade `"water"` | `"isotope"`), Fuel -> FT (isotope Fuel gives gold FTs, dirt none, G2b), jettison
  (`actions.jettisonFts`, a trailing grade) and deals (`negotiation.giveStackItems`, a 7th argument) handle them
  like blue FTs; LEO holds none (its FTs are Aquas, which are water). A stack with only gold FTs still exists.
- *Grades.* Isotope Fuel is the gold Wet Mass chit (`Fuel.grade`); mixing makes all Fuel the lower grade and an
  empty tank takes the grade loaded (F4d). A thruster fires only on an equal or higher grade (F4c): an Isotope
  thruster needs gold Fuel ("an Isotope thruster needs gold Fuel (F4c)"); a thruster with fuel consumption 0
  burns on anything.
- *Iso-standard.* `Player.isoStd` is the spectral type of the GW/TW card the player has in space (its Black-Side
  type, the same on both sides): set when the card enters space for them (ET production, or received in a deal /
  stack transfer, `Isotope.sync`), logged, and kept when the card is lost or sold; a new GW/TW card changes it and
  the gold FTs held count as the new type (1C-b, 1C1c). Until then no isotope FTs can be produced.
- *Refuel.* At a Factory (own, or an opponent's with permission or a hijack, also into a new Outpost) of the
  player's iso-standard type, a factory refuel may produce **1 isotope FT** (`RefuelOpt.grade = "isotope"`)
  instead of 7 water FTs (1C1a). Refuel modifiers are **additive** (user ruling, from later errata): every effect
  that doubles the refuel or gives a free extra one (Scavenging, Dharma Refuel's ISRU x2, later others) is one more
  refuel done together, so refuels = 1 + the modifiers and the yield = refuels x one refuel: 7 / 14 / 21 water or
  1 / 2 / 3 isotope at a Factory, never x4 (`RefuelOpt.refuels`, labels like "(2 refuels: Scavenging)").
- *Movement.* A GW/TW afterburn spends its one fuel step for the printed "+X" net thrust (`thrust.abGain`; the MW
  afterburn stays +1) and gives one Therm; the gain also adds to the Solar Oberth bonus (`MoveState.afterburnGain`,
  set only when it is not 1, so Rocket MW moves keep their wire format). The weight class is taken after the
  afterburn step as before (H3b). A GW/TW thruster ignores the movement-modifying supports (1C-a, J5d). A TW
  thruster (a promoted GW) may enter and exit Synodic Comets in any season (1C3b). Colliding FRC needs a
  generator plus two *different* reactor supports (`req.reactors`; the engine builder shows two reactor slots,
  keys `k:reactor` and `k:reactor2`).

**The Freighter Stack** (1B, `engine/FreighterStack.java`, stack key `freighter` in `Player.Stacks`, null in a core game and whenever the
player has none): a Spacecraft stack shown on the map by the player's *big cube* (larger than the Factory cubes) and in the Freighter
slot of the playmat (the printed slot of `LEO_outposts_freighter.png`, `data/playmat.js`). It must hold the player's Freighter card (1B2).
- *Creation* (1Ba): cargo transfer (drag the Freighter card onto the empty slot, or the dock's *New Freighter Stack* target), ET
  production (target *new Freighter Stack* at the Factory, any Factory for a Spectral Type ANY Freighter, 1B1a), or stack swapping
  (`actions.swapStacks(a, b)`: any two of Rocket / Outposts / Freighter; the stack entering the Freighter slot must hold the Freighter
  card and fit its Load-limit; a stack leaving the Rocket slot flushes its Fuel as in G1e).
- *Dissolution*: with no Freighter card the cube returns to the Reserves (`StateOps.cleanupStacks` -> `FreighterStack.dissolve`) and
  the remaining Cargo becomes an Outpost (E6) when a slot is free, else it is decommissioned. A voluntary transfer that would lose
  Cargo that way is refused. Decommissioning the (unpromoted) Freighter card: cube to Reserves, card to the Hand, Cargo as above (1B7b);
  a promoted Freighter's decommission (1B7a, below).
- *No Fuel Strip* (`fuel` stays null), minimum Mass 1 (`FreighterStack.mass`); the Freighter Stack is a stack like the others for
  Glitches (Glitch event candidates, Glitch Rolls), flares, hazards and Murder/Suicide.
- *Load Limit* (1Bc, 1B3a): the Mass of the cards and FTs (blue and gold, 1 each) carried, not the Freighter card, at most the card's
  `load` (Black or Purple side as it lies). Checked at every way cargo enters the stack: cargo transfer, ET production, site refuel
  FTs, deals (`giveStackItems`), stack swap, and a promotion that would make a carried card heavier.
- *Factory loading only* (1B3b): a Freighter card with `factoryOnly` takes cards into its stack only at a Factory (any player's);
  removing cards and FTs are not restricted (`FreighterStack.loadingPlace`, with a marked Module 2 hook for Anchored Bernals).
- A Freighter Stack cannot be handed over whole in a deal, and a deal cannot create one.
- Freighter cards with `prov` (Rotary Dirt Launcher, Fission-heated Steam, Z-Pinch, HIIPER Beam Rider) are generator / reactor
  supports in the same stack (1B5), and can be decommissioned to support industrialization (I7).
- Card abilities (`ab` keys in `data/cards.js`): `solarLimit`, `factoryThrust`, `beltStartThrust`, `landBelow` (applied by the Freighter's
  movement below); Fusion Fragment Sail's `flareImmune` / `beltImmune`.

*Movement* (1B4, 1B6e; `Movement.freighterPlan` / `startFreighter`, `"freighter"` in `Movement.CRAFT`; Rpc `movement.startFreighter({push?})` and
the query `movement.freighterPlan({push?})`; the view's `freighterPlan`): the stack moves with its Freighter card instead of a thrust triangle,
once per Turn and independently of the Rocket (H1b; in a Module 1 game `Turn.movedCards` also remembers the cards that moved, so a card
that moved in the Rocket cannot move again in the Freighter Stack). No Fuel is burned or tracked (`fuelCons` 0, no Fuel Strip changes).
- *Net thrust* 1; 2 when pushed by a Powersat (the player's own, or a negotiated push, N4a); plus `factoryThrust` (+2) when the move starts
  on a Factory and `beltStartThrust` (+1) when it starts on a radiation belt. Weight classes, solar modifiers and supports do not apply.
  The Solar Oberth bonus uses base thrust 1. Burn limit = net thrust; Bonus Pivots = the card's `pivots` (not convertible); flybys give Bonus
  Burns as for Rockets.
- *Landing / liftoff*: always at Size 1 (and 0) Sites; net thrust above the Size; `landBelow` Sites smaller than 6; aerobrake landings;
  otherwise factory-assist (H6c) - but not into a lander burn, except the acetylene rocketplane, which costs 2 x the stack's Mass (at least 1)
  in FTs of the Outposts there (and the stack's own cargo). The look-ahead through lander burns uses the Freighter's thrust.
- *Solar heated* (`solarLimit` "ceres" / "jupiter"): unless pushed, the stack may not enter a Space in a zone beyond that zone.
- *Hazards* (H7) as for Rockets (FINAO or the roll; a 1 loses the stack: the Freighter card goes to the Hand). *Belts and flares* (1B6e):
  the Belt Roll uses the net thrust; the Freighter card failing is decommissioned (the stack dissolves, 1B7b); a Cargo card failing glitches
  the whole stack instead (nothing if it is already glitched). `flareImmune` / `beltImmune` protect the Freighter card only.

**Mobile Factories** (1B6, `engine/MobileFactory.java`, `model/Mobile.java`): once a player's Freighter card is promoted (a Purple-Side Freighter in any of their
stacks) every cube of theirs moves like the Freighter, with the promoted card's stats, once per Turn each in any order (H1b).
- *Representation*: a small cube on top of its own Claim disk is a Factory (`Site.factory`; movement key `mfc:<site>`); a cube anywhere else (in space, or next to a
  Claim disk it is not part of) is an entry of `Player.Stacks.mobile` - a `Mobile`, a Stack with no cards, key `mf:<uid>`. The big cube is the Freighter Stack;
  `Site.big` marks it as the Factory of a Claim. A cube starting from its Claim becomes an entry at once; the Factory is abandoned by the first step away.
- *Moves*: `movement.startMobile(key, {push?})` and the query `movement.mobilePlan(key, {push?})` (the `freighterPlan` numbers: net thrust 1 / 2 pushed,
  Bonus Pivots, `factoryThrust`, `solarLimit`, `landBelow`); the view's `mobileCubes` says which can move. Hazards, Belt Rolls (the card's rad-hardness; a small cube
  failing is discarded, the big cube means a Freighter decommission) and flares as for the Freighter; pad explosions never hit a cube (K2c).
- *Factory establish / abandon* (1B6c): landing on a free own Claim establishes a Factory (the Exploitation Track follows `Site.factory`; the last Factory of a
  type gone = stock price 10); landing on an industrialized or foreign Claim leaves the cube next to the disk. A Colony makes a cube permanent (it cannot
  lift off, move or be discarded). Factory-assist with itself (1B6b): on a Claim without a Factory of another cube, Size 5 or less, no permission needed; the
  acetylene rocketplane works from an Atmospheric Site with a Claim (2 x the card's Mass, at least 1, in the Outposts' FTs there).
- *Cargo* (1B6a): `Stack.cubes` carried cubes weigh the promoted card's Mass and count in a Freighter Stack's Load Limit (`actions.loadCube` / `unloadCube`).
- *Limits*: the seven Factory cubes count Factories, cubes off a Claim and carried cubes (not the big cube).
- *1B7a* (a promoted Freighter is decommissioned): the card is held aside (`Player.heldFreighter`); the big cube goes, its Cargo becomes an Outpost, a Factory it
  was goes (or stays as a small cube under a Colony); the small cubes off a Claim are discarded - unless the owner decides (pending `freighterDecom`,
  `events.resolveFreighterDecom(choice)`) that the big cube replaces one small cube (it becomes the new Freighter Stack with the card still promoted) or that
  the figure stays in the Reserves and the card returns to the Hand. With no small cube there is no choice.
- *1B8 big cube swap* (`actions.swapBigCube(cube)`): a free action while the promoted Freighter Stack carries nothing (no cards, FTs or cubes); the big cube and a small
  cube trade places, a Factory there stays a Factory; the Freighter's move is not used.

**Epic Hazard and Space Elevators** (1A6, 1B9, `engine/Elevators.java`; the eight elevators of the board in `data/rules.js` `elevators`, `GameState.elevators` once
built): the Operation `ops.epicHazard(elevator, unit, finao)` (query `ops.epicOptions`) needs a Factory (anyone's) at one end and the player's cube - Factory cube
`factory:<site>`, the Freighter's big cube `freighter` or a Mobile Factory `mf:<id>` - at the other end. A Hazard Roll (a 1 fails) unless FINAO is paid; a failure
builds nothing and decommissions the unit (a Freighter: 1B7). Success Claims every unclaimed Site end (a Busted one too, the marker replaced); a foreign Claim stays.
Free action `actions.elevatorTransfer(from, to, cards, FTs, isotope FTs, elevator, by)` / `actions.elevatorCube`: a Factory owner at an end moves cards (Humans),
FTs and Mobile Factories between their stacks at the two Spaces; another player names the Factory owner who permits (`by`, a negotiated privilege). The stock
price of a Factory at an end counts double in the scoring (`Score.elevator`); an elevator with no industrialized end at the end of a Turn is destroyed.

**Scoring and game length** (1E, M2): `Events.score` adds to the core breakdown the token VP of the Mobile Factories and the big cube off a Claim (`Score.mobile`) and the
doubled stock price of elevator-connected Factories (`Score.elevator`, already inside `stock`); the Futures give nothing. The game ends when the last Seniority Disk goes
(D2b): after 4 or 5 Sunspot Cycles in a Module 1 game exactly as in core (`Module1ScoringTest`).

### Module 0 - Politics

Opt-in at setup (`modules: ["m0"]`, any combination with Modules 1 and 2; the 60-year game is offered with any module). `G.assembly` (class `Assembly`) is null without Module 0, so
core, Module 1 and Module 2 games, saves and golden traces are unchanged; every other Module 0 field (`Turn.lobbied`, `Score.delegates` / `politics`) is nullable too. Engine: `engine/Politics.java`;
data: `HF_RULES.ideologies` (the seven Ideologies of the placard `assets/gfx/assembly.jpg`: die, player colour, Colonist cube, adjacency, Law, scoring, picture positions); client: `js/ui/assembly.js`
(the Assembly tab, dialogs). Tests: `PoliticsTest`, `FundraiseTest`, `LawsTest`, `AnarchyInsuranceTest`, `LegacyTest`, `Module0IntegrationTest`; `ModuleCombinationsTest` runs all 8 module combinations.

**State.** `assembly.law` (the Ideology with the gold star), `assembly.delegates` (per Ideology the delegate count of every player), `assembly.legacy` (Seniority Disks per Ideology), plus transient
decision data (`queue`, `martial`, `pad`, `retally`, `yearEnd`). Setup (O1): the star in centrist, one delegate of each player in the Ideology of their player colour (faction ideology, B6b).

**What is in.** The vote tally after every change of delegates (O3a: a tie of the most delegates is the active player's choice, the star may stay; a tie is a pending decision `politicsTally`); the
**Fundraise** Operation that replaces Income (`ops.fundraise(elect, moveFrom, moveTo)`: income - one per glory chit under the Paleoconservative Directive - an optional election, an optional adjacent
move, then one tally); **Representation** (O2c: building a Colony or exomigrating a Human offers a delegate in the Ideology of the Crew / Colonist, `politicsRepresent`); the **7-cube limit** (I7f:
Factory cubes + delegates + the 1st Player's Sunspot Cube, `Politics.cubesInUse`, enforced for industrializing, Nanofacture and deals; a Factory or delegate can be discarded to make room, never
a colonized, Dirtside or big-cube Factory); **Lobby** (O4: 1 Aqua and one of your delegates, once per Turn, never under the UN General Assembly, allowed in Anarchy, centrist only in a pad explosion);
the **Laws in force per player** (`Politics.lawInForce`: the star's, the UN extras with 2+ delegates, a lobbied one; none from the star in Anarchy - Lawlessness) and their effects: Free Trade Act
(`ops.sellHand(a, b)`), Paleoconservative Directive, UN General Assembly, **Martial Law** (after the tally of your Fundraise, once, `politicsMartial`), Research Grants (the auction becomes
1 Aqua for the top card), Freedom To Roam (no permission for opponents' Factories in refuel, ET production, factory-assist, Promotion, Space Elevators), Mishap Insurance; the **Anarchy Purge Roll**
(K2e; one extra die, only with Module 0); **Mishap Insurance in the pad explosion** (the cards are planned first, then every faction with a centrist delegate and no insurance in force may lobby it
out of turn, in player order from the 1st Player, knowing which card is at stake - `politicsInsure`; insured players are paid the Mass of the lost card); the **12-Year Legacy** (every Seniority Disk
is placed by the 1st Player into an Ideology's circular spot), the **final vote** (the last disk; delegates + legacy, the game ends once the tally is complete) and the **Term Limits Baton Pass**
(another player becomes 1st Player unless Martial Law is in force; Cube Swap: a new 1st Player without a free cube discards one - a player who could not discard any cannot be chosen); **scoring**
(M2a, M2c, O7: each delegate 1 token VP; the final Active Law's politics VP unless Anarchy - freedom Factory cubes, honor glory chits, unity Ideologies with your delegate, authority Claim disks,
equality Colony domes incl. Bernals, individuality tokens on Sites with hazardous lander burns; the Players tab shows the current Law's VP as a labelled projection); the **SSO Diplomatic Bernal**
(+1 VP per delegate in your faction Ideology, Purple-Side in the whole Assembly).

**Interpretations and decisions.**
- *Decision queue.* Representation and Martial Law decisions wait in `assembly.queue` while another decision is pending and are promoted after every command (`Politics.promote`); an event's own
  choice (Glitch, Budget Cuts, tied pad cards, insurance) goes first (`setPendingFirst`) and a Module 0 decision it displaces is not lost. A tally that is due while something is pending is queued
  as a re-tally and runs on the delegates as they are then.
- *Tally chooser.* The active player; for events (Anarchy Purge, a lobbied insurance delegate) and the final vote the 1st Player; for a Representation or a Martial Law discard the player acting.
- *Out-of-turn lobbying* (insurance) does not use the once-per-Turn lobby of the Turn; the UN General Assembly (star in unity, no Anarchy) forbids it. The 1st Player decides first.
- *Baton pass.* Martial Law means the star's Law or the UN extra one (a lobbied Law is a Turn effect and does not count at the year end). With a Climate Control Bernal (2B4c) the pass changes
  the Sunspot Cube's base holder (`firstBase`); the Bernal's owner stays 1st Player and no Cube Swap is made. A Cube Swap with a single valid cube is applied by itself, with several it is a
  decision; a discarded delegate is tallied before the year goes on. The year end waits (`assembly.yearEnd`, `Events.continueYear`) for these decisions; the order of Anarchy end, disk removal,
  new year and event roll is the core one. Quick Start's discarded disk is neither placed nor passes the baton.
- *Research Grants* also replace the solitaire research (1 Aqua in total, one card). *Free Trade* sells two Hand cards for 5 Aquas (Kaluga doubles it).
- *Politics scoring.* Hazardous lander burn Sites are Sites with a route to a lander burn Space that carries a hazard; the tokens counted there are the Claim disk, Factory cube, Colony dome and
  the player's Rocket, big cube, Mobile Factories and Bernal Figures standing on the Site (Outposts are cardboard). Factory cubes for freedom include Mobile Factories. There is no War in the game.
- *Fundraise vs. a first tally.* At the start nothing is tallied (O1); the first tally after a change usually asks the active player to choose between tied Ideologies.

**Not in:** see **Futures** below.

### Futures (Module 1, 1D) - in progress

An option at setup (`futures: true`, offered only with Modules 0, 1 and 2 together; the game is 7 Solar Cycles). `G.config.futures`, `Player.stars` and the score fields `futures` / `stars` are null without it.
Engine: `engine/Futures.java` - one `Def` per Purple-Side Future card (32; id, name, kind, VP rule, Endgame / Casus Belli / Ad Astra flags, ongoing-effect keys, a requirement checker); `evaluate` lists the
requirement lines (met / not met / not available yet) and what the attempt spends; `attempt` is the **Epic Hazard for a Future** (`ops.epicFuture(stack, index, humanStack, humanIndex, finao)`, the Operation
`epicHazard`): the card must be Operational with a Human of yours (Crew or Human Colonist) at its Space, every requirement must hold, a Hazard Roll (or FINAO) follows and a 1 decommissions that Human
(the Future card only if it is that Colonist); success gives an orange star. Once per player per named Future, and only one player may complete a Beanstalk. An Endgame star is re-checked when it is scored.
**Part 1** has every requirement that is a state check; the Ad Astra Futures (Enzmann, Lithiated Ammonia, with the exits) and Star Wisp (the sunlens points are not on the map) report "not available yet",
Casus Belli (a flag on the Future, `Futures.has(g, p, "casusBelli")`), see **War of Independence, Ad Astra, Manifest Destiny** below. **Effects** (`Futures.has` / `count`, permanent once the star is earned): Spacefaring +1 Colonist; each "double isotope refuel" Future (Mini-Black Hole, Fusion Candle, Protium, Antimatter) is one more refuel alongside, so they add up; Mass Beam makes your own Powersat +2 (a Freighter then has net 3, as the rulebook says; the card's text has no separate Freighter rule); Golden Apples ignores flares; Aerostat / TNO give one free Homesteading per Turn (`actions.futureHomestead`), Seti one free Inspiration + Homesteading per Turn (`actions.seti`); Artificial Consciousness `ops.sellMany`; Supreme Cult lobbies without losing the delegate and sends every Seniority Disk (also the other players') to authority; Submariner doubles the dirtside hydration of the non-Home Bernals; Uplift emancipates the Robots (the Robot cards in Hands return to the queue); New Venus / Footfall remove at scoring the tokens of every player on their comet (and on Venus for New Venus). Differences between the printed cards and the rulebook list are noted in `Futures.java`. Client: `js/ui/futures.js`
(Futures section in the Turn tab, the Epic Hazard dialog), orange stars in the header, Players tab and final scores. Tests: `FuturesTest`, `FutureEffectsTest`, `FuturesWarTest`.

**War of Independence, Ad Astra, Manifest Destiny** (`engine/War.java`, `Futures.departStack` / `manifestDestiny`).
- *Map.* The three exits and the two sunlens points are Spaces of the shared planner map (not changed): exit icons are the dead-end decorative nodes 1068 (Jupiter-Sol-Jupiter, path from 1067), 1307 (Sol Exit Neptune / Oberth exit, from 776) and 1355 (Sol Exit Oort, from 1354); sunlens Spaces are 1305 (neutrino, 6 VP) and 1352 (EM, 11 VP). `HF_RULES.adAstra` lists them; the exit is taken from its anchor (the last real Space).
- *Ad Astra* is performed by the Epic Hazard for the Future with the Spacecraft standing at an exit anchor (no separate move step; the burns of the exit path are not charged): on success the whole stack is decommissioned (Colonists exported to the queue, exomigration follows, no Murder), on a failed roll the Human dies and the ship stays. Enzmann: 2 promoted Colonists aboard and a carried Mobile Factory; Lithiated Ammonia: 10 isotope FTs aboard. Star Wisp (as printed: the promoted Freighter) scores by the sunlens the Freighter is at now, and nothing elsewhere.
- *War* (core glossary, without Module 3): a Casus Belli star (Secession x2, Footfall, Pan Sapiens, Uplift) makes its owner an Independent and the other players Loyalists; other Casus Belli players join the Independents; it ends when the Sunspot Cube leaves the season it began in and happens once (`G.war`, `G.warOver`). Implemented: no Income / Fundraise / Free Market / Boost / Delivery; research auctions become war grants (top card of any deck, free, no bonus supports; the academia hand limit and module card limits still apply); Homesteading for Independents only; Lobbying for Loyalists only and free (also the Mishap Insurance lobby); an Independent's Home Bernal unanchors at once / at the start of their Turn and cannot be anchored, Loyalists get no Home Bernal profits; every player is Felonious and has no faction privilege (as in Anarchy); no ticker tape parades (the chit stays on the Human's card); no FINAO (Hazard Rolls, Epic Hazards, anchoring); the Laws are not in force and the politics VP are not scored; stock price 2 VP per Factory if the game ends in War (not solitaire). Not modelled: Module 3.
- *Manifest Destiny* (1D1c): a Future card you hold that names a Site - Mini-Black Hole (any centaur), Mass Beam (Io, Triton), Fusion Candle (Triton, Neptune Aerostat), Exoplanet Hunt (Sedna), Golden Apples (Kreutz), Dyson Bubble (Mercury), Seti (the Greek and Trojan camp Sites) - lets you Claim Jump an opponent's Claim there without Felonious; the other Claim Jump limits (no Factory, no opposed Human) stay, and it is still marked as a Felony for the Turn.

### Module 2 - what is and is not in

**Implemented** (server `BernalStack`, `BernalAbilities`, `Colonists`, `Promotion`, `Events.score`; client in the dock, playmat, board and dialogs): the Bernal deck and the Colonist queue (2A2), Bernal
Stacks, Figures, boost, Fuel Strip and movement (2B1, 2B2), Home Orbits, Anchoring, Dirtsides and Unanchoring (2A5, 2B, 2B6), the Home Bernal as the Bank with its privilege unlock, profit and double-cost
boost (2B3), Dirtside Ascent, refuel / ET production / dirt refuel at Dirtsides (2A7), Bernals building Bernals (2A7c), Colonists: limit, exomigration, emancipation, Homesteading, Murder/Suicide, ET
production of Robots, the four professions and the 18 promoted abilities that hook into the rules (2A4, 2A6, 2C), Bernal promotion and the Lab (2A3), the ten Bernal abilities (2B4) and Module 2
scoring (2D2: Bernal Figures 1 VP, domes on Bernals 2 VP, dirtside hydration, Bernal VP; D2b's 48 / 60 years). Scripted games: `Module2IntegrationTest` (through `Rpc.call`) and `Module2ScoringTest`.

**Not implemented:** Futures (the Purple-Side star texts); interpretations are recorded in the section texts below (e.g. the Bank keeps `Player.aquas` and the `leo` stack in LEO,
Climate Control's 1st Player swaps `GameState.firstPlayer` at once, belt-skip is chosen when a move is prepared).

**Modules 1+2 shared rules** (active only when both modules are in play; `Nanofacture`, `Elevators.buildGeo`, `BernalStack.lunaDirtside`, `FreighterStack.loadingPlace`, refuel options): the **GEO Space Elevator** (1B9e, 2B4i) - anchoring the GEO Elevator Bernal in GEO (node 96) builds the elevator `geo` between `90` (LEO, which stands for the Earth: it has no Space of its own, the stick lies on the icon between them) and `96` after the Bernal's Epic Hazard; it is flagged `module: 'm1+m2'` in `data/rules.js` so no Epic Hazard option lists it, it has no Factory ends so 1B9f never destroys it and it stays when its Bernal is unanchored; a player whose Home Bernal is at GEO may boost to it without doubling with the permission of another player who holds the GEO Elevator Bernal card (`Elevators.geoBoostPermitted`, `boost(..., "permission")`); there is no cargo-transfer owner at its ends. **Nanofacture** (1A7): `ops.nanofacture(bernal, stack, robo, ref, free)`, a promoted Freighter, an Anchored Bernal that is not a Home Bernal, an Operational robonaut and refinery of the player's stack there; they, their chains and every radiator of the stack are decommissioned and a Mobile Factory cube appears at the Bernal; an Industrialist may do it as a free action. **Isotope refuel at a Dirtside** (1C1): an isotope factory refuel option at the player's Anchored Bernal for each Dirtside Factory of theirs whose type is their iso-standard, the FTs go into the Bernal Stack, miners add refuels. **Freighter loading** (1B3b): any player's Anchored Bernal outside a Home Orbit is a loading place. **Luna** (2A5a): with both modules a Luna Site whose spectral type is the player's iso-standard may be a Dirtside, and a Bernal may anchor next to it (per Site; the other Luna Site stays barred). The **Lab** promotes Freighters and GW thrusters too, and the Colonists' Martian Assembly / Iceworms are elevator units. Tests: `SharedRulesTest`, `ModuleCombinationsTest` (core, m1, m2, m1+m2 through `Rpc.call`).

**Still open:** Futures; interpretations are listed in the section texts. (Module 0 - delegates, the Political Assembly, the Diplomatic Bernal's ability and the Colonists' ideology - is implemented, see **Module 0 - Politics**.)

(In progress: the cards and the card rules; Bernal Stacks, Colonists in play and Dirtsides follow.) `data/cards.js` has the deck `bernal` (10 Bernals: White-Side
`w` + Purple-Side `p`, front = White, researched like patents, boosted like any card) and the list `colonist` (18 Colonists: Humans `w` + `p`, Robots
`b` + `p`, front = White for a Human and Black for a Robot; fields `profession`, `human` / `robot`, `ideology`, `isru` on Colonists in the header of the file).
The Colonists are **not** a patent deck: `G.colonists` (null unless Module 2) is a shuffled queue, made after all patent decks, not auctioned and moved by
Inspiration (top card to the bottom). A player owns at most **two Bernal cards** (Hand and stacks: no research auction for a third, deals that break it are refused);
a Robot Colonist in a Hand counts for the academia limit and sells on the Free Market for 3 Aquas (it goes to the bottom of the queue); a Human never enters a Hand.
Art: `tools/extract_cards.py` writes the 56 faces (`assets/cards/M2B170-w.jpg` ...). Tests: `Module2CardsTest`.

#### Module 2 - Bernal Stacks, Home Orbits and Bernal movement (2B, 2B1, 2B2)

A **Bernal Stack** is a Spacecraft stack with its own Figure - **Kalpana** (a finned sphere) or **Stanford** (a torus), mechanically identical - in the keys
`kalpana` / `stanford` (`Player.Stacks`, `StateOps.STACKS`; null in a core / Module 1 game). It must hold its Bernal card (`BernalStack`); one without is
dissolved like a Freighter Stack (Figure back to the Reserves, Cargo becomes an Outpost or is decommissioned). It is created by **Boost** (`ops.boost(items, figure)`:
the Bernal arrives in LEO as a new Bernal Stack with the chosen or first free Figure; generators, reactors and radiators boosted in the same batch join it as its
supports; with both Figures out the card is plain Cargo) or by moving a Bernal card into a free Bernal slot (`actions.transfer`). A Bernal card may also be carried
as Cargo in any stack (no limit) and is immune to Pad Explosions. A Bernal Stack cannot be handed over whole in a deal.

A Bernal Stack **moves like a Rocket** (`Movement.CRAFT`, craft key = the stack key): its 3 > 3 dirt thrust triangle with the supports in the stack, on its **own Fuel Strip**
(`Stack.fuel`; the fuel and free-action code is keyed: `actions.loadFuel(from, n, grade, to)`, `ftToFuel(n, grade, key)`, `jettisonFuel(steps, key)`, `StateOps.isFueled`,
`syncFuelDry`). A Bernal is a dirt rocket: every FT loaded into it becomes dirt Fuel. Only **one** Bernal Stack may be used per Turn (`Turn.bernal`, 2B2d); the Rocket and
the Freighter are unaffected, and a Rocket move is bit-identical to before (golden traces). *House rule (replaces the forfeit of 2B2d, 2026-10-28):* a Bernal keeps its Fuel across
Turns as long as it is the player's flying Bernal; starting a move with another Bernal Stack forfeits the Fuel of every other Bernal Stack of the player
(`BernalStack.forfeitOthers`), anchoring clears the Fuel Strip, and Fuel is lost when the stack dissolves (the card becomes Cargo). The **Home Orbits** (GEO, Cycler, SSO, L3, L4, L5, Sun-Earth L1, L2) are in `data/rules.js` (`homeOrbits`, `Rules.homeOrbits`) and
marked with stars on the map in a Module 2 game; anchoring on them follows with the Dirtsides. Client: Bernal figures on the board, a dock section and playmat slots with
their Fuel Strips, "Move Bernal", a Figure chooser in the Boost dialog. Scenario `m2-bernal`; tests `BernalStackTest`.

#### Module 2 - Anchoring, Dirtsides, the Home Bernal and Unanchoring (2A5, 2A7, 2B, 2B1c, 2B3, 2B6)

`Stack.anchored` (null = not anchored; the value is the anchoring sequence number) marks a Bernal Stack with a Colony dome. **Anchoring** is a new Operation
(`ops.anchor(key, {push})`, `BernalStack.anchor`): the Bernal must be Operational (Solar-Powered supports do not work in the Jupiter zone or beyond without a Powersat
push - `Cards.analyze(..., anchoring=true)`), its support chain and radiators are decommissioned to the Hand, the Fuel Strip goes away and the Bernal can no longer move.
The Space must be a Home Orbit or Adjacent to a Factory (anyone's, not Luna's) that is not a Dirtside yet; not a Site, lander burn, Hazard or the Space of another Anchored
Bernal; a second Home Bernal is refused. It is a Glitch Trigger and calls the **hook** `Colonists.afterAnchor` (exomigration, next part; `afterUnanchor` is the discard hook).
Interpretation: "another Bernal in the same Space" means another *Anchored* Bernal. The Epic Hazard that the Lofstrom Loop / GEO Elevator Bernals need is a hook (`BernalStack.anchoringHazard`),
as is the isostandard exception for Luna (`lunaDirtside`).

**Dirtsides** are derived, never stored: `BernalStack.dirtsides(g)` = every Factory Adjacent to an Anchored (non-Home) Bernal, the first Bernal to anchor keeping a shared one; a Bernal that
loses its last one is unanchored at the next `cleanupStacks` (2B6f), a Home Bernal never. **Home Bernal** (`BernalStack.homeKey`): the player's Bank. Interpretation: the Aquas stay
`Player.aquas` and the `leo` stack stays in LEO (a plain boost still lands there); the Bank is `StateOps.bankNode/bankStack/atBank` - the Crew moves into the Home Bernal Stack when it is
first anchored and a decommissioned Crew returns there; Free Market sales of Black-Side cards (also from the Home Bernal Stack) and the ticker-tape parade work in LEO *or* at the Home Bernal; Aquas cargo
transfers still use LEO. In a Module 2 game `StateOps.privilegeActive` is false until a Home Bernal is anchored (core / Module 1 unchanged; Anarchy still gives Felonious), the Secretary-General's
2 Aquas are paid the first time (`Player.homeSeen`) instead of at the start, +1 Aqua at the start of every Turn (`beginTurn`), `ops.boost(items, figure, toHome)` delivers to the Home Bernal Stack at
double cost (`HOME_BOOST_FACTOR`; never a Bernal card), flares do not hit cards Colocated with an Anchored Bernal, Anchored Bernals are immune to glitches. `actions.buildBernal(handIdx, figure)` builds a
second Bernal at the Home Bernal for 10 Aquas. **Dirtside Ascent** (`ops.dirtsideAscent(from, bernal, cardIdxs, fts, isoFts)`) moves a stack on a Dirtside to its Bernal; factory refuel (`target` = the Bernal
key), ET production (`target` = the Bernal key or `new:<key>` for a new Outpost there) and dirt refuel (a Rocket at the Bernal's Space) may use a Dirtside (2A7d/e). **Unanchoring** (`actions.unanchor(key, dirtTanks)`,
free): the dome goes onto an own uncolonized Dirtside Factory (`Site.colony`) else the Reserves, optional free dirt Fuel up to Wet Mass 32, a Home Bernal's Crew returns to LEO. Client: dome on the figure, Dirtside rings,
Anchor / Ascent / Unanchor / Construct dialogs, the Bank noted in the dock and the playmat, the privilege shown as locked with the reason, a Home Bernal checkbox in the Boost dialog.
Scenario `m2-anchor`; tests `BernalAnchorTest`.

#### Module 2 - Colonists (2A4, 2A6, 2A7b, 2B6b, 2C)

`Colonists` (engine): the **limit** is 1 per Anchored Bernal, 2 for a promoted one (Purple-Side Bernal card); Colonists in play are the Colonist cards in the player's stacks (a Robot on the map counts, one
in a Hand does not). **Exomigration** is automatic: `Colonists.refill` runs from `StateOps.cleanupStacks` and at the start of a Turn and tops the player up from `G.colonists`: a Human goes into the Bank stack
(`StateOps.bankStack`: Home Bernal Stack, else LEO), a Robot into the Hand and the next card follows. When the queue is empty the **emancipation** happens once (`GameState.emancipated`): all Robots in all Hands are
discarded, one random one is the Colonist, the rest return to the queue, and Robots are Humans from then on (`Colonists.isHuman`; never in Hands). Losses (`Actions.decommission` -> `Colonists.lost`): a Human goes to the bottom of the queue
(exomigration refills), a Robot to the Hand; **Murder/Suicide** on a Human Colonist (`Actions.murderOptions` lists them) returns it to the Bank unpromoted, no exomigration; voluntary decommission of a Human is refused.
Humans guard stacks like the Crew (`StateOps.humansAt`: glitch events, Felony defenders). `actions.unanchor(key, tanks, discardUids)` discards down to the new limit (the player's choice, else unpromoted Robots first);
`actions.buildColony(uid)` builds a Colony with a Human Colonist on your Factory (2A7b); Operation `ops.homestead(bankKey, idx, site, colonistUid)` (2A4). A Robot is ET produced like any Black-Side card (it needs a limit of 1+ and discards
another Colonist when over it); Robots cannot be boosted.
Professions (2C1): miners add one refuel each (additive refuel count, also at a Dirtside's Bernal), engineers one extra ET card each (`etProduce(..., extra)`), prospectors one prospect (`ops.prospect(..., free)`) or promotion (`ops.promote(..., free)`) and
industrialists one industrialization (the existing free flag of `industrializeOptions`) or anchoring (`ops.anchor(key, {push}, free)`) per Turn as a free action (`Turn.colonistFree`). Colonists promote through the Promotion Operation at a colony of their dome type.
Promoted abilities (2C4, by card id in `Colonists.ABILITIES`): FINAO halved (Josephson Implants, Frankenstein Navigator), boost costs doubled for opponents (New Attica), Renaissance Man deck search (`startAuction(deck, pick)`), Blue Goo C-type ET anywhere, Soldier Caste Felonies
always, Eugenic Pilgrims keep the privilege in Anarchy, Group Mind both Crew sides' privileges, Kaluga free-market Aquas doubled, Alchemist +1 isotope refuel, size-roll modifiers (Rental Body Guild, Wet-Nano Seed Sail, Eugenic Pilgrims, Svalbard Caretakers),
glitch-free stacks (the three promoted Robots), Iceworms (free Epic Hazard, never decommissioned), Martian Assembly (acts as a Freighter for an elevator), Calypso no aerobrake (movement). **Left out:** 2C3's decommission-of-supports-as-industrialization is not modelled (the air-eater icon is read by the refuel rules, `ab.airEater`; the Lab promotion is in `Promotion.labAt`). 2B3a: with a Home Bernal the Aquas are at its Space: `actions.loadFuel` / `transfer` with Aquas
work only there (`StateOps.ftNode`), refused in LEO; paying is location-free. Scenario `m2-colonists`; tests `ColonistsTest`.

#### Module 2 - Bernal promotion, the Lab and the 10 Bernal abilities (2A3b, 2A3c, 2B3i, 2B4)

**Promotion** (`Promotion.options`): an unpromoted Bernal that is Anchored promotes at a Colony of its dome type on a Site *Adjacent* to it (own Colony first, an opponent's needs permission, N6); it flips to `p`, supports 2 Colonists (exomigration refills) and
becomes a **Lab** (`Promotion.labAt`): every Colonist - and in a Module 1+2 game every Freighter / GW card, through the same hook - in its stack or at its Space can promote there whatever its dome says. A promoted Home Bernal stays the Bank with all Home attributes; its
"HOME" ability is on the White-Side and is gone. **Abilities** (`BernalAbilities`, keyed by card id and side; the printed card text rules): White-Side = HOME only (Home Bernal), Purple-Side = promoted and anchored anywhere; `has(g, p, key)` is what the rules ask. Antimatter: the Crew's
On-Board reactor (`CardInst.onboard`, derived in `sync` from `cleanupStacks`; "X" = exotic, "ANY" = all three); Cancer Hospital: no Budget Cuts / Purple: +1 token VP per Colony dome (Sites and the Bernal's own) and Crew + Human Colonists rad-hard 7 (`CardInst.radMin`); Climate Control: 1st Player
(`GameState.firstPlayer`, the old one kept in `firstBase`) only while Home at L1 (node 80, the rulebook's reading of the card) / Purple +2 VP per Dirtside; Collimator: Powersat privilege / + a Bonus Pivot with a push; Pharmaceutics: Skunkworks / + the academia limit on all opponents
(`StateOps.academiaExempt`); Solar Cell Factory: +1 / +2 net thrust when the activated engine uses Solar-Power; Lofstrom Loop: boost to the Home Bernal without doubling, GEO Elevator: the same only in GEO (hook `buildsGeoElevator` for the GEO Space Elevator of the shared part), both promoted: factory-assisted
liftoffs may enter lander burns and a factory landing may follow a lander burn (the burns are paid as normal Burn Spaces for a move that began with such a liftoff; `MoveState.assisted`); Tourism Cycler: `PlanOpts.beltSkip` forgoes the Belt Rolls in the Earth-zone belts (own ability, or an opponent's permission claimed by the mover) / +2 VP per Dirtside;
Diplomatic: Module 0 (+1 VP per delegate, see **Module 0 - Politics**; shown muted without Module 0). Privileges granted by a Bernal are privileges (lost in Anarchy). **Anchoring Lofstrom / GEO in a Home Orbit** is an Epic Hazard (`anchor(..., finao)`): a 1 decommissions the generator and the anchoring fails (Operation spent); FINAO skips the roll - no elevator needed. VP: `Score.bernal`.
2C3 (a Colonist's on-board reactor supports industrialization and is lost to the queue, no Felony) and the air-eater scoop on Colonists already worked through the generic stack-card code and are covered by tests. Client: Aquas drag-and-drop at the Home Bernal's Space, ability lines and a LAB badge on Bernals,
the promote dialog explains Bernal and Lab promotions, a belt-skip choice in the movement dialog, an Epic Hazard / FINAO line in the Anchor dialog. Tests `BernalAbilitiesTest` (no demo scenario for this part).
### Module 4 - Exodus

An option at setup (needs Module 0; the Exodus rules in blue - augmentations, the isobank, the starship - need Modules 1 and 2 as well). A game with Module 4 lasts 4 or 5 Solar Cycles, 6 or 7 with Futures (4A1).
`G.contracts`, `Player.contract` / `enterprises` / `child`, `G.spaceborn`, `G.isobank`, `G.starship`, `CardInst.aug` and the score fields `contracts`, `unfulfilled`, `defaultChit`, `exodus*` are null without it, so a game
without Module 4 deals, plays and scores as before (the golden traces and the Module 0-2 integration tests are unchanged). Engine: `Contracts`, `Destinations`, `Colonists` (the two queues), `Augmentations`, `Isobank`,
`Starship`; client: the **Contracts** tab, the Isobank dialog (🥇 in the Turn tab), colonist / augmentation / starship dialogs.

**What is in.**
- *Contracts (4B).* 84 contract sides on 42 cards (three decks of 12 by Ideology pair - individuality-freedom, honor-unity, equality-authority - and the 6 Exodus cards). The contract auction is the last step of a Fundraise
  (`contracts.discardTop` / `startAuction` / `resolveAuction`): the deck must share an Ideology with the Active Law, bids are in years from the Sunspot Cube (start 10, never past the end of the game), the lowest bid wins
  (the initiator wins ties, the Marketeer always), the winner puts the timepiece that many years ahead and takes the cash advance (the initiator keeps 1 Aqua as finder's fee); no auctions in War or Anarchy.
  Contracts are boosted like patents but are no patents (no academia limit, immune to budget cuts and pad explosions; a manned contract is Human). Fulfillment is a free action step by step (`Destinations`: every side's destination
  as steps with checkers - "enter", "& return", unexplored / synodic / signposted Sites, Bernals, the isobank - each announcement a Glitch Trigger); fulfilled contracts become enterprises (VP, cybernetics icons, a
  fulfilled Ability: Hazard Ignore, Insight, Shielded, Transport, tophat, ... `ContractAbilitiesTest`). Late fees and deadbeat timepieces, default and the default chit (blue -3 VP, gold -6), debt repayment, partner
  enterprises (a delegate placed on someone else's enterprise, 4B8) and the Exodus deck (locked until the isobank exists).
- *Spaceborn and the Spacer Union (4C1, 4C2).* The Earthborn and Spaceborn Colonist queues (Robots are in the spaceborn queue), Rank & File, emancipation, the Union's membership by BEO Colonies, the Spacer abilities and the
  spaceborn Colonists' abilities and Module 4 Futures (`Colonists`, `SpacebornTest`, `SpacebornAbilitiesTest`, `SpacebornFuturesTest`).
- *Augmentations (4C3-4C7).* Six chit shapes with two faces, the **implant** Operation (and its free sources), juggling, the parenthood cycle with child chits and coming of age, and the augmented promotion requirements.
  A Colonist's augmentations, a Hydration / FT / Mass / generator / reactor effect each, are read by the usual rule hooks. **4A8 cap: 14 Aquas and 4 Isotopes** (the user's ruling on the rule sentence; the printed 9/3 is the other reading).
- *Isotope monetization and the isobank (4D1, 4D2).* The first Monetization Home Bernal anchored, or the first Factory Isotope, founds the isobank; FINAO then costs 1 Isotope (to the speculator); gold beads at the
  Bank are money (10 Aquas, the Blue/Gold exchange once a Turn); Isotopes delivered to the isobank sit in the isovaults, withdrawn only to fuel your GW/TW thruster; the isobanker medallion; the Exodus contract effects.
  A Bernal isobank that is unanchored against your will is Decommissioned (4D2h) and the isobank (with its Isotopes) goes to one of its Dirtsides.
- *The desperation starship (4D3) and Project Exodus (4E).* `Starship`: the launch checklist (Anchored Bernal isobank, an Operational TW thruster there, an augmented Colonist, an Exodus contract, the isototal at the
  desperation minimum of the Exodus Fueling Table); passengers chosen in turn order (one augmented Colonist per player), the commander (most Isotopes in the isovault, the isobanker breaks ties) and the propulsion
  medallion; Exodus Anarchy and the last Seniority Disk 9 years ahead; the starship flies on the commander's Turn through the ordinary movement (net thrust 1, 2 with a 1-Isotope afterburn, 3 Bonus Pivots, no Fuel, never lands,
  a Hazard Roll can be skipped by any player paying 1 Isotope at their Bank); cargo transfer from a Colocated stack loads Isotopes (into the giver's isovault) and one augmented Colonist per player; the Ad Astra exits
  (Jupiter-Sol-Jupiter waits two commander Turns at the solar oberth); the mutiny of a starship that never exits; a starship without passengers or TW thruster is decommissioned. Scoring: the isovault ranking (6/3/1,
  12/6/3, 18/9/4 VP by Reckless / Crisis / Max), the command and propulsion medallions (4 VP each), 1 VP per augmentation, for a starship that exited or an endgame starshot (an isobank Bernal at the Reckless isototal with a TW thruster).
- *Solitaire (4G).* **4G1**: in a solitaire game the Fundraise still acquires a contract, but the bidding is skipped and the contract has a flat **6 years** (less at the end of the game). **4G3**: with Modules 0 and 4 the
  solitaire political assembly is used - one more delegate in centrist, and the new Laws (`Assembly.solitaire`): Individuality *Launch Contracts* (Boost is a free action; no Launch Fees for NASA), Equality *Subsidized Research*
  (research takes the top card and one bonus support free, a second support for 2 Aquas), Authority *Regime Change* (after an Event Roll, discard an authority delegate - or use the one just lobbied - to change the roll to
  Inspiration or cancel an Inspiration), Unity *Sol Unification* (lobbying costs 0; a season-blue Anarchy roll becomes *International Assistance*: FINAO half, rounded up, until the season ends; the UN General Assembly's no-lobby /
  extra-Laws rules do not apply), Honor *Paleoconservative Directive II* (a fundraise gives the glory chits brought back to LEO, not the one the Crew still carries), Freedom *Free Trade Act II* (sell two cards, Black-Side ones
  included, in one Free Market Operation); centrist unchanged. **4G4**: a solitaire player wins by exiting the map with a desperation starship whose isototal is **Max**: Polynesian (decisive, within 5 cycles), Columbus (6), Viking (7); the
  exit ends the game at once with the verdict in the final scores (`GameOver.result`).
- *Client.* Contracts tab (decks, the auction step, enterprises, the default chit, the portfolio); dialogs for the auction, the late fee, the partner choices, the Colonist queue choices, the implant, the isobank (placard with the
  isovaults, deposit / withdraw / exchange, the starship checklist, passengers, load, fly), the Regime Change choice; the starship chit moves on the map; the final scores add the Contracts and Exodus columns.

**Board readings and data decisions.** The Crash Hazard descriptions the contracts' Hazard Ignore abilities name (`rapid spin`, `ring crossing`, `outburst`, ...) are not in the planner data: they were read off the board picture, one
per hazard Space (`Hazards.LABEL`); a Hazard Space without a label is an Aerobrake Hazard. The "signposted" Sites (the ends of the coloured signpost routes, B7i) are `Destinations.SIGNPOSTED`. The 84 contract sides, the 36 augmentation
chits, the medallions and the Isobank/Starship placard come from the publisher's Tabletop Simulator mod (`tools/extract_tts_m4.py`); the solitaire placard from the Vassal module (`tools/extract_cards.py`).

**Interpretations.** One partner delegate per player per enterprise; the partner enterprises (4B8) need Modules 0, 1, 2 and 4; a TNO Lab counts the owner's Factories; the isobank Bernal's launch needs the TW thruster to be Operational when the
starship leaves (afterwards only the card's existence is checked); "launch on the commander's Turn" means the launcher launches on their own Turn and the commander flies on theirs; after an exit the passengers' Colonists stay aboard (frozen) and
are not replaced by exomigration; the Jupiter exit ends the game at the end of the year the Sunspot Cube crosses the next 12-year threshold; the Exodus Seniority Disk replaces the seniority track from the launch; the afterburn Isotope
is expended from the commander's isovault (not given to the speculator); Hazard Isotopes are paid from a Bank to the speculator. Solitaire: the solitaire assembly is used only with Module 4 (its placard is a Module 4 component, 4A2h; 4G3 says
"any solitaire variant that includes Module 0", which this reading limits to Module 4 games); *Subsidized Research* follows the July 2023 rulebook and the printed placard (free card + one free support, 2 Aquas for a second), not the May 2024 living-rules
wording; Free Trade Act II pays 3 Aquas per Hand card and the stock price per Black-Side card (two Hand cards 5 together, as the competitive Act); the busted disk instead of the Sunspot Cube is not drawn. All cards of every patent deck are always
in play, so "include all cards in each patent deck" holds.

**Not implemented.** The Module 3 parts of Exodus (Interstellar / ET Home Bernal, combat), the combined Interstellar game after a starshot (4E5), 4F (the Module 3 competitive Exodus scenarios: conventional and union war), and **CEO solitaire (4G2)**: the game has no
V6 CEO variant, so its starshot VP and victory rules are skipped. Tests: `ContractsTest`, `ContractDestinationsTest`, `ContractAbilitiesTest`, `PartnerEnterpriseTest`, `SpacebornTest`, `SpacebornAbilitiesTest`, `SpacebornFuturesTest`,
`AugmentationTest`, `IsobankTest`, `StarshipTest`, `SolitaireTest`, and `Module4IntegrationTest` (scripted games through `Rpc.call`: a contract auction, fulfillment, an implant, isotope deposits and the exchange, the starshot with its exit and the
final scores; and a Module 0 + 4 game without Modules 1 and 2).

### Card data

`data/cards.js` holds the real core-game cards and the Module 1 (Terawatt) cards,
transcribed from the card faces in the official Vassal module: 77 patent cards (12 thrusters, 12 robonauts, 12 refineries, 12
reactors, 12 radiators, 17 generators), both sides each, with ids = printed card numbers
(`CT044` = CT044F / CT044R), and the 6 Crew cards (12 factions with their real privileges,
clout, Crew thrust triangles and ISRU platforms). Glory chit values (Mercury 3, Venus /
Earth / Mars / Ceres 2, Jupiter 3, Saturn 4, Uranus 5, Neptune 6) and the sunspot cycle
(six event thresholds per cycle, blue season straddling START) come from the module's
components. *Menu → Card library* browses every card.

Every number on the cards is used by the engine (mass, rad-hardness, thrust triangles
with afterburn / push / bonus pivots / solar power, fuel grade, ISRU rating and platforms,
supports needed and provided - several subtypes per card -, wrench thrust and fuel
modifiers, both radiator orientations with their own rad-hardness). Printed abilities
that the engine applies: DeCom sails, flare & belt immunity, Mag Sail belt bonus burns,
air-eaters, safe aerobraking (Magnetoshell / Granular Rainbow), heatsink fountains,
MagBeam push (+3 thrust, -1 ISRU), Divining Nubots (-1 ISRU), SCOOP (-2 ISRU / Hydration 2
at aerostats), size-roll modifiers (Thorium Breeder, Foamed Nickel, Comet Lichen,
Superlens), Nanites re-roll, Scavenging (one more refuel, see below), Arcology (no robonaut in the inner
zones), Power Girdle / Ionosat (permanent Powersat) and Project Valkyrie. Display-only
for now: Mine Revival (Termite Nest), Jellybots (Solid Flame) and the "cannot support
Bernals" restriction (Bernals are Module 2).

---

## Decisions taken while designing

- Plain HTML/CSS/JS with no framework or build step, so it runs from a double-click and
  never interferes with the planner's Maven build or static assets.
- English UI, matching the rulebook terms and the planner.
- The original board image as the play surface (instead of a redrawn map) so every icon
  players know is where they expect it; the engine uses the planner-derived graph.
- Click-by-click movement with live cost preview instead of automatic route finding:
  routes are the player's decisions (and the planner's job).
- Undo everywhere until a die is rolled; seeded dice so a saved game replays faithfully.
- Hot-seat friendly: open information (hands are open in HF), optional hand-over screen,
  every opponent's mat inspectable.
