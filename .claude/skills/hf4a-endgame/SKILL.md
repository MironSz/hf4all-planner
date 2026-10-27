---
name: hf4a-endgame
description: The last ~12 years of a High Frontier 4 All game played through the hf4all-game API - which projects still pay, converting money and capability into VP, delegates and the final Law, debts and contracts, the Rocket figure on the last Turn. Load when 12 or fewer years remain and on your last Turn.
---

# Endgame - every remaining Turn must end in VP

In the first AI games one runner-up finished with 40 unspent Aquas and ~25 idle Turns; the winner scored most of his
points in the second half. From now on the question is only: **what VP can I still finish before the end?**

## 1. Countdown
- Years left = `state.config.cycles * 12 - state.year` (an Exodus starship launch can shorten the game; check
  `state.seniority` and the starship state). Your remaining Turns = years left (+1 if your Turn this year is still ahead).
- List every project with its finish year. Drop anything that ends after the game. Capability that pays back only later
  is now worthless.

## 2. Best last-cycle VP (roughly by VP per Turn)
1. **Colonies** on your existing Factories: a free action with a Human there (+1 dome, +2 Submarine / Bernal, +1
   Astrobiology; equality Law +1 per dome). Exomigration brings the next Colonist (and a delegate).
2. **One more Factory** if a Size 6+ Site of a unique type is within reach of your kit: ~10-14 VP.
3. **Contracts** that can be fulfilled in time (+2-4 VP each, bid with real slack - an unfulfilled one costs -1 VP per
   unpaid Aqua at the end).
4. **Delegates** with spare cubes: 1 token VP each; under a final unity Law +1 per Ideology you are in; SSO Diplomatic +1 per
   delegate in your faction Ideology (promoted: per delegate).
5. **Repay debt** on a defaulted contract: +1 VP per Aqua.
6. **Glory**: bring carried glory chits home for the ticker tape parade (low side 1 -> high side 2-6).
7. **Rocket figure**: form a Rocket on your last Turn (1 token VP; Outposts are worth 0) - make sure one exists at the end.
8. **Endgame Futures** must still hold at scoring (the card Operational with a Human at the place).

## 3. The final Law
Compute each player's points under each Law (freedom +1/Factory cube, honor +1/glory, unity +1/Ideology with your
delegate, authority +1/Claim, equality +1/dome, individuality +1/token on hazardous-lander Sites). Steer the last legacy
disks and delegates (hf4a-politics) to the Law that maximises **your margin** over the leader. Politics VP are not scored
if the game ends in Anarchy or War.

## 4. Do not
- Start an expedition that cannot finish (or a contract you cannot deliver).
- Leave Aquas unspent: convert them (delegates via spare cubes cost nothing, but boosts for a Colony, debt repayment,
  a cheap contract, a purchase on the table do).
- Lose tokens to avoidable risks in the last years (a Hazard Roll without FINAO on your last ship, flares in red season).
- Forget the projection's quirk: `view.scores` counts an unboosted contract at -2x its advance until it is fulfilled.
