package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Features;
import com.hf4all.game.bot.Flight;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.MacroAction;
import com.hf4all.game.bot.RoutePlan;
import com.hf4all.game.bot.Routes;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.CardStats;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

/**
 * Avoid the Solar Flare (K2d): active at the end of a year whose next Sunspot space holds a red-season Event Roll. The distance
 * prices every card a flare could take: {@code aquas(flare.cardValue)} per card with rad-hardness below {@code flare.safeRad}
 * (and not flare-immune) in each of our stacks in open space; a stack is sheltered in LEO, on the cycler Space, on a Site, in
 * a planetary radiation belt, or with our Anchored Bernal (the predicate of {@code Events.solarFlare}). A move into shelter
 * lowers the distance. Importance {@code flare.priority}.
 */
public final class FlareGoal implements Goal {

    public static final String ID = "flare";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public FlareGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    /** v2 adapter: layer 3 of the goal DAG (BOT-KONCEPCJA-3, section 8, fragment 1). */
    @Override public int layer() { return LEAF; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    @Override public boolean active(GameState g, int me) { return Features.flareNextYear(g); }

    @Override public double importance(GameState g, int me) { return params.flare.priority; }

    /** Shielded from a Solar Flare (as in {@code Events.solarFlare}, K2d, 2B3f). */
    static boolean sheltered(GameState g, Player p, String node) {
        GameMap map = GameData.get().map;
        GameMap.Node n = map.node(node);
        return node.equals(map.leo) || node.equals(GameData.get().rules.cycler) || (n != null && "site".equals(n.t)) || map.isPlanetBelt(node)
                || BernalStack.anchoredAt(p, node);
    }

    /** The cards a flare could take in stack {@code key} (0 when sheltered). */
    int exposed(GameState g, Player p, String key) {
        Stack s = p.stacks.get(key);
        if (s == null || key.equals("leo")) return 0;
        String node = StateOps.stackNode(p, key);
        if (node == null || sheltered(g, p, node)) return 0;
        Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(node));
        int n = 0;
        for (int i = 0; i < s.cards.size(); i++) {
            CardStats st = Cards.stats(s.cards.get(i));
            if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
            if (st.radOr0() < params.flare.safeRad) n++;
        }
        return n;
    }

    @Override public double distance(GameState g, int me) { return raw(g, me) + Glitches.penalty(g, me, cur, params, "rocket", BernalStack.KALPANA, BernalStack.STANFORD); }

    /** The dependency on the Glitch repair for the stacks this goal relies on ({@link Glitches#boost}). */
    @Override public List<Boost> boosts(GameState g, int me, GoalContext ctx) { return Glitches.boost(g, me, this, () -> importance(g, me), params, "rocket", BernalStack.KALPANA, BernalStack.STANFORD); }

    /** The distance without the Glitch penalty of the stacks the goal relies on ({@link Glitches}). */
    double raw(GameState g, int me) {
        Player p = g.players.get(me);
        if (Futures.has(g, p, "ignoreFlares")) return 0;
        int n = 0;
        for (String k : StateOps.STACKS) n += exposed(g, p, k);
        return cur.aquas(params.flare.cardValue) * n;
    }

    @Override public String status(GameState g, int me) {
        double d = distance(g, me);
        return d > 0 ? String.format(java.util.Locale.ROOT, "a red Event Roll next year, cards in open space (distance %.2f)", d) : null;
    }

    /** Fly each exposed stack that can move to the nearest shelter its fuel reaches (the fewest Turns). */
    @Override public List<MacroAction> propose(GameState g, int me, GoalContext ctx) {
        List<MacroAction> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        for (String key : List.of("rocket", BernalStack.KALPANA, BernalStack.STANFORD)) {
            if (exposed(g, p, key) == 0 || StateOps.hasMoved(g, key)) continue;
            RocketKit.Ship ship = RocketKit.shipOf(g, me, key, this.ctx);
            if (ship == null || ship.fuelSteps() <= 0) continue;
            Routes rt = RocketKit.routes(this.ctx, ship, ship.node(), ship.fuelSteps(), g.cyclePos);
            if (rt == null) continue;
            RoutePlan best = null;
            for (String node : rt.reachable()) {
                if (!sheltered(g, p, node)) continue;
                RoutePlan r = rt.best(node);
                if (r != null && (best == null || r.turns < best.turns || (r.turns == best.turns && r.hazards < best.hazards))) best = r;
            }
            if (best == null) continue;
            RoutePlan plan = best;
            out.add(new MacroAction("fly the " + key + " into shelter at " + GameData.get().map.name(plan.end), this,
                    ops -> RocketKit.flyTo(ops, this.ctx == null ? null : this.ctx.log(), key, plan, ship.engine()) != Flight.Outcome.NOT_STARTED,
                    RocketKit.legValidity(key, ship.node(), ship.engine().uid()), null));
            if (out.size() >= ctx.maxProposals()) break;
        }
        return out;
    }
}
