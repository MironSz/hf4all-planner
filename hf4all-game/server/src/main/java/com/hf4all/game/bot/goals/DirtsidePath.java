package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.leaf.AcquireCardLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.List;

/**
 * DP-01 (dirtside-path, the user's order of 2026-11-17): the first step of project {@code dirtside} - the second Bernal's card. Rounds m1 and m2
 * (24 seats): where the goal was active it stood at "left [card, ...]" for 31-40 years (m1-s73047 P0 Y42-Y80, m2-s73784 P1 Y34-Y73, m2-s16148
 * P0 Y44-Y76) - the deck's cycle was boosted in 39 decisions and planned 5 times, each time at +0.007 against the next Factory's -0.07, and a
 * committed project owns the Turn's Operation; project {@code dirtside} applied only with the card in the Hand, 4 times, all after Y77.
 * Here the card is the project's own step, built on a simulator as the GW plans are ({@link GwPlanBuilder}):
 * <ul>
 *   <li>the Bernal deck's top promotes at a Factory of ours (or is not visible): researched (the Hand's room for it first);</li>
 *   <li>it does not, and at least {@code dirtside.pathCycleShare} of the cards under it do: researched to be sold (the deck's cycle);</li>
 *   <li>a Bernal card in the Hand that no Factory of ours promotes bars the research (2A7c): sold, when the deck offers one that does.</li>
 * </ul>
 * Each plan is one action (the research, the sale, or a spare card sold for the Hand's room, I2a): the auction and the next top are not ours
 * to know, the project is planned anew after it.
 */
public final class DirtsidePath {
    private DirtsidePath() {}

    /** The label prefix of the card step's research: the plan ends there and is planned anew (as a dice step, FW-10). */
    public static final String CARD = "the second Bernal's card: ";

    /** Is the card step open: the goal at its card stage, time left for the rest of the way, and a step to take ({@link #next})? */
    public static boolean cardApplies(DirtsideBernalGoal d, GameState g, int me, BotParams params) {
        if (!params.dirtside.pathEnabled || g.config.cycles * 12 - g.year < params.dirtside.pathCardYearsLeft) return false;
        List<String> left = d.stagesLeft(g, me);
        return !left.isEmpty() && "card".equals(left.get(0)) && want(d, g, me, params) != null;
    }

    /** What the card step would do in {@code g}: "research", "cycle", "sell" (the useless Hand Bernal first), or null (nothing to do). */
    static String want(DirtsideBernalGoal d, GameState g, int me, BotParams params) {
        Player p = g.players.get(me);
        List<String> deck = g.decks.get("bernal");
        if (deck == null || deck.isEmpty()) return null;
        String top = deck.get(0);
        boolean seen = com.hf4all.game.model.SimHooks.visible(g, top);
        boolean good = !seen || d.promotable(g, me, top);
        String what = good ? "research" : cycleShare(d, g, me) >= params.dirtside.pathCycleShare - 1e-9 ? "cycle" : null;
        if (what == null) return null;
        if (Operations.limitBlock(p, "bernal") != null) return d.uselessHand(g, me) >= 0 ? "sell" : null;
        return what;
    }

    /** The share of the Bernal deck's cards under its top that a Factory of ours promotes at an anchorage (0 with none under it). */
    static double cycleShare(DirtsideBernalGoal d, GameState g, int me) {
        List<String> deck = g.decks.get("bernal");
        if (deck == null || deck.size() < 2) return 0;
        int n = 0;
        for (String id : deck.subList(1, deck.size())) if (d.promotable(g, me, id)) n++;
        return n / (double) (deck.size() - 1);
    }

