package com.hf4all.game.bot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.MoveState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The rules the bot never breaks, whatever the project (layer 5), checked before every command. A hard violation stops
 * the command; a soft one is logged. Every rule has its name and the lesson it comes from (WNIOSKI-GRA3).
 * {@code evidence} carries what the deciding layer knows and the state does not: the route behind a contract bid, the
 * fuel a leg leaves for the return.
 */
public final class Invariants {

    public record Violation(String rule, boolean hard, String message) {}

    /** Evidence key: the {@link ContractEvaluator.Eval} behind a contract auction or bid. */
    public static final String EV_CONTRACT = "contract";
    /** Evidence key: the bid in years is at least this safe deadline. */
    public static final String EV_SAFE_DEADLINE = "safeDeadline";

    private final BotParams params;

    public Invariants(BotParams params) { this.params = params; }

    public List<Violation> check(GameState g, int pi, Cmd c, Map<String, Object> evidence) {
        List<Violation> out = new ArrayList<>();
        Player p = g.players.get(pi);
        switch (c.cmd()) {
            case "movement.step" -> step(g, p, c, out);
            case "contracts.startAuction", "contracts.bid" -> contractNeedsRoute(c, evidence, out);
            case "events.endTurn" -> { handLimit(g, p, out); flareExposure(g, p, out); kreutzExposure(g, p, out); }
            case "ops.boost" -> generatorNotToBernal(g, p, c, out);
            case "actions.buildColony" -> colonyAfterParade(g, p, c, out);
            default -> { }
        }
        return out;
    }

    /* ---------------------------------------------------------------- movement: fuel for the return, FINAO with the last ship */

    private void step(GameState g, Player p, Cmd c, List<Violation> out) {
        if (g.move == null || g.current != p.idx) return;
        MoveState m = g.move;
        String to = c.str(0);
        boolean finao = false;
        if (c.args().size() > 1 && c.args().get(1).isJsonObject()) {
            JsonObject o = c.args().get(1).getAsJsonObject();
            JsonElement f = o.get("finao");
            finao = f != null && !f.isJsonNull() && f.getAsBoolean();
        }
        Movement.MoveOption opt = null;
        for (Movement.MoveOption o : Movement.options(g)) if (o.to.equals(to)) { opt = o; break; }
        if (opt == null || !opt.legal) return; // the engine refuses it anyway
        String key = Movement.craftKey(m);
        Stack s = p.stacks.get(key);
        boolean crewAboard = s != null && s.cards.stream().anyMatch(x -> x.crew != null && x.crew.equals(p.crew));
        boolean bernal = com.hf4all.game.engine.BernalStack.isKey(key);
        boolean lastShip = crewAboard || bernal || !hasOtherSpacecraft(p, key);
        boolean roll = (opt.hazard != null && !Boolean.TRUE.equals(opt.tophat)) || Boolean.TRUE.equals(opt.hazardRoll);
        if (roll && !finao && lastShip && params.hazard.maxPWithoutFinao < 1.0 / 6) {
            out.add(new Violation("finao-last-ship", true, "a Hazard Roll (1/6 loses the stack) without FINAO with " + (crewAboard ? "the Crew aboard" : "the last spacecraft") + " entering " + to + " (WNIOSKI 11)"));
        }
        GameMap map = GameData.get().map;
        GameMap.Node B = map.node(to);
        int fuelAfter = m.fuelAvail - (int) Math.ceil(opt.next.spent - 1e-9);
        int reserve = (int) Math.ceil(m.fuelCons - 1e-9) * params.landing.minBurnsReserve;
        // Entering a lander burn commits the move (it cannot stop there, H5e): when every way on from it is a landing that
        // breaks the liftoff reserve, the reserve is broken here - refusing only the landing would leave the move unfinishable.
        if (B != null && B.land > 0 && Boolean.TRUE.equals(opt.cantStop) && fuelAfter < reserve && !escapes(g, p, key, to, reserve))
            out.add(new Violation("fuel-for-return", true, "entering the lander burn " + to + " would leave " + fuelAfter + " fuel steps, below the reserve of " + reserve + " for the liftoff, and every way on is a landing (WNIOSKI 5)"));
        if (B != null && B.isSite() && Boolean.TRUE.equals(opt.endsMove) && to.equals(com.hf4all.game.bot.goals.Sungrazer.node()) && com.hf4all.game.bot.goals.Sungrazer.yearsToMelt(g) == 0) {
            GameMap.Node here = map.node(m.node);
            boolean committed = here != null && here.land > 0; // on its lander burn the landing is the only way out
            out.add(new Violation("kreutz-perihelion", !committed, "landing on the Kreutz Sungrazer in the year it passes perihelion: the " + key + " stands there at the year's end and melts with it (change 171)"));
        }
        if (B != null && B.isSite() && B.size > 0 && Boolean.TRUE.equals(opt.endsMove) && !StateOps.atBank(p, to)) {
            Site site = g.sites.get(to);
            boolean ownFactory = site != null && site.factory && site.claim != null && site.claim == p.idx;
            // Already on a lander burn the landing is the only way out: refusing it would leave the move unfinishable.
            GameMap.Node here = map.node(m.node);
            boolean committed = here != null && here.land > 0;
            if (!ownFactory) {
                if (fuelAfter < liftoffReserve(g, p, key, B, reserve)) out.add(new Violation("fuel-for-return", !committed, "landing on " + B.name + " would leave " + fuelAfter + " fuel steps, below the reserve of " + reserve + " for the liftoff (WNIOSKI 5)" + (committed ? " - the only way out of the lander burn" : "")));
                if (m.net <= B.size) out.add(new Violation("fuel-for-return", !committed, "landing on " + B.name + " (Size " + B.size + ") with net thrust " + m.net + ": no powered liftoff and no Factory there (WNIOSKI 5)" + (committed ? " - the only way out of the lander burn" : "")));
            }
        }
    }

