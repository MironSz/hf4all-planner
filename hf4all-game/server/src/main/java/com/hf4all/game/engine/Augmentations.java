package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Module 4 (Exodus) augmentations (4A4, 4C3-4C7; the rules printed in blue: Modules 1 and 2 with Module 4): the six augmentation chits, the implant Operation, the
 * parenthood (child chit) cycle, and the abilities of the chits.
 *
 * <p>State: {@code CardInst.aug} (a list of "shape:face" on a Colonist card, {@code f} / {@code b} = the face of the chit tile that is up), {@code Player.child}. A player's
 * Reserve is every shape that is not on one of their Colonists, so a chit returns to it with the card (decommission, colonization, juggling, 4C6c) without any bookkeeping.
 * Faces: goo f = +1 Hydration, goo b = C-type ET production; wardens f = raygun 1, b = buggy 2; life-support f = +1 delegate move, b = parenthood; jars f = Mass 0,
 * b = FT pays FINAO; batteries f = pulse generator, b = exotic reactor; engine f = +1 isotope refuel, b = +2 Aquas.
 */
public final class Augmentations {

    private Augmentations() {}

    public static final List<String> SHAPES = List.of("goo", "wardens", "lifesupport", "jars", "batteries", "engine");
    public static final String PARENTHOOD = "lifesupport:b", DELEGATE_MOVE = "lifesupport:f";
    /** Abilities and privileges that double refueling are capped at 14 FTs of Aqua or 4 FTs of Isotopes (4A8; the user's ruling: the rule sentence, not the 9 / 3 of the examples). */
    public static final int WATER_CAP = 14, ISOTOPE_CAP = 4;

    /** Do the augmentations exist in this game: Module 4 with Modules 1 and 2 (the blue-font rules)? */
    public static boolean on(GameState g) { return StateOps.hasModule(g, "m4") && StateOps.hasModule(g, "m1") && StateOps.hasModule(g, "m2"); }

    public static String shape(String aug) { return aug.substring(0, aug.indexOf(':')); }

    public static List<String> of(CardInst c) { return c == null || c.aug == null ? List.of() : c.aug; }

    /** The shapes of the chits on the card. */
    public static List<String> shapesOf(CardInst c) { List<String> out = new ArrayList<>(); for (String a : of(c)) out.add(shape(a)); return out; }

    public static boolean augmented(CardInst c) { return c != null && c.aug != null && !c.aug.isEmpty(); }

    public static boolean has(CardInst c, String aug) { return c != null && c.aug != null && c.aug.contains(aug); }

    /** The Colonists of the player in stacks at exactly this Space. */
    public static List<Colonists.Held> colonistsAt(Player p, String node) {
        List<Colonists.Held> out = new ArrayList<>();
        for (Colonists.Held h : Colonists.inPlay(p)) if (node.equals(StateOps.stackNode(p, h.key()))) out.add(h);
        return out;
    }

    /** Colonists Colocated with {@code node} in the sense of 2C1: at the Space, or at the Anchored Bernal it is a Dirtside of. */
    static List<Colonists.Held> colocated(GameState g, Player p, String node) {
        java.util.Set<String> nodes = Colonists.colocatedNodes(g, p, node);
        List<Colonists.Held> out = new ArrayList<>();
        for (Colonists.Held h : Colonists.inPlay(p)) if (nodes.contains(StateOps.stackNode(p, h.key()))) out.add(h);
        return out;
    }

    /** Does a Colonist of the player Colocated with {@code node} carry this chit face? */
    static boolean colocatedHas(GameState g, Player p, String node, String aug) {
        if (!on(g) || node == null) return false;
        for (Colonists.Held h : colocated(g, p, node)) if (has(h.card(), aug)) return true;
        return false;
    }

    /** Does any Colonist of the player carry this chit face (effects that apply anywhere)? */
    static boolean anywhere(GameState g, Player p, String aug) {
        if (!on(g)) return false;
        for (Colonists.Held h : Colonists.inPlay(p)) if (has(h.card(), aug)) return true;
        return false;
    }

