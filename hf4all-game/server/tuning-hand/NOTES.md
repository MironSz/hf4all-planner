# Hand-tuning log (user 2026-12-21): 7-game batches, fresh random seeds, one hypothesis per batch

| batch | params | change vs base | J | TW seats | GW | DirtLab | VP | Fact | dup seats | 1st Fact Y | notes |
|---|---|---|---|---|---|---|---|---|---|---|---|
| b01 | p00 | base = 16 h run best (J 143.44 there) | 123.8 | 5/21 | 3 | 5/7 | 43.3 | 2.6 | 7/21 | 30.3 | C C C twice; 2 Factory seats common; Futures: no star |
| b02 | p01 | factoryNetwork.duplicateTypePenalty 2.14 -> 8 | -90.3 (one crash) | 2/21 | 5 | 4/7 | 42.9 | 2.4 | 7/21 | 31.0 | no effect on duplicates: they come from a kit's fallback to a big sure C Site (Arsia Mons, 480) after failed prospects on small new-type Sites, not from the plan (an owned type scores 0). Seed 28649 Y75 crash "No stack null" -> fixed cc9c15ca |
| b03 | p02 | aquas.priority 0.149 -> 0.45 | 135.7 | 8 (5 Op)/21 | GW Op 11 | promoted 6 | 44.9 | 2.8 | 6/21 | 30.5 | early metrics unchanged (Fundraise 1.9/seat Y1-30, Home Y15.6): J up is seed noise. Replay b03 s11632 Y1-21: the opening is money-bound (a Bernal 12 Turns at LEO short of a radiator's boost); no truly idle Turns (research is not an Op event - the turnsWithoutOp stat overcounts) |
| b04 | p03 | promotions.priority 0.217 -> 0.65 (base p00) | 138.4 | 8 (7 Op)/21 | GW Op 16 | promoted 7 | 44.8 | 2.5 | 4/21 | - | best so far, new base. GW without TW (9 seats): TwWhy probe - the Module 4 bar never blocks; nearly all lack a Factory on a Site of the GW's dome (M/D/S) while later Factories go to C duplicates or other types |
| b05 | p04 | p03 + planGwDome 2.77 -> 20, planGwDomeOp 14 -> 30 | -39.3 (2 refusals) | 5/21 | GW Op 14 | promoted 1 | 42.2 | 2.8 | 6/21 | - | worse, reverted: still no Factory of the GW's dome, and the Dirtside path collapsed (promoted 7 -> 1). Root: the GW is Operational late (Y57-80) and only 7 Factories came after it in 18 seats; the median gap between Factories is 16 years |
| b06 | p05 | p03 + factoryNetwork.nextFactoryShare 0.8 -> 1.0 | 108.3 | 4/21 | GW Op 10 | promoted 4 | 43.2 | 2.7 | 8/21 | - | worse by goals, reverted (gap median 16 -> 14 years, Factories 2.5 -> 2.7, but GW/TW/Dirtside down, duplicates 8). b05 s38097 refusals = HomeLab stepping into a Hazard without FINAO money -> fixed fcbf2ec8 |
| b07 | p03 | p03 again on fresh seeds (with fixes cc9c15ca, fcbf2ec8) | 105.3 | 7 (5 Op)/21 | GW Op 7 | promoted 3 | 37.7 | 2.2 | 4/21 | - | same params as b04 (GW Op 16): 7-game batches are dominated by seed noise. Pooled p03 (b04+b07) GW Op 23/42 = 55% vs p00 (b01) 11/21 = 52%: no real effect |

Method change after b07: one variant = 2 batches (14 games) before a verdict - a single 7-game batch swings GW Op 7..16 on the same params.
Duplicates (b07): 4 of 5 come after Y72 (a cheap Factory late); the Y54 one (s70596 P0) is our own C Claim on Himalia priced with the full
fewTypesPenalty (price 10.6) and still the cheapest, the V plan having no ship and no V Site in reach - the rule's "big penalty, not a ban".
| b08+b09 | p06 | p03 + factoryNetwork.prospectStake 2.0 -> 6.0 | 80.1 / 49.7 (s67232: 1 refusal) | 9 (6 Op)/42 | GW Op 19/42 | promoted 8 | 35.1 / 42.5 | 2.2 / 2.5 | 14/42 | - | worse, reverted: vs pooled p03 (b04+b07: TW 15, GW Op 23, promoted 10, dup 8) every goal down and duplicates up |
| b10+b11 | p07 | p03 + gwRocket.priority 1.99 -> 4.0 | | | | | | | | | hypothesis: the GW is Operational too late (Y57-80) for a Factory of its dome type to follow; probe of s67232 refusal running first |
| b10+b11 | p07 | (result) | 92.6 / 104.2 | 14 (12 Op)/42 | GW Op 27/42 (Y 57.5 / 62.8) | promoted 5 | 41.4 / 38.8 | 2.4 / 2.0 | 7/42 | - | mixed, reverted: GW Op 23 -> 27 but TW 15 -> 14 and Dirtside promoted 10 -> 5; an earlier GW alone does not bring the dome-type Factory |
| b12+b13 | p08 | p03 + dirtside.priority 1.34 -> 2.5 | 86.0 / 119.2 | 9 (8 Op)/42 | GW Op 23/42 | promoted 8 | 38.4 / 42.1 | 2.4 / 2.5 | 6/42 | - | worse, reverted: TW 15 -> 9, promoted 10 -> 8 (more pull did not bring more promotions) |
s67232 (b09) refusal, replayed: P2 Y77 contract plan "fuel: 24 tanks" at Wet Mass 13 -> "The Wet Mass chit cannot pass 32" (then 12 tanks went through).
RocketKit.loadFuel did not cap at the Fuel Strip (ContractLoopProject does). Fix: cap tanks at MAX_MASS - wet mass (to commit after b12+b13: no compile while games run).
loadFuel cap committed fbe14fce (54 RocketKit test classes, 388 tests green).
| b14+b15 | p09 | p03 + factoryNetwork.fewTypesPenalty 10 -> 20 | | | | | | | | | hypothesis: more distinct Factory types = more chance one matches the GW's dome (the TW blocker) |
| b14+b15 | p09 | p03 + factoryNetwork.fewTypesPenalty 10 -> 20 | 111.0 / 129.7 | 14 (14 Op)/42 | GW Op 26/42 | promoted 10 | 40.8 / 41.5 | 2.4 / 2.4 | 8/42 | - | neutral (= p03: TW 15, GW Op 23, promoted 10, dup 8), reverted: the penalty is not what drives the duplicates |

GW without TW (b14+b15, TwWhy Y84): 17 seats; 10 hold M1W162 (made M, dome D) with Factories [C, M] and no D. GW makers/domes:
W156 S->M, W157 S->D, W158 V->S, W159 H->H, W160 D->D, W161 H->H, W162 M->D. Seats with W160 + a D Factory get the TW.
99795 P1: S + M Factories but W162 taken (W156 S->M would have been GW+TW) - W156 probably not in the deck then (not replayed).
Replay 52024 P2 (Y39-Y58): GW Op Y39, type plan D from Y40, the D kit ready to boost from Y46 - but the dirtside card step (committed,
DP-01) took the Operation every Turn Y42-Y49 (bernal deck cycled: research + sell x4). Fix bfee4111 dirtside.factoryFirst (default on).
Replay with the fix: the cycle stops, but the kit still waits - the only open D Site is far (Oberon), the Rocket flies GW isotope runs to
Lutetia; kit boosted Y55, "waits for a ship" to Y62. D Sites in reach are scarce: W162 -> TW is structurally hard.
| b16+b17 | p03 | code: dirtside.factoryFirst (bfee4111) | 124.6 / 118.8 | 16 (16 Op)/42 | GW Op 30/42 | promoted 6 | 41.6 / 42.6 | 2.7 / 2.6 | 10/42 | 0 | GW Op +7, TW +1, promoted -4 vs p03 (23/15/10): kept (a bug fix; promoted within noise - b17 alone 1/21) |
Replay 52024 P2 with bfee4111 to Y70: the stage-2 check let the dirtside card cycle resume once the kit was boosted (stage 3, "waits for a
ship"), a 1-Turn dirtside plan committed every Turn Y56-Y61, the Rocket idle at 341. Fix: stage >= 2. Replayed: no dirtside steps, the
factory project commits Y60, the kit flies to Polana (D Size 2, Busted Y64), Elst-Pizarro (Size 1), Wilson-Harrington - D Sites are small.
| b18+b19 | p03 | code: factoryFirst stage >= 2 (5a3b5e8c, reverted 1613f9e7) | 112.8 / -43.8 | 12 (12 Op)/42 | GW Op 22/42 | promoted 3 | 43.5 / 39.7 | 2.7 / 2.3 | 9/42 | 0 ref, 1 hard (s92813) | worse than b16+b17 (30/16/6) and p03 (23/15/10): promoted falls with every factoryFirst widening - reverted to stage 2 |
s92813 (b18) hard hit, replayed: Y40 P0 kit flight to Hellas, glitches at flybys 528/105 decommissioned 3 of 4 kit cards; the
fuel-for-return invariant stopped the leg at 334 before the lander burn 339 (0 fuel left) - the guard worked; not fixed (1 in 14 games).
| b20+b21 | p03 | code: factoryFirst stage 2 again (re-test of b16+b17 on new seeds) | 48.9 / 116.2 | 14 (14 Op)/42 | GW Op 26/42 | promoted 9 | 39.3 / 41.1 | 2.2 / 2.6 | 10/42 | 1 ref (s28605) | factoryFirst stage 2 over 84 seats (b16,b17,b20,b21): GW Op 56, TW 30, promoted 15, dup 20 vs p03 x2 46/30/20/16 - kept (GW +10, TW =) |
| b22+b23 | p10 | p03 + projects.commit.typeSlackGwDome 6 -> 10 | 130.7 / 77.6 | 13 (9 Op)/42 | GW Op 25/42 | promoted 6 | 43.0 / 42.1 | 2.6 / 2.7 | 13/42 | 0 | worse than factoryFirst base (per 42: 28/15/7.5, dup 10) - rejected | hypothesis: s92813 P0 Y40 "Okyrhoe (D) E 9.3 vs Hellas (C) E 2.0: too far (our GW dome, slack 6)" - the TW Factory loses to a nearer one |
s28605 (b20) refusal, replayed: P1 Rocket at the Bank Y56-Y71 with 12 cards (GW M1W162 + D kit + 8), Dry Mass 24 > 23 (F2a); every
"fly the factory kit" refused; the goal kept "stage 3: fly the kit to Titan". RocketKit.shipAt never checked F2a, so kitShips found a ship
on the full load and the lean ship (change 273: unload extras at the Bank) never ran. Fix: shipAt drops engines over Dry Mass 23 (to
commit after b22+b23 - no compile while games run).
The shipAt check alone changed nothing: the kit ship's Dry Mass is priced with the cards' light sides (afterFirstUse); the engine checks F2a
at the activation on the heavy ones. Fix in RocketKit.enginesOn (commit above). Replay s28605: lean kit flies Y56, D Factory Lysithea Y58,
a second D Factory Y65 (was: grounded to Y71).
| b24+b25 | p03 | code: factoryFirst stage 2 + F2a at the activation | 94.4 / 25.2 | 10 (8 Op)/42 | GW Op 22/42 | promoted 5 | 39.7 / 37.0 | 2.6 / 2.1 | 14/42 | 1 ref (s49002) | below the factoryFirst base (28/15/7.5); F2a kept (the engine refuses those ships anyway); b26+b27 re-test master |
s49002 (b25) refusal, replayed: P1 Y63 "assemble the Rocket" refused (Dry Mass would exceed 32), the Rocket flew "the factory kit to Titan"
with the Crew alone, then to Hertha. Two holes: enginesOn skipped the F2a check when the heavy load was past the Fuel Strip (fell back to
the light pricing); FlightLeaf.fly flew on with the Crew aboard though the assembled cards stayed at the Bank. Both fixed (commit below).
Replay with the fix: no refusal, no empty flight - but "stage 3: fly the kit" held Y63-Y70 with no ship; the lighter kit (MET Steamer
researched Y67) flew Y71. Lead: the stage-3 assessment sees a ship the flight does not (lean ship not asked?).
s64995 (b25) P1: no Home Bernal, 0 Factories, 19 Ops in 84 years. Replay Y20: Bernal unanchored at GEO a reactor short, 1 Aqua; the
Crew-ferry ask with the support in the Hand (ferryAsks, where == null) asked only the boost - no Aquas, no sale: "nothing" Y17-Y72.
Fix: Aquas (boost + 8 tanks + reserve) and a sale asked beside it. Replay: sells Y20, boosts the reactor Y21, ferries it Y26.
One-Factory seats are 2-4 per batch in every variant (b24 s72325 P1: Home Y27, first Factory Y39, kit prospects failed x3, idle Y63-Y84).

| b26+b27 | p03 | code: master 4ade854b (re-test of b24+b25) | 113.0 / 89.7 | 9 (7 Op)/42 | GW Op 16/42 | promoted 4 | 40.8 / 38.0 | 2.4 / 2.3 | 14/42 | 0 | b24-b27 (84 seats): GW Op 38, TW 19, promoted 9 vs b16,b17,b20,b21: 56/30/15 - 4ade854b hurts |
Why 4ade854b hurt: a heavy radiator (heatsink fountain too) can be rotated to light at any time (actions.radiatorToLight, G1g, free) -
the light-side readings (afterFirstUse) were real ships; the bot only never rotated before the activation. 4ade854b dropped those ships
(Rocket flights at Dry 20-23: 87 in b16-b21 vs 25 in b24-b27). Replaced: the heavy check out of RocketKit.enginesOn; Flight.fly rotates
heavy fountains to light over Dry Mass 23 before movement.start (RocketKit.fountainsToLight); FlightLeaf's assembly, short of cards, sends
the FTs of cargo to the purse and rotates the fountains, then assembles again; no flight when the assembled cards stay at the Bank.
Plus HomeBernalGoal.ferryAsks Aquas + sale (s64995). Replay s28605 Y56-Y66: kit flight priced and valid, the planner prefers the GW
(research Fluidized Bed +1.04 eta:gw) - weighing, not mechanics.
| b28+b29 | p03 | code: 4ddeefe9 (fountains to light, no empty kit flight, ferry money) | 124.1 / 109.6 | 15 (13 Op)/42 | GW Op 23/42 | promoted 8 | 44.2 / 44.6 | 2.8 / 2.7 | 14/42 | 0 | back to the factoryFirst base (28/15/7.5 per 42): the F2a block was the loss. Rocket flights at Dry 20-23: 37 (b24-b27: 37 in 4 batches). The fountain rotation never fired in 14 games (0 radiatorToLight) |
b28 s23453 P1 (0 Factories, VP 20): the kit at Lagrange #1061 on 0 fuel after four busted Size Rolls (Y26, ~9%); "write off the rocket (no Site
for the kit)" read eta:next-factory -0.964 for 17 years - NextFactory read the stranded kit as "Rocket home in 0.0", ETA 7.0 forever. Fix: the
"no Site for the kit" ETA is read after the write-off (played on a Simulator copy). Replay: written off Y27 (was Y44), the new kit out Y35 (was Y47).
Open (b29 s89880 P2, 1 Factory): Y35-Y59 the Crew ferried contract cards (M4N229, M4N231); the kit out Y64, on Kollaa (#362, hydration 1)
from Y67 with fuel 1: "the kit refuels on Kollaa, 1 refuels from our Claim on Eichsfeldia", yet the ISRU refuel there scores -0.002 (no
factory-network gain) and the project finds no plan in 5 Turns - fundraises to Y84. Suspect: refuelForClaim (change 240) on a 1-step Site. Not fixed.
| b30+b31 | p03 | code: 58b4de11 (no-Site ETA read after the write-off) | 103.0 / 97.8 | 12 (12 Op)/42 | GW Op 20/42 | promoted 8 | 40.2 / 40.3 | 2.5 / 2.7 | 13/42 | 0 | level with b28+b29 (23/15/8): the write-off fix is neutral in sum |
b30 s68991 P2: C C C C C (Leda, Lysithea, Elara, Himalia, then Hellas). Replay Y38-Y41: type plan H (C 0.0), but the only priced Site is our C Claim
Lysithea at 10.70 (the 10 VP fewTypesPenalty in it) - the Rocket flies on the Crew engine (9 fuel/burn; CT045/CT050 net 2-4), only the
Jovian irregulars it claimed in Y26 are in reach. Weighing, not a bug: the ship never got a real thruster.
Factories that never ET-produced: b30 s66087 P2 (1 C Factory Y24, 0 ET in 60 years), s44424 P1 (2 Factories), b31 s22044 P2 (3 Factories).
b30 s66087 P2: the Rocket on its own C Factory (#341) with 0 fuel Y24-Y29, written off Y29; the Hand's C-black CB065 held for the boosted kit.
The three no-ET seats share a slow start: first Rocket flight Y32-Y35 (median of all seats Y23-Y26), Black-Sides 0 on every flight.
Medians stable over b16-b31: Home Y14-16, first Rocket flight Y23-26, first Factory Y27-31. No code fix this round; next: weights.
| b32+b33 | p11 | p03 + gwRocket.priority 1.99 -> 4.0 + factoryNetwork.fewTypesPenalty 10 -> 20 (p07 + p09, both above p03 before) | 103.0 / 101.3 | 11 (11 Op)/42 | GW Op 29/42 (Y 71.5 / 64.6) | promoted 6 | 41.3 / 41.6 | 2.6 / 2.6 | 15/42 | 0 | GW Op up (20 -> 29) but late, TW and promoted down: no gain over p03 (28/15/7.5). The 20 VP penalty did not cut duplicates (15): they are the only Sites in reach |
| b34+b35 | p12 | p03 + goodRocket.cruisePriority/landerPriority 1.34 -> 2.5 (weak ships: Crew engine, 0 Black-Sides in the weak seats) | 114.4 / 95.3 | 14 (12 Op)/42 | GW Op 25/42 (Y 62.6 / 59.1) | promoted 3 | 42.6 / 42.4 | 2.6 / 2.4 | 15/42 | 0 | promoted down (3), ships unchanged: Rocket flights with Black-Sides 0.47 (b30+b31 0.51), on >= 9 fuel/burn 0.38 (0.38) - the priority does not buy better ships |
Same code, same p03: b28+b29 23/15/8, b30+b31 20/12/8 - a pair of batches moves +-4 GW Op by seeds alone; p11 and p12 are inside that.
After a Factory, the Rocket leaves its Site 5+ years later in 149 of 439 Factories (b28-b35), 60 of them with no refuel in between
(ET 185, boost 182, refuel 173, fundraise 183 Ops in those gaps) - part of it is the ET kit made on the spot, not idleness.
| b36+b37 | p13 | p03 + aquas.priority 0.149 -> 0.45 (p02 on p00 was promising: 11 GW Op, 8 TW, 6 promoted of 21; the opening is money-bound) | 113.7 / 101.3 | 13 (12 Op)/42 | GW Op 25/42 (Y 63.8 / 60.2) | promoted 8 | 39.3 / 43.4 | 2.5 / 2.8 | 14/42 | 0 | inside the noise of p03; opening not faster (medians Home Y15/Y18, first Rocket flight Y25/Y26, first Factory Y28/Y30) |
p11, p12, p13: none outside the +-4 seat noise of a 14-game pair. Weights stay p03; back to bugs in the weakest seats.
b37 s35884 P2 (no Home Bernal, 0 Factories, VP 6): L4 Antimatter Factory + Brayton + Project Orion + Bubble Membrane + Qu Tube at LEO a
Therm short from Y24; every Hand radiator took it over Mass 23, so "research a radiator" (a light one, change 124) Y22-Y84 - 50 years of
freeMarket. Fix: HomeBernalGoal's not-Operational branch tries swapAtBank (change 96) before asking a research or a write-off. Replay from
Y21: swap Y28, the Bernal flies Y29, anchored at GEO Y30, the factory network runs from Y31.
| b38+b39 | p03 | code: Home Bernal swap at LEO when not Operational | | | | | | | | | |