    /**
     * The fuel steps a landing on {@code site} must leave. None where the stack refuels ({@code RocketKit.needsNoReserve}). Else one Burn of the
     * thriftiest engine of the stack that lifts off from that Size, at most {@code reserve} (the engine that lands).
     */
    private int liftoffReserve(GameState g, Player p, String key, GameMap.Node site, int reserve) {
        Stack s = p.stacks.get(key);
        if (s == null) return reserve;
        if (com.hf4all.game.bot.goals.RocketKit.needsNoReserve(g, p, s, site.id)) return 0;
        int out = reserve;
        try {
            for (Engines.Handle h : Engines.of(g, key)) if (h.net() > site.size) out = Math.min(out, (int) Math.ceil(h.fuelCons() - 1e-9) * params.landing.minBurnsReserve);
        } catch (RuntimeException e) {
            return reserve;
        }
        return out;
    }

    /** On a copy, after the step into the lander burn {@code to}: is there a legal way on that is not a landing below the reserve? */
    private boolean escapes(GameState g, Player p, String key, String to, int reserve) {
        GameState c = com.hf4all.game.bot.Sim.copy(g);
        try {
            Movement.step(c, to, null);
        } catch (RuntimeException e) {
            return true; // the engine decides; nothing to add
        }
        if (c.move == null) return true;
        GameMap map = GameData.get().map;
        for (Movement.MoveOption o : Movement.options(c)) {
            if (!o.legal) continue;
            GameMap.Node n = map.node(o.to);
            boolean landing = n != null && n.isSite() && n.size > 0 && Boolean.TRUE.equals(o.endsMove) && !StateOps.atBank(p, o.to);
            Site st = landing ? c.sites.get(o.to) : null;
            boolean ownFactory = st != null && st.factory && st.claim != null && st.claim == p.idx;
            int left = c.move.fuelAvail - (int) Math.ceil(o.next.spent - 1e-9);
            if (!landing || ownFactory || left >= liftoffReserve(c, p, key, n, reserve)) return true;
        }
        return false;
    }

    private static boolean hasOtherSpacecraft(Player p, String key) {
        for (String k : List.of("rocket", "kalpana", "stanford", "freighter")) {
            if (k.equals(key)) continue;
            Stack s = p.stacks.get(k);
            if (s != null && !s.cards.isEmpty() && !com.hf4all.game.engine.BernalStack.isAnchored(s)) return true;
        }
        return false;
    }

    /* ---------------------------------------------------------------- contracts: only with a route */

    private static void contractNeedsRoute(Cmd c, Map<String, Object> evidence, List<Violation> out) {
        Object ev = evidence == null ? null : evidence.get(EV_CONTRACT);
        if (!(ev instanceof ContractEvaluator.Eval e) || !e.ok()) {
            out.add(new Violation("contract-only-with-route", true, c.cmd() + " without a routed contract plan (WNIOSKI 4)"));
            return;
        }
        if (c.cmd().equals("contracts.bid")) {
            Object sd = evidence.get(EV_SAFE_DEADLINE);
            int years = c.args().size() > 0 && c.args().get(0).isJsonPrimitive() ? c.args().get(0).getAsInt() : -1;
            int safe = sd instanceof Integer i ? i : e.safeDeadline();
            if (years >= 0 && years < safe) out.add(new Violation("contract-only-with-route", true, "bid of " + years + " years is below the safe deadline " + safe + " of " + e.name() + " (WNIOSKI 4)"));
        }
    }

    /* ---------------------------------------------------------------- hand: Budget Cuts in an even yellow year */

