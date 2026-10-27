---
name: hf4a-opening
description: The first ~15 years of a High Frontier 4 All game (all modules) played through the hf4all-game API - getting the Home Bernal anchored early, choosing the Bernal and its generator, the race for the Cycler, early money and the first contract, early glory. Load at the start of the game and whenever your Home Bernal is not yet anchored.
---

# Opening - Home Bernal first, build before you score

In the first AI games the players who anchored their Home Bernal in year 4-8 led for decades; those who anchored
in year 18-20 lost 10-15 Turns of income and privilege. Two of them lost years to a support card whose thrust
penalty stopped the Bernal. The opening is about **capability**, not points.

## 1. Goals for years 1-15
1. **Home Bernal anchored by ~year 6.** It unlocks your faction privilege (Module 2 privileges are locked until
   then), gives +1 Aqua at the start of each of your Turns, a Colonist, a Bank in space, about 9-10 VP and its HOME ability.
2. **Money for the first ship** (load **hf4a-economy**).
3. **A plan for the first reusable ship and the first Factory** (load **hf4a-expedition** by about year 10).
4. Early VP only when almost free (a glory chit on a trip you make anyway) or when it blocks a rival (the last
   free Home Orbit).

## 2. Getting the Bernal and its generator
- Research auction on the Bernal deck **as the initiator**: the winner also takes the top card of every support
  deck the Bernal needs (**bonus supports**), so you often get Bernal + generator for 0-3 Aquas. Rivals rarely
  bid; ties go to the initiator.
- Under Research Grants (equality Law) a research is 1 Aqua for the top card **without** bonus supports - you
  then need the generator separately.
- **The generator must not cripple the Bernal.** A Bernal is a dirt rocket 3/3 and its generator is in its engine
  chain, so a wrench (thrust modifier) on the generator applies to the Bernal: Photon Tether Rectenna -1 and
  Radioisotope Stirling -2 left two players at net thrust 0-1 for years. Before boosting, check the engine preview
  (`movement.engines` / `thrustOptions` with `craftKey` of the Bernal stack once it exists, or the card's wrench in
  the cards digest). Prefer an **electric generator with no thrust penalty and no Therm requirement**; if it needs
  Therms, budget a radiator.
- Max 2 Bernal cards per player; the second is built later at your Home Bernal for 10 Aquas.

## 3. Which Home Orbit - check before flying
Home Orbits: Cycler **91**, GEO **96**, Sun-Earth L2 **7**, Sun-Earth L1 **80**, L4 **102**, L5 **117**, SSO **953**,
Earth-Sun L3 **957**.
- **LEO (90) connects only to the Cycler (91)** - 1 Burn, no belt. Every other Home Orbit needs 2+ Burns and usually a
  Van Allen belt crossing (Belt Roll; +2 in red season).
- **One Anchored Bernal per Space.** Whoever anchors at 91 first blocks it for everyone. Check
  `view.anchorOptions` and the other players' Bernal Stacks before you fly; two players flew a Bernal to an
  occupied 91 and lost years.
- Bernal HOME abilities that shape the choice (cards digest has all): Lofstrom Loop / GEO Elevator (boost to Home
  without doubling; anchoring in a Home Orbit is an **Epic Hazard** and triggers isotope monetization - after it
  FINAO costs 1 Isotope for everyone, which nobody had in the first games); Tourism Cycler (Earth-belt skip for any
  Spacecraft - also for rivals); Climate Control at L1 80 (permanent 1st Player); L2 Collimator (Powersat);
  Pharmaceutics (Skunkworks); SSO Diplomatic (VP per delegate); Antimatter Factory; Cancer Hospital; Solar Cell.

## 4. Flying the Bernal
- Boost the Bernal + generator (+ radiator) to LEO (Aquas = total Mass, about 13-17). Load dirt/water Fuel.
- A Bernal Stack **loses its Fuel at the end of any Turn in which it did not move**: load fuel in the Turn you fly.
- If its net thrust is low, **tow it as cargo** in a real Rocket (one player moved Bernal + generator as cargo
  LEO -> 91 -> 93 -> 80 in one move), then transfer it back into its Bernal Stack and anchor next Turn.
- Anchoring is an Operation (Industrialist Colonist: free action): the supports go back to your Hand, a dome goes
  on the figure, you exomigrate a Colonist.

## 5. After anchoring - the Bank moved
- Your Aquas are now physically at the Home Bernal's Space. Loading Fuel from Aquas works only there
  (`actions.loadFuel` still uses the stack key `"leo"` as the source of the Bank's Aquas).
- Boosting to Home costs double (except Lofstrom / GEO Elevator); boosting to LEO is still possible - then the cards
  are at LEO, away from your fuel.

## 6. Money in the opening (details in hf4a-economy)
You start with 9 Aquas; Fundraise gives +1 (0 under the honor Law if you have no glory chit). Sources: research
auctions won for 0 as initiator (sell spare cards on the Free Market for 3 each), the Home Bernal's +1 per Turn,
contract advances **only for routed contracts or a loan with a concrete plan** (load **hf4a-contract**).

## 7. Early glory
The Crew can take the Earth glory chit on Luna and bring it home (+2 VP after the parade) for ~6-9 Aquas of fuel -
worth it only with the **return** planned (a Crew stranded on Luna stayed there for decades in one game).

## 8. Politics in the opening
Your faction delegate starts in your colour's Ideology. Do not spend cubes on delegates early - Factories will need
them (7 cubes shared). Use Fundraise mainly for money and to open the contract deck you want.
