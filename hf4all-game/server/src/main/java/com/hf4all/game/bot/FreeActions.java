package com.hf4all.game.bot;

import com.hf4all.game.bot.goals.GwRocketGoal;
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
            Integer opt = s != null && (s.claim != null || s.busted) ? null : prospectOption(g, ops.me(), node);
            if (opt != null) {
                Cmd c = Cmd.of("ops.prospect", opt, List.of(node), false, null, null, true).labeled("the Prospector's free prospect of " + GameData.get().map.name(node) + " (2C1b)");
                if (ops.exec(c)) n++;
                continue;
            }
            // A raygun of this stack prospects every Site in reach from orbit (I6a), as the Prospector's free action too (2026-11-08).
            Integer ray = raygunOption(g, ops.me(), key);
            if (ray == null) continue;
            List<String> ids = com.hf4all.game.bot.goals.ProspectOdds.order(g, ops.me(), node, raygunTargets(g, ops.me(), ray), true, t -> true);
            Cmd c = Cmd.of("ops.prospect", ray, ids, false, null, ids, true).labeled("the Prospector's free prospect of " + ids.size() + " Sites from " + GameData.get().map.name(node) + " with the raygun (2C1b, I6a)");
            if (ops.exec(c)) n++;
        }
        return n;
    }

    /**
     * The mandatory isotope refuel (change 154, the user's rule of 2026-11-09: "Po zbudowaniu operacyjnego GW dodaj krok obligatoryjnego
     * tankowania minimum 3 IF"): the Rocket with an Operational GW, fewer than {@link GwRocketGoal#MIN_ISOTOPE_FTS} isotope FTs aboard (tank and
     * cargo) and an isotope refuel where it stands takes it before anything else this Turn - its Operation (G1c, I5). Returns whether it did.
     */
    public static boolean isotopeRefuel(GameOps ops) { return isotopeRefuel(ops, null); }

    /**
     * {@link #isotopeRefuel(GameOps)}; with {@code params.projects.gw.promoteFirst} (GT-14) it waits while the engine offers our GW's
     * promotion where it stands ({@link com.hf4all.game.bot.goals.leaf.PromoteLeaf#promotable}) - the refuel comes the Turn after.
     */
    public static boolean isotopeRefuel(GameOps ops, BotParams params) {
        GameState g = ops.state();
        if (g.current != ops.me() || g.move != null || g.pending != null || g.turn == null || g.turn.op != null) return false;
        Player p = g.players.get(ops.me());
        Stack s = p.stacks.rocket;
        if (s == null || !FuelPump.hasGw(s) || !GwRocketGoal.operational(g, ops.me())) return false;
        // change 156: skipped near the end, when the refuels short of 3 and GwRocketGoal.USE_YEARS of flying no longer fit
        if (GwRocketGoal.isotopeTarget(g, s) < GwRocketGoal.MIN_ISOTOPE_FTS || FuelPump.isotopes(s) >= GwRocketGoal.MIN_ISOTOPE_FTS - 1e-9) return false;
        if (params != null && params.projects.gw.promoteFirst && com.hf4all.game.bot.goals.leaf.PromoteLeaf.promotable(g, ops.me(), params)) return false;
        List<com.hf4all.game.engine.Operations.RefuelOpt> opts = com.hf4all.game.engine.Operations.refuelOptions(g);
        for (int i = 0; i < opts.size(); i++) {
            com.hf4all.game.engine.Operations.RefuelOpt o = opts.get(i);
            if (!"rocket".equals(o.key) || !"isotope".equals(o.grade)) continue;
            if (!ops.exec(Cmd.of("ops.refuel", i, "rocket", false, null).labeled("the mandatory isotope refuel: " + String.format(java.util.Locale.ROOT, "%.1f", FuelPump.isotopes(s))
                    + " of " + GwRocketGoal.MIN_ISOTOPE_FTS + " isotope FTs aboard the Operational GW"))) return false;
            FuelPump.to(ops, "rocket", "isotope");
            return true;
        }
        return false;
    }

    /**
     * Isotope FTs carried as cargo by a stack of ours with a GW/TW thruster become its Fuel (G2a, a free action) once its tank holds no other
     * grade: an empty tank, or isotope Fuel already (2026-11-08: water in the tank would mix them down to water, F4d, and the GW burns only
     * isotopes, so {@link com.hf4all.game.bot.goals.leaf.RefuelLeaf} keeps them as cargo until the water is burnt). Returns the conversions made.
     */
    public static int isotopeFuel(GameOps ops) {
        int n = 0;
        for (String key : StateOps.STACKS) {
            GameState g = ops.state();
            if (g.current != ops.me() || g.move != null || g.pending != null) return n;
            if (!StateOps.isFueled(key)) continue;
            Player p = g.players.get(ops.me());
            Stack s = p.stacks.get(key);
            if (s == null || s.isoFtsOr0() <= 0 || s.cards.stream().noneMatch(com.hf4all.game.engine.Isotope::isGw)) continue;
            boolean clean = s.fuel == null || com.hf4all.game.engine.FuelTrack.fuelSteps(s.fuel) <= 0 || "isotope".equals(s.fuel.grade);
            if (!clean) continue;
            if (ops.exec(Cmd.of("actions.ftToFuel", s.isoFtsOr0(), "isotope", key).labeled("the isotope FTs become the " + key + "'s Fuel (G2a)"))) n++;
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
     * 2C1b free Prospector promotions: promotes any eligible stack card using a Colocated Prospector's free action,
     * skipping GW cards whose Purple-Side TW lacks operational supports. Returns promotions executed.
     */
    public static int freePromotions(GameOps ops) {
        int n = 0;
        for (int guard = 0; guard < 6; guard++) {
            GameState g = ops.state();
            int me = ops.me();
            if (g.current != me || g.move != null || g.pending != null) return n;
            Player p = g.players.get(me);
            List<com.hf4all.game.engine.Promotion.Opt> opts = com.hf4all.game.engine.Promotion.options(g);
            int picked = -1;
            String label = null;
            for (int i = 0; i < opts.size(); i++) {
                com.hf4all.game.engine.Promotion.Opt o = opts.get(i);
                if (o.owner != null || o.block != null) continue;
                if (!com.hf4all.game.bot.goals.ColonistUse.freeProspector(g, me, o.node)) continue;
                com.hf4all.game.model.CardInst card = p.stacks.get(o.key).cards.get(o.idx);
                if (com.hf4all.game.engine.Isotope.isGw(card)
                        && com.hf4all.game.bot.goals.PromotionsGoal.supportShare(g, me, card) > 0) continue;
                picked = i;
                label = "free Prospector promotion of " + GameData.get().cards.def(card.id).front().name + " at " + GameData.get().map.name(o.node);
                break;
            }
            if (picked < 0) return n;
            if (!ops.exec(Cmd.of("ops.promote", picked, null, true).labeled(label))) return n;
            n++;
        }
        return n;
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

    /** The raygun prospect option of stack {@code key} with the lowest ISRU and some target (Luna only as the 1st Player), or null. */
    public static Integer raygunOption(GameState g, int me, String key) {
        List<Operations.ProspectOpt> opts = Operations.prospectOptions(g);
        Integer best = null;
        for (int i = 0; i < opts.size(); i++) {
            Operations.ProspectOpt o = opts.get(i);
            if (!o.raygun || !key.equals(o.key) || raygunTargets(g, me, i).isEmpty()) continue;
            if (best == null || o.isru < opts.get(best).isru) best = i;
        }
        return best;
    }

    /** The targets of prospect option {@code opt}, Luna only as the 1st Player (WNIOSKI 18). */
    static List<String> raygunTargets(GameState g, int me, int opt) {
        List<String> out = new java.util.ArrayList<>();
        for (String id : Operations.prospectOptions(g).get(opt).targets) if (!Operations.isLuna(id) || g.firstPlayer == me) out.add(id);
        return out;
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
