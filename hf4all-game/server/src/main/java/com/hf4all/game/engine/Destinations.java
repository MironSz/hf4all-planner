package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.ContractRec;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The destinations of the 84 contract sides (4B4, 4A7d, 4A7f), one entry per card id + side, each a sequence of steps with a checker.
 *
 * <p>A step is met by the Stack that carries the contract: it stands at the place now ("Site", "named Space"), or - when the printed text says
 * "enter" - it entered the Space(s) this Turn ({@code Turn.path}, recorded by every movement step). "& return" is a flag of the whole destination: after
 * the last step the contract must come back to the Bank or LEO ({@link Contracts#fulfill}). A step that must be "a different" Site than an earlier
 * one compares with {@code ContractRec.at}, the Spaces where the steps were announced.
 *
 * <p>Site words (4A7d): Unexplored = no Claim disk and no Busted disk; Synodic = a Site that is open only in one season; Signposted = the Sites at the end of
 * a coloured signpost route of the board (see {@link #SIGNPOSTED}); Space Elevator Site = an end of an elevator icon, built or not; Flyby Space = a Space with
 * a printed flyby bonus (the Venus one only in season blue) and the Solar Oberth; BEO Colony = a Colony dome on a Site. Zones: "beyond Ceres" = Jupiter and out.
 * Ownership (4A7f): "Your" = in your colour, "Any player's" = anyone's; a Factory named without either is used with permission, which the table cannot see:
 * it counts when it is yours or the Freedom To Roam Treaty is in force.
 */
public final class Destinations {

    private Destinations() {}

    private static GameMap map() { return GameData.get().map; }

    /** Everything a step may look at. */
    public record Ctx(GameState g, Player p, ContractRec rec, String key, Stack stack, String node, List<String> entered) {
        public GameMap.Node here() { return map().node(node); }
    }

    @FunctionalInterface
    public interface Check { Contracts.Met test(Ctx c); }

    /** One step of a destination: its words for the player, and what meets it. */
    public record Step(String text, Check check) {}

    /** A destination: the steps in order and whether the contract must then return to the Bank or LEO. */
    public record Def(List<Step> steps, boolean ret) {}

    private static final Map<String, Def> TABLE = new HashMap<>();
    private static boolean built;

    /** The destination of a contract side; every card of the data has one. */
    public static synchronized Def of(String id, String side) {
        if (!built) { build(); built = true; }
        return TABLE.get(id + side);
    }

    /* ------------------------------------------------------------------------------------------------ site predicates */

    @FunctionalInterface
    interface Pred { boolean ok(Ctx c, GameMap.Node n); default Pred and(Pred o) { return (c, n) -> ok(c, n) && o.ok(c, n); } }

    private static int zi(String zone) { return GameData.get().rules.zoneIndex(zone); }

    static boolean unexplored(GameState g, String id) {
        Site s = g.sites.get(id);
        return s == null || (s.claim == null && !s.busted);
    }

    private static final Pred UNEXPLORED = (c, n) -> unexplored(c.g(), n.id);
    private static Pred size(int min) { return (c, n) -> n.size >= min; }
    private static Pred spec(String s) { return (c, n) -> s.equals(n.spec); }
    private static final Pred SYNODIC = (c, n) -> n.syn != null;
    private static final Pred SUB = (c, n) -> n.sub;
    private static final Pred ATMO = (c, n) -> n.atmo;
    private static final Pred ASTRO = (c, n) -> n.astro;
    private static final Pred WATER0 = (c, n) -> n.water == 0;
    private static Pred beyond(String zone) { return (c, n) -> zi(n.z) > zi(zone); }
    private static Pred zone(String... z) { Set<String> s = Set.of(z); return (c, n) -> s.contains(n.z); }
    private static Pred notZone(String... z) { Set<String> s = Set.of(z); return (c, n) -> !s.contains(n.z); }
    private static Pred ids(String... id) { Set<String> s = Set.of(id); return (c, n) -> s.contains(n.id); }
    private static Pred named(String... prefixes) {
        return (c, n) -> {
            for (String p : prefixes) if (n.name != null && (n.name.equals(p) || n.name.startsWith(p + ":"))) return true;
            return false;
        };
    }

    /** The Sites at the end of a coloured signpost route (B7i): Venus Aerostat, Mars, Aeneas, Callisto, Enceladus, Lutetia, Eros, Mercury (read off the board). */
    static final Set<String> SIGNPOSTED = Set.of("35", "340", "341", "342", "513", "538", "539", "660", "1029", "241", "345", "346");
    private static final Pred SIGNPOSTED_SITE = (c, n) -> SIGNPOSTED.contains(n.id);

    /** The Sites that are one end of a Space Elevator icon of the board (built or not). */
    static boolean elevatorSite(String id) {
        for (var e : GameData.get().rules.elevators) if (e.a().equals(id) || e.b().equals(id)) return true;
        return false;
    }

    /** The Stack is at the Space of the isobank (4D2, Module 4's Exodus destinations "isobank"). */
    private static boolean atIsobank(Ctx c) {
        if (Starship.onMap(c.g())) return c.g().starship.node != null && c.g().starship.node.equals(c.node()); // 4D3: while the starship is on the map the destination "isobank" is the starship
        return c.g().isobank != null && c.g().isobank.node != null && c.g().isobank.node.equals(c.node());
    }

    private static final Pred ELEVATOR_SITE = (c, n) -> elevatorSite(n.id);

    /** Buggy roads (the yellow dashed lines of the board), one set per road group: identical to the "Buggy Group" column of the planner's docs/rules/sites.csv (Mars three Sites, the other bodies two). */
    private static final List<Set<String>> ROADS = List.of(
            Set.of("114", "115"), Set.of("561", "562"), Set.of("538", "539"), Set.of("568", "569"), Set.of("615", "616"),
            Set.of("752", "753"), Set.of("1148", "1149"), Set.of("340", "341", "342"), Set.of("345", "346"));

    /** Are the two Sites joined by a buggy road? */
    public static boolean road(String a, String b) {
        if (a == null || b == null || a.equals(b)) return false;
        for (Set<String> s : ROADS) if (s.contains(a) && s.contains(b)) return true;
        return false;
    }

    /** The Sites a buggy road leads to from {@code id}. */
    public static List<String> roadsFrom(String id) {
        List<String> out = new ArrayList<>();
        for (Set<String> s : ROADS) if (s.contains(id)) for (String o : s) if (!o.equals(id)) out.add(o);
        return out;
    }

    /** A Colony dome (anyone's) on a Site: a BEO Colony here. */
    static boolean colony(GameState g, String id) { Site s = g.sites.get(id); return s != null && s.colony; }

    private static final Pred COLONY = (c, n) -> colony(c.g(), n.id);

    /** Does the Stack carry one of the player's Humans (Crew, a Human Colonist)? */
    static boolean human(Ctx c) {
        for (CardInst x : c.stack().cards) {
            if (x.crew != null && StateOps.crewOwner(c.g(), x, c.p().idx) == c.p().idx) return true;
            if (Colonists.isColonist(x) && Colonists.isHuman(c.g(), x)) return true;
        }
        return false;
    }

    /** Is this Space a flyby Space (printed bonus; the Venus flyby only in season blue; the Solar Oberth flyby)? */
    static boolean flyby(GameState g, GameMap.Node n) {
        if (n == null) return false;
        if ("venus".equals(n.t)) return "blue".equals(StateOps.season(g));
        return n.fly > 0 || n.oberth;
    }

    /* ------------------------------------------------------------------------------------------------ step builders */

    private static Contracts.Met no(String why) { return new Contracts.Met(false, why); }
    private static final Contracts.Met YES = new Contracts.Met(true, null);

    /** The Stack stands at a Site that meets {@code pred}. */
    private static Step site(String text, Pred pred) {
        return new Step(text, c -> {
            GameMap.Node n = c.here();
            return n != null && n.isSite() && pred.ok(c, n) ? YES : no("The Stack is not at " + text + ".");
        });
    }

    /** The Stack stands at one of the named Spaces. */
    private static Step at(String text, String... node) {
        Set<String> s = Set.of(node);
        return new Step(text, c -> s.contains(c.node()) ? YES : no("The Stack is not at " + text + "."));
    }

    /** The Stack entered one of the Spaces this Turn. */
    private static Step enter(String text, String... node) {
        Set<String> s = Set.of(node);
        return new Step(text, c -> {
            for (int i = 1; i < c.entered().size(); i++) if (s.contains(c.entered().get(i))) return YES;
            return no("The Stack has not entered " + text + " this Turn.");
        });
    }

    /** The Stack entered {@code n} different Spaces that satisfy {@code pred} this Turn. */
    private static Step enterMany(String text, int n, Predicate<GameMap.Node> pred, java.util.function.BiPredicate<Ctx, GameMap.Node> ctxPred) {
        return new Step(text, c -> {
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 1; i < c.entered().size(); i++) {
                GameMap.Node x = map().node(c.entered().get(i));
                if (x != null && pred.test(x) && (ctxPred == null || ctxPred.test(c, x))) seen.add(x.id);
            }
            return seen.size() >= n ? YES : no("The Stack has entered " + seen.size() + " of the " + n + " different " + text + " this Turn.");
        });
    }

    private static Def def(boolean ret, Step... steps) { return new Def(List.of(steps), ret); }

    private static Def one(String text, Pred pred, boolean ret) { return def(ret, site(text, pred)); }

    private static Contracts.Met stepNeedsDifferent(Ctx c, Contracts.Met m) { return m; }

    /** A Site meeting {@code pred} that is a different Space than the one an earlier step was met at. */
    private static Step siteOther(String text, Pred pred) {
        return new Step(text, c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite() || !pred.ok(c, n)) return no("The Stack is not at " + text + ".");
            if (c.rec().at != null && c.rec().at.contains(n.id)) return no("That is the same Site as before: the next one must be a different one.");
            return YES;
        });
    }

    /** The Stack carries an Operational card of the deck (a GW/TW thruster, a robonaut...). */
    static boolean operationalCard(Ctx c, String deck, java.util.function.Predicate<CardStats> more) {
        Cards.Analysis an = Cards.analyze(c.stack().cards, c.here().z);
        for (int i = 0; i < an.st.size(); i++) {
            CardStats s = an.st.get(i);
            if (deck.equals(s.deck) && Cards.operational(an, i) && (more == null || more.test(s))) return true;
        }
        return false;
    }

    /** The Stack was liftoff from the Site of the first step this Turn: its Turn path starts there and leaves it. */
    private static Step liftoffFromFirst(String text) {
        return new Step(text, c -> {
            String first = c.rec().at == null || c.rec().at.isEmpty() ? null : c.rec().at.get(0);
            if (first == null) return no("Reach the Site first.");
            List<String> e = c.entered();
            return e.size() > 1 && e.get(0).equals(first) ? YES : no("The Stack has not lifted off from " + map().name(first) + " this Turn.");
        });
    }

    private static Def named(boolean ret, String text, String... nodes) { return def(ret, at(text, nodes)); }

    /* ------------------------------------------------------------------------------------------------ the table */

    private static void put(String id, String side, Def d) { TABLE.put(id + side, d); }

    private static void build() {
        // ---- Individuality-Freedom
        put("M4N217", "f", one("an unexplored Site of Size 2+", UNEXPLORED.and(size(2)), true));
        put("M4N217", "r", def(false, new Step("your Anchored Bernal not in the Venus, Earth or Mars zones", c -> {
            if (!BernalStack.isKey(c.key()) || !BernalStack.isAnchored(c.stack())) return no("The Stack is not one of your Anchored Bernals.");
            return Set.of("venus", "earth", "mars").contains(map().zoneOf(c.node())) ? no("The Bernal is in the " + map().zoneOf(c.node()) + " zone.") : YES;
        })));
        put("M4N218", "f", one("an unexplored Synodic Site", UNEXPLORED.and(SYNODIC), false));
        put("M4N218", "r", one("a Submarine Site beyond the Ceres zone", SUB.and(beyond("ceres")), false));
        put("M4N219", "f", one("an unexplored Lunar Site", UNEXPLORED.and(named("Luna")), true));
        put("M4N219", "r", named(true, "the Venus Site", "35"));
        put("M4N220", "f", one("an unexplored Mercury Site", UNEXPLORED.and(named("Mercury")), false));
        put("M4N220", "r", named(false, "Miranda", "675"));
        put("M4N221", "f", def(false, enterMany("flyby Spaces", 4, n -> true, (c, n) -> flyby(c.g(), n))));
        put("M4N221", "r", def(false, enterMany("flyby Spaces beyond the Ceres zone", 2, n -> zi(n.z) > zi("ceres"), (c, n) -> flyby(c.g(), n))));
        put("M4N222", "f", one("a Site in a zone with an unclaimed glory chit", (c, n) -> Boolean.TRUE.equals(c.g().glory.get(n.z)), false));
        put("M4N222", "r", one("Triton, Io or Ganymede", named("Triton", "Io", "Ganymede"), true));
        put("M4N223", "f", def(true, new Step("a Site Adjacent to a Hazard Space", c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite()) return no("The Stack is not at a Site.");
            for (GameMap.Route r : map().routes(n.id)) if (map().node(r.to).haz != null) return YES;
            return no("No Hazard Space is Adjacent to this Site.");
        })));
        put("M4N223", "r", def(true, new Step("a Site in the farthest zone whose glory chit has been claimed", c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite()) return no("The Stack is not at a Site.");
            int far = -1;
            for (var z : GameData.get().rules.zones) if (!Boolean.TRUE.equals(c.g().glory.get(z.id()))) far = Math.max(far, zi(z.id()));
            if (far < 0) return no("No glory chit has been claimed yet.");
            return zi(n.z) == far ? YES : no("The farthest zone with a claimed glory chit is the " + GameData.get().rules.zones.get(far).name() + " zone.");
        })));
        put("M4N224", "f", named(false, "Chiron", "493"));
        put("M4N224", "r", named(true, "Okyrhoe", "617"));
        put("M4N225", "f", def(true, enter("the Solar Oberth", "1486")));
        put("M4N225", "r", def(false, new Step("with a Human, enter a Hazard, make a Hazard Roll, and land at your Factory in the same Turn", c -> {
            if (!human(c)) return no("A Human must be in the Stack.");
            boolean haz = false;
            for (int i = 1; i < c.entered().size(); i++) if (map().node(c.entered().get(i)).haz != null) haz = true;
            if (!haz) return no("The Stack has not entered a Hazard this Turn.");
            if (c.g().turn.hazRoll == null || !c.g().turn.hazRoll.contains(c.key())) return no("The Stack has not made a Hazard Roll this Turn (FINAO does not count).");
            GameMap.Node n = c.here();
            Site s = c.g().sites.get(c.node());
            if (n == null || !n.isSite() || s == null || !s.factory || s.claim == null || s.claim != c.p().idx) return no("The Stack has not landed at your Factory.");
            if (c.entered().size() < 2 || !c.entered().get(c.entered().size() - 1).equals(c.node())) return no("The Stack must land this Turn.");
            return YES;
        })));
        put("M4N226", "f", named(true, "Mars North Pole", "340"));
        put("M4N226", "r", named(false, "Bee-Zed", "1095"));
        put("M4N227", "f", one("an unexplored Atmospheric Site", UNEXPLORED.and(ATMO), false));
        put("M4N227", "r", def(false, site("an unexplored Atmospheric Site", UNEXPLORED.and(ATMO)), siteOther("a different unexplored Atmospheric Site", UNEXPLORED.and(ATMO))));
        put("M4N228", "f", named(false, "Icarus", "132"));
        put("M4N228", "r", named(false, "Kreutz Sungrazer", "619"));
        put("M4N229", "f", one("an unexplored Submarine Site", UNEXPLORED.and(SUB), false));
        put("M4N229", "r", named(false, "Icarus", "132"));
        put("M4N230", "f", one("an unexplored Site of Size 2+", UNEXPLORED.and(size(2)), false));
        put("M4N230", "r", one("an unexplored Site of Size 7+ outside the Earth zone", UNEXPLORED.and(size(7)).and(notZone("earth")), false));
        put("M4N231", "f", one("an unexplored Site of Size 2+ and Spectral Type S", UNEXPLORED.and(size(2)).and(spec("S")), false));
        put("M4N231", "r", named(false, "Phoebe", "1116"));
        put("M4N232", "f", def(false, new Step("Mercury L1 to Mercury L3 in 1 Turn", c -> {
            if (!"191".equals(c.node())) return no("The Stack is not at Mercury L3.");
            int a = c.entered().indexOf("209");
            return a >= 0 && a < c.entered().lastIndexOf("191") ? YES : no("The Stack has not come from Mercury L1 this Turn.");
        })));
        put("M4N232", "r", def(false, new Step("an Operational GW/TW thruster at Comet Neujmin 1", c -> {
            if (!"522".equals(c.node())) return no("The Stack is not at Comet Neujmin 1.");
            return operationalCard(c, "gw", null) ? YES : no("No Operational GW/TW thruster is in the Stack.");
        })));
        put("M4N233", "f", def(false, site("an unexplored Site of Size 6+", UNEXPLORED.and(size(6))), liftoffFromFirst("liftoff from that Site")));
        put("M4N233", "r", def(false, site("an unexplored Synodic Site of Spectral Type D", UNEXPLORED.and(SYNODIC).and(spec("D"))), new Step("Vesta", c -> "365".equals(c.node()) ? YES : no("The Stack is not at Vesta."))));
        put("M4N234", "f", named(false, "Hyperion", "1147"));
        put("M4N234", "r", named(false, "the Saturn aerostat", "1188"));
        put("M4N235", "f", one("a Mercury Site", named("Mercury"), false));
        put("M4N235", "r", one("an unexplored Submarine Site beyond the Ceres zone", UNEXPLORED.and(SUB).and(beyond("ceres")), true));
        put("M4N236", "f", def(false, new Step("an Operational robonaut and refinery at a Busted Site of Size 1", c -> {
            GameMap.Node n = c.here();
            Site s = c.g().sites.get(c.node());
            if (n == null || !n.isSite() || n.size != 1 || s == null || !s.busted) return no("The Stack is not at a Busted Site of Size 1.");
            if (!operationalCard(c, "robonaut", null)) return no("No Operational robonaut in the Stack.");
            return operationalCard(c, "refinery", null) ? YES : no("No Operational refinery in the Stack.");
        })));
        put("M4N236", "r", def(false, new Step("using your freighter, enter the Saturn flyby and stop on a Crash Hazard in the same Turn", c -> {
            if (!FreighterStack.KEY.equals(c.key())) return no("The contract must travel in your Freighter Stack.");
            if (!c.entered().subList(Math.min(1, c.entered().size()), c.entered().size()).contains("655")) return no("The Freighter has not entered the Saturn flyby this Turn.");
            return Hazards.crash(c.here()) ? YES : no("The Freighter is not stopped on a Crash Hazard.");
        })));
        put("M4N237", "f", one("an unexplored Signposted Site", UNEXPLORED.and(SIGNPOSTED_SITE), false));
        put("M4N237", "r", def(false, new Step("your Colony connected by buggy road to any Colony", c -> {
            Site s = c.g().sites.get(c.node());
            if (s == null || !s.colony || s.claim == null || s.claim != c.p().idx) return no("The Stack is not at one of your Colonies.");
            for (String o : roadsFrom(c.node())) if (colony(c.g(), o)) return YES;
            return no("No Colony is connected to this one by a buggy road.");
        })));
        put("M4N238", "f", named(true, "Echeclus", "1049"));
        put("M4N238", "r", one("an unexplored Atmospheric Site beyond the Jupiter zone", UNEXPLORED.and(ATMO).and(beyond("jupiter")), true));
        put("M4N239", "f", def(false, new Step("a Hazard Space adjacent to Comet Phaethon", c -> {
            GameMap.Node n = c.here();
            if (n == null || n.haz == null) return no("The Stack is not on a Hazard Space.");
            for (GameMap.Route r : map().routes("217")) if (r.to.equals(c.node())) return YES;
            return no("This Hazard Space is not Adjacent to Comet Phaethon.");
        })));
        put("M4N239", "r", named(false, "Rhea", "653"));
        put("M4N240", "f", one("an unexplored Astrobiology Site", UNEXPLORED.and(ASTRO), false));
        put("M4N240", "r", one("any player's Colony at an Atmospheric Site outside the Mars zone", COLONY.and(ATMO).and(notZone("mars")), false));
        // ---- Equality-Authority
        put("M4N241", "f", named(false, "Davida", "410"));
        put("M4N241", "r", named(false, "Sycorax", "717"));
        put("M4N242", "f", named(false, "Cruithne", "13"));
        put("M4N242", "r", named(false, "Comet Crommelin", "620"));
        put("M4N243", "f", def(false, new Step("a Human Crew or Colonist at a Site beyond the Mars zone or of Size 9+", c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite() || !(zi(n.z) > zi("mars") || n.size >= 9)) return no("The Stack is not at a Site beyond the Mars zone or of Size 9+.");
            return human(c) ? YES : no("A Human Crew or Colonist must be in the Stack.");
        })));
        put("M4N243", "r", def(false, new Step("any player's Mercury Colony with an augmented Colonist and an Operational buggy robonaut", c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite() || !named("Mercury").ok(c, n) || !colony(c.g(), n.id)) return no("The Stack is not at a Colony on Mercury.");
            if (!Contracts.augmentedColonist(c.g(), c.p(), c.stack())) return no("An augmented Colonist must be in the Stack.");
            return operationalCard(c, "robonaut", s -> s.isru != null && Cards.platforms(s.isru).contains("buggy")) ? YES : no("An Operational robonaut with a buggy platform must be in the Stack.");
        })));
        put("M4N244", "f", def(false, site("an unexplored Space Elevator Site of Size 2+", UNEXPLORED.and(size(2)).and(ELEVATOR_SITE)), liftoffFromFirst("liftoff from that Site")));
        put("M4N244", "r", def(false, new Step("your Factory Site at one end of a Space Elevator icon", c -> {
            Site s = c.g().sites.get(c.node());
            return s != null && s.factory && s.claim != null && s.claim == c.p().idx && elevatorSite(c.node()) ? YES : no("The Stack is not at your Factory at the end of a Space Elevator.");
        })));
        put("M4N245", "f", one("an unexplored Site of Size 2+ with Hydration zero", UNEXPLORED.and(size(2)).and(WATER0), true));
        put("M4N245", "r", def(false, new Step("an Aerobrake Space beyond the Jupiter zone", c -> {
            GameMap.Node n = c.here();
            return Hazards.aerobrake(n) && zi(n.z) > zi("jupiter") ? YES : no("The Stack is not on an Aerobrake Space beyond the Jupiter zone.");
        })));
        put("M4N246", "f", named(true, "Comet Phaethon", "217"));
        put("M4N246", "r", named(true, "Agamemnon or Aeneas", "588", "513"));
        // ---- Honor-Unity
        put("M4N247", "f", named(false, "Comet Holmes", "403"));
        put("M4N247", "r", def(false, new Step("the isobank with an augmented Colonist", c -> {
            if (!atIsobank(c)) return no("The Stack is not at the isobank.");
            return Contracts.augmentedColonist(c.g(), c.p(), c.stack()) ? YES : no("An augmented Colonist must be in the Stack.");
        })));
        put("M4N248", "f", one("an unexplored Synodic Site open in season blue in the Ceres zone", UNEXPLORED.and(SYNODIC).and((c, n) -> "blue".equals(n.syn)).and(zone("ceres")), false));
        put("M4N248", "r", def(false, new Step("your augmented Colonist at a Submarine Site", c -> {
            GameMap.Node n = c.here();
            if (n == null || !n.isSite() || !n.sub) return no("The Stack is not at a Submarine Site.");
            return Contracts.augmentedColonist(c.g(), c.p(), c.stack()) ? YES : no("An augmented Colonist of yours must be in the Stack.");
        })));
        put("M4N249", "f", def(true, site("a BEO Colony (any player's)", COLONY), siteOther("a different BEO Colony", COLONY)));
        put("M4N249", "r", def(false, new Step("the isobank with a spaceborn or Promoted Colonist", c -> {
            if (!atIsobank(c)) return no("The Stack is not at the isobank.");
            for (CardInst x : c.stack().cards) if (Colonists.isColonist(x) && (Colonists.isPromoted(x) || Colonists.isSpacebornCard(x))) return YES;
            return no("A spaceborn or Promoted Colonist must be in the Stack.");
        })));
        put("M4N250", "f", one("any player's BEO Colony", COLONY, false));
        put("M4N250", "r", def(false, new Step("the isobank", c -> atIsobank(c) ? YES : no("The Stack is not at the isobank."))));
        put("M4N251", "f", one("any player's BEO Colony", COLONY, false));
        put("M4N251", "r", def(false, new Step("your Colonist Colocated with a target augmented Colonist beyond the Ceres zone", c -> {
            GameMap.Node n = c.here();
            if (n == null || zi(n.z) <= zi("ceres")) return no("The Stack is not beyond the Ceres zone.");
            boolean mine = false;
            for (CardInst x : c.stack().cards) if (Colonists.isColonist(x)) mine = true;
            if (!mine) return no("A Colonist of yours must be in the Stack.");
            for (Player q : c.g().players) if (q != c.p() && c.node() != null) for (Colonists.Held h : Augmentations.colonistsAt(q, c.node())) if (Augmentations.augmented(h.card())) return YES;
            return no("An opponent's augmented Colonist (the target) must be Colocated.");
        })));
        put("M4N252", "f", def(false, site("a Mars Site", named("Mars")), new Step("Sol-Mars L1", c -> "152".equals(c.node()) ? YES : no("The Stack is not at Sol-Mars L1."))));
        put("M4N252", "r", one("an unexplored Ganymede, Quaoar or Comet Holmes Site", UNEXPLORED.and(named("Ganymede", "Quaoar", "Comet Holmes")), false));
        // ---- Exodus
        put("M4N253", "f", named(false, "the Uranus aerostat", "685"));
        put("M4N253", "r", def(false, new Step("your Factory of your isostandard in the Neptune zone", c -> {
            Site s = c.g().sites.get(c.node());
            GameMap.Node n = c.here();
            if (s == null || !s.factory || s.claim == null || s.claim != c.p().idx || n == null || !"neptune".equals(n.z)) return no("The Stack is not at your Factory in the Neptune zone.");
            return n.spec.equals(c.p().isoStd) ? YES : no("That Factory is not of your isostandard.");
        })));
        put("M4N254", "f", named(true, "the Saturn aerostat", "1188"));
        put("M4N254", "r", def(false, new Step("a Factory on Pluto or Charon", c -> {
            Site s = c.g().sites.get(c.node());
            if (!Set.of("801", "798").contains(c.node()) || s == null || !s.factory) return no("The Stack is not at a Factory on Pluto or Charon.");
            return s.claim != null && (s.claim == c.p().idx || Politics.treaty(c.g(), c.p().idx)) ? YES : no("Using that Factory needs its owner's permission.");
        })));
        put("M4N255", "f", def(true, enter("the Solar Oberth", "1486"), site("a Synodic Site in the Uranus zone", SYNODIC.and(zone("uranus")))));
        put("M4N255", "r", named(false, "Larissa", "763"));
        put("M4N256", "f", def(true, new Step("your Anchored non-Home Bernal", c -> bernalStep(c)), new Step("your other Anchored non-Home Bernal", c -> {
            Contracts.Met m = bernalStep(c);
            if (!m.met()) return m;
            return c.rec().at != null && c.rec().at.contains(c.node()) ? no("That is the same Bernal as before: the next one must be your other Bernal.") : YES;
        })));
        put("M4N256", "r", def(false, new Step("Quaoar with a Promoted Bernal", c -> {
            if (!"820".equals(c.node())) return no("The Stack is not at Quaoar.");
            for (CardInst x : c.stack().cards) if (BernalStack.isBernalCard(x) && "p".equals(x.side)) return YES;
            return no("A Promoted Bernal must be in the Stack.");
        })));
        put("M4N257", "f", def(true, site("a Mercury Site", named("Mercury")), enterMany("Radiation Belt Spaces in the Saturn zone or beyond", 2, n -> "radhaz".equals(n.t) && zi(n.z) >= zi("saturn"), null)));
        put("M4N257", "r", named(false, "Teharonhiyawako", "828"));
        put("M4N258", "f", named(false, "Arrokoth", "1343"));
        put("M4N258", "r", named(false, "2002 TX", "874"));
    }

    private static Contracts.Met bernalStep(Ctx c) {
        Player p = c.p();
        for (String bk : BernalStack.KEYS) {
            Stack b = p.stacks.get(bk);
            if (b == null || !BernalStack.isAnchored(b) || bk.equals(BernalStack.homeKey(p))) continue;
            if (b.node.equals(c.node())) return YES;
        }
        return no("The Stack is not at one of your Anchored non-Home Bernals.");
    }
}