    private void handLimit(GameState g, Player p, List<Violation> out) {
        int next = (g.cyclePos + 1) % 12;
        var rules = GameData.get().rules;
        boolean budgetCutsNext = rules.cycle.get(next).event() && "yellow".equals(rules.seasonAt(next));
        if (!budgetCutsNext) return;
        boolean lastOfYear = StateOps.nextPlayer(g) == null;
        if (!lastOfYear && g.current != p.idx) return;
        int patents = Contracts.patentHand(p);
        if (patents > params.hand.maxCardsYellowEven) out.add(new Violation("hand-limit-yellow-even", false, patents + " patent cards in the Hand before a yellow Event Roll (Budget Cuts); the limit is " + params.hand.maxCardsYellowEven + " (WNIOSKI 12)"));
    }

    /* ---------------------------------------------------------------- the Solar Flare: stacks in shelter before a red Event Roll */

    private void flareExposure(GameState g, Player p, List<Violation> out) {
        if (g.current != p.idx || !com.hf4all.game.bot.goals.FlareShelter.flareComing(g, p.idx)) return;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || k.equals("leo")) continue;
            int n = com.hf4all.game.bot.goals.FlareShelter.exposed(p, s.cards, StateOps.stackNode(p, k), params.flare.safeRad);
            if (n > 0) out.add(new Violation("flare-exposed", false, "the " + k + " ends the Turn in open space with " + n + " card(s) a Solar Flare could take (K2d)"));
        }
    }

    /** Change 171: a stack of ours ends the Turn on the Kreutz Sungrazer in the year it passes perihelion - it is decommissioned at the year's end. */
    private static void kreutzExposure(GameState g, Player p, List<Violation> out) {
        String kreutz = com.hf4all.game.bot.goals.Sungrazer.node();
        if (g.current != p.idx || kreutz == null || com.hf4all.game.bot.goals.Sungrazer.yearsToMelt(g) != 0) return;
        for (String k : StateOps.STACKS) if (p.stacks.get(k) != null && kreutz.equals(StateOps.stackNode(p, k)))
            out.add(new Violation("kreutz-perihelion", false, "the " + k + " ends the Turn on the Kreutz Sungrazer, which passes perihelion at the year's end"));
    }

    /* ---------------------------------------------------------------- boost: the Rocket's engine keeps its generator (a thruster parked in LEO flies nothing) */

    private static void generatorNotToBernal(GameState g, Player p, Cmd c, List<Violation> out) {
        if (c.args().isEmpty() || !c.args().get(0).isJsonArray()) return;
        CardDb db = GameData.get().cards;
        boolean bernal = false;
        List<String> gens = new ArrayList<>();
        for (JsonElement e : c.args().get(0).getAsJsonArray()) {
            if (!e.isJsonObject() || !e.getAsJsonObject().has("handIdx")) continue;
            int hi = e.getAsJsonObject().get("handIdx").getAsInt();
            if (hi < 0 || hi >= p.hand.size()) continue;
            String id = p.hand.get(hi);
            String deck = Contracts.isContract(id) ? "contract" : db.deckOf(id);
            if ("bernal".equals(deck)) bernal = true;
            if ("generator".equals(deck)) gens.add(id);
        }
        if (!bernal || gens.isEmpty()) return;
        // A thruster in a stack (or any GW card) that needs a generator and has none Operational: its generator is this one.
        int owned = 0;
        for (String id : p.hand) if ("generator".equals(db.deckOf(id))) owned++;
        boolean starving = false;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            Cards.Analysis an = Cards.analyze(s.cards, GameData.get().map.zoneOf(StateOps.stackNode(p, k)));
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst x = s.cards.get(i);
                if (x.crew != null) continue;
                if ("generator".equals(db.deckOf(x.id))) owned++;
                if (!"rocket".equals(k)) continue; // a thruster parked in LEO or at the Bank flies nothing: only the Rocket's engine keeps its generator
                var st = an.st.get(i);
                if (st.thrust != null && st.hasReq("gen") && !an.supported[i] && !com.hf4all.game.engine.BernalStack.isBernalCard(x)) starving = true;
            }
        }
        for (String id : p.hand) if ("gw".equals(db.deckOf(id))) starving = true;
        if (starving && owned - gens.size() <= 0) out.add(new Violation("generator-not-to-bernal", true, "the only generator would go to the Bernal while an engine needs it (WNIOSKI 9)"));
    }

    /* ---------------------------------------------------------------- colony: the parade first */

    private static void colonyAfterParade(GameState g, Player p, Cmd c, List<Violation> out) {
        boolean byCrew = c.args().isEmpty() || c.args().get(0).isJsonNull();
        if (!byCrew) return;
        CardInst crew = Features.crewCard(p);
        if (crew != null && crew.glory != null) out.add(new Violation("colony-after-parade", true, "the Crew carries the " + crew.glory + " glory chit: a Colony now would be a Tragedy - parade first (WNIOSKI 6)"));
    }
}
