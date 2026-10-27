---
name: hf4a-turn
description: Turn procedure for an AI player of High Frontier 4 All playing through the hf4all-game HTTP API. Use at the start of every game session, every time wait_turn returns (your Turn, a decision or bid for you, an offer to you), and whenever you are unsure what to do next in the game. Covers the wait loop, reading the position, the order of actions in a Turn, out-of-turn decisions, the end-of-Turn safety check, the journal, and which hf4a-* module to load for each kind of decision.
---

# HF4A - one Turn, done right

This skill is the frame of every Turn. It does not repeat the rules (see the rules digest named in your
briefing) - it tells you **in which order to think and act** and **which module to load** for the details.
The checks below come from the mistakes that decided earlier AI games: contracts taken without a route,
late Home Bernals, idle Turns, ships stranded without fuel, commands sent with stale option indices - and
chasing points too early instead of building a good ship and infrastructure (section 5).

Your briefing gives you: the game id (`GAME`), your seat (`SEAT`), the playtest folder (`PT`, with `PT\tools`),
the game server (`http://localhost:8097`) and the planner (`http://localhost:8080`).

## 0. The wait loop

1. Run `python PT\tools\wait_turn.py GAME SEAT --timeout 540` with the Bash tool **timeout set to 600000**
   (a foreground call otherwise dies at 120 s). On `STILL WAITING`, run it again. Never `sleep`-loop.
2. When it returns, read what woke you:
   - `GAME OVER` -> stop and report as your briefing says.
   - `OPEN DECISION ... seat=SEAT` -> section 2 (out-of-turn or start-of-Turn decision).
   - `OFFER #n to you` -> answer it (section 2.4), then wait again unless it is also your Turn.
   - otherwise it is your Turn -> section 1.
3. After your Turn (or decision) is sent, write the journal entry (section 6), then go back to step 1.

Your context may be compacted during a long game. **The journal, the route memory file and the server state are your
memory** - at the start of a session, or whenever you are unsure, re-read the last ~10 journal entries, your active
routes (`PT\routes-seat<SEAT>.json`) and your strategy file.

## 1. Read the position (every Turn, before any command)

`GET /api/games/GAME` (extract a summary; never paste the whole response into your context). Note:

| What | Where | Why |
|---|---|---|
| version | `version` | every command carries it; on 409 re-read and retry |
| open decision | `view.pending` (`seat`, `cmd`, `options`, `choices`, `auction`) | resolve it first |
| year, years left | `state.year`, `state.config.cycles * 12 - state.year` (Exodus may end it earlier) | phase (section 5), deadlines |
| season now / next year | `view.season`, `state.cyclePos` (0-1 blue, 2-5 yellow, 6-9 red, 10-11 blue) | red = belt +2 and flares; next year's events |
| my stacks | `state.players[SEAT].stacks.*` (node, cards, `fuel`), `view.stacks[SEAT]` (Operational status per card) | what can move, what works |
| my contract | `players[SEAT].contract` (card, step, deadline year, late, defaulted) | deadline vs route (hf4a-contract) |
| money and cards | `aquas`, `hand` (contracts in Hand do not count for the academia limit) | what you can afford |
| cubes | `view.politics.cubesInUse` / 7 | a new Factory needs a free cube |
| Laws in force for me | `view.politics.activeLaws`, `lawHow` | Fundraise income, Research Grants, Freedom To Roam... |
| what I may do now | `view.ops`, `view.free` (with reasons), option lists (`refuelOptions`, `industrializeOptions`...) | the legal moves |
| score | `view.scores` | projected; an unboosted contract counts -2x its advance, so it jumps |

## 2. Decisions (resolve before anything else)

`view.pending.choices` lists every valid command with its arguments; `options` are valid argument lists for
`view.pending.cmd`. Send one of them with `"seat": SEAT`.

### 2.1 Start-of-Turn decisions
- **contractLate** (late fee): pay the full fee if you still intend to fulfil and can reach the destination;
  paying less than the full fee **defaults** the contract (-3 chit, Hand, debt). Load **hf4a-contract** first.
- **colonistQueue / colonistRobots / colonistAge**: choose by profession you need (industrialist = free
  industrialize, miner = extra refuel, prospector = free prospect).

