---
name: hf4a-movement
description: Executing a move in hf4all-game through the API - checking the engine and net thrust, weight class and burn limit, stepping Space by Space, landings and liftoffs, hazards and FINAO, belts and flares, Bernals, Freighters and stack bookkeeping. Load before any movement.start, and whenever a step is refused or a craft risks being stranded.
---

# Flying in the game - verify, then step

Plan the route with **hf4a-planner** (and keep it in route memory). This skill is about executing it safely in the
game, which is the authority on every rule.

## 1. Before `movement.start`
- `view.thrustOptions` (Rocket) or `movement.engines [craftKey]` (other crafts): per thrust triangle `ok`, `why`, `net`,
  `fuelCons`, `fuelAvail`, `parts` (base, wrench supports, weight class, solar, push), `canAfterburn`, `abSteps`.
- `movement.plan [thrusterIdx, afterburn, opts, craftKey]` is a **query** (no state change): use it to compare with and
  without afterburn / push before you commit.
- **Net thrust** = base + afterburn (+1 MW, once per move, costs the flame steps, also gives 1 Therm to the chain) +
  weight class (by the Wet chit **after** the afterburn: Wisp +2, Probe +1, Scout 0, Transport -1, Tug -2) + solar zone
  (if any chain card is Solar-Powered) + push (+1) + wrench supports. It is fixed for the whole move.
- **Burn limit**: Burns + paid Pivots <= net thrust; Bonus Burns do not count. Net < 1 = coasting only.
- **Jettison** a little fuel first if it buys a lighter class (`view.jettisonToLighterClass`).
- **Dropping mass creates no fuel.** Decommissioning or dropping cards / FTs lowers the Dry Mass; the Wet chit moves
  with it along the dashed red line, so the **fuel steps on board stay the same**. The only gain is a lighter weight
  class (if the Wet chit crosses a class border) - never extra Burns' worth of fuel. Do not plan a leg on fuel you
  expect to "free" by dropping a card.
- Dry Mass <= 23 and Wet Mass <= 32 to move.
- **Mandatory afterburn**: some thrusters are Operational only with the Therm the afterburn gives - then every move
  needs the afterburn (and its fuel).

## 2. Stepping
- `movement.step [toNodeId, {finao?, tophat?, permission?, hijack?, payer?}]`, one Space at a time; read
  `view.moveOptions` after every step (`legal`, `reason`, `burns`, `fuel`, `hazard`, `flags`, `cantStop`).
- Prefer single steps (or short batches you are sure of): a batch is atomic, one illegal step fails all of it.
- **Entering a Site ends the move.** You cannot stop on a lander burn; you may enter one only if the whole continuation
  (further lander burns, the landing) is affordable.
- **Pivot** at a Hohmann mid-move = 2 Burns (a Bonus Pivot or Bonus Burns are used first, automatically). Stopping there
  and leaving next Turn in a new direction is free.
- No U-turn along the route you came; aerobrake paths only in the arrow's direction.
- `movement.end` when done. Fuel fractions round up at the end of the move.

## 3. Landing and liftoff
- **Powered**: net thrust **greater than** the Site Size on that move. **Aerobrake**: along a one-way aerobrake path
  (Hazard Roll unless FINAO; sails are lost). **Factory-assist**: your Factory there (an opponent's with permission or
  under Freedom To Roam) lets any activated thruster land/lift off regardless of Size - **but never into or out of a
  lander burn**. Rocketplane (acetylene): from an Atmospheric Site with a Factory, burn 2 x Wet Mass of blue FTs held
  **in an Outpost on the Site** to enter one lander burn.
- Before landing anywhere, know how you leave (net > Size next time, your Factory, a rocketplane, or an aerobrake path
  out). A craft that cannot leave is lost to you for decades.

## 4. Hazards, belts, flares
- **Crash / aerobrake Hazard**: 1d6, a 1 destroys the whole stack. Options in this order: a tophat contract in the stack
  (one free Hazard per Turn - pass `{"tophat": true}` explicitly, `finao:false` rolls the die), FINAO (4 Aquas; 1
  Isotope from your isovault after isotope monetization; halving abilities), or roll knowingly.
- **Belt Roll** on entering a Radiation Belt: d6 - net thrust (+2 in red season); cards with rad-hardness below the
  result are lost. High net thrust (6+) makes belts harmless. No FINAO. Tourism Cycler Home lets Earth-zone belts be
  skipped (`beltSkip`).
- **Solar flare** (red season event): cards outside shelter with rad-hardness below d6 + zone modifier are lost.
  Shelter: Sites, LEO, the cycler, planetary radiation belts (not the Sol belts), the Space of your Anchored Bernal.
  End red-season Turns there.

## 5. Special crafts
- **Bernal Stack**: dirt rocket 3/3 with its supports' wrenches, then the weight class and, with a solar support, the
  zone's solar modifier (one had net 1 in the Mars zone) - read `movement.thrustOptions` for its stack key before
  planning; only one Bernal Stack moves per Turn; it **loses its
  Fuel at the end of a Turn in which it did not move**; it can be carried as cargo in a Rocket.
- **Freighter**: net thrust 1 (2 pushed), no Fuel Strip, 1 Burn then coast; Bonus Pivots work.
- **Starship**: net 1, or 2 with an Isotope afterburn; never lands.

## 6. Stack bookkeeping (things that cost players Turns)
- One Rocket figure, at most **two Outposts at the end of your Turn** (`rocket`, `out1`, `out2`). A factory refuel, a
  cargo drop or an elevator transfer can create a third; then you must decommission or redesignate one (merge it into
  another stack, swap it with the Rocket) before `events.endTurn` (E6d). Plan the stack keys before the Operation.
- `actions.swapRocket` flushes the Rocket's Fuel unless you convert it to FTs first (`actions.fuelToFt [n]` - n = number
  of FTs, each FT is one Mass of Fuel).
- A stack emptied by transfers disappears **with its Fuel** - convert Fuel to FTs before moving the last card out.
- Cards or FTs that moved this Turn cannot move again this Turn (also via cargo transfer).
- Loading Fuel from your Aquas works only at your Bank's Space; the source key is `"leo"` even when your Bank is the
  Home Bernal.
- Fuel grade: a water thruster burns water or isotope Fuel; mixing grades lowers all Fuel to the lower grade.
