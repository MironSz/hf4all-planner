---
name: hf4a-expedition
description: Factory expeditions in High Frontier 4 All played through the hf4all-game API - choosing the target Site, designing and boosting a reusable ship kit, prospecting, industrializing, building Colonies with Colonists, and getting home. Load before choosing a target, before boosting cards for a ship, and before a prospect or industrialize Operation.
---

# Factory expeditions - one strong reusable ship, many Factories

Factories with Colonies are the largest VP source (a unique-type Factory with a Colony is ~12-14 VP). The winner of
game 1 built **one reusable kit** with net thrust ~11 and landed it again and again on Sites where prospecting
cannot fail. The losers flew weak ships to small Sites and busted 4 prospects out of 6.

## 1. Target Site - checklist
Data: `state.sites` (claims, busted, factories), the Site table in the planner guide appendix, the cards digest.
- [ ] **Purpose beyond the Factory itself** (above all early in the game): a Factory for its own sake is a poor
      investment. Tie it to the cards you will upgrade there - ET production gives the Black-Side of cards of **that
      Site's spectral type**. Either you already hold such cards (Hand or ship), or you start looking for them now
      (research auctions on the decks with that type) and the Factory pays off when they come. Name those cards in
      your project before you fly. Other valid purposes: a refuel base on a route you fly repeatedly, a contract
      destination, a unique type that blocks a rival late in the game.
- [ ] **Free**: no Claim, not Busted (`state.sites[node]`). One player flew to a Site that was already a rival's Factory.
- [ ] **Size**: prospecting succeeds on d6 <= Size, so **Size 6+ is automatic**; Size 3 = 50%, Size 1-2 = 17-33%.
- [ ] **Hydration >= your best ISRU** (ISRU 0 best .. 4): otherwise no prospect at all.
- [ ] **Spectral type**: stock VP per Factory 8 (unique) / 5 (two) / 4 (three or more) - a third C Factory lowers
      everybody's. Prefer types nobody has. A Space Elevator end doubles stock.
- [ ] **Colony bonus**: +2 on a Submarine Site, +1 Astrobiology.
- [ ] **Landing and leaving**: powered landing needs net thrust **greater than** the Size (in the weight class of that
      move); aerobrake only along one-way aerobrake paths; leaving needs net > Size, or a factory-assist liftoff from
      your own Factory there (never into a lander burn), or a rocketplane. Deep wells (Mercury, Mars surface) trap
      weak ships.
- [ ] **Season**: synodic comets only in their season; the Venus flyby only in blue; no open space in red if avoidable.
- [ ] **Refuel there**: hydration lets an ISRU card refuel (1 + Hydration - ISRU FTs); a Factory refuels 7.

## 2. The kit (ship) - checklist before boosting
- [ ] **Thruster with net thrust 9+** after weight class (Scout 0, Transport -1, Tug -2) and supports. Example that won:
      Kuck Mosquito + D-T Gun Fusion + Brayton Turbine (+ radiator): mass ~4, net ~10-11, 2 fuel per Burn.
- [ ] **Every support present with the right subtype**: generators are pulsed or electric, reactors stationary / burst /
      exotic - a refinery needing an electric generator does not work with a pulsed one (cost one player 5 Turns).
- [ ] **Therms**: each support icon needs one Therm from a radiator. Prospecting and refuelling need the ISRU card
      **Operational**, so its Therms must be there outside movement (afterburn gives a Therm only during the move).
      Industrialization ignores radiators.
- [ ] **Robonaut + refinery** for industrializing (their chains Operational); both are decommissioned **to your
      Hand** when you industrialize - boost them again for the next Factory (that is what makes the kit reusable).
      While they wait in Hand in **yellow season**, a Budget Cuts event takes one card of your choice from every Hand:
      keep a card you can spare next to them (hf4a-turn section 3.3).
- [ ] **Colonists**: an **Industrialist** industrializes as a free action (no Operation); a **Miner** adds a refuel;
      a **Prospector** prospects or promotes for free. Bring one if you can.
- [ ] **A free cube** for the Factory (7 cubes shared with delegates and the Sunspot Cube): know which delegate you
      would discard.
- [ ] **Fuel there and back**, or a refuel source on the way (load **hf4a-planner**).
Check the kit with `movement.thrustOptions` / `movement.plan` (queries) **before** you pay for the boost.

## 3. The trip
1. Boost the kit (to LEO or your Home Bernal; double cost to Home). ET production at your existing Factory is an
   alternative for Black-Side cards of that type (no boost cost).
2. Fly with the planned route (hf4a-planner, hf4a-movement); land with net > Size.
3. **Prospect** (Operation; Prospector: free). Raygun also reaches Adjacent Sites.
4. **Industrialize** next Turn (Operation) or at once with an Industrialist (free) - a Factory cube on your Claim.
5. **Colony**: decommission a Human there (free action): the **Crew returns to your Bank for free**, a Human Colonist
   goes to the queue and you exomigrate a new one (+ a delegate, Representation). +1 dome VP (+ Site bonus).
   **A Crew carrying a glory chit must not colonize**: decommissioning a Human with a glory chit is a Tragedy - the
   chit lands in your Glory space on its **low side** and there is no ticker tape parade (the high side needs the
   Human back at your Bank). Fly the chit home first, or colonize with a Human that carries none.
6. **Refuel** at your new Factory (7 FTs; Miners add) and move on - or decommission the kit to your Hand and re-boost it
   from home. Never leave a ship where it cannot leave. A factory refuel into `targetKey` null / `"new"` creates an
   **Outpost**: at most two Outposts at the end of your Turn, so free a stack key first (hf4a-movement section 6).

## 4. Choosing between targets
Compare VP per Turn: (stock VP + Claim 1 + Factory cube 1 + dome 1 + Colony bonus) / (Turns of the round trip).
In the first half of the game, first compare what each Factory **enables** (which of your cards it upgrades by ET
production, what it refuels); VP per Turn decides between targets that serve the plan equally well.
Prefer a chain of targets on one route (Ceres zone, Jupiter moons) served by a refuel base. Size 6+ unique-type Sites
first; Size 3-5 only with re-rolls (buggy, Nanites, Blink Telescope) or a cheap second chance.

## 5. Freedom To Roam
While the individuality Law is in force, rivals use **your** Factories (refuel, ET production, factory-assist) for
free, and you theirs. A Factory owner may want that Law off (hf4a-politics).