### 2.2 Auctions (bid seat by seat)
- Research auction: Aquas, highest wins. Contract auction: **years, lowest wins**. `options` lists every legal bid.
- **The initiator wins ties.** Matching the initiator's bid only makes them pay more; you win only by beating it.
- **Bidding in a rival's auction costs you no Operation** - it happens on their Turn. Winning a card there saves you
  the research Operation of your own Turn, **but your bid goes to the initiator** (I2d), not to the Pool: you fund a
  rival. Bid when the card (plus its bonus supports) is worth both the Aquas and the gift to that player - think twice
  if they are the leader. Winning a contract there also saves your Turn (see hf4a-contract section 4).
- A contract bid is a promise: never bid on a contract you have not routed (load **hf4a-contract**).
- No free timepiece (you hold a contract, or a defaulted one is not repaid) -> you cannot bid at all.

### 2.3 Politics decisions (tally ties, Martial Law, Representation, legacy disk, baton)
Load **hf4a-politics**. Quick rule: move the star to the Law that scores or pays **you** most and hurts the
leader; a legacy disk decides the final Law - compute every player's points under each Law first.

### 2.4 Offers on the table
`python PT\tools\table.py GAME list SEAT`; answer once: accept / reject / one counter (no counter to a counter).
Accept only if you gain more VP than the offerer (or the offerer is behind and you are ahead). After accepting,
carry out **your** part with `negotiation.*` and mark it `table.py GAME done ID SEAT`. Honour deals.

## 3. Your Turn - plan first, then act