    /** The shapes on the Colonists of the player (the chits out of the Reserve). */
    public static Set<String> used(Player p) {
        Set<String> out = new LinkedHashSet<>();
        for (Colonists.Held h : Colonists.inPlay(p)) for (String a : of(h.card())) out.add(shape(a));
        return out;
    }

    /** The shapes still in the player's Reserve (4C3a). */
    public static List<String> reserve(Player p) {
        Set<String> u = used(p);
        List<String> out = new ArrayList<>();
        for (String s : SHAPES) if (!u.contains(s)) out.add(s);
        return out;
    }

    /** The chit of this shape on one of the player's Colonists: its Colonist, or null. */
    private static Colonists.Held holder(Player p, String shape) {
        for (Colonists.Held h : Colonists.inPlay(p)) for (String a : of(h.card())) if (shape(a).equals(shape)) return h;
        return null;
    }

    /* ---------------------------------------------------------------------------------------------- derived card properties */

    /** The effect of the chits on the stats of a Colonist card: Mass 0 (jars), an on-board pulse generator or exotic reactor (batteries), a raygun / buggy platform (wardens). */
    static void applyStats(CardInst inst, CardStats s) {
        for (String a : inst.aug) {
            switch (a) {
                case "jars:f" -> s.mass = 0;
                case "batteries:f" -> s.prov = withProv(s.prov, "gen", "pulsed");
                case "batteries:b" -> s.prov = withProv(s.prov, "reactor", "exotic");
                case "wardens:f" -> s.isru = platform(s.isru, 1, "raygun");
                case "wardens:b" -> s.isru = platform(s.isru, 2, "buggy");
                default -> { }
            }
        }
    }

    private static CardDb.Prov withProv(CardDb.Prov old, String what, String kind) {
        CardDb.Prov p = new CardDb.Prov();
        p.gen = old != null && old.gen != null ? new ArrayList<>(old.gen) : new ArrayList<>();
        p.reactor = old != null && old.reactor != null ? new ArrayList<>(old.reactor) : new ArrayList<>();
        List<String> l = "gen".equals(what) ? p.gen : p.reactor;
        if (!l.contains(kind)) l.add(kind);
        return p;
    }

    /** The platform an augmentation adds: it is taken when the Colonist has none of its own, or when it is the lower ISRU of the two (a platform works at Sites with Hydration at least its ISRU). */
    private static CardDb.Isru platform(CardDb.Isru own, int r, String kind) {
        if (own != null && own.r <= r) return own;
        CardDb.Isru i = new CardDb.Isru();
        i.r = r;
        i.k = kind;
        return i;
    }

    /* ---------------------------------------------------------------------------------------------- abilities used by the rules */

    /** +1 Hydration (goo) for the Sites Colocated with a Colonist that carries it, during prospecting and site refuel (4C3). */
    public static int hydration(GameState g, Player p, String node) { return colocatedHas(g, p, node, "goo:f") ? 1 : 0; }

    /** A Factory / Bernal Colocated with the goo Colonist may ET produce Spectral Type C products too (4C3). */
    public static boolean cTypeEt(GameState g, Player p, String node) { return colocatedHas(g, p, node, "goo:b"); }

    /** The extra delegate moves the heart chit's delegate-move side gives in a Fundraise (4C3). */
    public static int extraMoves(GameState g, Player p) { return anywhere(g, p, DELEGATE_MOVE) ? 1 : 0; }

    /** Water FTs anywhere may pay FINAO (jars, 4C3); after isotope monetization (part 5) an Isotope may too. */
    public static boolean ftsPayFinao(GameState g, Player p) { return anywhere(g, p, "jars:b"); }

    /** Isotope refuel bonus of the engine chit (+1 Isotope) Colocated with the Factory (4C3). */
    public static int engineIsotope(GameState g, Player p, String node) { return colocatedHas(g, p, node, "engine:f") ? 1 : 0; }

    /** Aqua refuel bonus of the engine chit (+2 Aquas) for a Colocated site refuel that yields Aqua (4C3). */
    public static int engineAquas(GameState g, Player p, String node) { return colocatedHas(g, p, node, "engine:b") ? 2 : 0; }

    /* ---------------------------------------------------------------------------------------------- keeping the child chit honest */