    /**
     * DP-02 (the user's order of 2026-11-17: the Site of Factories 2-4 chosen for the second Bernal too, by the Site's own dome - Push,
     * Submarine, Astrobiology, Atmospheric are the Site's, not its spectral type's): the share in [0, 1] by which open Site {@code n} is
     * wanted as the Factory that promotes a second Bernal - 1 for the dome of a Bernal card of ours that no Factory of ours promotes (the
     * Factory picked for the card we hold: m2-s73784 P1 held one for years and waited for another card), else the share of the deck's
     * Bernals of the Site's dome. Only a Site with a free anchorage beside it; 0 before our first Factory (it is the Rocket's), with a second
     * Bernal on the map, with too few years left, and while our Factories already give the deck a way ({@link #want}: no pull needed).
     */
    static double siteShare(DirtsideBernalGoal d, GameState g, int me, com.hf4all.game.data.GameMap.Node n, BotParams params) {
        if (!params.dirtside.pathEnabled || params.dirtside.pathSiteWant <= 0 || !com.hf4all.game.engine.StateOps.hasModule(g, "m2")) return 0;
        Player p = g.players.get(me);
        if (FactoryNetworkGoal.factories(g, me) < 1 || g.config.cycles * 12 - g.year < params.dirtside.pathCardYearsLeft + SITE_YEARS) return 0;
        if (BernalKit.bernalStack(p) != null || DirtsideBernalGoal.aboard(p) || DirtsideBernalGoal.anchoredSecond(p) != null || d.handIndex(g, me) >= 0) return 0;
        if (com.hf4all.game.engine.Operations.isLuna(n.id) || freeAnchorages(g, n.id) == 0) return 0;
        double share = 0;
        for (String id : p.hand) {
            if (com.hf4all.game.engine.Contracts.isContract(id) || !"bernal".equals(GameData.get().cards.deckOf(id))) continue;
            if (com.hf4all.game.engine.Promotion.colonyKind(com.hf4all.game.engine.Cards.sideStats(id, "w").dome, n) != null) return 1;
        }
        List<String> deck = g.decks.get("bernal");
        if (deck == null || deck.isEmpty() || want(d, g, me, params) != null) return share;
        int m = 0;
        for (String id : deck) if (com.hf4all.game.engine.Promotion.colonyKind(com.hf4all.game.engine.Cards.sideStats(id, "w").dome, n) != null) m++;
        return m / (double) deck.size();
    }

    /** DP-02: the years a Factory still to be built takes before the card step (the kit's trip), on top of {@code dirtside.pathCardYearsLeft}. */
    static final int SITE_YEARS = 8;

    /** The Spaces Site {@code site} is Adjacent to where a Bernal may anchor and none is Anchored. */
    static int freeAnchorages(GameState g, String site) {
        int n = 0;
        for (String a : DirtsideBernalGoal.anchorSpaces(site)) {
            boolean taken = false;
            for (Player q : g.players) for (String k : com.hf4all.game.engine.BernalStack.KEYS) {
                com.hf4all.game.model.Stack t = q.stacks.get(k);
                if (com.hf4all.game.engine.BernalStack.isAnchored(t) && a.equals(t.node)) taken = true;
            }
            if (!taken) n++;
        }
        return n;
    }

    /**
     * The card step's plan on {@code sim}: its next action alone, one Turn (the research, the sale of a Bernal no Factory of ours promotes,
     * or the Hand's room for the research); null when none plays. The project is planned anew after it. Replay a1-s73047-y42 P0 (Y52-Y63):
     * a plan that had to reach the research within 4 Turns found none four times with 5-7 patents in the Hand (I2a: 4 or more bar the auction).
     */
    public static List<List<MacroAction>> card(DirtsideBernalGoal d, int me, GoalContext ctx, BotParams params, GwPlanBuilder.Sim sim) {
        GameState s = sim.ops().state();
        if (d.handIndex(s, me) >= 0) return null;
        MacroAction a = next(d, s, me, ctx, params);
        if (a == null || sim.run(a) != null) return null;
        return List.of(List.of(a));
    }

