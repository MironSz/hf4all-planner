package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Mobile;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Epic Hazard (Module 1, 1A6) and Space Elevators (1B9).
 *
 * <p>A Space Elevator joins the two Spaces of one entry of {@code Rules.elevators} (the board's elevator icons; either end
 * may be a Lagrange or barycenter Space, only Sites can be industrialized). To build one, one end must be industrialized
 * (a Factory there, anyone's) and the player needs a cube at the other end: their Factory cube on a Claim, their Freighter's
 * big cube (the Freighter Stack) or a Mobile Factory. The Epic Hazard Operation then makes a Hazard Roll (a 1 fails) unless
 * FINAO is paid; on a failure the unit is decommissioned involuntarily and nothing is built. The Operation is spent either way.
 * Success: the elevator joins {@code GameState.elevators}, and every unclaimed Site it connects (a Busted one too) gets the
 * builder's Claim; a foreign Claim stays (Claim Jumping, G4, remains a separate free action).
 *
 * <p>Benefits (1B9c): the players with a Factory at an end may, as a free action, cargo transfer cards and FTs between the
 * player's stacks at the two Spaces ({@link Actions#transfer(GameState, String, String, List, int, int, String, Integer)})
 * and move a Mobile Factory across ({@link #moveCube}); another player can be given the privilege, which the table models
 * like the other permissions: the Factory owner's permission is named in the call. A Factory connected by an elevator has its
 * stock price doubled in the endgame scoring (1B9d, {@code Events.score}). An elevator none of whose ends is industrialized at
 * the end of a Turn is destroyed ({@link #destroyUnsupported}, 1B9f).
 *
 * <p>Interpretations: a Factory cube that is the unit must not be under a Colony (Colonies are permanent, it could not be
 * discarded); the big cube performing it is the Freighter Stack, whose Freighter card is decommissioned on a failure
 * (1B7: Cargo to an Outpost, a promoted Freighter asks 1B7a); carried Mobile Factories are not moved by an elevator.
 * MODULE 2 HOOK: the GEO Space Elevator (1B9e) is not in {@code Rules.elevators}; anchoring the GEO Elevator Bernal builds it.
 */
public final class Elevators {

    private Elevators() {}

    private static GameMap map() { return GameData.get().map; }
    private static Player me(GameState g) { return g.players.get(g.current); }

    public static List<Rules.Elevator> all() { return GameData.get().rules.elevators; }

    public static Rules.Elevator get(String id) {
        for (Rules.Elevator e : all()) if (e.id().equals(id)) return e;
        return null;
    }

    public static boolean built(GameState g, String id) { return g.elevators != null && g.elevators.contains(id); }

    /** The other end of the elevator, or null if {@code node} is not one of its ends. */
    public static String otherEnd(Rules.Elevator e, String node) {
        if (e.a().equals(node)) return e.b();
        if (e.b().equals(node)) return e.a();
        return null;
    }

    /** Is there a Factory (anyone's) at {@code node}: the Space is industrialized (1B9)? */
    public static boolean industrialized(GameState g, String node) {
        Site s = g.sites.get(node);
        return s != null && s.factory;
    }

    /** Is {@code node} an end of a built Space Elevator (its Factory's stock price is doubled, 1B9d)? */
    public static boolean connected(GameState g, String node) {
        if (g.elevators == null) return false;
        for (String id : g.elevators) {
            Rules.Elevator e = get(id);
            if (e != null && (e.a().equals(node) || e.b().equals(node))) return true;
        }
        return false;
    }

    /* ------------------------------------------------------------- Epic Hazard: building (1A6, 1B9) */

    /** A cube of the player that can perform the Epic Hazard: its key, where it stands and what it is. */
    public static final class Unit {
        public String key;
        public String node;
        public String label;
    }

    /** An elevator the current player can build now, with the cubes that can perform the Epic Hazard. */
    public static final class Opt {
        public String elevator;
        public String name;
        public String a;
        public String b;
        public List<Unit> units = new ArrayList<>();
    }

    private static Unit unit(String key, String node, String label) {
        Unit u = new Unit();
        u.key = key;
        u.node = node;
        u.label = label;
        return u;
    }

    /**
     * The player's cubes at {@code end} that may perform the Epic Hazard (1B9): the Factory cube on their own Claim (not
     * under a Colony), the Freighter Stack's big cube and the Mobile Factories off a Claim.
     */
    private static List<Unit> unitsAt(GameState g, Player p, String end) {
        List<Unit> out = new ArrayList<>();
        Site s = g.sites.get(end);
        if (s != null && s.factory && s.claim != null && s.claim == p.idx && !Boolean.TRUE.equals(s.big) && !s.colony) {
            out.add(unit("factory:" + end, end, "Factory cube"));
        }
        if (p.stacks.freighter != null && end.equals(p.stacks.freighter.node)) out.add(unit(FreighterStack.KEY, end, "Freighter (big cube)"));
        if (p.stacks.mobile != null) for (Mobile m : p.stacks.mobile) if (end.equals(m.node)) out.add(unit(m.id, end, "Mobile Factory"));
        if (StateOps.hasModule(g, "m2")) {
            for (Colonists.Held h : Colonists.inPlay(p)) {
                if (!end.equals(StateOps.stackNode(p, h.key()))) continue;
                if (Colonists.hasKey(h.card(), "elevatorFreighter")) out.add(unit("colonist:" + h.card().uid, end, "Martian Assembly (acts as a Freighter)")); // 2C4
                if (Colonists.hasKey(h.card(), "epicFree")) out.add(unit("iceworms:" + h.card().uid, end, "Iceworms (free action, never decommissioned)")); // 2C4
            }
        }
        return out;
    }

    /** The Space Elevators the current player could build now (1B9): one end industrialized, one of their cubes at the other. */
    public static List<Opt> options(GameState g) {
        List<Opt> out = new ArrayList<>();
        if (!StateOps.hasModule(g, "m1")) return out;
        Player p = me(g);
        for (Rules.Elevator e : all()) {
            if (e.module() != null || built(g, e.id())) continue; // the GEO Space Elevator is built by anchoring a Bernal, not by an Epic Hazard (1B9e)
            Opt o = new Opt();
            o.elevator = e.id();
            o.name = e.name();
            o.a = e.a();
            o.b = e.b();
            for (String end : List.of(e.a(), e.b())) {
                if (industrialized(g, otherEnd(e, end))) o.units.addAll(unitsAt(g, p, end));
            }
            if (!o.units.isEmpty()) out.add(o);
        }
        return out;
    }

    /** Why the player cannot build elevator {@code e} with their cube at {@code end}, or null. */
    private static String problem(GameState g, Player p, Rules.Elevator e) {
        if (built(g, e.id())) return "The " + e.name() + " Space Elevator is already built.";
        boolean ind = industrialized(g, e.a()) || industrialized(g, e.b());
        if (!ind) return "Neither end of the " + e.name() + " Space Elevator is industrialized (1B9): one of them needs a Factory.";
        return "You have no cube (Factory, Freighter or Mobile Factory) at the end opposite an industrialized one (1B9).";
    }

    /**
     * The Epic Hazard Operation (1A6) that builds the Space Elevator {@code elevatorId} (1B9) with the cube {@code unitKey}
     * (one of {@link #options}: {@code "factory:<site>"}, {@code "freighter"} or {@code "mf:<id>"}). FINAO avoids the roll.
     */
    public static void epicHazard(GameState g, String elevatorId, String unitKey, boolean finao) {
        boolean free = unitKey != null && unitKey.startsWith("iceworms:") || Colonists.has(g, me(g), "elevatorFree"); // Iceworms (2C4) / Space Jockeys (M4): a free action
        if (free) Actions.requireFree(g); else Operations.requireOp(g);
        check(StateOps.hasModule(g, "m1"), "Epic Hazard is a Module 1 Operation (1A6).");
        Player p = me(g);
        Rules.Elevator e = get(elevatorId);
        check(e != null, "There is no Space Elevator " + elevatorId + " on the map (1B9a).");
        Opt opt = null;
        for (Opt o : options(g)) if (o.elevator.equals(elevatorId)) opt = o;
        check(opt != null, problem(g, p, e));
        Unit unit = null;
        for (Unit u : opt.units) if (u.key.equals(unitKey)) unit = u;
        check(unit != null, "That cube cannot build the " + e.name() + " Space Elevator: it must stand at one end while the other end is industrialized (1B9).");
        if (finao) War.requireNoFinao(g);
        if (finao) check(Actions.finaoPurse(g, p, true) >= Actions.epicFinaoCost(g, p), "FINAO costs " + Actions.epicFinaoCost(g, p) + " " + Actions.finaoUnit(g) + "(s).");
        if (!free) Operations.done(g, "epicHazard");
        String where = map().name(e.a()) + " - " + map().name(e.b());
        Dice.log(g, p.name + " attempts the Epic Hazard to build the " + e.name() + " Space Elevator (" + where + ") with a " + unit.label.toLowerCase(java.util.Locale.ROOT) + " at " + map().name(unit.node) + " (1A6).");
        boolean failed = false;
        if (finao) {
            int cost = Actions.epicFinaoCost(g, p);
            Actions.payFinao(g, p, cost, true);
            Dice.log(g, p.name + " pays " + cost + " " + Actions.finaoUnit(g) + (cost == 1 ? "" : "s") + " for FINAO (Epic Hazard).", p.idx, null);
        } else {
            failed = Dice.d6(g, "Epic Hazard Roll", p.idx) == 1;
        }
        if (failed) {
            Dice.log(g, "Epic Hazard failed! The " + e.name() + " Space Elevator is not built and " + p.name + "'s " + unit.label.toLowerCase(java.util.Locale.ROOT) + " is decommissioned (1A6a).", p.idx, "bad");
            if (!free) loseUnit(g, p, unit); // Iceworms are not decommissioned when the Epic Hazard fails (2C4)
            return;
        }
        if (g.elevators == null) g.elevators = new ArrayList<>();
        g.elevators.add(e.id());
        Dice.log(g, "The " + e.name() + " Space Elevator is built between " + where + "!", p.idx, "good");
        for (String end : List.of(e.a(), e.b())) claimEnd(g, p, end);
    }

    /** Skyhook (4B4f): build the Space Elevator {@code id} for the player without a Hazard Roll; both ends are claimed as 1B9b says. */
    static void buildFree(GameState g, Player p, String id) {
        Rules.Elevator e = get(id);
        if (e == null || built(g, id)) return;
        if (g.elevators == null) g.elevators = new ArrayList<>();
        g.elevators.add(id);
        Dice.log(g, "The " + e.name() + " Space Elevator is built between " + map().name(e.a()) + " and " + map().name(e.b()) + " (Skyhook, no Hazard Roll)!", p.idx, "good");
        for (String end : List.of(e.a(), e.b())) claimEnd(g, p, end);
    }

    /** 1B9b: an unclaimed Site the elevator connects gets the builder's Claim, a Busted one too (the red disk is replaced). */
    private static void claimEnd(GameState g, Player p, String end) {
        if (!map().isSite(end)) return;
        Site s = StateOps.site(g, end);
        if (s.claim != null) return;
        if (StateOps.claimDisksUsed(g, p.idx) >= 9) {
            Dice.log(g, p.name + " has no Claim disk left for " + map().name(end) + " (G4a).", p.idx, null);
            return;
        }
        s.claim = p.idx;
        boolean busted = s.busted;
        s.busted = false;
        Dice.log(g, p.name + " claims " + map().name(end) + " with the Space Elevator" + (busted ? " (the Busted marker is replaced by their Claim disk)" : "") + " (1B9b).", p.idx, "good");
    }

    /** 1A6a: the unit that failed the Epic Hazard suffers involuntary Decommission. */
    private static void loseUnit(GameState g, Player p, Unit u) {
        if (u.key.startsWith("factory:")) {
            Site s = g.sites.get(u.node);
            GameEvents.factoryLost(g, u.node, "epic hazard");
            s.factory = false;
            String spec = map().node(u.node).spec;
            Dice.log(g, p.name + "'s Factory cube on " + map().name(u.node) + " is discarded: the " + spec + " stock price is now " + StateOps.stockPrice(g, spec) + ".", p.idx, "bad");
            if (g.booms == null) g.booms = new ArrayList<>();
            g.booms.add(new GameState.Boom(p.idx, u.key, u.node, "Factory cube", "epic hazard"));
        } else if (u.key.startsWith("colonist:")) {
            Colonists.Held h = Colonists.find(p, Integer.parseInt(u.key.substring(9)));
            if (h != null) { Actions.decommission(g, p.idx, h.key(), h.idx(), Actions.Decom.of(true, false, "epic hazard")); StateOps.cleanupStacks(g, p); }
        } else if (u.key.equals(FreighterStack.KEY)) {
            Stack fs = p.stacks.freighter;
            int i = FreighterStack.indexOfCard(fs.cards);
            Actions.decommission(g, p.idx, FreighterStack.KEY, i, Actions.Decom.of(true, false, "epic hazard"));
            StateOps.cleanupStacks(g, p);
        } else {
            MobileFactory.lose(g, p, u.key, "epic hazard");
        }
    }

    /* ------------------------------------------------------------- benefits (1B9c) and endgame (1B9d, 1B9f) */

    /** The players with a Factory at one of the elevator's ends: who may cross it as a free action (1B9c). */
    public static List<Integer> holders(GameState g, Rules.Elevator e) {
        List<Integer> out = new ArrayList<>();
        for (String end : List.of(e.a(), e.b())) {
            Site s = g.sites.get(end);
            if (s != null && s.factory && s.claim != null && !out.contains(s.claim)) out.add(s.claim);
        }
        return out;
    }

    /** A built elevator as the client shows it: its ends, who owns a Factory at an end, and whether the player may cross it unasked. */
    public static final class Info {
        public String id;
        public String name;
        public String a;
        public String b;
        public List<Integer> holders;
        public boolean mine;
    }

    public static List<Info> built(GameState g, Player p) {
        List<Info> out = new ArrayList<>();
        if (g.elevators == null) return out;
        for (String id : g.elevators) {
            Rules.Elevator e = get(id);
            if (e == null) continue;
            Info i = new Info();
            i.id = e.id();
            i.name = e.name();
            i.a = e.a();
            i.b = e.b();
            i.holders = holders(g, e);
            i.mine = i.holders.contains(p.idx) || Politics.treaty(g, p.idx); // Freedom To Roam Treaty: no permission needed
            out.add(i);
        }
        return out;
    }

    /**
     * May the current player cross elevator {@code elevatorId} from {@code from} (1B9c)? Returns the far end. A Factory owner
     * at an end may; any other player needs a Factory owner's permission, named by {@code by} (a negotiated privilege).
     */
    static String crossing(GameState g, Player p, String elevatorId, String from, Integer by) {
        Rules.Elevator e = get(elevatorId);
        check(e != null && built(g, elevatorId), "That Space Elevator is not built.");
        String to = from == null ? null : otherEnd(e, from);
        check(to != null, "The stack is not at an end of the " + e.name() + " Space Elevator.");
        List<Integer> holders = holders(g, e);
        if (!holders.contains(p.idx) && Politics.treaty(g, p.idx)) {
            Dice.log(g, p.name + " uses the " + e.name() + " Space Elevator (Freedom To Roam Treaty).");
        } else if (!holders.contains(p.idx)) {
            check(by != null && by != p.idx && holders.contains(by),
                    "Using the " + e.name() + " Space Elevator needs a Factory at one of its ends or the permission of a player who has one (1B9c).");
            Dice.log(g, g.players.get(by).name + " permits " + p.name + " to use the " + e.name() + " Space Elevator (1B9c).");
        }
        return to;
    }

    /**
     * 1B9c: move a Mobile Factory (an entry off a Claim) from one end of the elevator to the other as a free action (not a move,
     * H1b is unaffected). On a free own Claim it becomes a Factory there (1B6c).
     */
    public static void moveCube(GameState g, String elevatorId, String cubeKey, Integer by) {
        Actions.requireFree(g);
        Player p = me(g);
        check(MobileFactory.isEntryKey(cubeKey) && p.stacks.get(cubeKey) instanceof Mobile, "Pick one of your Mobile Factories off a Claim.");
        Mobile m = (Mobile) p.stacks.get(cubeKey);
        String to = crossing(g, p, elevatorId, m.node, by);
        m.node = to;
        Dice.log(g, p.name + " sends a Mobile Factory through the " + get(elevatorId).name() + " Space Elevator to " + map().name(to) + " (1B9c).");
        MobileFactory.arrived(g, p, cubeKey);
    }

    /**
     * 1B9e, 2B4i (Modules 1 + 2): the Space Elevator "GEO" between Earth - the Earth has no Space of its own, LEO stands for it, the stick lies on the icon
     * between them - and the GEO Home Orbit (node 96), built when the GEO Elevator Bernal is anchored there (after its Epic Hazard, no other requirement).
     * It is not removed if that Bernal is unanchored (1B9f); it has no Factory ends, so it is never destroyed and gives no stock-price doubling.
     */
    public static void buildGeo(GameState g, Player p) {
        if (built(g, "geo")) return;
        if (g.elevators == null) g.elevators = new ArrayList<>();
        g.elevators.add("geo");
        Dice.log(g, p.name + " anchors the GEO Elevator Bernal in GEO: the GEO Space Elevator is built between Earth (LEO) and GEO (1B9e)!", p.idx, "good");
    }

    /**
     * 2B4i: a player with a Home Bernal anchored at GEO may boost to it without doubling the cost while the GEO Space Elevator stands, with the permission of
     * the owner of the GEO Elevator Bernal card (a card in play or in a Hand of another player); {@code permission} = the mover claims it (N6).
     */
    public static boolean geoBoostPermitted(GameState g, Player p, boolean permission) {
        if (!built(g, "geo") || !permission) return false;
        String home = BernalStack.homeKey(p);
        if (home == null || !BernalAbilities.GEO.equals(p.stacks.get(home).node)) return false;
        for (Player q : g.players) {
            if (q == p) continue;
            if (q.hand.contains("M2B178")) return true;
            for (String k : StateOps.STACKS) if (q.stacks.get(k) != null && q.stacks.get(k).cards.stream().anyMatch(c -> c.crew == null && "M2B178".equals(c.id))) return true;
        }
        return false;
    }

    /** 1B9f: at the end of a Turn an elevator with neither end industrialized is destroyed. */
    public static void destroyUnsupported(GameState g) {
        if (g.elevators == null) return;
        for (String id : new ArrayList<>(g.elevators)) {
            Rules.Elevator e = get(id);
            if (e != null && e.module() != null) continue; // 1B9f: the GEO elevator has no Factory ends - it stays (also when its Bernal is unanchored)
            if (e == null || industrialized(g, e.a()) || industrialized(g, e.b())) continue;
            g.elevators.remove(id);
            Dice.log(g, "The " + e.name() + " Space Elevator is destroyed: neither of its ends is industrialized (1B9f).", null, "bad");
        }
        if (g.elevators.isEmpty()) g.elevators = null;
    }
}