    /** The Colonist with this uid of the player (stack and index), or null. */
    static Colonists.Held byUid(Player p, int uid) { return Colonists.find(p, uid); }

    /** Orphanage (4C5f): the child chit goes when the parenthood chit is gone (the parent decommissioned, or the chit juggled away). */
    static void sync(GameState g, Player p) {
        if (p.child == null) return;
        Colonists.Held h = byUid(p, p.child.uid);
        if (h != null && has(h.card(), PARENTHOOD)) return;
        p.child = null;
        Dice.log(g, p.name + "'s child chit is removed from the Sunspot Cycle: the parenthood chit is gone (4C5f).", p.idx, null);
    }

    /** Start of a Turn (4C5c): the child whose year the Sunspot Cube has passed comes of age; the player looks at the queue and chooses the new Colonist. */
    static void turnStart(GameState g, Player p) {
        if (!on(g) || p.child == null || g.year <= p.child.year) return;
        Colonists.Held parent = byUid(p, p.child.uid);
        if (parent == null) { p.child = null; return; }
        if (Colonists.hasPending(g, "colonistAge", p.idx)) return;
        boolean space = Colonists.isSpacebornCard(parent.card());
        Dice.log(g, p.name + "'s child is ten years old: " + Cards.stats(parent.card()).name + " is decommissioned and a new Colonist takes their place (4C5c).", p.idx, "event");
        Colonists.offer(g, Pending.colonistAge(p.idx, p.child.uid, space ? "space" : "earth"));
    }

    /**
     * Coming of Age (4C5c-e): the player has looked at the whole queue and chosen the child {@code cardId}. The queue is shuffled; the parent is decommissioned (not a
     * Felony, to the bottom of its queue) and replaced in the same place; the child inherits all the augmentations with the heart on its non-parenthood side and is Promoted
     * (a wunderkind) when the parent stood at its promotion Colony or Lab, or was Promoted. No delegate is placed.
     */
    public static void resolveAge(GameState g, String cardId) {
        Pending pd = g.pending;
        check(pd != null && "colonistAge".equals(pd.type), "No coming of age pending.");
        Player p = g.players.get(pd.queue.get(0));
        boolean space = "space".equals(pd.stacks.get(0));
        List<String> queue = space ? g.spaceborn : g.colonists;
        check(cardId != null && queue.contains(cardId), "Choose a Colonist from the " + (space ? "spaceborn" : "earthborn") + " queue.");
        check(!Colonists.isRobotId(cardId), "The child is a Human, not a Robot.");
        Colonists.Held parent = byUid(p, pd.amount);
        g.pending = null;
        p.child = null;
        if (parent == null) return;
        Stack st = p.stacks.get(parent.key());
        CardInst old = parent.card();
        String node = StateOps.stackNode(p, parent.key());
        queue.remove(cardId);
        List<String> shuffled = Dice.shuffle(g, new ArrayList<>(queue));
        queue.clear();
        queue.addAll(shuffled);
        Colonists.queueFor(g, old.id).add(old.id); // the parent is Decommissioned into its queue
        CardInst child = CardInst.patent(cardId, "w", Operations.newUid(g));
        child.aug = new ArrayList<>();
        for (String a : of(old)) child.aug.add(PARENTHOOD.equals(a) ? DELEGATE_MOVE : a);
        if (child.aug.isEmpty()) child.aug = null;
        boolean wunder = Promotion.isPromoted(old) || Promotion.promotionPlace(g, p, node, Promotion.domeOf(old)) || Promotion.promotionPlace(g, p, node, Promotion.domeOf(child));
        if (wunder) { child.side = "p"; child.wunder = true; }
        st.cards.set(parent.idx(), child);
        StateOps.syncFuelDry(p, parent.key());
        Dice.log(g, p.name + " chooses " + Cards.stats(child).name + " as the child; " + Cards.stats(old).name + " goes to the bottom of the " + (space ? "spaceborn" : "earthborn") + " queue and the queue is shuffled (4C5c)."
                + (wunder ? " A wunderkind: the child comes into play Promoted (4C5d)." : ""), p.idx, "good");
        StateOps.cleanupStacks(g, p);
    }