    /** For the log: why the card step has no action in {@code g}. */
    public static String whyNot(DirtsideBernalGoal d, GameState g, int me, GoalContext ctx, BotParams params) {
        Player p = g.players.get(me);
        String what = want(d, g, me, params);
        if (what == null) return "the deck offers no Bernal a Factory of ours promotes";
        if (g.turn.op != null) return "the Operation is used";
        if ("sell".equals(what)) return "the Bernal in the Hand cannot be sold";
        if (!Operations.canBid(g, me)) return "the Hand holds " + com.hf4all.game.engine.Contracts.patentHand(p) + " patents our goals keep (I2a)";
        return "the research of " + GameData.get().cards.def(g.decks.get("bernal").get(0)).front().name + " is not proposed (the Hand before Budget Cuts)";
    }

    /** The card step's next action (one Operation a Turn), or null. */
    public static MacroAction next(DirtsideBernalGoal d, GameState g, int me, GoalContext ctx, BotParams params) {
        if (g.current != me || g.turn.op != null) return null;
        Player p = g.players.get(me);
        String what = want(d, g, me, params);
        if (what == null) return null;
        if ("sell".equals(what)) {
            String id = p.hand.get(d.uselessHand(g, me));
            return first(leaf(new DiscardCardLeaf(java.util.Map.of("card", id), params), g, me, ctx));
        }
        String top = g.decks.get("bernal").get(0);
        if (!Operations.canBid(g, me)) {
            // The academia limit (I2a): the useless cards discarded with the research, else a spare card sold - never a card a goal keeps
            MacroAction clear = first(leaf(new AcquireCardLeaf(args("deck", "bernal", "card", top, AcquireCardLeaf.CLEAR, "yes"), params), g, me, ctx));
            if (clear != null) return tagged(clear, what, top);
            List<Integer> spare = com.hf4all.game.bot.goals.leaf.AquasLeaf.spareCards(g, me, ctx);
            if (spare.isEmpty()) return null;
            int i = spare.get(0);
            String id = p.hand.get(i);
            return MacroAction.of("sell hand " + i + " (" + GameData.get().cards.def(id).front().name + ", spare: room for the second Bernal's research)", d,
                    com.hf4all.game.bot.Cmd.of("ops.sellHand", i).withEvidence(com.hf4all.game.bot.GoalPlanner.EV_DISCARDS, List.of(id)));
        }
        MacroAction a = null;
        if ("cycle".equals(what)) a = first(leaf(new AcquireCardLeaf(args("deck", "bernal", "cycle", "yes"), params), g, me, ctx));
        if (a == null) a = first(leaf(new AcquireCardLeaf(args("deck", "bernal", "card", top), params), g, me, ctx));
        return a == null ? null : tagged(a, what, top);
    }

    /**
     * DP-03: is the second Bernal still before its trip - to be constructed or supported ({@code left}: {@link DirtsideBernalGoal#stagesLeft})?
     * The project's first plan ends there: its steps are boosts, transfers and researches at the Home Bernal, the Rocket is in none of them.
     */
    public static boolean beforeTrip(List<String> left) {
        return !left.isEmpty() && ("card".equals(left.get(0)) || "built".equals(left.get(0)) || "supported".equals(left.get(0)));
    }

    /** DP-03: is the trip under way - the second Bernal aboard a Rocket that stands away from our Bank (no tank can be loaded any more)? */
    public static boolean underWay(Player p) {
        return DirtsideBernalGoal.aboard(p) && !com.hf4all.game.engine.StateOps.atBank(p, p.stacks.rocket.node);
    }

    /** DP-03: the steps a built Turn takes at most (a boost, a transfer, a flight, an unloading, an anchoring, a Fundraise). */
    static final int MAX_STEPS = 6;

