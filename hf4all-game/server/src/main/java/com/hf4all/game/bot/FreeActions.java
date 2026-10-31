package com.hf4all.game.bot;

import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.List;

/**
 * Free actions the bot always takes at the start of a Turn, before any plan, on the real game ({@link GoalBot}) and in the
 * simulation ({@link GoalPlanner}) alike: they cost nothing and never compete in the scoring - the Glitch repairs and the
 * Prospectors' free prospects; the glory chit is taken after every flight (the Turn of the landing).
 */
public final class FreeActions {

    private FreeActions() {}

    /**
     * G7: repair every Glitch of ours where a Human of ours stands on the stack's Space (the Crew aboard or Colocated); sent
     * through {@link GameOps#exec} so the invariants and the log see it. Returns the repairs made.
     */
    public static int glitchRepairs(GameOps ops) {
        int n = 0;
        for (String key : StateOps.STACKS) {
            GameState g = ops.state();
            if (g.current != ops.me() || g.move != null || g.pending != null) return n;
            Player p = g.players.get(ops.me());
            Stack s = p.stacks.get(key);
            if (s == null || !s.glitch) continue;
            if (!StateOps.humansAt(g, StateOps.stackNode(p, key)).contains(ops.me())) continue;
            if (ops.exec(Cmd.of("actions.glitchRepair", key).labeled("repair the Glitch (free)"))) n++;
        }
        return n;
    }

    /**
     * 2C1b, "a free prospect always" (the user's rule): for every stack of ours on an unclaimed Site with a Colocated Prospector whose
     * free action is unused this Turn, the free prospect of that Site when the engine allows it ({@link #prospectOption}). Returns
     * the prospects made; the commands carry the label for the log.
     */
    public static int freeProspects(GameOps ops) {
        int n = 0;
        for (String key : StateOps.STACKS) {
            GameState g = ops.state();
            if (g.current != ops.me() || g.move != null || g.pending != null) return n;
            Player p = g.players.get(ops.me());
            String node = p.stacks.get(key) == null ? null : StateOps.stackNode(p, key);
            if (node == null || Colonists.freeUnused(g, p, node, "prospector") == null) continue;
            Site s = g.sites.get(node);
            if (s != null && (s.claim != null || s.busted)) continue;
            Integer opt = prospectOption(g, ops.me(), node);
            if (opt == null) continue;
            Cmd c = Cmd.of("ops.prospect", opt, List.of(node), false, null, null, true).labeled("the Prospector's free prospect of " + GameData.get().map.name(node) + " (2C1b)");
            if (ops.exec(c)) n++;
        }
        return n;
    }

    /**
     * The glory chit (G4): our Crew landed this Turn as the first Humans on a Site whose zone's chit is still on the map, and carries
     * none - it takes the chit (a free action; the parade at the Bank scores it). Returns whether it did.
     */
    public static boolean gloryPickup(GameOps ops) {
        GameState g = ops.state();
        if (g.current != ops.me() || g.move != null || g.pending != null || g.turn.gloryEligible == null) return false;
        Player p = g.players.get(ops.me());
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc == null || loc.pi() != ops.me() || !g.turn.gloryEligible.equals(loc.node())) return false;
        com.hf4all.game.model.CardInst crew = p.stacks.get(loc.key()).cards.get(loc.idx());
        if (crew.glory != null || !Boolean.TRUE.equals(g.glory.get(GameData.get().map.zoneOf(loc.node())))) return false;
        return ops.exec(Cmd.of("actions.loadGlory").labeled("take the glory chit at " + GameData.get().map.name(loc.node()) + " (free)"));
    }

    /**
     * The prospect option with the lowest (best) ISRU reading that targets Site {@code site}, or null: none, or Luna while we are
     * not the 1st Player (WNIOSKI 18).
     */
    public static Integer prospectOption(GameState g, int me, String site) {
        if (site == null || !GameData.get().map.isSite(site) || (Operations.isLuna(site) && g.firstPlayer != me)) return null;
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(g);
        Integer best = null;
        for (int i = 0; i < opts.size(); i++) {
            Operations.ProspectOpt o = opts.get(i);
            if (!o.targets.contains(site)) continue;
            if (best == null || o.isru < opts.get(best).isru) best = i;
        }
        return best;
    }

    /** Is {@code key} a glitched stack of ours with no Human of ours on its Space? */
    public static boolean needsVisit(GameState g, int me, String key) {
        Player p = g.players.get(me);
        Stack s = p.stacks.get(key);
        return s != null && s.glitch && !StateOps.humansAt(g, StateOps.stackNode(p, key)).contains(me);
    }

    /** The keys of our glitched stacks. */
    public static List<String> glitched(GameState g, int me) {
        Player p = g.players.get(me);
        return StateOps.STACKS.stream().filter(k -> p.stacks.get(k) != null && p.stacks.get(k).glitch).toList();
    }
}