    /* ---------------------------------------------------------------------------------------------- the implant Operation (4C4) */

    /** One Colonist as the Implant dialog shows it. */
    public record ColView(int uid, String key, String card, String side, String kind, List<String> aug, boolean canHeart) {}

    /** A place the player could implant at now: the Space, whose Anchored Bernal / Colony it is, why, the free source if any, and the Colonists there. */
    public record Place(String node, String name, Integer owner, String why, String free, List<ColView> colonists) {}

    /** What the Implant dialog needs: whether the Operation is possible, the chits in the Reserve, the portfolio and the places. */
    public record View(boolean ok, String block, List<String> reserve, List<String> portfolio, List<Place> places, boolean parenthoodOpen) {}

    private static String kindOf(GameState g, CardInst c) {
        if (Boolean.TRUE.equals(Cards.stats(c).robot)) return "robot";
        return Colonists.isSpacebornCard(c) ? "space" : "earth";
    }

    private static boolean canHeart(GameState g, Player p, CardInst c) {
        if (p.child != null && !has(c, PARENTHOOD)) return false;
        if (Boolean.TRUE.equals(Cards.stats(c).robot)) return false;
        if (!Colonists.isColonist(c) || !Boolean.TRUE.equals(Cards.stats(c).human)) return false;
        return !Colonists.isSpacebornCard(c) || Colonists.has(g, p, "parenthoodSpaceborn"); // Death Insurers (4C5)
    }

    /** The reason the player cannot implant at all now, or null. {@code free}: a free source is used, so the Operation need not be unused. */
    static String generalBlock(GameState g, Player p) {
        if (!on(g)) return "Augmentations are a rule of Modules 1 and 2 played with Module 4 (4C).";
        if (g.gameOver != null) return "The game is over.";
        if (g.move != null) return "Not during movement.";
        if (g.pending != null) return "Resolve the pending decision.";
        if (!Colonists.beoSinceTurnStart(g, p)) return "You need a BEO Colony owned since the start of your Turn (4C4b).";
        if (Contracts.portfolio(g, p).isEmpty()) return "Your portfolio has no cybernetics icon: fulfill a contract with one, or place a partner delegate (4C4c).";
        return null;
    }

    /** The free source an implant at {@code node} would use now ("ability", "future", "drone", "industrialist"), or null. */
    static String freeSource(GameState g, Player p, String node) {
        if (Contracts.has(g, p, "implantFree") > 0) return "ability"; // Life Support Test Protocol
        if (Futures.has(g, p, "freeImplantHere") && freeHereSite(g, p, node) && !(g.turn.futureFree != null && g.turn.futureFree.contains("implantHere"))) return "future"; // Nanite Goo
        for (Colonists.Held h : Colonists.inPlay(p)) {
            if (Colonists.hasKey(h.card(), "implantFree") && (g.turn.colonistFree == null || !g.turn.colonistFree.contains(h.card().uid))) return "drone"; // Drone Queen
        }
        if (Colonists.freeUnused(g, p, node, "industrialist") != null) return "industrialist";
        return null;
    }

    /** The Site of a completed Nanite Goo Future (its star records it), where one free implant Operation a Turn may be done. */
    private static boolean freeHereSite(GameState g, Player p, String node) {
        if (p.stars != null) for (Player.Star s : p.stars) {
            Futures.Def d = Futures.def(s.card);
            if (d != null && d.effects().contains("freeImplantHere") && node.equals(s.site)) return true;
        }
        return false;
    }

    /** Why {@code owner}'s Bernal / the Colony / the Site at {@code node} cannot be used by the player for implanting, or null when it can ("", the mode, is returned in {@code Place.why}). */
    private static String placeBlock(GameState g, Player p, String node, Integer owner, boolean permission) {
        boolean bernal = false;
        if (BernalStack.anchoredAt(p, node) && (owner == null || owner == p.idx)) return null;
        for (Player q : g.players) {
            if (q.idx == p.idx || owner != null && q.idx != owner) continue;
            if (BernalStack.anchoredAt(q, node)) {
                bernal = true;
                if (permission || Politics.treatyAt(g, p.idx, node)) return null;
                return q.name + "'s Anchored Bernal: needs their permission (a negotiated on-site Operation, N6) or the Freedom To Roam Treaty (4C4a).";
            }
        }
        Site s = g.sites.get(node);
        if (!bernal && Contracts.has(g, p, "implantColonies") > 0 && s != null && s.colony && s.claim != null && s.claim == p.idx) return null; // Chipjack
        if (!bernal && Futures.has(g, p, "freeImplantHere") && freeHereSite(g, p, node)) return null;
        return "Implanting is done at an Anchored Bernal (4C4a).";
    }

