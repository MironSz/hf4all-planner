package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.Site;
import com.hf4all.game.util.Fmt;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Bernal Stacks (Module 2, 2B, 2B1, 2B2): a Bernal card with a Bernal Figure - Kalpana (a finned sphere) or Stanford (a torus), mechanically
 * identical - forms a Spacecraft stack of its own, in the slot {@code Player.Stacks.kalpana} / {@code stanford} (stack keys {@value #KALPANA} /
 * {@value #STANFORD}). It must contain its Bernal card (2B1); with none it is dissolved like a Freighter Stack ({@link #dissolve}): the Figure
 * goes back to the Reserves and the Cargo becomes an Outpost (E6) or is decommissioned. A Bernal card may also be carried as Cargo in any other
 * stack (2B1b, 2B2e: no limit).
 *
 * <p>A Bernal Stack moves like a Rocket ({@link Movement}, craft key = the stack key): the Bernal's thrust triangle (3 > 3, dirt, pushable) with
 * the supports in the stack, or another thruster of the stack, on its own Fuel Strip. Every Bernal Stack is a dirt rocket: any FTs loaded
 * into it become dirt Fuel (F4d). Only ONE Bernal Stack of a player may activate and use its Fuel Strip in a Turn (2B2d, {@code Turn.bernal}).
 *
 * <p>Fuel Strip (house rule replacing the forfeit of 2B2d, decided 2026-10-28): a Bernal Stack keeps its Fuel across Turns as long as it
 * is the player's flying Bernal. The Fuel is lost only when the player starts a move with another Bernal Stack (every other Bernal Stack of
 * the player that holds Fuel forfeits it, {@link #forfeitOthers}), when the Bernal anchors (an Anchored Bernal keeps no Fuel Strip) or when
 * the Bernal card becomes Cargo (the stack dissolves).
 */
public final class BernalStack {

    private BernalStack() {}

    public static final String KALPANA = "kalpana";
    public static final String STANFORD = "stanford";
    /** The two Bernal Figures, in the order a free one is picked by default. */
    public static final List<String> KEYS = List.of(KALPANA, STANFORD);

    public static boolean isKey(String key) { return KALPANA.equals(key) || STANFORD.equals(key); }

    /** Is this stack card a Bernal card (either side)? */
    public static boolean isBernalCard(CardInst c) {
        return c != null && c.crew == null && "bernal".equals(GameData.get().cards.deckOf(c.id));
    }

    /** Index of the first Bernal card in a card list, or -1. */
    public static int indexOfCard(List<CardInst> cards) {
        for (int i = 0; i < cards.size(); i++) if (isBernalCard(cards.get(i))) return i;
        return -1;
    }

    public static boolean holdsCard(Stack s) { return s != null && indexOfCard(s.cards) >= 0; }

    /** The Bernal Figures the player has not placed. */
    public static List<String> freeFigures(Player p) {
        List<String> out = new ArrayList<>();
        for (String k : KEYS) if (p.stacks.get(k) == null) out.add(k);
        return out;
    }

    /** Name of a figure for messages: "Kalpana" / "Stanford". */
    public static String figureName(String key) { return KALPANA.equals(key) ? "Kalpana" : "Stanford"; }

    /**
     * The figure for a new Bernal Stack: {@code wanted} when given (it must be free), else the first free one; null when both are in use
     * (the Bernal card then travels as Cargo, 2B1b).
     */
    public static String pickFigure(Player p, String wanted) {
        List<String> free = freeFigures(p);
        if (wanted != null && !wanted.isEmpty()) {
            check(isKey(wanted), "Pick the Kalpana or the Stanford Bernal Figure (2B).");
            check(free.contains(wanted), "Your " + figureName(wanted) + " Figure is already on the map (2B).");
            return wanted;
        }
        return free.isEmpty() ? null : free.get(0);
    }

    /**
     * House rule (2B2d): Bernal Stack {@code flying} starts a move, so every other Bernal Stack of {@code p} that holds Fuel is no longer
     * the flying one and forfeits its Fuel (see the class comment).
     */
    public static void forfeitOthers(GameState g, Player p, String flying) {
        for (String k : KEYS) {
            Stack s = p.stacks.get(k);
            if (k.equals(flying) || s == null || s.fuel == null || FuelTrack.fuelSteps(s.fuel) == 0) continue;
            Dice.log(g, p.name + "'s " + figureName(k) + " Bernal is no longer the flying one: its Fuel is forfeited (house rule, 2B2d).", p.idx, null);
            s.fuel = null;
        }
    }

    private static boolean hasCargo(Stack s) { return s != null && (!s.cards.isEmpty() || s.allFts() > 0 || s.cubesOr0() > 0); }

    /**
     * A Bernal Stack with no Bernal card (it left as Cargo, was decommissioned, was lost to an event) is dissolved: the Figure returns to the
     * Reserves, its Fuel is lost, and what is left becomes an Outpost (E6) when a slot is free, else it is decommissioned (cards to the Hand,
     * FTs lost). Called from {@link StateOps#cleanupStacks}.
     */
    public static void dissolve(GameState g, Player p) {
        for (String key : KEYS) {
            Stack s = p.stacks.get(key);
            if (s == null || holdsCard(s)) continue;
            p.stacks.set(key, null);
            s.fuel = null;
            s.engines = null;
            if (!hasCargo(s)) {
                Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card: the Figure returns to the Reserves.", p.idx, null);
                continue;
            }
            String k = FreighterStack.freeOutpostKey(p);
            if (k != null) {
                p.stacks.set(k, s);
                Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card: the Figure returns to the Reserves and its Cargo becomes " + StateOps.STACK_NAME.get(k) + " (2B1, E6).", p.idx, null);
                continue;
            }
            Dice.log(g, p.name + "'s " + figureName(key) + " Bernal Stack has no Bernal card and no Outpost chit is free: its Cargo is decommissioned (2B1).", p.idx, "bad");
            p.stacks.set(key, s); // decommission works through the slot
            for (int i = s.cards.size() - 1; i >= 0; i--) Actions.decommission(g, p.idx, key, i, Actions.Decom.of(false, false, "Bernal Stack dissolved"));
            if (s.ftsOr0() > 0) Dice.log(g, s.fts + " FTs are lost with the stack.", p.idx, null);
            if (s.isoFtsOr0() > 0) Dice.log(g, s.isoFts + " isotope FTs are lost with the stack.", p.idx, null);
            p.stacks.set(key, null);
        }
    }

    /* ------------------------------------------------------------------------------------------------- Anchoring (2A5), Dirtsides (2B), Home Bernal (2B3) */

    private static GameMap map() { return GameData.get().map; }
    private static Rules rules() { return GameData.get().rules; }

    /** Is this Bernal Stack Anchored (a Colony dome stands on its figure, 2A5)? */
    public static boolean isAnchored(Stack s) { return s != null && s.anchored != null; }

    /** Is {@code node} one of the Home Orbits (the Spaces marked with a star, 2Bb)? */
    public static boolean isHomeOrbit(String node) {
        for (Rules.HomeOrbit h : rules().homeOrbits) if (h.node().equals(node)) return true;
        return false;
    }

    /** The key of the player's Home Bernal (an Anchored Bernal in a Home Orbit, 2B3; at most one), or null. */
    public static String homeKey(Player p) {
        for (String k : KEYS) {
            Stack s = p.stacks.get(k);
            if (isAnchored(s) && isHomeOrbit(s.node)) return k;
        }
        return null;
    }

    public static boolean hasHome(Player p) { return homeKey(p) != null; }

    /** The Space of the player's Home Bernal, or null. */
    public static String homeNode(Player p) { String k = homeKey(p); return k == null ? null : p.stacks.get(k).node; }

    /** Does the player have an Anchored Bernal at {@code node} (cards Colocated with it are immune to solar flares, 2B3f)? */
    public static boolean anchoredAt(Player p, String node) {
        for (String k : KEYS) {
            Stack s = p.stacks.get(k);
            if (isAnchored(s) && s.node.equals(node)) return true;
        }
        return false;
    }

    /** A Factory that is Dirtside to an Anchored Bernal: the Site and the Bernal (owner, figure key). */
    public record Dirtside(String site, int pi, String key) {}

    /**
     * The Dirtsides of every Anchored Bernal (2Ba): each Factory (anyone's) on a Site Adjacent to an Anchored Bernal, except Luna's
     * (Moon Treaty; hook {@link #lunaDirtside}); a Factory that is Dirtside already stays with the Bernal that anchored first. A Home
     * Bernal has none by definition (2B6). Derived from the state, so a new Factory next to an Anchored Bernal is a Dirtside at once.
     */
    public static List<Dirtside> dirtsides(GameState g) {
        List<int[]> order = new ArrayList<>(); // {anchor seq, player, key index}
        for (Player p : g.players) {
            for (int i = 0; i < KEYS.size(); i++) {
                Stack s = p.stacks.get(KEYS.get(i));
                if (isAnchored(s) && !isHomeOrbit(s.node)) order.add(new int[] {s.anchored, p.idx, i});
            }
        }
        order.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<Dirtside> out = new ArrayList<>();
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (int[] o : order) {
            String key = KEYS.get(o[2]);
            Stack s = g.players.get(o[1]).stacks.get(key);
            for (String site : map().adjacentSites(s.node)) {
                Site st = g.sites.get(site);
                if (st == null || !st.factory || taken.contains(site) || (Operations.isLuna(site) && !lunaDirtside(g, o[1], site))) continue;
                taken.add(site);
                out.add(new Dirtside(site, o[1], key));
            }
        }
        return out;
    }

    /**
     * 2A5a, 2Ba Moon Treaty: a Luna Factory is never a Dirtside, unless both Modules 1 and 2 are played and that Luna Site's spectral type is the
     * player's iso-standard (1Cb) - read per Site: only Luna Sites of the iso-standard's type are allowed, and then they are Dirtsides (and a Space next
     * to them an anchorage) for that player's Bernals.
     */
    static boolean lunaDirtside(GameState g, int pi, String site) {
        if (!StateOps.hasModule(g, "m1") || !StateOps.hasModule(g, "m2")) return false;
        String iso = g.players.get(pi).isoStd;
        return iso != null && iso.equals(map().node(site).spec);
    }

    public static List<Dirtside> dirtsidesOf(GameState g, int pi, String key) {
        List<Dirtside> out = new ArrayList<>();
        for (Dirtside d : dirtsides(g)) if (d.pi() == pi && d.key().equals(key)) out.add(d);
        return out;
    }

    /** Is the Factory on {@code site} a Dirtside of player {@code pi}'s Bernal {@code key}? */
    public static boolean isDirtsideOf(GameState g, int pi, String key, String site) {
        for (Dirtside d : dirtsides(g)) if (d.pi() == pi && d.key().equals(key) && d.site().equals(site)) return true;
        return false;
    }

    /** Does the player have an Anchored Bernal at {@code node} that has at least one Dirtside (2A7d)? */
    public static boolean hasDirtsideAt(GameState g, Player p, String node) {
        for (String k : KEYS) {
            Stack s = p.stacks.get(k);
            if (isAnchored(s) && s.node.equals(node) && !dirtsidesOf(g, p.idx, k).isEmpty()) return true;
        }
        return false;
    }

    /** The player's Anchored Bernals for which {@code site} is a Dirtside (2A7d-f), as stack keys. */
    public static List<String> bernalsServing(GameState g, int pi, String site) {
        List<String> out = new ArrayList<>();
        for (Dirtside d : dirtsides(g)) if (d.pi() == pi && d.site().equals(site)) out.add(d.key());
        return out;
    }

    /** One Bernal the current player could anchor now, or why not (2A5): the numbers behind the Anchor dialog. */
    public static final class AnchorOpt {
        public String key;
        public String node;
        public String place;
        public boolean ok;
        public String reason;
        /** A Home Orbit (becomes the Home Bernal, 2B3) rather than an anchorage next to Factories. */
        public boolean home;
        /** Names of the cards that are Decommissioned by anchoring: the Bernal's support chains and radiators (2A5b). */
        public List<String> decommission = new ArrayList<>();
        /** Indices of those cards inside the stack. */
        public transient List<Integer> idxs = new ArrayList<>();
        /** The Factories that become Dirtsides: site, hydration, owner. */
        public List<DirtsideInfo> dirtsides = new ArrayList<>();
        /** The Epic Hazard that anchoring in a Home Orbit needs (Lofstrom Loop, GEO Elevator: hook, 2B4). */
        public boolean epicHazard;
    }

    public record DirtsideInfo(String site, String name, int water, Integer owner) {}

    public static AnchorOpt anchorOpt(GameState g, Player p, String key, boolean push) {
        AnchorOpt o = new AnchorOpt();
        o.key = key;
        Stack s = p.stacks.get(key);
        if (s == null) { o.reason = "No such Bernal Stack."; return o; }
        o.node = s.node;
        o.place = map().name(s.node);
        o.home = isHomeOrbit(s.node);
        int bi = indexOfCard(s.cards);
        if (bi < 0) { o.reason = "The stack holds no Bernal card."; return o; }
        if (isAnchored(s)) { o.reason = "Already Anchored."; return o; }
        GameMap.Node N = map().node(s.node);
        if (N.isSite()) { o.reason = "A Bernal cannot anchor on a Site (2A5a)."; return o; }
        if (N.land > 0) { o.reason = "A Bernal cannot anchor on a lander burn (2A5a)."; return o; }
        if (N.haz != null || "radhaz".equals(N.t)) { o.reason = "A Bernal cannot anchor on a Hazard (2A5a)."; return o; }
        for (Player q : g.players) {
            for (String k : KEYS) {
                Stack t = q.stacks.get(k);
                if (t != null && t != s && isAnchored(t) && t.node.equals(s.node)) { o.reason = "Another Anchored Bernal is in this Space (2A5a)."; return o; }
            }
        }
        // Orbital requirement (2A5a): a Home Orbit, or Adjacent to a Factory that is not a Dirtside already.
        if (o.home) {
            if (hasHome(p)) { o.reason = "You already have a Home Bernal: a second cannot anchor in a Home Orbit (2A5a)."; return o; }
        } else {
            List<Dirtside> taken = dirtsides(g);
            for (String site : map().adjacentSites(s.node)) {
                Site st = g.sites.get(site);
                if (st == null || !st.factory || (Operations.isLuna(site) && !lunaDirtside(g, p.idx, site))) continue;
                if (taken.stream().anyMatch(d -> d.site().equals(site))) continue;
                o.dirtsides.add(new DirtsideInfo(site, map().name(site), map().node(site).water, st.claim));
            }
            if (o.dirtsides.isEmpty()) { o.reason = "Not a Home Orbit, and no Factory Adjacent that is not a Dirtside already (2A5a; Luna's Factories are never Dirtsides)."; return o; }
        }
        // The Bernal must be Operational, its Solar-Powered supports not working in the Jupiter zone or beyond without a push (2A5c).
        boolean pushed = push || StateOps.hasPowersat(g, p);
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(s.node), pushed, true);
        if (!Cards.operational(an, bi)) {
            o.reason = "The Bernal is not Operational: " + Cards.statusText(an, bi) + "." + (pushed ? "" : " (Solar-Powered supports do not work in the Jupiter zone or beyond without a Powersat push, 2A5c.)");
            return o;
        }
        // What anchoring decommissions: the support chain of the Bernal card and every radiator (2A5b).
        List<Integer> chain = new ArrayList<>(Cards.chain(an, bi, null));
        for (int i = 0; i < an.st.size(); i++) if ("radiator".equals(an.st.get(i).deck) && !chain.contains(i)) chain.add(i);
        chain.removeIf(i -> i == bi || s.cards.get(i).crew != null || isBernalCard(s.cards.get(i)));
        chain.sort(null);
        o.idxs = chain;
        for (int i : chain) o.decommission.add(an.st.get(i).name);
        o.epicHazard = o.home && anchoringHazard(g, p, key);
        o.ok = true;
        return o;
    }

    /**
     * HOOK (2B4, abilities part): the Lofstrom Loop and GEO Elevator Bernals need an Epic Hazard Operation (1A6c) to anchor in a Home
     * Orbit, risking the Bernal's support. Not modelled yet: no Bernal needs one.
     */
    static boolean anchoringHazard(GameState g, Player p, String key) { return BernalAbilities.anchoringNeedsEpicHazard(g, p, key); }

    /**
     * The Anchoring Operation (2A5): the Operational Bernal in stack {@code key} (it stays where it is) decommissions its support chains and
     * radiators, gets a Colony dome and becomes Anchored: its Adjacent Factories become Dirtsides (2Ba), in a Home Orbit it becomes the
     * Home Bernal (2B3) and the Bank. A Glitch Trigger (2A5d); triggers exomigration (2A5f, {@link Colonists#afterAnchor}).
     */
    public static void anchor(GameState g, String key, boolean push) { anchor(g, key, push, false); }

    /** {@code free}: an Industrialist Colonist Colocated with the Bernal anchors it as its free action (2C1c); the Operation stays unused. */
    public static void anchor(GameState g, String key, boolean push, boolean free) { anchor(g, key, push, free, false); }

    /**
     * {@code finao}: pay FINAO instead of the Epic Hazard Roll that anchoring the Lofstrom Loop / GEO Elevator Bernal in a Home Orbit needs (2B4f, 2B4i).
     * On a 1 the generator that supports the Bernal is decommissioned and the anchoring fails (the Operation is spent).
     */
    public static void anchor(GameState g, String key, boolean push, boolean free, boolean finao) {
        if (free) Actions.requireFree(g); else Operations.requireOp(g);
        Player p = g.players.get(g.current);
        check(isKey(key) && p.stacks.get(key) != null, "Pick one of your Bernal Stacks.");
        check(!(War.independent(g, p.idx) && isHomeOrbit(p.stacks.get(key).node)), "During the War of Independence an Independent cannot anchor a Home Bernal.");
        AnchorOpt o = anchorOpt(g, p, key, push);
        check(o.ok, "Cannot anchor: " + o.reason);
        if (finao) {
            War.requireNoFinao(g);
            check(o.epicHazard, "FINAO only avoids the Epic Hazard Roll of anchoring a Lofstrom Loop or GEO Elevator Bernal in a Home Orbit.");
            check(Actions.finaoPurse(g, p, true) >= Actions.epicFinaoCost(g, p), "FINAO costs " + Actions.epicFinaoCost(g, p) + " " + Actions.finaoUnit(g) + "(s).");
        }
        Stack s = p.stacks.get(key);
        if (free) Colonists.useFree(g, p, s.node, "industrialist", "anchoring");
        else Operations.done(g, "anchor");
        if (s.glitch) { // 2A5d: a Glitch Trigger
            Actions.glitchRoll(g, p.idx, key, "anchoring");
            s = p.stacks.get(key);
            AnchorOpt again = s == null ? null : anchorOpt(g, p, key, push);
            if (again == null || !again.ok) {
                Dice.log(g, p.name + "'s anchoring fails: the Glitch took the Bernal or its supports.", p.idx, "bad");
                StateOps.cleanupStacks(g, p);
                return;
            }
            o = again;
        }
        if (o.epicHazard) { // 2B4f / 2B4i: the Epic Hazard Operation (1A6c) risks the Bernal's support
            boolean failed;
            if (finao) {
                int cost = Actions.epicFinaoCost(g, p);
                Actions.payFinao(g, p, cost, true);
                failed = false;
                Dice.log(g, p.name + " pays " + cost + " " + Actions.finaoUnit(g) + (cost == 1 ? "" : "s") + " for FINAO (Epic Hazard of anchoring).", p.idx, null);
            } else failed = Dice.d6(g, "Epic Hazard Roll (anchoring the " + figureName(key) + " Bernal)", p.idx) == 1;
            if (failed) {
                int gi = -1;
                for (int i : o.idxs) {
                    CardStats cs = Cards.stats(s.cards.get(i));
                    if (cs.prov != null && cs.prov.gen != null && !cs.prov.gen.isEmpty()) { gi = i; break; }
                }
                Dice.log(g, "Epic Hazard failed! The anchoring of the " + figureName(key) + " Bernal fails" + (gi >= 0 ? " and its generator " + Cards.stats(s.cards.get(gi)).name + " is decommissioned (2B4)." : "."), p.idx, "bad");
                if (gi >= 0) Actions.decommission(g, p.idx, key, gi, Actions.Decom.of(true, false, "epic hazard"));
                StateOps.cleanupStacks(g, p);
                return;
            }
        }
        for (int i = o.idxs.size() - 1; i >= 0; i--) Actions.decommission(g, p.idx, key, o.idxs.get(i), Actions.Decom.of(false, false, "anchoring"));
        s = p.stacks.get(key);
        s.anchored = Operations.newUid(g);
        s.fuel = null;
        s.engines = null;
        s.glitch = false; // an Anchored Bernal is Human: immune to glitches (2B3f)
        if (GameEvents.on(g)) {
            int bi = -1;
            for (int i = 0; i < s.cards.size(); i++) if (isBernalCard(s.cards.get(i))) { bi = i; break; }
            GameEvents.emit(g, "Anchor", p.idx).put("bernal", key).put("card", bi < 0 ? null : s.cards.get(bi).id).put("node", s.node).put("homeOrbit", isHomeOrbit(s.node))
                    .put("first", !Boolean.TRUE.equals(p.homeSeen) && isHomeOrbit(s.node)).put("free", free);
        }
        Dice.log(g, p.name + " anchors the " + figureName(key) + " Bernal at " + map().name(s.node) + (o.decommission.isEmpty() ? "" : " (decommissioning " + String.join(", ", o.decommission) + ")") + ": a Colony dome stands on it.", p.idx, "good");
        if (isHomeOrbit(s.node)) homeAnchored(g, p, key);
        else {
            List<String> names = new ArrayList<>();
            for (Dirtside d : dirtsidesOf(g, p.idx, key)) names.add(map().name(d.site()));
            Dice.log(g, "Dirtsides of the " + figureName(key) + " Bernal: " + String.join(", ", names) + ".", p.idx, null);
        }
        if (o.epicHazard) Isobank.monetizeBernal(g, p, key); // 4D1a: a Monetization Home Bernal (Lofstrom Loop, GEO Elevator at GEO) was Anchored
        Isobank.onAnchored(g, p, key);                         // 4D2f: a Bernal with the isobank Factory as a Dirtside becomes the isobank
        if (BernalAbilities.buildsGeoElevator(g, p, key)) { // 1B9e, 2B4i: anchoring the GEO Elevator Bernal in GEO builds the Earth-GEO Space Elevator (Modules 1+2)
            if (StateOps.hasModule(g, "m1")) Elevators.buildGeo(g, p);
            else Dice.log(g, "The GEO Space Elevator needs Module 1 as well: it is not built.", p.idx, null);
        }
        Colonists.afterAnchor(g, p);
        StateOps.cleanupStacks(g, p);
    }

    /** 2B3: the first Anchored Bernal in a Home Orbit: the Bank moves there, the Secretary-General is paid 2 Aquas the first time (2B3b). */
    private static void homeAnchored(GameState g, Player p, String key) {
        // The Crew in LEO moves to the Home Bernal Stack (2B3a); the Aquas are the Bank's from now on.
        Stack leo = p.stacks.leo, home = p.stacks.get(key);
        for (int i = leo.cards.size() - 1; i >= 0; i--) if (leo.cards.get(i).crew != null && leo.cards.get(i).crew.equals(p.crew)) home.cards.add(leo.cards.remove(i));
        Dice.log(g, p.name + "'s " + figureName(key) + " Bernal is a Home Bernal: it is now the Bank (Aquas, Crew), the faction privilege is unlocked, +1 Aqua profit every Turn (2B3).", p.idx, "good");
        if (!Boolean.TRUE.equals(p.homeSeen)) {
            p.homeSeen = true;
            if ("secretaryGeneral".equals(p.privilege)) {
                p.aquas += 2;
                Dice.log(g, p.name + " (Secretary-General) receives 2 Aquas as the Home Bernal is anchored for the first time (2B3b).", p.idx, "good");
            }
        }
    }

    /** The most dirt tanks the unanchored Bernal's Fuel Strip takes with its present Dry Mass (2B6c). */
    public static int maxDirtTanks(Player p, String key) {
        if (p.stacks.get(key) == null) return 0;
        int dry = Math.max(1, StateOps.cargoMass(p, key));
        return Math.max(0, FuelTrack.MAX_MASS - dry);
    }

    /**
     * Unanchoring (2B6, free action): the dome comes off - onto one of the Bernal's uncolonized Dirtside Factories of the owner, else back
     * to the Reserves -; the Bernal needs supports again to move or re-anchor; it may take {@code dirtTanks} of free dirt Fuel (G1c). An
     * unanchored Home Bernal loses all Home benefits, the Bank returns to LEO (2B6d). The Colonist over the limit is discarded by
     * {@link Colonists#afterUnanchor} (hook).
     */
    public static void unanchor(GameState g, String key, int dirtTanks) { unanchor(g, key, dirtTanks, null); }

    /** {@code discard}: the uids of the Colonists to discard when the new limit is lower (2B6b, the player's choice); the cheapest others go if not enough. */
    public static void unanchor(GameState g, String key, int dirtTanks, List<Integer> discard) {
        Actions.requireFree(g);
        Player p = g.players.get(g.current);
        check(isKey(key) && p.stacks.get(key) != null, "Pick one of your Bernal Stacks.");
        check(isAnchored(p.stacks.get(key)), "That Bernal is not Anchored.");
        check(!Isobank.isIsobankBernal(g, p, key), "The isobank Bernal and its starship stack may never be voluntarily decommissioned or unanchored (4D2d).");
        check(dirtTanks >= 0, "Choose 0 or more dirt tanks.");
        check(dirtTanks <= maxDirtTanks(p, key), "The Fuel Strip takes at most " + maxDirtTanks(p, key) + " dirt tanks (Wet Mass 32).");
        unanchorNow(g, p, key, dirtTanks, "", discard);
    }

    /** War of Independence: an Independent's Home Bernal unanchors at once (no Fuel, the Colonists over the new limit go the cheapest way). */
    static void forcedUnanchor(GameState g, Player p, String key) {
        if (!isAnchored(p.stacks.get(key))) return;
        Dice.log(g, p.name + "'s Home Bernal must unanchor during the War of Independence.", p.idx, "event");
        unanchorNow(g, p, key, 0, "", null);
    }

    private static void unanchorNow(GameState g, Player p, String key, int dirtTanks, String why, List<Integer> discard) {
        Stack s = p.stacks.get(key);
        boolean home = isHomeOrbit(s.node);
        GameEvents.emit(g, "Unanchor", p.idx).put("bernal", key).put("node", s.node).put("why", why.isBlank() ? null : why.strip());
        List<Dirtside> ds = dirtsidesOf(g, p.idx, key);
        boolean isobankBernal = Isobank.isIsobankBernal(g, p, key);
        Isobank.onUnanchored(g, p, key, ds); // 4D2h: the isobank moves to a Dirtside
        s.anchored = null;
        if (home) { // 2B6d: the Bank returns to LEO, with the Crew
            for (int i = s.cards.size() - 1; i >= 0; i--) if (s.cards.get(i).crew != null && s.cards.get(i).crew.equals(p.crew)) p.stacks.leo.cards.add(s.cards.remove(i));
        }
        String dome = "its dome returns to the Reserves";
        for (Dirtside d : ds) {
            Site st = g.sites.get(d.site());
            if (st != null && st.factory && !st.colony && st.claim != null && st.claim == p.idx) {
                st.colony = true;
                dome = "its dome goes onto the Colony-less Dirtside Factory at " + map().name(d.site());
                break;
            }
        }
        s.fuel = null;
        s.engines = null;
        StateOps.syncFuelDry(p, key);
        if (dirtTanks > 0) {
            FuelTrack.addFuel(s.fuel, dirtTanks, "dirt");
            s.fuel.grade = "dirt";
        }
        Dice.log(g, p.name + " unanchors the " + figureName(key) + " Bernal at " + map().name(s.node) + why + ": " + dome + (dirtTanks > 0 ? "; " + Fmt.plural(dirtTanks, "tank") + " of dirt Fuel (G1c)" : "") +
                (home ? "; the Home benefits end and the Bank returns to LEO (2B6d)" : "") + ".", p.idx, null);
        Colonists.afterUnanchor(g, p, key, discard);
        if (isobankBernal) { // 4D2h: an isobank Bernal that is unanchored (involuntarily) is Decommissioned
            Stack bs = p.stacks.get(key);
            int bi = bs == null ? -1 : indexOfCard(bs.cards);
            if (bi >= 0) {
                Dice.log(g, p.name + "'s isobank Bernal " + Cards.stats(bs.cards.get(bi)).name + " is Decommissioned (4D2h).", p.idx, "bad");
                Actions.decommission(g, p.idx, key, bi, Actions.Decom.of(true, false, "isobank unanchored"));
                StateOps.cleanupStacks(g, p);
            }
        }
    }

    /**
     * 2B6f: a Bernal (not a Home Bernal, which has no Dirtsides) that has lost all its Dirtsides - a Factory decommissioned, melted, ... - is
     * involuntarily unanchored. Called from {@link StateOps#cleanupStacks}.
     */
    public static void checkDirtsides(GameState g) {
        for (Player p : g.players) {
            for (String k : KEYS) {
                Stack s = p.stacks.get(k);
                if (!isAnchored(s) || isHomeOrbit(s.node) || !dirtsidesOf(g, p.idx, k).isEmpty()) continue;
                unanchorNow(g, p, k, 0, " (it lost all its Dirtsides, 2B6f)", null);
            }
        }
    }

    /** 2B3e: a boost directly to the Home Bernal instead of LEO costs double (no Fuel, no Belt Roll). */
    public static final int HOME_BOOST_FACTOR = 2;

    /** 2A7c / 2B1c: constructing a second Bernal at the Home Bernal for 10 Aquas as a free action. */
    public static final int BUILD_COST = 10;

    /**
     * Bernals building Bernals (2A7c, 2B1c): with a Home Bernal anchored, a Bernal card from the Hand is moved to a new Bernal Stack at the
     * Home Bernal's Space for 10 Aquas, as a free action ({@code figure}: the free Figure to use, default the first).
     */
    public static void buildBernal(GameState g, int handIdx, String figure) {
        Actions.requireFree(g);
        Player p = g.players.get(g.current);
        check(StateOps.hasModule(g, "m2"), "Bernals are Module 2 cards.");
        String home = homeKey(p);
        check(home != null, "You need an Anchored Home Bernal to construct a Bernal there (2A7c).");
        check(handIdx >= 0 && handIdx < p.hand.size(), "No such Hand card.");
        String id = p.hand.get(handIdx);
        check("bernal".equals(GameData.get().cards.deckOf(id)), "Only a Bernal card can be constructed at the Home Bernal.");
        check(p.aquas >= BUILD_COST, "Constructing a Bernal costs " + BUILD_COST + " Aquas; you have " + p.aquas + ".");
        String fig = pickFigure(p, figure);
        check(fig != null, "Both Bernal Figures are on the map (2B1).");
        p.aquas -= BUILD_COST;
        p.hand.remove(handIdx);
        Stack s = Stack.at(p.stacks.get(home).node);
        s.cards.add(CardInst.patent(id, "w", Operations.newUid(g)));
        p.stacks.set(fig, s);
        StateOps.syncFuelDry(p, fig);
        Dice.log(g, p.name + " constructs " + GameData.get().cards.def(id).front().name + " at the Home Bernal for " + BUILD_COST + " Aquas: a new " + figureName(fig) + " Bernal Stack (2A7c).", p.idx, null);
    }

    /* ---------------------------------------------------------------- the Dirtside Ascent Operation (2A7f) */

    /** A stack of the player on a Dirtside Site that could ascend to its Bernal. */
    public static final class AscentOpt {
        public String bernal;
        public String site;
        public String place;
        public String stack;
        public int cards;
        public int fts;
    }

    public static List<AscentOpt> ascentOptions(GameState g, Player p) {
        List<AscentOpt> out = new ArrayList<>();
        for (Dirtside d : dirtsides(g)) {
            if (d.pi() != p.idx) continue;
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null || k.equals("leo") || k.equals(d.key()) || !d.site().equals(s.node)) continue;
                if (s.cards.isEmpty() && s.allFts() == 0) continue;
                AscentOpt a = new AscentOpt();
                a.bernal = d.key();
                a.site = d.site();
                a.place = map().name(d.site());
                a.stack = k;
                a.cards = s.cards.size();
                a.fts = s.allFts();
                out.add(a);
            }
        }
        return out;
    }

    /**
     * Dirtside Ascent (2A7f, Operation): move any or all cards (and FTs) of your stack {@code from} on a Dirtside Site into the Bernal Stack
     * {@code bernal} that the Site is Dirtside to (factory-assist railguns, no Fuel needed). {@code cardIdxs} null = all cards; {@code fts} the
     * water FTs to take along, {@code isoFts} the isotope FTs.
     */
    public static void ascend(GameState g, String from, String bernal, List<Integer> cardIdxs, int fts, int isoFts) {
        Operations.requireOp(g);
        Player p = g.players.get(g.current);
        check(isKey(bernal) && isAnchored(p.stacks.get(bernal)), "Pick one of your Anchored Bernals.");
        check(StateOps.STACKS.contains(from) && !from.equals("leo") && !from.equals(bernal) && p.stacks.get(from) != null, "Pick one of your stacks on a Dirtside.");
        Stack src = p.stacks.get(from), dst = p.stacks.get(bernal);
        check(isDirtsideOf(g, p.idx, bernal, src.node), "That stack is not on a Dirtside of this Bernal (2A7f).");
        List<Integer> idxs = new ArrayList<>();
        if (cardIdxs == null) for (int i = 0; i < src.cards.size(); i++) idxs.add(i);
        else idxs.addAll(new java.util.LinkedHashSet<>(cardIdxs));
        idxs.sort((a, b) -> b - a);
        check(idxs.stream().allMatch(i -> i >= 0 && i < src.cards.size()), "No such card.");
        check(fts >= 0 && fts <= src.ftsOr0() && isoFts >= 0 && isoFts <= src.isoFtsOr0(), "Not enough FTs.");
        check(!idxs.isEmpty() || fts > 0 || isoFts > 0, "Nothing to move.");
        if (src.glitch || dst.glitch) { // a cargo transfer is a Glitch Trigger (G1h)
            Actions.glitchRoll(g, p.idx, from, "dirtside ascent");
            if (p.stacks.get(from) == null) { Operations.done(g, "dirtsideAscent"); StateOps.cleanupStacks(g, p); return; }
        }
        Operations.done(g, "dirtsideAscent");
        List<CardInst> moved = new ArrayList<>();
        for (int i : idxs) if (i < src.cards.size()) moved.add(0, src.cards.remove(i));
        dst.cards.addAll(moved);
        src.fts = src.ftsOr0() - fts;
        src.setIsoFts(src.isoFtsOr0() - isoFts);
        dst.fts = dst.ftsOr0() + fts;
        dst.setIsoFts(dst.isoFtsOr0() + isoFts);
        StateOps.syncFuelDry(p, from);
        StateOps.syncFuelDry(p, bernal);
        List<String> what = new ArrayList<>();
        for (CardInst c : moved) what.add(Cards.stats(c).name);
        if (fts > 0) what.add(Fmt.plural(fts, "FT"));
        if (isoFts > 0) what.add(Fmt.plural(isoFts, "isotope FT"));
        Dice.log(g, p.name + " ascends " + String.join(", ", what) + " from " + map().name(src.node) + " to the " + figureName(bernal) + " Bernal (Dirtside Ascent, 2A7f).", p.idx, "good");
        Actions.checkParade(g, p);
        StateOps.cleanupStacks(g, p);
    }
}