    /**
     * DP-03 ({@code dirtside.pathBuilt}): the way after the card built from the goal's own asks, Turn by Turn on a simulator, as the GW plans
     * are ({@link GwPlanBuilder}) - the greedy search found no plan to the project's end where a step scored nothing (replay a5-s16148: the
     * second Bernal built Y52 / Y57, "no concrete plan to its end within 24 Turns" at every try of 1-130 s, P0's card alone in its stack
     * for 27 years). Each step is the first proposal working for the second Bernal ({@code served}: {@code GoalPlanner.proposalsFor}, the
     * asks of {@link DirtsideBernalGoal} down to their leaves) that plays on the simulator and was not tried this Turn: first those that are
     * no money (the construction, a support boosted or moved in, its research, the Rocket's flight to it, the loading, the flight, the
     * unloading, the anchoring), then a Fundraise, then - only while the academia limit bars a research (I2a) - a spare card's sale.
     * A Turn none plays in is waited out. Null when {@code done} is not reached within {@code horizon} Turns.
     */
    public static List<List<MacroAction>> build(int me, GwPlanBuilder.Sim sim, java.util.function.Function<GameState, List<MacroAction>> served,
                                                java.util.function.Predicate<GameState> done, int horizon) {
        List<List<MacroAction>> turns = new java.util.ArrayList<>();
        boolean dbg = "dirtside".equals(System.getProperty("fw.debug"));
        for (int t = 0; t < horizon; t++) {
            List<MacroAction> turn = new java.util.ArrayList<>();
            java.util.Set<String> tried = new java.util.HashSet<>();
            for (int step = 0; step < MAX_STEPS; step++) {
                GameState s = sim.ops().state();
                if (done.test(s)) break;
                List<MacroAction> cands = served.apply(s);
                MacroAction ran = null;
                for (int pass = 0; pass < 3 && ran == null; pass++) {
                    if (pass == 2 && Operations.canBid(s, me)) break;
                    for (MacroAction a : cands) {
                        if (a.isNothing() || kind(a) != pass || tried.contains(a.label())) continue;
                        tried.add(a.label());
                        String why = sim.run(a);
                        if (dbg) System.err.println("DPLAN T" + (t + 1) + " Y" + s.year + " step " + step + ": " + a.label() + (why == null ? "" : " - refused: " + why));
                        if (why == null) { ran = a; break; }
                    }
                }
                if (ran == null) break;
                turn.add(ran);
            }
            turns.add(turn);
            if (done.test(sim.ops().state())) return turns;
            if (!sim.nextTurn()) return null;
            if (done.test(sim.ops().state())) { turns.add(new java.util.ArrayList<>()); return turns; } // reached by the Turn's start
        }
        return null;
    }

    /** DP-03: a step of the second Bernal's way among the proposals working for it - no Fundraise, no sale, no research for money. */
    public static boolean isStep(MacroAction a) { return !a.isNothing() && kind(a) == 0; }

    /** {@link #build}'s passes: 0 a step of the way, 1 a Fundraise, 2 a Hand card's sale; 3 (never taken) a research for money. */
    private static int kind(MacroAction a) {
        if (com.hf4all.game.bot.GoalPlanner.fundraise(a)) return 1;
        String l = a.label();
        if (l.startsWith("sell hand ")) return 2;
        return a.source() instanceof com.hf4all.game.bot.goals.leaf.AquasLeaf ? 3 : 0;
    }

    private static MacroAction tagged(MacroAction a, String what, String top) {
        String why = "cycle".equals(what) ? "no Factory of ours promotes " + GameData.get().cards.def(top).front().name + ", cycled toward one that does - " : "";
        return new MacroAction(CARD + why + a.label(), a.source(), a::run, a::invalid, a.evidence());
    }

    private static java.util.Map<String, String> args(String... kv) {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static List<MacroAction> leaf(com.hf4all.game.bot.goals.leaf.Leaf l, GameState g, int me, GoalContext ctx) {
        try {
            l.begin(ctx);
            return l.propose(g, me, ctx);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static MacroAction first(List<MacroAction> as) { return as == null || as.isEmpty() ? null : as.get(0); }
}