    /** The places and Colonists the Implant dialog shows for the current player. */
    public static View view(GameState g) {
        Player p = g.players.get(g.current);
        String block = generalBlock(g, p);
        List<Place> places = new ArrayList<>();
        if (on(g)) {
            Set<String> nodes = new LinkedHashSet<>();
            for (Colonists.Held h : Colonists.inPlay(p)) nodes.add(StateOps.stackNode(p, h.key()));
            for (String node : nodes) {
                if (node == null) continue;
                Integer owner = null;
                for (Player q : g.players) if (BernalStack.anchoredAt(q, node)) { owner = q.idx; if (q.idx == p.idx) break; }
                String why = placeBlock(g, p, node, null, false);
                boolean usable = why == null;
                if (!usable && owner != null && owner != p.idx) { /* shown, with permission or treaty */ }
                else if (!usable) continue;
                List<ColView> cols = new ArrayList<>();
                for (Colonists.Held h : colonistsAt(p, node)) cols.add(new ColView(h.card().uid, h.key(), h.card().id, h.card().side, kindOf(g, h.card()), of(h.card()), canHeart(g, p, h.card())));
                if (cols.isEmpty()) continue;
                places.add(new Place(node, GameData.get().map.name(node), owner, why, freeSource(g, p, node), cols));
            }
        }
        return new View(block == null && !places.isEmpty(), block != null ? block : places.isEmpty() ? "None of your Colonists is at an Anchored Bernal, a Colony you may implant at, or the Site of a Nanite Goo Future." : null,
                reserve(p), new ArrayList<>(Contracts.portfolio(g, p)), places, p.child == null);
    }

