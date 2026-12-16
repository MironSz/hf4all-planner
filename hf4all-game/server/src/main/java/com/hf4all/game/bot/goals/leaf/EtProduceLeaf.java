package com.hf4all.game.bot.goals.leaf;

import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Cmd;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.GoalFactory;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.goals.ColonistUse;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A card made at a Factory, the leaf {@code et-produce[site=NODE, card=ID | deck=DECK, into=STACK]} (BOT-KONCEPCJA-3, section 3; I8): the ET
 * production at our Factory on {@code NODE} of Hand card {@code ID} (or the first Hand card of {@code DECK} its spectral type
 * allows) on its Black-Side into a new Outpost (or stack {@code into} standing there), with one extra card of the type per Engineer of ours there or at its Bernal
 * (2C1d: the other matching Hand cards). With {@code uid=N} instead: the Rocket's own card N, flown on its White-Side, decommissioned to the Hand at the
 * Factory and made on its Black-Side back into the Rocket in one action (the user's rule of 2026-11-06). Without Module 1, the Delivery Operation of that card from a stack at a Factory to LEO
 * where the engine allows it (1A8).
 * <pre>
 *   distance = 0 produced (the card left the Hand), or with the production possible; turns(1) otherwise
 * </pre>
 */
public final class EtProduceLeaf extends Leaf {

    public static final String NAME = "et-produce";

    public EtProduceLeaf(Map<String, String> args, BotParams params) { super(NAME, args, params); }

    public static GoalFactory factory(BotParams params) { return factory(NAME, p -> p, p -> new EtProduceLeaf(p, params)); }

    private String site() { return arg("site", null); }

    @Override public boolean satisfies(GameState g, int me, Map<String, String> p) {
        if (p.get("uid") != null) return aboardIdx(g, me, p.get("uid")) < 0;
        String card = p.get("card");
        return card != null && !g.players.get(me).hand.contains(card);
    }

    /** The index in the Rocket of the card {@code uid} (a White-Side card to be remade: {@code uid=N}), or -1. */
    private static int aboardIdx(GameState g, int me, String uid) {
        Stack r = g.players.get(me).stacks.rocket;
        if (r == null || uid == null) return -1;
        for (int i = 0; i < r.cards.size(); i++) if (r.cards.get(i).uid != null && uid.equals(String.valueOf(r.cards.get(i).uid))) return i;
        return -1;
    }

    /** The Rocket's card {@code uid} can be remade now: the Rocket stands on our Factory at the Site and its type makes the card's Black-Side. */
    private boolean remakeable(GameState g, int me) {
        int i = aboardIdx(g, me, arg("uid", null));
        if (g.current != me || i < 0) return false;
        Player p = g.players.get(me);
        com.hf4all.game.model.Site s = g.sites.get(site());
        return s != null && s.factory && s.claim != null && s.claim == me && site().equals(p.stacks.rocket.node)
                && !com.hf4all.game.engine.Promotion.isPromoted(p.stacks.rocket.cards.get(i)) // change 193: never a promoted card (its Purple-Side)
                && Operations.etMatches(g, p, site(), p.stacks.rocket.cards.get(i).id);
    }

    /** Our Factory's option at the Site, or null. */
    private Operations.EtOpt option(GameState g, int me) {
        if (g.current != me) return null;
        for (Operations.EtOpt o : Operations.etOptions(g)) if (o.node.equals(site()) && o.owner == null) return o;
        return null;
    }

    /** The Hand index of the card to make: {@code card}, else the first of {@code deck} the Factory's type allows; -1 when none. */
    private int pick(GameState g, int me, Operations.EtOpt o) {
        String card = arg("card", null), deck = arg("deck", null);
        for (Operations.EtCard c : o.cards) {
            if (card != null ? card.equals(c.cid) : deck == null || deck.equals(GameData.get().cards.deckOf(c.cid))) return c.i;
        }
        return -1;
    }

    /** The Delivery of the card from a stack at the Site to LEO (no Module 1), or -1. */
    private int delivery(GameState g, int me) {
        if (g.current != me || arg("card", null) == null) return -1;
        Player p = g.players.get(me);
        List<Operations.DeliveryOpt> opts = Operations.deliveryOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            Operations.DeliveryOpt o = opts.get(i);
            CardInst c = p.stacks.get(o.key).cards.get(o.idx);
            if (o.node.equals(site()) && o.affordable && arg("card", null).equals(c.id)) return i;
        }
        return -1;
    }

    @Override public double distance(GameState g, int me) {
        if (satisfies(g, me, params())) return 0;
        if (arg("uid", null) != null) return remakeable(g, me) ? 0 : cur.turns(1);
        Operations.EtOpt o = option(g, me);
        return (o != null && pick(g, me, o) >= 0) || delivery(g, me) >= 0 ? 0 : cur.turns(1);
    }

    @Override public String status(GameState g, int me) { return "make " + (arg("card", null) != null ? arg("card", null) : "a " + arg("deck", "card")) + " at " + site(); }

    /**
     * Change 167: after these commands (on a copy) the Crew's Rocket away from the Bank gets home only with its cargo dropped to the Hand
     * ({@code CrewHomeGoal.onlyCrewGetsHome}): the card made into it would be decommissioned again, so it is not made.
     * Change 270 (expansion-11, ECO-02): only when the production is what leaves the Crew alone a way home - where that is so already, the card
     * made changes nothing for the way home and may be the kit's next Site or the engine that brings the Rocket home. Seed 80012 g71 P0 Y60-Y71:
     * the Crew's Rocket on our Factory at Dione (26 fuel steps), "make the kit at our Factory Dione, then fly the kit to Iapetus (out 1 Turns)",
     * every production refused, the Rocket idle with 88 Aquas until its write-off in Y72; seed 1451 g69 P0 Y55-Y61 the same at Dione (EXP-12).
     */
    private boolean strandsTheCrew(GameState g, int me, GoalContext ctx, Cmd... cmds) {
        Stack r = g.players.get(me).stacks.rocket;
        if (ctx == null || r == null || r.cards.stream().noneMatch(c -> c.crew != null) || com.hf4all.game.engine.StateOps.bankNode(g.players.get(me)).equals(r.node)) return false;
        if (com.hf4all.game.bot.goals.CrewHomeGoal.onlyCrewGetsHome(g, me, ctx, params)) return false; // change 270: no worse after it
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        try {
            for (Cmd cmd : cmds) com.hf4all.game.api.Rpc.call(c, cmd.cmd(), cmd.args());
        } catch (RuntimeException e) {
            return false; // the engine refuses it: the planner's trial says so
        }
        return com.hf4all.game.bot.goals.CrewHomeGoal.onlyCrewGetsHome(c, me, ctx, params);
    }

    /**
     * Change 245 (economy-02, ECO-02): a card of the factory kit ({@link com.hf4all.game.bot.goals.FactoryKitGoal#kit}) is no cargo for the way home -
     * the kit stays at its Site - so its weight in the Rocket is not what {@link #strandsTheCrew} reads. Seed 80012 g71 P0 Y60 (bot-loop 673cdcc):
     * the Crew's Rocket on our Factory at Dione gets home whole, with the kit's CF069 made into it only the Crew would: refused every Turn,
     * "make the kit at our Factory Dione (1 ET productions), then fly the kit to Iapetus (out 1 Turns)" to Y69, the Rocket idle and 64 Aquas left.
     */
    /**
     * FW-13 (the user's rule 10, 2026-11-12: the Crew is a card like any other, its way home a very small bonus, never a constraint): with the
     * projects' plans on, the GW made into the Rocket, or a card made into the Rocket that carries our GW, is the GW plan's step, not cargo that
     * strands the Crew. Scenario 2c Y51: the GW at our Ganymede Factory, refused because only the Crew alone would get home after it - the
     * Rocket burned 13 steps on a hop and back, the GW made only at Y54.
     */
    private boolean gwPlanCard(GameState g, int me, String cardId) {
        if (!params.projects.gw.enabled) return false;
        if (com.hf4all.game.engine.Isotope.DECK.equals(GameData.get().cards.deckOf(cardId))) return true;
        Stack r = g.players.get(me).stacks.rocket;
        return r != null && r.cards.stream().anyMatch(com.hf4all.game.engine.Isotope::isGw);
    }

    private static boolean kitCard(GameState g, int me, GoalContext ctx, String cardId) {
        if (ctx == null) return false;
        com.hf4all.game.bot.goals.FactoryKitGoal.Kit kit = com.hf4all.game.bot.goals.FactoryKitGoal.kit(g, me, ctx);
        return kit != null && !kit.cards().isEmpty() && com.hf4all.game.bot.goals.FactoryKitGoal.countsOn(kit, g, me, cardId); // a chosen kit: its cards only
    }

    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (!opFree(g, me) || satisfies(g, me, params())) return out;
        Player p = g.players.get(me);
        if (arg("uid", null) != null) {
            // A card the Rocket flies on its White-Side: decommissioned to the Hand where it stands (G6, a free action), then made on its Black-Side into the Rocket.
            if (!remakeable(g, me)) return out;
            String uid = arg("uid", null), node = site();
            String name = GameData.get().cards.def(p.stacks.rocket.cards.get(aboardIdx(g, me, uid)).id).front().name;
            if (strandsTheCrew(g, me, ctx, Cmd.of("actions.voluntaryDecommission", "rocket", aboardIdx(g, me, uid)), Cmd.of("ops.etProduce", node, p.hand.size(), "rocket", null, null, List.of()))) return out;
            out.add(MacroAction.ofSteps(label("remake " + name + " on its Black-Side at " + GameData.get().map.name(node)), this, List.of(
                    s -> { int i = aboardIdx(s, me, uid); return i < 0 ? null : Cmd.of("actions.voluntaryDecommission", "rocket", i); },
                    s -> { int hi = s.players.get(me).hand.size() - 1; return hi < 0 ? null : Cmd.of("ops.etProduce", node, hi, "rocket", null, null, List.of()); })));
            return tagAll(out);
        }
        Operations.EtOpt o = option(g, me);
        int hi = o == null ? -1 : pick(g, me, o);
        if (hi >= 0) {
            List<Integer> extra = new ArrayList<>();
            int engineers = ColonistUse.engineersAt(g, me, site());
            for (Operations.EtCard c : o.cards) if (extra.size() < engineers && c.i != hi) extra.add(c.i);
            String name = GameData.get().cards.def(p.hand.get(hi)).front().name;
            // A Freighter card starts the Freighter Stack (1B2): "new" made it a plain stack, so the Freighter goal read the production as the
            // card lost (stages card+boosted+working again: a loss), never as the Freighter at work (2026-11-08, the miscount hunt).
            String into = arg("into", null);
            if (into == null) into = "freighter".equals(GameData.get().cards.deckOf(p.hand.get(hi))) && p.stacks.freighter == null ? com.hf4all.game.engine.FreighterStack.KEY : "new";
            if ("rocket".equals(into) && !kitCard(g, me, ctx, p.hand.get(hi)) && !gwPlanCard(g, me, p.hand.get(hi)) && strandsTheCrew(g, me, ctx, Cmd.of("ops.etProduce", site(), hi, into, null, null, extra))) return tagAll(out);
            // SQ-08 (q9-s11485 Y55-Y57): the card is found by its id when the command runs - a committed plan's later Turn kept the Hand index
            // of plan time, so a boost or sale before it shifted the index onto another card (refused "does not match the Factory's spectral type").
            String cardId = p.hand.get(hi), at = site(), dest = into;
            List<String> extraIds = new ArrayList<>();
            for (int e : extra) extraIds.add(p.hand.get(e));
            out.add(MacroAction.ofSteps(label("ET-produce " + name + " at " + GameData.get().map.name(at)) + (extra.isEmpty() ? "" : " (+" + extra.size() + " by the Engineers)"), this,
                    List.of(s -> {
                        List<String> h = s.players.get(me).hand;
                        int i = h.indexOf(cardId);
                        if (i < 0) return null;
                        List<Integer> ex = new ArrayList<>();
                        for (String e : extraIds) { int j = h.indexOf(e); if (j >= 0) ex.add(j); }
                        return Cmd.of("ops.etProduce", at, i, dest, null, null, ex);
                    })));
        }
        int d = delivery(g, me);
        if (d >= 0) out.add(MacroAction.of("deliver " + arg("card", null) + " to LEO", this, Cmd.of("ops.deliver", d)));
        return tagAll(out);
    }
}
