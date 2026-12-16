package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.FlightLeaf;
import com.hf4all.game.bot.goals.leaf.Leaf;
import com.hf4all.game.bot.goals.leaf.RefuelLeaf;
import com.hf4all.game.bot.goals.leaf.TransferLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.FreighterStack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * SQ-05 (the user's model of 2026-11-14): the ship's upgrade at a Factory of ours as one plan, built step by step on the simulator, not
 * searched for by the greedy planner (as {@link GwPlanBuilder}, FW-12). "A C Factory, three C cards in the Hand, two in the Rocket: we fly
 * there, a few Turns; on the way we make the three Hand cards; there we remake the two of the Rocket - one plan, not five." Turn by Turn:
 * <ul>
 *   <li>the Rocket away from the Factory: its flight there (the pickup's route, else the flight leaf's own); with no flight possible a refuel;
 *       the Turn's Operation then ET-produces the next Hand card of the set into an Outpost of ours at the Factory (a new one, else into the
 *       one standing there) - the card waits there for the Rocket;</li>
 *   <li>the Rocket on the Factory: the Black-Sides waiting in our Outpost there go aboard (a transfer), the Hand cards left are made into the
 *       Rocket and the Rocket's White-Side cards of the set are remade there, an Operation each.</li>
 * </ul>
 * The plan is kept only when it reaches {@code done} (every card of the set made, aboard) within the horizon.
 */
public final class ShipTripBuilder {
    private ShipTripBuilder() {}

    /**
     * The upgrade to make: the Factory's node, the Hand card ids and the Rocket's uids of the set, the Black-Sides waiting there, and
     * {@code supportUids} - the set's ship cards in LEO or a Bernal that are no flip (its supports), taken aboard before the flight.
     */
    public record Target(String node, List<String> handIds, List<Integer> rocketUids, List<Integer> waitingUids, List<Integer> supportUids) {
        public Target(String node, List<String> handIds, List<Integer> rocketUids, List<Integer> waitingUids) { this(node, handIds, rocketUids, waitingUids, List.of()); }

        public int size() { return handIds.size() + rocketUids.size() + waitingUids.size(); }

        public String text() {
            List<String> names = new ArrayList<>();
            for (String id : handIds) names.add(Cards.sideStats(id, "b").name);
            return GameData.get().map.name(node) + ": " + names + " from the Hand, " + rocketUids.size() + " remade aboard, " + waitingUids.size() + " waiting there";
        }
    }

