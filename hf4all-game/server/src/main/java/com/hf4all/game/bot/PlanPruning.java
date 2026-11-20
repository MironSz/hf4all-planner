package com.hf4all.game.bot;

import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.FuelTrack;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The pruning of one plan's search (PRUNING-PLANERA-2026-11-04): the planner does not build a tree, it tries every proposal on a live
 * copy Turn after Turn, so what it wastes are the trials that undo something the same plan did (boost, discard, boost again; a flight
 * out and back). Three mechanisms, each behind a flag of {@code planner}:
 * <ol>
 * <li>{@code pruneRevisits}: a {@link Summary} of the player's state after every Turn of the plan (and at its start); a candidate whose
 *     state after the trial is {@linkplain Summary#noBetterThan no better} than one of an earlier Turn scores −∞ ("pruned: no better than
 *     Turn k"). Not against the current Turn's start: "nothing" and every cost (an Aqua for a boost) are scored normally.</li>
 * <li>{@code skipUndo}: a registry of what the plan did - the cards it boosted, decommissioned to the Hand, sold and bought, the Spaces each
 *     stack stood on at the end of a Turn with its cargo and fuel - and a proposal that undoes one of them is refused before the trial
 *     ("skipped: undoes Turn k"): a boost of a card the plan decommissioned or sold, a sale or decommission of a card it boosted, a sale
 *     of a card it bought (the research to sell of the {@code aquas} goal excepted), a flight back to a Space the stack stood on with
 *     the same cargo and no more fuel while the Site there is as it was (a supply loop that changed the cargo or the Site is legal).
 *     The proposals declare what they do in their evidence ({@link GoalPlanner#EV_BOOSTS}, {@link GoalPlanner#EV_DISCARDS},
 *     {@link GoalPlanner#EV_FLIGHT_STACK}, {@link GoalPlanner#EV_FLIGHT_TO}).</li>
 * <li>{@code pruneFromStart}: against the plan's start position only, the sharper rule {@link Summary#dominatedByStart}: no goal nearer
 *     than at the start, Aquas or a stack's fuel lower, no resource grown (the out-and-back flight whose legs each scored a gain).</li>
 * </ol>
 */
public final class PlanPruning {

    /** One stack: its Space, its fuel steps and the ids of its cards (the Crews apart), sorted. */
    public record StackSum(String node, int fuel, List<String> cards) {}

    /**
     * The player's state in a plan: the goals' distances, Aquas, Isotope FTs, the owned cards (id -> count), the stacks, the holdings
     * (own Claims, Factories, Colonies, anchored Bernals) and the visible deck tops (a research to sell is progress the distances do not see).
     */
    public record Summary(Map<String, Double> dist, int aquas, int isotopes, Map<String, Integer> cards, Map<String, StackSum> stacks, Set<String> holdings, Set<String> tops) {

        public static Summary of(GameState g, int me, Map<String, Double> dist) {
            Player p = g.players.get(me);
            Map<String, Integer> cards = new HashMap<>();
            for (String id : p.hand) cards.merge(id, 1, Integer::sum);
            Map<String, StackSum> stacks = new LinkedHashMap<>();
            int iso = 0;
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                iso += s.isoFtsOr0();
                List<String> ids = new ArrayList<>();
                for (CardInst c : s.cards) if (c.crew == null) { ids.add(c.id); cards.merge(c.id, 1, Integer::sum); }
                ids.sort(null);
                stacks.put(k, new StackSum(StateOps.stackNode(p, k), FuelTrack.fuelSteps(s.fuel), ids));
            }
            Set<String> holdings = holdings(g, me);
            Map<String, Double> d = new TreeMap<>();
            if (dist != null) for (Map.Entry<String, Double> e : dist.entrySet()) d.put(e.getKey(), Currency.capped(e.getValue()));
            return new Summary(d, p.aquas, iso, cards, stacks, holdings, Simulator.visibleTops(g));
        }

        /** Own Claims, Factories and Colonies by Site, anchored Bernals by stack and Space. */
        static Set<String> holdings(GameState g, int me) {
            Set<String> out = new TreeSet<>();
            for (Map.Entry<String, Site> e : g.sites.entrySet()) {
                Site s = e.getValue();
                if (s.claim == null || s.claim != me) continue;
                out.add("claim:" + e.getKey());
                if (s.factory) out.add("factory:" + e.getKey());
                if (s.colony) out.add("colony:" + e.getKey());
            }
            Player p = g.players.get(me);
            for (String k : List.of(BernalStack.KALPANA, BernalStack.STANFORD)) {
                Stack s = p.stacks.get(k);
                if (BernalStack.isAnchored(s)) out.add("anchored:" + k + "@" + s.node);
            }
            return out;
        }

        /**
         * Mechanism 1: this state is no better than {@code e}: every goal of both no nearer, Aquas and Isotopes no more, the cards a
         * subset, every stack of both on the same Space with no more fuel and no card it did not hold (a boost into the stack is progress the
         * distances may not see: game G of 2026-11-04, P1 Fundraised eleven years with 27-35 Aquas while the kit's boost was "no better than
         * the start"), or elsewhere with no more fuel and the same cards (a flight that only burnt fuel), the holdings and the visible tops subsets.
         */
        public boolean noBetterThan(Summary e) {
            for (Map.Entry<String, Double> x : e.dist.entrySet()) {
                Double d = dist.get(x.getKey());
                if (d != null && d < x.getValue() - 1e-9) return false;
            }
            if (aquas > e.aquas || isotopes > e.isotopes) return false;
            for (Map.Entry<String, Integer> c : cards.entrySet()) if (c.getValue() > e.cards.getOrDefault(c.getKey(), 0)) return false;
            for (Map.Entry<String, StackSum> s : stacks.entrySet()) {
                StackSum then = e.stacks.get(s.getKey());
                if (then == null) return false; // a stack that was not there: something new on the map
                StackSum now = s.getValue();
                if (java.util.Objects.equals(now.node(), then.node()) ? now.fuel() > then.fuel() || !within(now.cards(), then.cards()) : !(now.fuel() <= then.fuel() && now.cards().equals(then.cards()))) return false;
            }
            if (!e.holdings.containsAll(holdings)) return false;
            return e.tops.containsAll(tops);
        }

        /** Does the sorted multiset {@code a} hold no card beyond {@code b}? */
        static boolean within(List<String> a, List<String> b) {
            Map<String, Integer> left = new HashMap<>();
            for (String id : b) left.merge(id, 1, Integer::sum);
            for (String id : a) if (left.merge(id, -1, Integer::sum) < 0) return false;
            return true;
        }

        /**
         * Mechanism 3: dominated by the plan's start {@code s}: no goal of both nearer than at the start, while the Aquas or some stack's fuel
         * (a stack of both) are lower and no resource grew (cards, holdings, Isotopes, visible tops, a stack that was not there).
         */
        public boolean dominatedByStart(Summary s) {
            for (Map.Entry<String, Double> x : s.dist.entrySet()) {
                Double d = dist.get(x.getKey());
                if (d != null && d < x.getValue() - 1e-9) return false;
            }
            boolean poorer = aquas < s.aquas;
            for (Map.Entry<String, StackSum> e : stacks.entrySet()) {
                StackSum then = s.stacks.get(e.getKey());
                if (then == null) return false; // a new stack: a resource grew
                if (!within(e.getValue().cards(), then.cards())) return false; // a card boosted into a stack: a resource grew
                if (e.getValue().fuel() < then.fuel()) poorer = true;
            }
            if (!poorer) return false;
            if (isotopes > s.isotopes) return false;
            for (Map.Entry<String, Integer> c : cards.entrySet()) if (c.getValue() > s.cards.getOrDefault(c.getKey(), 0)) return false;
            if (!s.holdings.containsAll(holdings)) return false;
            return s.tops.containsAll(tops);
        }
    }

    /** A stack at the end of a Turn of the plan: where it stood, with what cargo and fuel, and the Site's state there. */
    public record Visit(int turn, String key, String node, List<String> cards, int fuel, String site) {}

    private final BotParams.Planner params;
    private final int me;
    /** Index t: the state at the start of Turn t (0 = the plan's start), i.e. after Turn t ended. */
    private final List<Summary> summaries = new ArrayList<>();
    private final Map<String, Integer> boosted = new HashMap<>(), toHand = new HashMap<>(), sold = new HashMap<>(), bought = new HashMap<>();
    /** The cards taken back from LEO: with a Home Bernal their boost goes elsewhere, to the Bank, which undoes nothing (the recall of a kit's card). */
    private final Set<String> fromLeo = new java.util.HashSet<>();
    private final List<Visit> visits = new ArrayList<>();

    public PlanPruning(BotParams.Planner params, int me) {
        this.params = params;
        this.me = me;
    }

    /** GT-21 ({@code projects.gw.freeDiscard}): a GW researched and discarded to the bottom of its deck is the deck's cycle, not an undo. */
    boolean gwCycleDiscard;
    /** GT-25 ({@code projects.gw.cycleRoom}): any free discard (G6) of a card the plan researched is room for the GW deck's cycle, not an undo. */
    boolean gwCycleRoom;

    /** No pruning at all (tests and callers outside a plan). */
    public static PlanPruning off(int me) {
        BotParams.Planner p = new BotParams.Planner();
        p.pruneRevisits = false;
        p.skipUndo = false;
        p.pruneFromStart = false;
        return new PlanPruning(p, me);
    }

    public List<Summary> summaries() { return summaries; }

    public List<Visit> visits() { return visits; }

    /** The state at the start of Turn {@code turn} of the plan (0 = the plan's start): its summary and its stacks' Spaces. */
    public void turnStart(GameState g, int turn, Map<String, Double> dist) {
        summaries.add(Summary.of(g, me, dist));
        Player p = g.players.get(me);
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            List<String> ids = new ArrayList<>();
            for (CardInst c : s.cards) if (c.crew == null) ids.add(c.id);
            ids.sort(null);
            String node = StateOps.stackNode(p, k);
            visits.add(new Visit(turn, k, node, ids, FuelTrack.fuelSteps(s.fuel), siteState(g, node)));
        }
    }

    /** A Site's state as a flight back cares about it: its Claim, Factory and Colony ("" for a Space that is no Site). */
    static String siteState(GameState g, String node) {
        Site s = node == null ? null : g.sites.get(node);
        return s == null ? "" : s.claim + "/" + s.factory + "/" + s.colony + "/" + s.busted;
    }

    /** Where every owned card is: id -> "hand" or the stack's key. */
    public static Map<String, String> owned(GameState g, int me) {
        Map<String, String> out = new HashMap<>();
        Player p = g.players.get(me);
        for (String id : p.hand) out.put(id, "hand");
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.crew == null) out.put(c.id, k);
        }
        return out;
    }

    /** An action of Turn {@code turn} was applied: the cards it boosted, decommissioned to the Hand, sold or bought, from where the cards were before and after. */
    public void applied(Map<String, String> before, Map<String, String> after, int turn) {
        for (Map.Entry<String, String> e : before.entrySet()) {
            String now = after.get(e.getKey());
            if (now == null) sold.putIfAbsent(e.getKey(), turn);
            else if ("hand".equals(e.getValue()) && !"hand".equals(now)) boosted.putIfAbsent(e.getKey(), turn);
            else if (!"hand".equals(e.getValue()) && "hand".equals(now)) {
                toHand.putIfAbsent(e.getKey(), turn);
                if ("leo".equals(e.getValue())) fromLeo.add(e.getKey());
            }
        }
        for (String id : after.keySet()) if (!before.containsKey(id)) bought.putIfAbsent(id, turn);
    }

    private static String turnName(int turn) { return turn == 0 ? "the start" : "Turn " + turn; }

    /**
     * Mechanism 2: why proposal {@code a} undoes something this plan did (the label of its candidate line), or null. Read from the
     * action's evidence; an action that declares nothing is tried.
     */
    @SuppressWarnings("unchecked")
    public String undoes(MacroAction a, GameState g) {
        if (!params.skipUndo || a.evidence() == null) return null;
        Map<String, Object> ev = a.evidence();
        if (ev.get(GoalPlanner.EV_BOOSTS) instanceof List<?> ids) for (Object id : ids) {
            Integer t = fromLeo.contains(String.valueOf(id)) && com.hf4all.game.engine.BernalStack.hasHome(g.players.get(me)) ? null : toHand.get(String.valueOf(id));
            if (t == null) t = sold.get(String.valueOf(id));
            if (t != null) return "skipped: undoes " + turnName(t) + " (boosts a card it took back)";
        }
        if (ev.get(GoalPlanner.EV_DISCARDS) instanceof List<?> ids) {
            boolean aquas = a.source() != null && "aquas".equals(a.source().name()); // the research to sell: bought to be sold
            for (Object id : ids) {
                Integer t = boosted.get(String.valueOf(id));
                if (t != null) return "skipped: undoes " + turnName(t) + " (takes back a card it boosted)";
                t = bought.get(String.valueOf(id));
                // GT-21: the GW deck's cycle - a GW researched to go back to the bottom of its deck (G6), the next one researched after it.
                // om9-s84234-y60 P0 Y61: Dense Plasma researched to cycle the deck, its free discard "skipped: undoes" every Turn to Y69.
                boolean cycle = gwCycleDiscard && com.hf4all.game.engine.Isotope.DECK.equals(com.hf4all.game.data.GameData.get().cards.deckOf(String.valueOf(id)));
                // GT-25: a GW research's bonus support (I2g) going back for free (G6) to make room for the next research is the cycle as well
                if (gwCycleRoom && a.label() != null && a.label().contains("(G6, free)")) cycle = true;
                if (t != null && !aquas && !cycle) return "skipped: undoes " + turnName(t) + " (sells a card it bought)";
            }
        }
        if (ev.get(GoalPlanner.EV_FLIGHT_STACK) instanceof String key && ev.get(GoalPlanner.EV_FLIGHT_TO) instanceof String to) {
            Stack s = g.players.get(me).stacks.get(key);
            if (s == null) return null;
            List<String> ids = new ArrayList<>();
            for (CardInst c : s.cards) if (c.crew == null) ids.add(c.id);
            ids.sort(null);
            int fuel = FuelTrack.fuelSteps(s.fuel);
            String site = siteState(g, to);
            for (Visit v : visits) {
                if (!v.key().equals(key) || !to.equals(v.node())) continue;
                if (v.cards().equals(ids) && fuel <= v.fuel() && v.site().equals(site)) return "skipped: undoes " + turnName(v.turn()) + " (back to " + to + " with the same cargo)";
            }
        }
        return null;
    }

    /**
     * Mechanisms 1 and 3: why the state after a trial in Turn {@code turn} is pruned (the label of its candidate line), or null:
     * no better than an earlier Turn's state (never the current Turn's start), or dominated by the plan's start.
     */
    public String pruned(GameState after, Map<String, Double> dist, int turn) {
        if (!params.pruneRevisits && !params.pruneFromStart) return null;
        Summary s = Summary.of(after, me, dist);
        if (params.pruneRevisits) for (int k = 0; k < turn && k < summaries.size(); k++) if (s.noBetterThan(summaries.get(k))) return "pruned: no better than " + turnName(k);
        if (params.pruneFromStart && turn >= 1 && !summaries.isEmpty() && s.dominatedByStart(summaries.get(0))) return "pruned: no better than the start";
        return null;
    }
}
