package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.BernalKit;
import com.hf4all.game.bot.goals.BernalKit.Bundle;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The opening (WNIOSKI 1): research a Bernal as the initiator (its generator comes as a bonus support), find the money
 * (the first contract's advance, see {@link ContractLoopProject}), boost the Bernal with the supports that make it
 * Operational, load dirt fuel, fly it to the first free Home Orbit (Cycler 91, else L1 80 ...) and anchor it in the same
 * Turn. The Crew stays home until then.
 */
final class HomeBernalProject implements Project {

    private enum Phase { RESEARCH, SUPPORTS, MONEY, BOOST, FLY, ANCHOR, DONE, ABANDONED }

    private Phase phase = Phase.RESEARCH;
    private int researchTries;
    private int stuckTurns;
    private String needDeck;
    private String target;
    private RoutePlan plan;
    private Integer engineUid;
    private int lastYearStepped = -1;

    @Override public String id() { return "home-bernal"; }

    /* ---------------------------------------------------------------- estimates for the other layers */

    /** Turns until the Home Bernal is anchored (0 when it is, or when the project is over). */
    int turnsBeforeFree(GameState g, int pi) {
        Player p = g.players.get(pi);
        if (BernalStack.hasHome(p) || phase == Phase.ABANDONED) return 0;
        if (bernalStack(p) != null) return BernalStack.isHomeOrbit(bernalStack(p).node) ? 1 : 2;
        if (handIndex(g, p, "bernal") >= 0) return 3;
        return 4;
    }

    /** Aquas the project keeps aside: the boost of the Bernal bundle while the card is in the Hand. */
    int reservedAquas(GameState g, int pi) {
        Player p = g.players.get(pi);
        if (BernalStack.hasHome(p) || phase == Phase.ABANDONED || handIndex(g, p, "bernal") < 0) return 0;
        Bundle b = bestBundle(g, pi);
        return b == null ? 0 : b.cost();
    }

    @Override public DecisionLog.Candidate evaluate(Bot.Ctx ctx) {
        Features f = ctx.f;
        GameState g = ctx.g();
        if (f.hasHome) { phase = Phase.DONE; return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "done"); }
        if (phase == Phase.ABANDONED) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "abandoned");
        if (g.year > ctx.params.homeBernal.abandonAfterYear) { phase = Phase.ABANDONED; return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "too late"); }
        if (f.yearsLeft < 6) return new DecisionLog.Candidate(id(), Double.NEGATIVE_INFINITY, "the game ends too soon");
        BotParams.Weights w = ctx.params.weights;
        int turns = turnsBeforeFree(g, ctx.pi);
        Bundle b = handIndex(g, g.players.get(ctx.pi), "bernal") >= 0 ? bestBundle(g, ctx.pi) : null;
        double cost = b != null ? b.cost() : 13;
        double u = w.vp * ctx.params.homeBernal.estimatedVp + ctx.params.homeBernal.priority - w.turn * turns - w.aqua * cost - (g.year > ctx.params.homeBernal.maxYear ? 1 : 0);
        return new DecisionLog.Candidate(id(), u, phase + (needDeck != null ? " need " + needDeck : "") + (target != null ? " -> " + target : "") + " cost~" + (int) cost);
    }

    /* ---------------------------------------------------------------- the steps */

    @Override public Step step(Bot.Ctx ctx) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        if (lastYearStepped != g.year) stuckTurns++;
        lastYearStepped = g.year;
        Stack bs = bernalStack(p);
        if (bs != null) return flyOrAnchor(ctx, keyOf(p, bs));
        int bi = handIndex(g, p, "bernal");
        if (bi >= 0) return prepareAndBoost(ctx, bi);
        if (ownsBernal(g, p)) return Step.NOTHING; // in a stack we cannot use (an Outpost?): wait
        return research(ctx, "bernal");
    }

    private Step research(Bot.Ctx ctx, String deck) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        phase = deck.equals("bernal") ? Phase.RESEARCH : Phase.SUPPORTS;
        needDeck = deck;
        if (!ctx.opFree()) return Step.NOTHING;
        if (researchTries >= ctx.params.homeBernal.maxResearchTries + 6) { phase = Phase.ABANDONED; ctx.log.note(g, ctx.pi, id() + ": too many research tries, abandoned"); return Step.NOTHING; }
        if (g.decks.get(deck) == null || g.decks.get(deck).isEmpty()) { phase = Phase.ABANDONED; ctx.log.note(g, ctx.pi, id() + ": the " + deck + " deck is empty, abandoned"); return Step.NOTHING; }
        String block = Operations.bidBlock(g, ctx.pi, deck);
        if (block != null) {
            if (!Operations.canBid(g, ctx.pi)) { // academia limit: sell the least valuable patent first
                int best = -1;
                double bestValue = Double.MAX_VALUE;
                for (int i = 0; i < p.hand.size(); i++) {
                    String id = p.hand.get(i);
                    if (Contracts.isContract(id) || Operations.freeMarketBlock(GameData.get().cards.def(id)) != null) continue;
                    double v = cardValue(g, id);
                    if (v < bestValue) { bestValue = v; best = i; }
                }
                if (best >= 0 && ctx.exec(Cmd.of("ops.sellHand", best).labeled("sell to get under the academia limit"))) return Step.ACTED;
            }
            ctx.log.note(g, ctx.pi, id() + ": cannot research " + deck + " (" + block + ")");
            return Step.NOTHING;
        }
        if (Operations.solitaire(g)) return ctx.exec(Cmd.of("ops.research", deck).labeled("research a " + deck)) ? Step.ACTED : Step.NOTHING;
        researchTries++;
        return ctx.exec(Cmd.of("ops.startAuction", deck).labeled("research auction for a " + deck + " (initiator)")) ? Step.WAITING : Step.NOTHING;
    }

    /** The Bernal in the Hand: find the cheapest support bundle that makes it fly, boost it, or research what is missing / wait for money. */
    private Step prepareAndBoost(Bot.Ctx ctx, int bernalIdx) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        Bundle b = bestBundle(g, ctx.pi);
        if (b == null) {
            for (String why : bundleFailures(g, ctx.pi)) ctx.log.note(g, ctx.pi, id() + ": bundle " + why);
            String missing = missingDeck(g, p, bernalIdx);
            if (missing == null) missing = "generator"; // Operational but too slow (a generator with a thrust penalty): another generator
            needDeck = missing;
            phase = Phase.SUPPORTS;
            if ("generator".equals(missing) && !goodGeneratorOnTop(g, p) || "reactor".equals(missing) && !goodReactorOnTop(g, p)) {
                // The top card is useless to the Bernal: take it anyway when the Hand allows (it sells for 3 later) so the deck moves on.
                if (ctx.opFree() && Contracts.patentHand(p) < 3 && Operations.bidBlock(g, ctx.pi, missing) == null && researchTries < ctx.params.homeBernal.maxResearchTries + 4) {
                    ctx.log.note(g, ctx.pi, id() + ": the top " + missing + " card " + topName(g, missing) + " would not make the Bernal fly - researched to cycle the deck (and sell)");
                    researchTries++;
                    return ctx.exec(Cmd.of("ops.startAuction", missing).labeled("research to cycle the " + missing + " deck")) ? Step.WAITING : Step.NOTHING;
                }
                ctx.log.note(g, ctx.pi, id() + ": waiting - the top " + missing + " card " + topName(g, missing) + " would not make the Bernal fly");
                return Step.NOTHING;
            }
            return research(ctx, missing);
        }
        needDeck = null;
        int fuelMoney = 2 + ctx.params.economy.reserveAquas; // two tanks of dirt fuel for the flight to the orbit, and the reserve
        if (p.aquas < b.cost() + fuelMoney) {
            phase = Phase.MONEY;
            ctx.needAquas = Math.max(ctx.needAquas, b.cost() + fuelMoney - p.aquas);
            ctx.log.note(g, ctx.pi, id() + ": the Bernal bundle costs " + b.cost() + " Aquas plus " + fuelMoney + " for fuel, we have " + p.aquas);
            return Step.NOTHING;
        }
        phase = Phase.BOOST;
        if (!ctx.opFree()) return Step.NOTHING;
        if (BernalStack.freeFigures(p).isEmpty()) { phase = Phase.ABANDONED; return Step.NOTHING; }
        String fig = BernalStack.freeFigures(p).get(0);
        List<Map<String, Integer>> items = new ArrayList<>();
        for (int i : b.handIdxs()) items.add(Map.of("handIdx", i));
        boolean ok = ctx.exec(Cmd.of("ops.boost", items, fig).labeled("boost the Bernal bundle " + b.names() + " for " + b.cost() + " Aquas"));
        if (!ok) return Step.NOTHING;
        // Fly in the same Turn when the Rocket figure can still move.
        ctx.refresh();
        Step s = flyOrAnchor(ctx, fig);
        return s == Step.NOTHING ? Step.ACTED : s;
    }

    /** The Bernal Stack on the map: fly it to the first free Home Orbit, anchor when there. */
    private Step flyOrAnchor(Bot.Ctx ctx, String key) {
        GameState g = ctx.g();
        Player p = g.players.get(ctx.pi);
        Stack s = p.stacks.get(key);
        if (s == null) return Step.NOTHING;
        if (BernalStack.isHomeOrbit(s.node)) {
            BernalStack.AnchorOpt o = BernalStack.anchorOpt(g, p, key, false);
            if (o.ok) {
                phase = Phase.ANCHOR;
                if (!ctx.opFree()) return Step.NOTHING;
                boolean ok = ctx.exec(Cmd.of("ops.anchor", key, Map.of(), false, false).labeled("anchor the Home Bernal at " + o.place));
                if (ok) { phase = Phase.DONE; stuckTurns = 0; }
                return ok ? Step.ACTED : Step.NOTHING;
            }
            ctx.log.note(g, ctx.pi, id() + ": cannot anchor at " + s.node + ": " + o.reason);
        }
        phase = Phase.FLY;
        if (StateOps.hasMoved(g, key)) return Step.NOTHING;
        Features.Ship ship = ctx.f.ship(key);
        if (ship == null) { ctx.refresh(); ship = ctx.f.ship(key); }
        if (ship == null || ship.engines().isEmpty()) {
            ctx.log.note(g, ctx.pi, id() + ": the Bernal cannot fly (" + reason(g, p, key) + ")");
            return Step.NOTHING;
        }
        Engines.Handle eng = ship.engines().get(0);
        for (Engines.Handle h : ship.engines()) if (h.net() > eng.net()) eng = h;
        if (eng.net() < ctx.params.homeBernal.minNetThrust) { ctx.log.note(g, ctx.pi, id() + ": net thrust " + eng.net() + " too low"); return Step.NOTHING; }
        // Fuel: what the Bank affords, and the route to the first free orbit.
        int dry = ship.dryMass();
        int wetMass = FuelTrack.stepToPos(ship.wetStep()).mass();
        int tanks = ship.atBank() ? Math.max(0, Math.min(Math.min(ctx.params.homeBernal.maxFuelTanks, p.aquas - ctx.params.economy.reserveAquas), FuelTrack.MAX_MASS - wetMass)) : 0;
        int fuelSteps = ship.fuelSteps() + (FuelTrack.massToStep(wetMass + tanks) - ship.wetStep());
        if (fuelSteps <= 0) { ctx.needAquas = Math.max(ctx.needAquas, 2); ctx.log.note(g, ctx.pi, id() + ": no fuel affordable"); return Step.NOTHING; }
        Routes routes = ctx.evaluator.routes(new RoutePlanner.Query(s.node, List.of(eng.spec()), dry, fuelSteps, g.cyclePos));
        RoutePlan chosen = null;
        String chosenOrbit = null;
        List<DecisionLog.Candidate> cands = new ArrayList<>();
        for (String orbit : ctx.params.homeBernal.homeOrbits) {
            if (ctx.f.homeOrbitsTaken.containsKey(orbit)) continue;
            RoutePlan r = routes.best(orbit);
            if (r == null) { cands.add(new DecisionLog.Candidate(orbit, Double.NEGATIVE_INFINITY, "unreachable")); continue; }
            double score = -r.turns * ctx.params.weights.turn - r.hazards * ctx.params.weights.risk - (r.worstBelt > 0 ? ctx.params.weights.risk : 0) - cands.size() * 0.1;
            cands.add(new DecisionLog.Candidate(orbit, score, r.toString()));
            if (chosen == null || score > scoreOf(cands, chosenOrbit)) { chosen = r; chosenOrbit = orbit; }
        }
        ctx.log.choice(g, ctx.pi, "home orbit", cands, chosenOrbit == null ? "none" : chosenOrbit);
        if (chosen == null) { ctx.log.note(g, ctx.pi, id() + ": no Home Orbit reachable from " + s.node); return Step.NOTHING; }
        target = chosenOrbit;
        plan = chosen;
        engineUid = eng.uid();
        RoutePlan.Leg leg = chosen.legNow();
        if (leg == null) { // the route waits first (a season gate ahead): its first leg is flown in its own Turn (RoutePlan.legNow)
            if (!chosen.movingLegs().isEmpty()) ctx.log.note(g, ctx.pi, id() + ": the route to " + chosenOrbit + " flies from Turn " + chosen.firstMoveTurn() + ": waiting");
            return Step.NOTHING;
        }
        // Load only what this route spends (a lighter class never hurts), from the Bank's Aquas (dirt fuel for a Bernal).
        int need = Math.max(1, chosen.fuelSpent + (leg.afterburn() ? eng.abSteps() : 0));
        int load = 0;
        if (need > ship.fuelSteps()) {
            Integer wet = FuelTrack.requiredWet(dry, need);
            load = wet == null ? tanks : Math.min(tanks, Math.max(1, wet - wetMass));
            if (load <= 0) { ctx.log.note(g, ctx.pi, id() + ": cannot load the fuel the route needs"); return Step.NOTHING; }
            if (!ctx.exec(Cmd.of("actions.loadFuel", "leo", load, "water", key).labeled("dirt fuel for the Bernal: " + load + " tanks"))) return Step.NOTHING;
        }
        Flight.Outcome out = Flight.fly(ctx, key, leg, engineUid);
        ctx.log.note(ctx.g(), ctx.pi, id() + ": flight " + out + " (" + leg.from() + " -> " + leg.to() + ")");
        if (out == Flight.Outcome.LOST) { phase = Phase.ABANDONED; return Step.ACTED; }
        if (out == Flight.Outcome.NOT_STARTED) return load > 0 ? Step.ACTED : Step.NOTHING;
        ctx.refresh();
        GameState now = ctx.g();
        Player np = now.players.get(ctx.pi);
        Stack ns = np.stacks.get(key);
        if (ns != null && BernalStack.isHomeOrbit(ns.node) && ctx.opFree()) {
            BernalStack.AnchorOpt o = BernalStack.anchorOpt(now, np, key, false);
            if (o.ok && ctx.exec(Cmd.of("ops.anchor", key, Map.of(), false, false).labeled("anchor the Home Bernal at " + o.place + " (same Turn)"))) { phase = Phase.DONE; stuckTurns = 0; }
        }
        return Step.ACTED;
    }

    private static double scoreOf(List<DecisionLog.Candidate> cands, String name) {
        for (DecisionLog.Candidate c : cands) if (c.name().equals(name)) return c.score();
        return Double.NEGATIVE_INFINITY;
    }

    /* ---------------------------------------------------------------- the bundle: Bernal + the supports that make it fly (BernalKit) */

    private Bundle bestBundle(GameState g, int pi) { return BernalKit.bestBundle(g, pi); }

    private List<String> bundleFailures(GameState g, int pi) { return BernalKit.bundleFailures(g, pi); }

    private static String missingDeck(GameState g, Player p, int bernalIdx) { return BernalKit.missingDeck(g, p, bernalIdx); }

    private static String reason(GameState g, Player p, String key) {
        GameState sc = Sim.asCurrent(g, p.idx);
        StringBuilder b = new StringBuilder();
        for (var pl : com.hf4all.game.engine.Movement.thrustOptions(sc, null, key)) b.append(pl.name).append(": ").append(pl.ok ? "net " + pl.net : pl.reason).append("; ");
        return b.toString();
    }

    static boolean goodGeneratorOnTop(GameState g, Player p) { return BernalKit.goodGeneratorOnTop(g, p); }

    static boolean goodGenerator(GameState g, Player p, String cardId) { return BernalKit.goodGenerator(g, p, cardId); }

    static boolean goodReactorOnTop(GameState g, Player p) { return BernalKit.goodReactorOnTop(g, p); }

    static String topName(GameState g, String deck) { return BernalKit.topName(g, deck); }

    /* ---------------------------------------------------------------- helpers */

    static int handIndex(GameState g, Player p, String deck) { return BernalKit.handIndex(p, deck); }

    /** The player's unanchored Bernal Stack, or null. */
    static Stack bernalStack(Player p) { return BernalKit.bernalStack(p); }

    private static String keyOf(Player p, Stack s) { return BernalKit.keyOf(p, s); }

    private static boolean ownsBernal(GameState g, Player p) { return Operations.ownsFrom(p, "bernal"); }

    /* ---------------------------------------------------------------- what the decision tables ask */

    @Override public boolean wantsCard(GameState g, String cardId, String deck) {
        if (phase == Phase.DONE || phase == Phase.ABANDONED) return false;
        Player p = g.players.get(g.current); // the asking seat is set by the Bot through its copy; the card is judged on its own
        if ("bernal".equals(deck)) return true;
        if (deck.equals(needDeck)) {
            if ("generator".equals(deck)) return goodGenerator(g, p, cardId);
            return true;
        }
        return false;
    }

    @Override public double cardValue(GameState g, String cardId) {
        if (phase == Phase.DONE || phase == Phase.ABANDONED) return 0;
        String deck = Contracts.isContract(cardId) ? "contract" : GameData.get().cards.deckOf(cardId);
        Player p = g.players.get(g.current);
        return switch (deck) {
            case "bernal" -> 100;
            case "generator" -> goodGenerator(g, p, cardId) ? 40 : 0;
            case "radiator" -> 15;
            case "reactor" -> 10;
            default -> 0;
        };
    }
}