    /**
     * The Implant Operation (4C4): at the Space {@code node} - the player's Anchored Bernal, an opponent's with the owner's permission or the Freedom To Roam Treaty
     * ({@code owner} names whose Bernal, {@code permission} = the owner agreed), a Colony with Chipjack, or the Site of a Nanite Goo Future. {@code free}: "free" uses a free source
     * (Life Support Test Protocol, Nanite Goo, Drone Queen, a Colocated Industrialist) instead of the Operation. {@code removes} ("uid:shape"): juggling - chits taken off Colocated Colonists
     * first; {@code places} ("uid:shape:face"): the chits put on Colocated Colonists, each shape in the portfolio, one chit of a shape per Faction.
     */
    public static void implant(GameState g, String node, Integer owner, boolean permission, String free, List<String> removes, List<String> places) {
        Player p = g.players.get(g.current);
        String block = generalBlock(g, p);
        check(block == null, block);
        check(node != null, "Choose where to implant.");
        String where = placeBlock(g, p, node, owner, permission);
        check(where == null, where);
        check(places != null && !places.isEmpty(), "Choose at least one chit to implant.");
        String source = null;
        if ("free".equals(free)) {
            source = freeSource(g, p, node);
            check(source != null, "No free source of an implant is available here: an Industrialist Colocated that has not used its action, a Drone Queen, a Nanite Goo Future or Life Support Test Protocol.");
            Actions.requireFree(g);
        } else Operations.requireOp(g);
        List<Colonists.Held> here = colonistsAt(p, node);
        Set<String> portfolio = Contracts.portfolio(g, p);
        // juggling first
        List<String[]> rm = new ArrayList<>();
        for (String r : removes == null ? List.<String>of() : removes) {
            String[] x = r.split(":");
            check(x.length == 2, "Bad chit removal.");
            Colonists.Held h = null;
            for (Colonists.Held c : here) if (String.valueOf(c.card().uid).equals(x[0])) h = c;
            check(h != null, "A chit can only be removed from a Colocated Colonist (4C4e).");
            check(of(h.card()).stream().anyMatch(a -> shape(a).equals(x[1])), "That Colonist has no " + x[1] + " chit.");
            rm.add(x);
        }
        List<String[]> add = new ArrayList<>();
        Set<String> shapes = new LinkedHashSet<>();
        for (String s : places) {
            String[] x = s.split(":");
            check(x.length == 3 && SHAPES.contains(x[1]) && ("f".equals(x[2]) || "b".equals(x[2])), "Bad chit.");
            Colonists.Held h = null;
            for (Colonists.Held c : here) if (String.valueOf(c.card().uid).equals(x[0])) h = c;
            check(h != null, "A chit can only be implanted on a Colocated Colonist (4C4).");
            check(shapes.add(x[1]), "Each Faction has one chit of each shape (4C4d).");
            check(portfolio.contains(x[1]), "Your portfolio has no " + x[1] + " cybernetics icon (4C4c).");
            if ((x[1] + ":" + x[2]).equals(PARENTHOOD)) {
                check(canHeartAfter(g, p, h.card(), rm), "The parenthood side goes only on an earthborn Human Colonist, and only while you have no child chit (4C5a).");
            }
            add.add(x);
        }
        // a shape on a Colonist that is not being removed is still out of the Reserve
        for (String shape : shapes) {
            Colonists.Held cur = holder(p, shape);
            if (cur == null) continue;
            final Colonists.Held curH = cur;
            boolean removing = rm.stream().anyMatch(x -> x[0].equals(String.valueOf(curH.card().uid)) && x[1].equals(shape));
            check(removing, "Your " + shape + " chit is on " + Cards.stats(cur.card()).name + ": remove it first (juggling, 4C4e) - each Faction has one chit of each shape.");
        }
        // apply
        if (source != null) consumeFree(g, p, node, source);
        else Operations.done(g, "implant");
        boolean childReset = false;
        for (String[] x : rm) {
            Colonists.Held h = Colonists.find(p, Integer.parseInt(x[0]));
            List<String> keep = new ArrayList<>();
            for (String a : of(h.card())) if (!shape(a).equals(x[1])) keep.add(a); else if (PARENTHOOD.equals(a)) childReset = true;
            h.card().aug = keep.isEmpty() ? null : keep;
            Dice.log(g, p.name + " removes the " + x[1] + " chit from " + Cards.stats(h.card()).name + " (juggling).", p.idx, null);
        }
        if (childReset) p.child = null; // 4C5f
        for (String[] x : add) {
            Colonists.Held h = Colonists.find(p, Integer.parseInt(x[0]));
            if (h.card().aug == null) h.card().aug = new ArrayList<>();
            String a = x[1] + ":" + x[2];
            h.card().aug.add(a);
            CardDb.Augment def = GameData.get().cards.augments().stream().filter(z -> z.id.equals(x[1])).findFirst().orElse(null);
            CardDb.AugmentSide side = def == null ? null : "f".equals(x[2]) ? def.f : def.b;
            Dice.log(g, p.name + " implants the " + x[1] + " chit on " + Cards.stats(h.card()).name + (side != null ? ": " + side.icon : "") + (source != null ? " (free action: " + source + ")" : "") + ".", p.idx, "good");
            if (PARENTHOOD.equals(a)) {
                p.child = new Player.Child(g.year + 9, h.card().uid);
                Dice.log(g, p.name + " places the child chit on the Sunspot Cycle in year " + (g.year + 9) + " (4C5b).", p.idx, "good");
            }
        }
        for (Colonists.Held h : here) StateOps.syncFuelDry(p, h.key());
        StateOps.cleanupStacks(g, p);
    }

    private static boolean canHeartAfter(GameState g, Player p, CardInst c, List<String[]> removed) {
        boolean childGoes = removed.stream().anyMatch(x -> x[1].equals("lifesupport") && has(Colonists.find(p, Integer.parseInt(x[0])).card(), PARENTHOOD));
        if (p.child != null && !childGoes) return false;
        if (Boolean.TRUE.equals(Cards.stats(c).robot) || !Boolean.TRUE.equals(Cards.stats(c).human)) return false;
        return !Colonists.isSpacebornCard(c) || Colonists.has(g, p, "parenthoodSpaceborn");
    }

