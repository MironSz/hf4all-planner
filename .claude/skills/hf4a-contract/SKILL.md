---
name: hf4a-contract
description: Module 4 contracts in High Frontier 4 All played through the hf4all-game API - deciding whether to open or bid in a contract auction, using a contract advance as a loan, boosting and fulfilling contract steps, paying late fees, avoiding and handling a default. Load before any contract auction (yours or an opponent's), before a late-fee decision, and when planning a contract's route.
---

# Contracts - take only what you can deliver

Contracts were the single most expensive mistake in the first AI games: 4 of 6 players took a contract "for the
cash", could not deliver, and lost 10-30 years of contract play plus up to 40 Aquas and the -3 default chit. The
winner of game 2 scored 40 VP from 14 contracts by doing the opposite: every contract was routed before the bid.

## 1. What a contract is worth
- **VP**: 2-4 on the blue side (gold side more, after isotope monetization). Small per contract - its real value is
  the **cash advance** (7-20 Aquas), the **fulfilled ability** (Insight, Bailout, Connections, Secured, Shielded,
  Transport, Hazard/Aerobrake Ignore, Push, card-specific ones) and the **cybernetics icons** (Module 4 implants).
- **Cost**: boost (Aquas = Mass; **double** to your Home Bernal unless your Home is Lofstrom Loop / GEO Elevator),
  fuel, FINAO (4 Aquas, or 1 Isotope after monetization; a tophat contract gives one free Hazard per Turn), Turns.
- A contract occupies your **one timepiece**: while you hold it you cannot bid on another.

## 2. Before opening or bidding - mandatory checklist
1. **Destination, exactly.** Read the card's destination (cards digest / `view.contracts`). Known traps:
   - "Mars Site" = only the 3 Sites on the planet (Arsia Mons 341, Hellas 342, North Pole 340) - **not Phobos/Deimos**.
   - "Unexplored" = no Claim and no Busted disk; robots landing do not "explore" a Site (one landing can serve several
     contracts).
   - "Enter X" = the stack must have entered X **this Turn** (fly through, announce in the same Turn).
   - "& return" = bring the card back to your Bank (Home Bernal) or LEO afterwards.
   - "then" = ordered steps, each announced with `contracts.fulfill` when reached.
   - Synodic / season-limited targets only in their season. When unsure, ask the server: `view.contracts.fulfill`
     shows whether a stack has reached the current step.
2. **Route.** Plan it with the planner (load **hf4a-planner**) for the ship you have or will certainly have, from
   where the contract will start (LEO or your Bank after the boost). Note Turns, fuel, hazards, season windows.
3. **Deadline.** Your bid in years = deadline. Years needed = boost Turn + flight Turns + waiting for season windows
   + 1-2 Turns of slack. **Bid no lower than that.** The opener starts at 10 (or the years left).
4. **Money.** Advance vs (boost + fuel + FINAO). Most cheap blue contracts are roughly cash-neutral; the VP and
   ability are the profit.
5. **Decide**: take it if steps 1-4 hold, or it is a deliberate loan (section 3). Otherwise pass - and use
   Proposal Review (discard the top card once) to look for a better one.

## 3. The advance as a loan - only with a concrete plan
Taking a contract you do not intend to fulfil, just for the advance, makes sense **only if you already have a
concrete plan for that money which you will complete (and which pays back) before you must start returning it**.

The repayment schedule you are signing:
- The advance is free until the **deadline** (at most ~10 years). After it, at the start of each of your Turns you
  must pay up to the **late fee** (3-7 Aquas) onto the card. Paying less than the full fee **defaults** the contract.
- Payments stop when the contract is fulfilled (the payments are lost) or when they reach the debt: the **advance**
  if the card was ever boosted, **2x the advance if never boosted**. Then the card is discarded and you take the
  **default chit (-3 VP, -6 gold)**. A default also bars you from manned contracts while you hold the chit.
- **Your timepiece stays locked until the debt is fully paid** - no new contracts for that whole time.
- Unpaid at game end: -1 VP per Aqua still owed (2x rule as above).

So the loan is worth it only when: (a) the plan for the money is concrete (which boost / kit / anchoring, in which
Turn), (b) it will pay back (income, a Factory, the Home Bernal) **before the deadline**, and (c) you have budgeted
the repayment: boost the card (halves the debt) or plan the late fees, and accept the -3 chit and the locked
timepiece. Counter-example (game 2): a 20-Aqua advance in year 1 "as a loan", never boosted, no plan -> 40 Aquas
repaid over 30 years, no contracts until year 43, last place.

## 4. In the auction (load also hf4a-turn section 2.2)
- Contract auction = lowest years wins; you may bid **equal or lower**; the **initiator wins ties** (Marketeer always).
  If someone else wins, the initiator keeps 1 Aqua of the advance (finder's fee).
- As initiator your opening bid is the starting bid (10 years, or the years left) - placed automatically. When the bid
  comes back to you, hold or lower only down to your safe deadline from step 3; let others under-bid you only if they
  would then be likely to default.
- Do not under-bid an opponent below your own safe deadline just to win.
- **A rival's contract auction is a free contract for you**: winning it costs no Operation (it is their Fundraise), so it
  saves you a Turn. But it is still your promise - bid only on a contract you can **fulfil**: run the section 2
  checklist (destination, route, deadline, money) before your first bid, and never go below your safe deadline. You
  also need a free timepiece.
- No auctions during Anarchy or War. The deck must share an Ideology with a Law **in force** (a lobbied Law does not
  count; unity's UN General Assembly makes several decks available).

## 5. After winning
1. **Boost it soon** (halves any future debt; it is needed anyway). It goes to LEO or your Bank.
2. **Fly** the planned route; announce each step with `contracts.fulfill [stackKey, cardIdx]` when reached
   (a free action, a Glitch Trigger).
3. **Fulfil before Fundraise** in the same Turn: fulfilling frees the timepiece, so the Fundraise can auction the
   next contract immediately (the "contract loop": fulfil -> Fundraise + auction -> boost -> fly -> fulfil).
4. A manned contract (Human icon) is Human: decommissioning it defaults it; voluntary decommission is a Felony.
5. One-way delivery is enough for most blue contracts; a kit stranded at the destination can be **decommissioned to
   your Hand** and boosted again for the next contract.

## 6. When it goes late (`contractLate` decision)
- Still deliverable in a few Turns? Pay the **full** late fee each Turn and deliver (fulfilment ends the payments,
  no default chit).
- Not deliverable? Decide early: repay the debt at your pace (each Aqua repaid is +1 VP at the end, and the full
  repayment frees the timepiece) - but expect the -3 chit.
- Mishap Insurance (centrist Law) pays the first late fee if in force when the timepiece flips.

## 7. Choosing among offered contracts
Prefer: destinations on routes you fly anyway (your next Factory expedition), Sites 1-2 Turns from your base,
abilities that change your game (Insight, Transport, Hazard Ignore on your routes, Push), icons you need for
implants. Avoid: Mercury and deep gravity wells without a strong lander, synodic targets with a short window,
manned contracts if a flare/belt can kill the card.