### 3.1 Plan (before the first command)
1. **Projects.** Write down your 1-3 current projects, each with the next concrete step and the year it pays
   off. In the first half of the game most projects should **build capability** - a strong reusable ship, the
   Home Bernal, income, Factories that serve as fuel/production bases - not points for their own sake (see
   section 5). Later they turn that capability into VP (e.g. "Ceres Factory: kit boosted, fly Y31-32,
   industrialize Y33, +12 VP").
2. **Idle test.** If no project advanced in your last 2 Turns, this Turn must start one (an expedition, a ship
   upgrade or a routed contract). A "routine Fundraise" Turn is acceptable only if it buys the next step of a project.
3. **Phase check** (section 5) and the module routing (section 7) for what you are about to do.

### 3.2 Act - in this order
1. **Contract steps first** (free actions): announce / fulfil when the stack is at the destination. This frees
   the timepiece, so you can auction a new contract in this same Turn.
2. **Movement** (each Spacecraft once per Turn): if a stored route is active (`PT\routes-seat<SEAT>.json`), run its
   validity check and fly the next leg without a new search; otherwise plan with the planner and store the route
   (**hf4a-planner**). Check with `movement.plan` / `movement.thrustOptions` (queries, no state change) before
   `movement.start`; step with `movement.step`, re-reading `view.moveOptions` after each step. Entering a Site always
   ends the move. Load **hf4a-movement**.
3. **One Operation** (Fundraise + optional contract auction, research, boost, refuel, prospect, industrialize,
   ET production, anchor, promote, implant, deliver...). Pick the one that advances a project.
4. **Free actions** (any time outside move/Operation): fulfil contract steps, build a Colony with a Human there
   (the Crew then returns to the Bank for free), cargo transfers, load fuel / FT<->fuel, sell on the free market
   if a Law allows, discard to stay under limits.
5. **Re-read the view after every command.** Option indices shift after any change (a card moved, a stack
   created); a stale index once cost a whole Operation. Prefer single commands over long batches: a batch is
   atomic, one bad step fails all of it.

### 3.3 Before `events.endTurn` - safety check
- [ ] **Season next year**: if it is red (cyclePos 6-9) or an event space follows, every stack in open space
      should be on a Site, a planetary belt, LEO or the cycler - or accept the flare risk knowingly.
- [ ] **Return path**: no Spacecraft is left where it cannot leave (fuel for the way back, liftoff thrust > Size,
      or a refuel source there). A stranded ship stays useless for decades.
- [ ] **Bernal fuel**: a Bernal Stack that did not move this Turn forfeits its Fuel.
- [ ] **Contract**: years left to the deadline >= turns of the planned route; if not, decide now (hf4a-contract).
- [ ] **Outposts**: at most two at the end of your Turn - a third (from a refuel, a cargo drop, an elevator transfer)
      must be decommissioned or redesignated before `events.endTurn`.
- [ ] **Hand in yellow season** (cyclePos 2-5): a **Budget Cuts** event (Sunspot cube on 5 or 6) makes every player
      discard **one card of their choice** from Hand to the bottom of its deck. A key card alone in Hand is lost
      then - boost it, or keep a card you can spare next to it. Contracts in Hand are not patents and do not count.
- [ ] **Unspent Operation**: did you use your Operation? If not, was that deliberate?
- [ ] **Money for next Turn**: the late fee or the planned boost is affordable.

Then `events.endTurn` with `"seat": SEAT` and the current `version`.

## 4. API habits
- Every command: `POST /api/games/GAME/commands` `{"seat": SEAT, "version": V, "cmd": "...", "args": [...]}`.
  409 = stale version (re-read, retry); 403 = not your decision; 422 = rule refusal (read the message, fix).
- Queries change nothing: `POST /api/games/GAME/query` `{"cmd": "movement.plan", "args": [...]}` - use them to
  test before acting. `GET /api/rpc` lists every command with its arguments.
- Print server text as UTF-8 (it contains ½, ≥, ¼); configure your script's stdout accordingly.
- On any surprising refusal or result, load **hf4a-api** before retrying blindly.

## 5. Phase of the game

**Build first, score later.** In the first half of the game, points for their own sake are usually a poor
investment: invest in a **good ship** (high net thrust, low fuel per Burn, supports that keep it Operational, a
kit you can re-use) and **infrastructure** (Home Bernal, income, Factories that refuel and produce for you,
Colonists with useful professions, elevators). A capability bought early pays on every later Turn; a VP bought
early pays once. Evidence from the first AI games: the winner of game 1 had ~18 VP at year 40 and 75 at the end
- after building one strong reusable Factory ship he scored a Factory almost every few years; the early leader
(Mars Factories by year 18, Home Bernal year 4) stopped expanding and lost. Take early VP only when they come
almost free on the way (a glory chit on a trip you make anyway, a contract on your planned route) or when they
block a rival (the last free Home Orbit, a unique Site). Re-check from mid-game: every capability you still buy
must pay back before the end.

| Phase | When | Focus (module) |
|---|---|---|
| Opening | years 1-15, or until your Home Bernal is anchored | Home Bernal by ~year 6 (Cycler 91 if free), a generator with no thrust penalty, first contract only if routed, money - **hf4a-opening** |
| Build-up | until about mid-game | a strong reusable ship (aim for net thrust 9+ to land on Size 6+ Sites), first Factories each tied to a purpose - the cards you will upgrade there by ET production (held, or now being researched), or a refuel base - never a Factory for its own sake, useful Colonists, cube budget kept for Factories - **hf4a-expedition**, **hf4a-economy** |
| Expansion | mid-game until ~12 years before the end | turn the capability into VP: repeated Factory expeditions to Size 6+ Sites of unique spectral types with Colonies, one routed contract at a time - **hf4a-expedition**, **hf4a-contract** |
| Endgame | last ~12 years | only projects that finish before the end; Colonies, delegates for the final Law, repay debts, form a Rocket figure on your last Turn - **hf4a-endgame** |

## 6. Journal entry (after every Turn or decision)
Append to `PT\journal-seat<SEAT>.md`, 2-6 lines:
```
- Y<year> [<phase>]: did <actions, with numbers>. Why: <reason>. 
  Projects: <project: next step, ETA>. Risks: <deadline / stranded / season>. Next: <next Turn's plan>.
```
Record surprises (server refusals, rule surprises, planner/game mismatches) - they matter for the post-game analysis.

## 7. Module routing - load before you act
| You are about to... | Load |
|---|---|
| bid on or open a contract auction, pay a late fee, plan or fulfil a contract step | **hf4a-contract** |
| plan years 1-15 or anything about your first Home Bernal | **hf4a-opening** |
| choose a target Site, design or boost a ship kit, prospect / industrialize | **hf4a-expedition** |
| plan a route, check or update a stored route, scan which Sites a ship can reach | **hf4a-planner** |
| fly anything (Rocket, Bernal, Freighter, starship) | **hf4a-movement** |
| Fundraise (elect / move), lobby, resolve a tally, place a legacy disk, plan cubes | **hf4a-politics** |
| find money, decide what to sell or whom to pay | **hf4a-economy** |
| play the last ~12 years | **hf4a-endgame** |
| understand a server refusal or an odd API result | **hf4a-api** |
| consider GW/TW thrusters, isotopes, the isobank or the starship | **hf4a-terawatt-exodus** |

If a module is not installed, use the rules digest, the cards digest and the planner guide named in your
briefing, and note in your journal which module you missed and why.
