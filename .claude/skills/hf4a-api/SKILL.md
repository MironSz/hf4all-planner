---
name: hf4a-api
description: Practical pitfalls of the hf4all-game HTTP API found by AI players - argument conventions of commands that were misused, silent side effects, misleading messages, encoding. Load whenever a command is refused (4xx/5xx) or gives a surprising result, and before using industrialize, refuel, fuel conversion, stack swaps or elevator transfers for the first time.
---

# API pitfalls (verified against the server code)

Reference: `hf4all-game/API.md` and `GET /api/rpc` (every command with its arguments). The view (`view.*`) is computed by
the server: when the view lists an option, it is legal now; when a command is refused, read the message - it names
the rule.

## 1. Requests and responses
- `POST /api/games/GAME/commands` `{"seat": SEAT, "version": V, "cmd": "...", "args": [...]}`; batches:
  `{"seat", "version", "batch": [{"cmd","args"}, ...]}` - **atomic**: one refusal rolls back the whole batch.
- **409** stale version (re-read the game, resend) - **403** not your decision (`view.actor`, `view.pending.seat`) -
  **422** rule refusal (fix the command) - **500** a server bug (report it in your journal, try another way).
- Queries (`POST .../query`) never change the state: use `movement.plan`, `ops.refuelOptions`, ... to test first.
- Server texts contain non-ASCII (½ ¼ ≥ →): print them as UTF-8 (`sys.stdout.reconfigure(encoding='utf-8')` in Python on
  Windows), or your helper script crashes mid-turn.
- Option indices (`view.refuelOptions`, `industrializeOptions`, `etOptions`, thrust options, Hand indices, stack card
  indices) **shift after any change**. Re-read the view after every command; never reuse an index from before.

## 2. Commands with traps
| Command | Trap |
|---|---|
| `ops.industrialize [optionIdx, roboIdx, refIdx]` | `roboIdx` / `refIdx` are **card indices in the stack** - the ones listed in the option's `robos` / `refs` lists (not positions in those lists). `roboIdx` null only for an ARCOLOGY refinery alone |
| `ops.refuel [optionIdx, targetKey, finao, use]` | `targetKey` null = into the stack of the refuelling card, or a **new Outpost** for a factory refuel; `"new"` also creates an Outpost - but only **two Outposts** may exist at the end of your Turn (a third must be decommissioned or merged before `events.endTurn`). `use` = `"permission"` / `"hijack"` at an opponent's Factory |
| `actions.fuelToFt [n, stackKey]` | n = number of **FTs** to create (each FT is one Mass of Fuel), not fuel steps. Dirt Fuel cannot become FTs |
| `actions.loadFuel [fromKey, n, grade, toKey]` | Aquas at your Bank come from `fromKey "leo"` **even when the Bank is your Home Bernal**; only at the Bank's Space |
| `actions.swapRocket [outKey]` | the Rocket's Fuel is lost - convert it to FTs first |
| `actions.transfer` emptying a stack | the empty stack disappears **with its Fuel** - convert Fuel to FTs before moving the last card out |
| `movement.step [node, opts]` | a tophat contract's free Hazard needs `{"tophat": true}`; `{"finao": false}` means "roll the die" |
| `actions.elevatorTransfer` | the destination key must be a free or existing stack key on the other end (`rocket`, `out1`, `out2`); no third Outpost |
| `contracts.startAuction [deck]` | the initiator's opening bid (the starting bid, normally 10 years) is placed automatically; if you are the only eligible bidder you must still `contracts.bid` (hold) or `contracts.pass` to close it. The deck must share an Ideology with a Law in force (lobbied Laws do not count) |
| `ops.fundraise` | when you plan a contract auction, fulfil your current contract first (it frees the timepiece) |

## 3. View fields that mislead
- `view.scores` counts an unboosted contract at -2x its advance (the projection jumps when you boost or fulfil).
- A move option saying "fuel grade too low" can also mean there is **no fuel at all**.
- `stack.fuel.wet` is a **strip step index**, not a mass; fuel on board = `wet - step(dry)` (or `thrustOptions[].fuelAvail`).

## 4. When something looks wrong
1. Re-read the game (version, `view.pending`, `view.actor`).
2. Read the refusal text; look the rule up in the rules digest.
3. Test with a query.
4. If the server still contradicts the rules, play what the server allows and record it in your journal (exact command,
   arguments, message) - it is fixed between games.
