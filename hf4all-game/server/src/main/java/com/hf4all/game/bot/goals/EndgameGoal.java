package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.CubesLeaf;
import com.hf4all.game.bot.goals.leaf.DiscardCardLeaf;
import com.hf4all.game.bot.goals.leaf.RocketFigureLeaf;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "VP now" in the last {@code endgame.years} years (WNIOSKI 17), layer 1 of the goal DAG. The distance is the VP of the conversions
 * still open, each {@code vp(VP)}, so it falls as one is made:
 * <ul>
 *   <li>in the delegates' window, a delegate from every free cube (when one can be elected): 1 each;</li>
 *   <li>on the last year, the Rocket figure on the map: 1 when we have no Rocket stack.</li>
 * </ul>
 * The Colonies are the colonies goal's and the Claims of the last years the claims-and-glory goal's: this goal boosts both (and
 * the second Bernal) LOW / MID. Importance: {@code endgame.priority x (years - yearsLeft + 1) / years}, 1 at most.
 * Boosts: {@code cubes[n]} HIGH, the sale of spare cards in the last {@code endgame.conversionYears} MID, {@code rocket-figure}
 * on the last year, {@code colonies}, {@code dirtside-bernal}, {@code claims-glory}.
 */
public final class EndgameGoal implements Goal {

    public static final String ID = "endgame";

    private final BotParams params;
    private final Currency cur;
    private GoalContext ctx;

    public EndgameGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }

    @Override public int layer() { return STRATEGIC; }

    @Override public void begin(GoalContext ctx) { this.ctx = ctx; }

    /** The cubes free for delegates: free cubes less those the factory network still plans to place. */
    int freeForDelegates(GameState g, int me) {
        int planned = 0;
        if (ctx != null) for (Goal goal : ctx.goals()) if (goal instanceof FactoryNetworkGoal fg) planned = fg.plannedCubes(g, me);
        return Math.max(0, Politics.cubesFree(g, me) - planned);
    }

    /** The delegates' window: once {@code yearsLeft <= free cubes + 2} (one Fundraise a Turn), every free cube is a delegate (1 VP). */
    boolean delegateTime(GameState g, int me) {
        int free = freeForDelegates(g, me);
        return free > 0 && yearsLeft(g) <= free + 2 && !Politics.electable(g, me).isEmpty();
    }

    private static int yearsLeft(GameState g) { return g.config.cycles * 12 - g.year; }

    @Override public boolean active(GameState g, int me) { return yearsLeft(g) <= params.endgame.years; }

    @Override public double importance(GameState g, int me) {
        int y = params.endgame.years;
        return params.endgame.priority * Math.min(1.0, (y - yearsLeft(g) + 1) / (double) Math.max(1, y));
    }

    @Override public double distance(GameState g, int me) {
        double vp = 0;
        if (delegateTime(g, me)) vp += freeForDelegates(g, me);
        if (yearsLeft(g) <= 0 && g.players.get(me).stacks.rocket == null) vp += 1;
        return cur.vp(vp);
    }

    @Override public String status(GameState g, int me) {
        Player p = g.players.get(me);
        String aquas = yearsLeft(g) <= 3 ? ", " + p.aquas + " Aquas unspent" : "";
        return String.format(java.util.Locale.ROOT, "%d delegates%s (distance %.2f)", Politics.delegates(g, me), aquas, distance(g, me));
    }

    @Override public Set<String> boostsTo() {
        return Set.of(CubesLeaf.NAME, DiscardCardLeaf.NAME, RocketFigureLeaf.NAME, ColoniesGoal.ID, DirtsideBernalGoal.ID, ClaimsGloryGoal.ID);
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        out.add(Asks.to(this, params, ClaimsGloryGoal.ID, Map.of(), "the last glory flights"));
        out.add(Asks.to(this, params, ColoniesGoal.ID, Map.of(), "the last Colonies"));
        out.add(Asks.to(this, params, DirtsideBernalGoal.ID, Map.of(), "the second Bernal's VP"));
        if (g.current != me || g.move != null || g.pending != null) return out;
        if (delegateTime(g, me)) out.add(Asks.delegates(this, params, Politics.delegates(g, me) + freeForDelegates(g, me), "Fundraise with a delegate (endgame)"));
        if (yearsLeft(g) <= params.endgame.conversionYears) out.add(Asks.sale(this, params, "endgame: cards into Aquas"));
        if (yearsLeft(g) <= 0) out.add(Asks.to(this, params, RocketFigureLeaf.NAME, Map.of(), "the Rocket figure on the map (the Crew into a Rocket at the Bank)"));
        return out;
    }
}