    /** The target of the trip: the pickup's best Black-Side set (anywhere, the Rocket's Factory too) plus the cards waiting there; null when none. */
    public static Target target(GameState g, int me, RocketPickupGoal pickup) {
        List<Target> all = targets(g, me, pickup);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every target, the most gain first (a set of one card or of several, {@link RocketPickupGoal#factorySets}); the cards waiting alone last. */
    public static List<Target> targets(GameState g, int me, RocketPickupGoal pickup) {
        List<Target> out = new ArrayList<>();
        if (pickup != null) for (GoodRocketGoal.BlackSide b : pickup.factorySets(g, me)) { Target t = of(g, me, b, b.node()); if (t != null) out.add(t); }
        String w = waitingNode(g, me);
        if (w != null && out.stream().noneMatch(t -> t.node().equals(w))) { Target t = of(g, me, null, w); if (t != null) out.add(t); }
        return out;
    }

    private static Target of(GameState g, int me, GoodRocketGoal.BlackSide b, String node) {
        if (node == null) return null;
        List<String> hand = new ArrayList<>();
        List<Integer> uids = new ArrayList<>();
        if (b != null)
            for (GoodRocketGoal.Owned o : b.flips()) {
                if (o.handIdx() >= 0) hand.add(o.card().id);
                else if (o.card().uid != null) uids.add(o.card().uid);
            }
        List<Integer> waiting = new ArrayList<>();
        for (List<Integer> u : waitingAt(g, me, node).values()) waiting.addAll(u);
        // r12 (q9-s11485 Y60 P0): the Colliding Beam H-B Fusion set flew on Magnetoshell Plasma Parachute and Metallic Hydrogen of the Home Bernal at
        // the Bank; only the remade card was the trip's, the supports stayed behind and the made engine was unpowered for six years.
        List<Integer> supports = new ArrayList<>();
        Stack r = g.players.get(me).stacks.rocket;
        if (b != null && r != null)
            for (GoodRocketGoal.Owned o : b.kit().cards()) {
                Integer u = o.card().uid;
                if (o.handIdx() >= 0 || u == null || uids.contains(u) || b.flips().contains(o)) continue;
                Stack h = holder(g, me, u);
                if (h != null && h != r) supports.add(u);
            }
        Target t = new Target(node, hand, uids, waiting, supports);
        return t.size() == 0 ? null : t;
    }

    /**
     * SQ-06 (review p. 7): done with every card of the set aboard on its Black-Side - the Hand's by id (one more Black-Side copy each than at
     * the start), the Rocket's and the waiting ones by uid - not with any Black-Side aboard (a factory kit card made into the Rocket ended it).
     */
    public static Predicate<GameState> done(GameState start, int me, Target t) {
        // The Rocket's cards by id too: a remade card comes back from the Hand with a new uid (r9, q5 Y56: n-6Li remade at Mercury, the uid
        // never came back and the plan "never" ended). The waiting ones keep theirs (a transfer).
        Map<String, Integer> want = new HashMap<>();
        for (String id : t.handIds()) want.merge(id, 1, Integer::sum);
        Stack r0 = start.players.get(me).stacks.rocket;
        // review p8: a set card in LEO or a Bernal (loaded at the Bank) counts as the Rocket's
        for (Integer u : t.rocketUids()) { Stack h = holder(start, me, u); if (h != null) for (CardInst c : h.cards) if (u.equals(c.uid)) want.merge(c.id, 1, Integer::sum); }
        if (r0 != null) for (CardInst c : r0.cards) if ("b".equals(c.side) && want.containsKey(c.id)) want.merge(c.id, 1, Integer::sum);
        List<Integer> uids = new ArrayList<>(t.waitingUids());
        return s -> {
            Stack r = s.players.get(me).stacks.rocket;
            if (r == null) return false;
            Map<String, Integer> have = new HashMap<>();
            java.util.Set<Integer> black = new java.util.HashSet<>();
            for (CardInst c : r.cards) if ("b".equals(c.side)) { have.merge(c.id, 1, Integer::sum); if (c.uid != null) black.add(c.uid); }
            for (Map.Entry<String, Integer> e : want.entrySet()) if (have.getOrDefault(e.getKey(), 0) < e.getValue()) return false;
            return black.containsAll(uids);
        };
    }

    /** A node where an Outpost of ours on a Factory of ours holds Black-Side ship cards (made there ahead of the Rocket), or null. */
    public static String waitingNode(GameState g, int me) {
        Player p = g.players.get(me);
        for (String k : List.of("out1", "out2")) {
            Stack s = p.stacks.get(k);
            if (s != null && s.node != null && ownFactory(g, me, s.node) && !shipBlacks(s).isEmpty()) return s.node;
        }
        return null;
    }

    /** The uids of the Black-Side ship cards in our Outposts at {@code node}, by Outpost key. */
    static Map<String, List<Integer>> waitingAt(GameState g, int me, String node) {
        Map<String, List<Integer>> out = new HashMap<>();
        Player p = g.players.get(me);
        for (String k : List.of("out1", "out2")) {
            Stack s = p.stacks.get(k);
            if (s == null || !node.equals(s.node)) continue;
            List<Integer> u = shipBlacks(s);
            if (!u.isEmpty()) out.put(k, u);
        }
        return out;
    }

    private static List<Integer> shipBlacks(Stack s) {
        List<Integer> out = new ArrayList<>();
        for (CardInst c : s.cards) {
            if (c.crew != null || c.uid == null || !"b".equals(c.side)) continue;
            String deck = GameData.get().cards.deckOf(c.id);
            if (GoodRocketGoal.THRUSTERS.contains(deck) || GoodRocketGoal.SUPPORTS.contains(deck)) out.add(c.uid);
        }
        return out;
    }

    /** The stack of ours holding the card {@code uid}: the Rocket, LEO or an anchored Bernal; null when none. */
    public static Stack holder(GameState g, int me, Integer uid) {
        if (uid == null) return null;
        Player p = g.players.get(me);
        for (String k : HOLDERS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (uid.equals(c.uid)) return s;
        }
        return null;
    }

    private static final List<String> HOLDERS = List.of("rocket", "leo", com.hf4all.game.engine.BernalStack.KALPANA, com.hf4all.game.engine.BernalStack.STANFORD);

    private static boolean ownFactory(GameState g, int me, String node) {
        com.hf4all.game.model.Site s = g.sites.get(node);
        return s != null && s.factory && s.claim != null && s.claim == me;
    }

    /** The plan's Turns (each a list of steps), or null when it does not reach {@code done} within {@code horizon} Turns. */
    public static List<List<MacroAction>> build(RocketPickupGoal pickup, Target t, int me, GoalContext ctx, BotParams params, GwPlanBuilder.Sim sim, Predicate<GameState> done, int horizon) {
        List<List<MacroAction>> turns = new ArrayList<>();
        boolean dbg = "shiptrip".equals(System.getProperty("fw.debug"));
        for (int k = 0; k < horizon; k++) {
            List<MacroAction> turn = new ArrayList<>();
            for (int step = 0; step < 6; step++) {
                GameState s = sim.ops().state();
                if (done.test(s)) break;
                MacroAction a = next(pickup, t, s, me, ctx, params);
                if (dbg) System.err.println("SHIPTRIP T" + (k + 1) + " Y" + s.year + " step " + step + ": " + (a == null ? "(none)" : a.label()));
                if (a == null) break;
                String why = sim.run(a);
                if (dbg && why != null) System.err.println("SHIPTRIP    refused: " + why);
                if (why != null) break;
                turn.add(a);
            }
            turns.add(turn);
            if (done.test(sim.ops().state())) return turns;
            if (!sim.nextTurn()) return null;
        }
        return null;
    }

    /** The next step toward {@code t}, given what this Turn still allows; null when none. */
    static MacroAction next(RocketPickupGoal pickup, Target t, GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        Stack r = p.stacks.rocket;
        if (r == null || g.current != me) return null;
        boolean opFree = g.turn.op == null, moveFree = !StateOps.hasMoved(g, "rocket");
        List<String> hand = new ArrayList<>();
        for (String id : t.handIds()) if (p.hand.contains(id) && !hand.contains(id)) hand.add(id);
        // review p8: the set's cards in LEO or a Bernal on the Rocket's Space go aboard first (a free transfer)
        Map<String, List<Integer>> load = new java.util.LinkedHashMap<>();
        List<Integer> toLoad = new ArrayList<>(t.rocketUids());
        toLoad.addAll(t.supportUids());
        for (Integer u : toLoad) {
            if (r.cards.stream().anyMatch(c -> u.equals(c.uid))) continue;
            for (String k : HOLDERS.subList(1, HOLDERS.size())) {
                Stack s = p.stacks.get(k);
                if (s != null && r.node.equals(s.node) && s.cards.stream().anyMatch(c -> u.equals(c.uid))) load.computeIfAbsent(k, x -> new ArrayList<>()).add(u);
            }
        }
        for (Map.Entry<String, List<Integer>> e : load.entrySet()) {
            MacroAction a = first(leaf(new TransferLeaf(TransferLeaf.args(e.getKey(), "rocket", e.getValue()), params), g, me, ctx));
            if (a != null) return a;
        }
        if (t.node().equals(r.node)) {
            for (Map.Entry<String, List<Integer>> e : waitingAt(g, me, t.node()).entrySet()) {
                MacroAction a = first(leaf(new TransferLeaf(TransferLeaf.args(e.getKey(), "rocket", e.getValue()), params), g, me, ctx));
                if (a != null) return a;
            }
            if (!opFree) return null;
            for (String id : hand) {
                MacroAction a = first(leaf(new EtProduceLeaf(args("site", t.node(), "card", id, "into", "rocket"), params), g, me, ctx));
                if (a != null) return a;
            }
            for (Integer u : t.rocketUids()) {
                boolean white = false;
                for (CardInst c : r.cards) if (u.equals(c.uid) && !"b".equals(c.side)) white = true;
                if (!white) continue;
                MacroAction a = first(leaf(new EtProduceLeaf(args("site", t.node(), "uid", String.valueOf(u)), params), g, me, ctx));
                if (a != null) return a;
            }
            return null;
        }
        if (moveFree) {
            MacroAction f = flight(pickup, t.node(), g, me, ctx, params);
            if (f != null) return f;
            if (opFree) { MacroAction rf = refuel(g, me, ctx, params); if (rf != null) return rf; }
        }
        if (opFree && !hand.isEmpty()) { // made ahead of the Rocket into an Outpost of ours there
            String into = null;
            for (String k : List.of("out1", "out2")) { Stack s = p.stacks.get(k); if (s != null && t.node().equals(s.node)) into = k; }
            if (into != null || FreighterStack.freeOutpostKey(p) != null) {
                Map<String, String> a = into == null ? args("site", t.node(), "card", hand.get(0)) : args("site", t.node(), "card", hand.get(0), "into", into);
                MacroAction et = first(leaf(new EtProduceLeaf(a, params), g, me, ctx));
                if (et != null) return et;
            }
        }
        return null;
    }

    /** The Rocket's flight to {@code node}: the pickup's own ask (its route), else the flight leaf's search. */
    private static MacroAction flight(RocketPickupGoal pickup, String node, GameState g, int me, GoalContext ctx, BotParams params) {
        try {
            for (Boost b : pickup.boosts(g, me, ctx)) {
                if (!FlightLeaf.NAME.equals(b.to()) || !node.equals(b.params().get("to"))) continue;
                FlightLeaf l = new FlightLeaf(FlightLeaf.args("rocket", node, null), params);
                l.begin(ctx);
                l.receive(g, me, List.of(b));
                MacroAction a = first(l.propose(g, me, ctx));
                if (a != null) return a;
            }
        } catch (RuntimeException e) {
            if ("shiptrip".equals(System.getProperty("fw.debug"))) System.err.println("SHIPTRIP    pickup flight threw: " + e);
        }
        return first(leaf(new FlightLeaf(FlightLeaf.args("rocket", node, null), params), g, me, ctx));
    }

    private static MacroAction refuel(GameState g, int me, GoalContext ctx, BotParams params) {
        List<MacroAction> as = leaf(new RefuelLeaf(args("stack", "rocket"), params), g, me, ctx);
        if (as == null || as.isEmpty()) return null;
        for (MacroAction a : as) if (!a.label().contains("isotope")) return a;
        return as.get(0);
    }

    private static Map<String, String> args(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static List<MacroAction> leaf(Leaf l, GameState g, int me, GoalContext ctx) {
        try {
            l.begin(ctx);
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static MacroAction first(List<MacroAction> as) { return as == null || as.isEmpty() ? null : as.get(0); }
}