    private static void consumeFree(GameState g, Player p, String node, String source) {
        switch (source) {
            case "future" -> {
                if (g.turn.futureFree == null) g.turn.futureFree = new ArrayList<>();
                g.turn.futureFree.add("implantHere");
            }
            case "drone" -> {
                for (Colonists.Held h : Colonists.inPlay(p)) {
                    if (!Colonists.hasKey(h.card(), "implantFree") || g.turn.colonistFree != null && g.turn.colonistFree.contains(h.card().uid)) continue;
                    if (g.turn.colonistFree == null) g.turn.colonistFree = new ArrayList<>();
                    g.turn.colonistFree.add(h.card().uid);
                    break;
                }
            }
            case "industrialist" -> Colonists.useFree(g, p, node, "industrialist", "an implant");
            default -> { }
        }
    }

    /* ---------------------------------------------------------------------------------------------- Promotion (4C7e) */

    /** The Colonists of the player Colocated with {@code node} whose chits count for a Promotion: the distinct shapes among them. */
    static int distinctShapesAt(GameState g, Player p, String node) {
        Set<String> out = new LinkedHashSet<>();
        for (Colonists.Held h : colonistsAt(p, node)) for (String a : of(h.card())) out.add(shape(a));
        return out.size();
    }

    /** What a Promotion of this card at {@code node} needs besides a Colony: {@code need} different augmentations, or a reason it cannot be done; null when nothing extra is asked (no Module 4). */
    public record PromoReq(int need, int have, String block) {}

    /** The Module 4 option "Promotions without implants" ({@code config.noPromotionImplants}): 4C7e asks for no augmentations. */
    public static boolean noPromotionImplants(GameState g) { return g.config != null && Boolean.TRUE.equals(g.config.noPromotionImplants); }

    /**
     * 4C7e for the card {@code card} (Colonist: its own chits, Freighter 2, Bernal 3, GW thruster 4 and a gold-side or Exodus contract) in a stack at {@code node}.
     * With {@link #noPromotionImplants} no augmentations are needed ({@code need} 0); a GW thruster still needs the contract.
     */
    public static PromoReq promotionReq(GameState g, Player p, CardInst card, String node) {
        if (!on(g)) return null;
        if (noPromotionImplants(g)) {
            int have = Colonists.isColonist(card) ? (int) of(card).stream().map(Augmentations::shape).distinct().count() : distinctShapesAt(g, p, node);
            boolean gw = !Colonists.isColonist(card) && !BernalStack.isBernalCard(card) && !FreighterStack.isFreighterCard(card);
            return new PromoReq(0, have, gw && !Contracts.hasGoldOrExodus(p) ? "Promoting a GW thruster needs a completed gold-side or Exodus contract (4C7e)." : null);
        }
        if (Colonists.isColonist(card)) {
            int have = of(card).stream().map(Augmentations::shape).distinct().toArray().length;
            return new PromoReq(1, have, have >= 1 ? null : "A Colonist needs at least 1 augmentation chit to be Promoted (4C7e).");
        }
        int have = distinctShapesAt(g, p, node);
        if (BernalStack.isBernalCard(card)) return new PromoReq(3, have, have >= 3 ? null : "Promoting a Bernal needs Colonists present with at least 3 different augmentations (4C7e), you have " + have + ".");
        if (FreighterStack.isFreighterCard(card)) return new PromoReq(2, have, have >= 2 ? null : "Promoting a Freighter needs Colonists present with at least 2 different augmentations (4C7e), you have " + have + ".");
        // a GW thruster to a TW thruster
        if (have < 4) return new PromoReq(4, have, "Promoting a GW thruster needs Colonists present with at least 4 different augmentations (4C7e), you have " + have + ".");
        if (!Contracts.hasGoldOrExodus(p)) return new PromoReq(4, have, "Promoting a GW thruster also needs a completed gold-side or Exodus contract (4C7e).");
        return new PromoReq(4, have, null);
    }
}
