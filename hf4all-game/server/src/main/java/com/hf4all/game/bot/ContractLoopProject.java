package com.hf4all.game.bot;

import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The contract loop (WNIOSKI 4): fulfil -> Fundraise + auction of a routed contract -> boost the card -> assemble the Crew's
 * Rocket at the Bank -> fly the planned legs, announcing each destination step -> return -> fulfil. A contract is bid on
 * only with a route from the {@link ContractEvaluator}; every leg is re-validated against the Rocket's position and
 * re-planned when it diverged.
 */
final class ContractLoopProject implements Project {

    private ContractEvaluator.Eval plan;
    /** Position in {@code plan.legs}: which RoutePlan and which moving leg of it comes next. */
    private int planIdx, legIdx;
    /** The year the current route of the plan ({@code planIdx}) was first tried: its legs' Turns count from it (a waiting route flies its leg in its own Turn, {@link RoutePlan#legNow}); -1 = not yet. */
    private int segYear = -1;
    private String wantedDeck;
    private String wantedTurnKey;
    private int electTries;

    @Override public String id() { return "contract-loop"; }

    /* ---------------------------------------------------------------- utility */

    @Override public DecisionLog.Candidate evaluate(Bot.Ctx ctx) {
        Features f = ctx.f;
        GameState g = ctx.g();
        if (g.contracts == null) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "no Module 4");
        if (StateOps.crewLocation(g, g.players.get(ctx.pi)) == null) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "no Crew");
        if (f.contract != null) {
            if (f.contract.defaulted()) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "default contract: only late fees");
            double u = plan != null && plan.ok() && plan.id().equals(f.contract.id()) ? plan.utility() : ctx.params.weights.vp * f.contract.vp();
            return new DecisionLog.Candidate(id(), u + 1.0, "deliver " + f.contract.name() + " (deadline " + f.contract.deadline() + ")");
        }
        Features.Ship rocket = f.ship("rocket");
        if (rocket != null && rocket.hasCrew() && !rocket.atBank()) return new DecisionLog.Candidate(id(), 5.0, "bring the Crew home from " + rocket.node());
        if (g.anarchy || g.war != null) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "no auctions in Anarchy / War");
        if (f.yearsLeft < 4) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "too late");
        ContractEvaluator.Eval best = bestOffer(ctx, true);
        if (best == null) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "no routable contract on offer");
        return new DecisionLog.Candidate(id(), best.utility(), "auction " + best.summary());
    }

    /** The best routed top card of the decks allowed now (or, with {@code anyLaw}, of every deck); every verdict goes to the log. */
    private ContractEvaluator.Eval bestOffer(Bot.Ctx ctx, boolean anyLaw) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        ContractEvaluator.Eval best = null;
        List<DecisionLog.Candidate> verdicts = new ArrayList<>();
        List<String> decks = new ArrayList<>(Contracts.PAIRS);
        if (Boolean.TRUE.equals(g.contracts.exodusOpen)) decks.add(Contracts.EXODUS);
        for (String deck : decks) {
            List<String> d = g.contracts.decks.get(deck);
            if (d == null || d.isEmpty()) continue;
            String block = Contracts.deckBlock(g, p, deck);
            if (block != null && !(anyLaw && opensWithTally(g, p, deck))) continue;
            String top = d.get(0);
            String side = Contracts.deckSide(g, deck, top);
            if (Contracts.bidBlock(g, p, top, side) != null) continue;
            ContractEvaluator.Eval e = ctx.evaluator.evaluate(g, ctx.pi, top, side, Contracts.startBid(g), extraTurns(ctx), reserved(ctx));
            verdicts.add(new DecisionLog.Candidate(deck, e.ok() ? e.utility() : Double.NEGATIVE_INFINITY, e.summary() + (block != null ? " [deck closed: " + block + "]" : "")));
            if (e.ok() && (best == null || e.utility() > best.utility())) best = e;
        }
        String key = g.year + ":" + g.turnNo + ":" + anyLaw;
        if (!key.equals(lastVerdictKey)) { lastVerdictKey = key; ctx.log.choice(g, ctx.pi, "contract decks", verdicts, best == null ? "none" : Contracts.deckOf(best.id())); }
        return best;
    }

    private String lastVerdictKey;

    /** Could a Fundraise's vote tally open this deck: an Ideology of the deck would be tied for the most delegates and we choose? */
    private static boolean opensWithTally(GameState g, Player p, String deck) {
        if (g.assembly == null) return false;
        List<String> top = Politics.leaders(g, false);
        if (Politics.votes(g, top.get(0), false) == 0) return false;
        for (String id : Contracts.ideologies(deck)) if (top.contains(id)) return true;
        return false;
    }

    private static int extraTurns(Bot.Ctx ctx) { return ctx.homeBernalTurns(); }

    private static int reserved(Bot.Ctx ctx) { return ctx.homeBernalAquas(); }

    /* ---------------------------------------------------------------- the steps */

    @Override public Step step(Bot.Ctx ctx) {
        GameState g = ctx.g();
        Features f = ctx.f;
        if (g.contracts == null || StateOps.crewLocation(g, g.players.get(ctx.pi)) == null) return Step.NOTHING;
        if (f.contract != null && !f.contract.defaulted()) {
            if (!f.contract.id().equals(plan == null ? null : plan.id())) { plan = null; planIdx = 0; legIdx = 0; segYear = -1; }
            if ("hand".equals(f.contract.where())) return boost(ctx);
            return deliver(ctx);
        }
        Features.Ship rocket = f.ship("rocket");
        if (rocket != null && rocket.hasCrew() && !rocket.atBank()) return returnHome(ctx, rocket);
        if (f.contract != null) return Step.NOTHING; // a default contract: only its late fees
        return acquire(ctx);
    }

    /** No contract: the Crew's Rocket flies back to the Bank with the fuel it has (planned afresh each Turn until it is home). */
    private Step returnHome(Bot.Ctx ctx, Features.Ship rocket) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        if (rocket.movedThisTurn() || rocket.engines().isEmpty()) return Step.NOTHING;
        Engines.Handle eng = rocket.engines().get(0);
        for (Engines.Handle h : rocket.engines()) if (h.net() > eng.net()) eng = h;
        if (rocket.fuelSteps() <= 0) { ctx.log.note(g, ctx.pi, id() + ": the Rocket is stranded at " + rocket.node() + " without fuel"); return Step.NOTHING; }
        Routes rt = ctx.evaluator.routes(new RoutePlanner.Query(rocket.node(), List.of(eng.spec()), rocket.dryMass(), rocket.fuelSteps(), g.cyclePos));
        RoutePlan back = null;
        for (String node : List.of(f(ctx).bankNode, com.hf4all.game.data.GameData.get().map.leo)) {
            RoutePlan r = rt.best(node);
            if (r != null && (back == null || Routes.SAFEST_FASTEST.compare(r, back) < 0)) back = r;
        }
        if (back == null) { ctx.log.note(g, ctx.pi, id() + ": no way home from " + rocket.node() + " with " + rocket.fuelSteps() + " fuel steps"); return Step.NOTHING; }
        RoutePlan.Leg leg = back.legNow();
        if (leg == null) { // the way home waits first (a season gate ahead): its first leg is flown in its own Turn (RoutePlan.legNow)
            if (!back.movingLegs().isEmpty()) ctx.log.note(g, ctx.pi, id() + ": the way home flies from Turn " + back.firstMoveTurn() + ": waiting");
            return Step.NOTHING;
        }
        if (leg.hazards() * f(ctx).finaoCost > com.hf4all.game.engine.Actions.finaoPurse(g, p)) { ctx.log.note(g, ctx.pi, id() + ": FINAO for the way home unaffordable"); return Step.NOTHING; }
        Flight.Outcome out = Flight.fly(ctx, "rocket", leg, eng.uid());
        ctx.log.note(ctx.g(), ctx.pi, id() + ": homeward flight " + out + " (" + leg.from() + " -> " + leg.to() + ")");
        return out == Flight.Outcome.NOT_STARTED ? Step.NOTHING : Step.ACTED;
    }

    /* ---- acquire: Fundraise, then the auction of the best routed deck */

    private Step acquire(Bot.Ctx ctx) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        String key = g.year + ":" + g.turnNo;
        if (!f(ctx).timepieceFree) return Step.NOTHING;
        if (g.anarchy || g.war != null) return Step.NOTHING;
        if ("fundraise".equals(g.turn.op)) {
            if (Boolean.TRUE.equals(g.turn.contractDone)) return Step.NOTHING;
            if (Contracts.stepBlock(g, p) != null) return Step.NOTHING;
            ContractEvaluator.Eval best = bestOffer(ctx, false);
            if (best == null && g.turn.contractDeck == null) {
                // Proposal Review (4B3d): the top card of one open deck goes to the bottom, once; the next one may be routable.
                for (String deck : Contracts.PAIRS) {
                    if (Contracts.deckBlock(g, p, deck) != null || g.contracts.decks.get(deck).size() < 2) continue;
                    if (ctx.exec(Cmd.of("contracts.discardTop", deck).labeled("Proposal Review: the top card is not routable"))) { ctx.refresh(); best = bestOffer(ctx, false); break; }
                }
            }
            if (best == null) {
                ctx.log.note(g, ctx.pi, id() + ": no routable contract in the decks open now");
                return Step.NOTHING; // the Turn ends without an auction (contractDone stays open, which is allowed)
            }
            String deck = Contracts.deckOf(best.id());
            boolean ok = ctx.exec(Cmd.of("contracts.startAuction", deck).labeled("contract auction: " + best.summary()).withEvidence(best));
            if (ok) { plan = best; planIdx = 0; legIdx = 0; segYear = -1; }
            return ok ? Step.WAITING : Step.NOTHING;
        }
        if (!ctx.opFree()) return Step.NOTHING;
        ContractEvaluator.Eval best = bestOffer(ctx, true);
        if (best == null) return Step.NOTHING;
        String deck = Contracts.deckOf(best.id());
        wantedDeck = deck;
        wantedTurnKey = key;
        // Elect a delegate only when the deck's Ideology cannot win the tally otherwise and cubes are plenty (WNIOSKI 8).
        String elect = null;
        if (Contracts.deckBlock(g, p, deck) != null && !opensWithTally(g, p, deck) && g.assembly != null) {
            String own = Politics.factionIdeology(p);
            if (Contracts.ideologies(deck).contains(own) && Politics.cubesFree(g, ctx.pi) >= ctx.params.politics.minFreeCubesForDelegate && electTries < 2) { elect = own; electTries++; }
            else return Step.NOTHING;
        }
        boolean ok = ctx.exec(Cmd.of("ops.fundraise", elect).labeled("Fundraise" + (elect != null ? " + delegate into " + elect : "") + " for the contract auction (" + best.name() + ")"));
        if (!ok) return Step.NOTHING;
        if (ctx.interrupted()) return Step.WAITING; // a vote tally: resolved out of turn, then the auction starts
        ctx.refresh();
        return acquire(ctx) == Step.WAITING ? Step.WAITING : Step.ACTED;
    }

    /* ---- boost the won card to the Bank */

    private Step boost(Bot.Ctx ctx) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        Features f = ctx.f;
        int hi = p.hand.indexOf(f.contract.id());
        if (hi < 0) return Step.NOTHING;
        if (!ctx.opFree()) return Step.NOTHING;
        boolean toHome = f.hasHome && ctx.params.contract.boostToHome;
        Integer mass = Contracts.side(f.contract.id(), f.contract.side()).mass;
        int cost = (mass == null ? 0 : mass) * (toHome ? BernalStack.HOME_BOOST_FACTOR : 1);
        int reserved = reserved(ctx);
        if (p.aquas - reserved < cost + ctx.params.economy.reserveAquas) {
            ctx.needAquas = Math.max(ctx.needAquas, cost + ctx.params.economy.reserveAquas + reserved - p.aquas);
            ctx.log.note(g, ctx.pi, id() + ": boosting " + f.contract.name() + " costs " + cost + ", we have " + p.aquas + " (reserved " + reserved + ")");
            return Step.NOTHING;
        }
        boolean ok = ctx.exec(Cmd.of("ops.boost", List.of(Map.of("handIdx", hi)), null, toHome).labeled("boost the contract " + f.contract.name() + (toHome ? " to the Home Bernal" : " to LEO")));
        if (!ok) return Step.NOTHING;
        ctx.refresh();
        Step s = deliver(ctx);
        return s == Step.NOTHING ? Step.ACTED : s;
    }

    /* ---- deliver: assemble the Rocket, fly the legs, announce */

    private Step deliver(Bot.Ctx ctx) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        Features f = ctx.f;
        if (f.contract == null || "hand".equals(f.contract.where())) return Step.NOTHING;
        StateOps.CrewLoc crew = StateOps.crewLocation(g, p);
        StateOps.CrewLoc card = Contracts.locate(p, f.contract.id());
        if (crew == null || card == null) return Step.NOTHING;
        if (!("rocket".equals(crew.key()) && "rocket".equals(card.key()))) {
            Step a = assemble(ctx, crew, card);
            if (a == Step.NOTHING) return Step.NOTHING;
            ctx.refresh();
            g = ctx.g();
            p = g.players.get(ctx.pi);
            f = ctx.f;
        }
        Stack r = p.stacks.rocket;
        if (r == null || StateOps.hasMoved(g, "rocket")) return Step.NOTHING;
        if (StateOps.atBank(p, r.node) && Boolean.TRUE.equals(p.contract.reached)) return Step.NOTHING; // the Bot fulfils it as a free action
        // The plan must start where the Rocket stands; otherwise plan afresh from here.
        RoutePlan.Leg leg = nextLeg(r.node);
        if (leg == null) {
            int yearsLeft = Math.max(1, f.contract.deadline() - g.year + 1);
            ContractEvaluator.Eval e = ctx.evaluator.evaluate(g, ctx.pi, f.contract.id(), f.contract.side(), Math.max(yearsLeft, 99), 0, reserved(ctx));
            ctx.log.choice(g, ctx.pi, "contract route", List.of(new DecisionLog.Candidate(e.name(), e.utility(), e.summary() + (e.ok() ? " " + e.legs() : ""))), e.name());
            if (!e.ok()) { ctx.log.note(g, ctx.pi, id() + ": no route for the held contract from " + r.node + ": " + e.why()); return Step.NOTHING; }
            plan = e;
            planIdx = 0;
            legIdx = 0;
            segYear = -1;
            leg = nextLeg(r.node);
            if (leg == null) return Step.NOTHING;
        }
        // A leg planned for a later Turn of its route (the route waits first, e.g. for the Venus flyby in season blue, H8c) is flown in that Turn.
        if (segYear < 0) segYear = g.year;
        if (g.year - segYear + 1 < leg.turn()) {
            ctx.log.note(g, ctx.pi, id() + ": the leg " + leg.from() + " -> " + leg.to() + " flies in Turn " + leg.turn() + " of its route: waiting");
            return Step.NOTHING;
        }
        // Fuel for the whole plan, loaded at the Bank only.
        if (plan.fuelTanks() > 0 && StateOps.atBank(p, r.node) && FuelTrack.fuelSteps(r.fuel) < plan.fuelSteps()) {
            int wetMass = r.fuel == null ? Math.max(1, StateOps.cargoMass(p, "rocket")) : FuelTrack.stepToPos(r.fuel.wet).mass();
            int tanks = Math.min(plan.fuelTanks(), Math.max(0, Math.min(p.aquas - ctx.params.economy.reserveAquas, FuelTrack.MAX_MASS - wetMass)));
            if (tanks <= 0) { ctx.needAquas = Math.max(ctx.needAquas, plan.fuelTanks()); ctx.log.note(g, ctx.pi, id() + ": cannot afford the fuel"); return Step.NOTHING; }
            if (!ctx.exec(Cmd.of("actions.loadFuel", "leo", tanks, "water", "rocket").labeled("fuel for the contract flight: " + tanks + " tanks"))) return Step.NOTHING;
        }
        // FINAO for this leg's Hazards must be in the purse.
        int finaoNeeded = leg.hazards() * f.finaoCost;
        if (finaoNeeded > com.hf4all.game.engine.Actions.finaoPurse(g, p)) { ctx.needAquas = Math.max(ctx.needAquas, finaoNeeded); ctx.log.note(g, ctx.pi, id() + ": FINAO for the leg unaffordable"); return Step.NOTHING; }
        Flight.Outcome out = Flight.fly(ctx, "rocket", leg, plan.engineUid());
        ctx.log.note(ctx.g(), ctx.pi, id() + ": flight " + out + " (" + leg.from() + " -> " + leg.to() + ")");
        if (out == Flight.Outcome.LOST) { plan = null; return Step.ACTED; }
        if (out == Flight.Outcome.NOT_STARTED) return Step.NOTHING;
        if (out == Flight.Outcome.FLOWN) advance();
        else plan = null; // diverged: plan again next Turn from where we are
        return Step.ACTED;
    }

    /** The Crew and the card into one Rocket at the Bank (both must stand on the same Space). */
    private Step assemble(Bot.Ctx ctx, StateOps.CrewLoc crew, StateOps.CrewLoc card) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        if (!crew.node().equals(card.node())) { ctx.log.note(g, ctx.pi, id() + ": the Crew (" + crew.node() + ") and the contract (" + card.node() + ") are apart"); return Step.NOTHING; }
        if (p.stacks.rocket != null && !p.stacks.rocket.node.equals(crew.node())) { ctx.log.note(g, ctx.pi, id() + ": the Rocket is elsewhere (" + p.stacks.rocket.node + ")"); return Step.NOTHING; }
        boolean did = false;
        for (String from : List.of(crew.key(), card.key())) {
            if (from.equals("rocket")) continue;
            Player np = ctx.g().players.get(ctx.pi);
            Stack s = np.stacks.get(from);
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if ((c.crew != null && c.crew.equals(np.crew)) || (Contracts.isContractCard(c) && c.id.equals(np.contract.id))) idxs.add(i);
            }
            if (idxs.isEmpty()) continue;
            if (ctx.exec(Cmd.of("actions.transfer", from, "rocket", idxs, 0, 0).labeled("assemble the Rocket: " + from + " -> rocket"))) did = true;
            if (from.equals(card.key())) break; // one transfer moves both when they share the stack
        }
        return did ? Step.ACTED : Step.NOTHING;
    }

    private RoutePlan.Leg nextLeg(String node) {
        if (plan == null || !plan.ok()) return null;
        while (planIdx < plan.legs().size()) {
            List<RoutePlan.Leg> legs = plan.legs().get(planIdx).movingLegs();
            if (legIdx < legs.size()) {
                RoutePlan.Leg l = legs.get(legIdx);
                return l.from().equals(node) ? l : null;
            }
            planIdx++;
            legIdx = 0;
            segYear = -1;
        }
        return null;
    }

    private void advance() { legIdx++; }

    /* ---------------------------------------------------------------- what the decision tables ask */

    private static Features f(Bot.Ctx ctx) { return ctx.f; }

    @Override public String wantedIdeology(GameState g) {
        if (wantedDeck == null || !(g.year + ":" + g.turnNo).equals(wantedTurnKey)) return null;
        Player p = g.players.get(g.current);
        String own = Politics.factionIdeology(p);
        List<String> ids = Contracts.ideologies(wantedDeck);
        return ids.contains(own) ? own : ids.isEmpty() ? null : ids.get(0);
    }
}
