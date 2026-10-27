---
name: hf4a-economy
description: Money (Aquas, Isotopes) in High Frontier 4 All played through the hf4all-game API - income sources ranked by yield per Operation, the Bank and where fuel can be loaded, selling cards, buying permissions, contract advances as loans (only with a concrete plan), and repaying debt. Load when you lack the Aquas for your next step, before selling or buying anything, and before taking a contract for its cash.
---

# Economy - money buys capability

Every player in the first AI games was cash-starved (1-3 Aquas per Turn). The best money sources were discovered late
and by accident. Spend money on capability first (ship, Home Bernal, Factories as bases) - see hf4a-turn section 5.

## 1. Income sources (approx. Aquas per Operation or per Turn)
| Source | Yield | Notes |
|---|---|---|
| **Water shuttle** from a Factory to your Bank | ~15-17 Aquas per run, ~3.5 per Turn | factory refuel 7 FTs (Miners add refuels, up to 14 with doubling abilities), carry the FTs to your Bank: FTs arriving at the Bank are Aquas. Zero-fuel routes exist (e.g. Phobos <-> Home via the Mars elevator). Works at rivals' Factories under Freedom To Roam |
| **Contract advance** | 7-20 once | cash-neutral at best when you fulfil it; a loan otherwise (section 3) |
| **Research auction as initiator, sold** | 3 per card (5 for two under Free Trade) | rivals rarely bid; you win the card + bonus supports for 0 and sell what you do not need |
| **Free Market of a Black-Side card** in a stack at your Bank | its stock price (10 / 8 / 5 / 4) | cards ET-produced at your Factory can be sold this way |
| Home Bernal profit | +1 per Turn | automatic after anchoring |
| Fundraise | +1 (honor Law: your glory chits) | weak - a "routine Fundraise" Turn is usually a wasted Turn |
| Launch Fees (NASA) | +1 per boost by anyone | |
| Isotopes at your Bank (after monetization) | 10 Aquas each | Blue/Gold exchange once per Turn |

## 2. The Bank and fuel
- Before a Home Bernal: Bank = LEO. After: the Bank is at your Home Bernal's Space - Aquas can be loaded as Fuel or
  transferred **only there** (`actions.loadFuel ["leo", n, grade, toKey]` - the Bank's source key stays `"leo"`).
- Boosting to the Home Bernal costs double (Lofstrom Loop / GEO Elevator Home: no doubling); to LEO single, but then the
  cards are at LEO, away from your Aquas.
- Every FT loaded raises the Wet Mass by one Mass - more fuel can push you into a heavier weight class (-1 net thrust).

## 3. Contract advance as a loan - only with a concrete plan
Take a contract **just for its cash** only if you already have a **concrete plan for that money** (what you will buy,
boost or build, in which Turn) **that you will complete - and that pays back - before you must start returning it**.
The advance is due from the contract's deadline (<= ~10 years): late fees of 3-7 Aquas every Turn until fulfilled or
repaid; the debt is the advance (2x if the card was never boosted); a default or a full repayment without fulfilment
gives the default chit (-3 VP) and the timepiece stays locked (no new contracts) until the debt is paid. Details and the
checklist: **hf4a-contract** section 3. A loan for "general liquidity" lost one player the game.

## 4. Buying and selling with other players (the table)
- One offer per player per round, "X for Y"; one counter-offer at most.
- Permissions are tradeable and can be worth a lot: the 1st Player's Luna prospecting permission sold for 15 Aquas and
  gave the buyer a unique S Factory (~10 VP). Factory use, belt skip (Tourism Cycler), push, elevator use too.
- Buy when the asset's VP or Aquas exceed the price within the time left; sell when it helps you more than the buyer
  (or the buyer is far behind).

## 5. Debt
Repaying a defaulted contract is +1 VP per Aqua at game end and frees the timepiece when complete. With spare cash late
in the game, repaying debt is often the best VP per Aqua.

## 6. Do not
- Hoard: one game's runner-up finished with 40 unspent Aquas. Money has no VP value (only a tie-breaker).
- Fly a fuel-hungry kit when a refuel base exists on the route.
- Sell a card you will need for your next kit (re-buying it costs an Operation and luck).
