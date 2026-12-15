package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.hf4all.game.engine.RuleError.check;

/**
 * Futures (Module 1, 1D; needs Modules 0, 1 and 2): quests printed on the Purple-Side of promoted Colonists, Freighters and GW (TW) thrusters.
 *
 * <p>Every Future of the 32 Purple-Side cards is one {@link Def} in {@link #BY_CARD}: its card id, name, kind, VP rule, whether it is an Endgame star,
 * its (not yet implemented) ongoing effects and a requirement checker {@link Req}. A checker fills a {@link Ctx} with requirement lines (met or not,
 * "not yet available" for what the map does not have yet) and with the things the attempt spends. {@link #evaluate} runs it for the current state;
 * {@link #attempt} is the Epic Hazard Operation for a Future (1A6): when everything holds, a Hazard Roll (or FINAO) decides - a 1 decommissions the Human
 * unit that took the risk, a success gives the player a star ({@code Player.stars}). An Endgame star is re-checked at scoring ({@link #starVp}).
 *
 * <p>Card text vs. the rulebook list (1D3-1D5), the card wins: Mass Beam's card has no "Freighters get net thrust 3"; Fusion Candle's card does not name the Human /
 * thruster colocation; Enzmann and Lithiated Ammonia cards omit "and the TW thruster"; Star Wisp's card says the promoted Freighter (the rulebook: a Mobile Factory) at a
 * sunlens; the Mini-Black Hole card says "with 10 isotope FTs" (rulebook: spending them) - they are spent; Submariner's card says "3 Submarines" (rulebook: Factories or
 * Colonies); Dyson Bubble's card says "owned on Mercury" (rulebook: by any player) - any player's Factories count; Secession exists twice (New Attica 7 VP as in the rulebook,
 * Soldier Caste 10 VP with a Dirtside 5+, not in the rulebook list); New Venus / Footfall cards add Endgame token removal (part 2). Where the card names no place but the
 * rulebook does (Freighter at its Bernal, Beanstalk at an elevator end), the rulebook's place is required. The radiator of a thruster is not one of its "supports" for the
 * comet strike.
 *
 * <p>State: {@code GameState.config.futures} (true with the option) and {@code Player.stars}; both null without Futures.
 */
public final class Futures {

    private Futures() {}

    public enum Kind { TW, FREIGHTER, COLONIST }

    /** One requirement line: its text, whether it holds, and whether it cannot be met yet because the game part it needs is missing. */
    public record Item(String text, boolean ok, boolean notYet) {}

    /** A human who may take the Epic Hazard: the stack card, as the client addresses it. */
    public record Unit(int pi, String key, int idx, String name) {}

    @FunctionalInterface
    interface Req { void check(Ctx c); }

    /**
     * A Future. {@code vpKind}: "fixed" (the {@code vp} of the card), "dyson", "beanstalk", "etlife", "pansapiens" (formulas, see {@link #formulaVp}) or "starwisp".
     * {@code effects}: ongoing effects keys (parts 2 and 3). {@code adAstra}: exits the map. {@code casus}: Casus Belli (War of Independence).
     */
    public record Def(String card, String name, Kind kind, int vp, String vpKind, boolean endgame, boolean casus, boolean adAstra, List<String> effects, Req req) {
        public String title() { return Character.toUpperCase(name.charAt(0)) + name.substring(1) + " Future"; }
    }

    static final Map<String, Def> BY_CARD = new LinkedHashMap<>();

    private static GameMap map() { return GameData.get().map; }
    private static CardDb cards() { return GameData.get().cards; }

    public static boolean enabled(GameState g) { return g.config != null && Boolean.TRUE.equals(g.config.futures); }

    public static Def def(String cardId) { return BY_CARD.get(cardId); }

    /** Does this card instance show a Future (Purple-Side of a Future card)? */
    public static Def defOf(CardInst c) { return c != null && c.crew == null && "p".equals(c.side) ? BY_CARD.get(c.id) : null; }

    /* ---------------------------------------------------------------------------------------------- the check context */

    /** What a checker sees and fills in: the game, the player, where the Future card is, and the requirement lines. */
    static final class Ctx {
        final GameState g;
        final Player p;
        final String key;
        final int idx;
        final String node;
        /** Scoring re-check of an Endgame star: only lasting requirements count, spending is not asked again. */
        final boolean endgame;
        final List<Item> items = new ArrayList<>();
        final List<Runnable> spends = new ArrayList<>();
        /** The Site the Future acts on (New Venus / Footfall: the comet), recorded in the star. */
        String starSite;

        Ctx(GameState g, Player p, String key, int idx, boolean endgame) {
            this.g = g;
            this.p = p;
            this.key = key;
            this.idx = idx;
            this.node = StateOps.stackNode(p, key);
            this.endgame = endgame;
        }

        /** A lasting requirement. */
        void req(String text, boolean ok) { items.add(new Item(text, ok, false)); }

        /** A requirement of the attempt only (not asked again at the end of the game). */
        void once(String text, boolean ok) { if (!endgame) items.add(new Item(text, ok, false)); }

        /** Something spent by the attempt, when it holds ({@code ok}); skipped at the scoring re-check. */
        void spend(String text, boolean ok, Runnable what) {
            if (endgame) return;
            items.add(new Item(text, ok, false));
            spends.add(what);
        }

        /** A requirement that cannot be met yet (the Ad Astra exits, the sunlens points). */
        void notYet(String text) { items.add(new Item(text + " - not available yet", false, true)); }

        boolean ok() { return items.stream().allMatch(Item::ok); }

        Site site(String id) { return g.sites.get(id); }

        boolean ownFactory(String site) { Site s = g.sites.get(site); return s != null && s.factory && s.claim != null && s.claim == p.idx; }
    }

    /* ---------------------------------------------------------------------------------------------- helpers over the state */

    private static String siteName(String id) { return map().name(id); }

    /** Sites (ids) of the map satisfying the predicate. */
    private static List<String> sites(java.util.function.Predicate<GameMap.Node> f) {
        List<String> out = new ArrayList<>();
        for (GameMap.Node n : map().nodes().values()) if (n.isSite() && f.test(n)) out.add(n.id);
        return out;
    }

    /** The player's Anchored Bernals (keys) whose card is promoted (a Lab, 2A3c); not the Home Bernal when {@code dirtside} is asked for. */
    private static List<String> promotedBernals(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        for (String bk : BernalStack.KEYS) {
            Stack s = p.stacks.get(bk);
            if (!BernalStack.isAnchored(s)) continue;
            int bi = BernalStack.indexOfCard(s.cards);
            if (bi >= 0 && "p".equals(s.cards.get(bi).side)) out.add(bk);
        }
        return out;
    }

    private static List<String> dirtsideSites(GameState g, Player p, String bk) {
        List<String> out = new ArrayList<>();
        for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, p.idx, bk)) out.add(d.site());
        return out;
    }

    private static boolean anyDirtside(GameState g, Player p, List<String> bernals, java.util.function.Predicate<GameMap.Node> f) {
        for (String bk : bernals) for (String s : dirtsideSites(g, p, bk)) if (f.test(map().node(s))) return true;
        return false;
    }

    private static int hydration(GameState g, Player p, String bk) {
        int w = 0;
        for (String s : dirtsideSites(g, p, bk)) w += map().node(s).water;
        return w;
    }

    private static boolean isAerostat(GameMap.Node n) { return n.atmo && n.name != null && n.name.toLowerCase(java.util.Locale.ROOT).contains("aerostat"); }

    private static boolean namedLike(GameMap.Node n, String prefix) { return n.name != null && n.name.startsWith(prefix); }

    private static int ownFactoriesWhere(GameState g, Player p, java.util.function.Predicate<GameMap.Node> f) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.factory && s.claim != null && s.claim == p.idx && f.test(map().node(id))) n++;
        }
        return n;
    }

    /** Sites of the Trojan camps of Jupiter (the dashed areas of the board): the Greek camp (Agamemnon and its moonlet, Nestor, Telamon, Achilles, Hektor and its moonlet) and the Trojan camp (Aeneas, Tithonus, Laocoon, Antenor, Menoetius, Glaukos, Patroclus). */
    private static final List<String> GREEK_CAMP = List.of("588", "589", "591", "592", "595", "597", "598"), TROJAN_CAMP = List.of("494", "495", "496", "507", "508", "513", "516");
    private static final String MERCURY_A = "345", MERCURY_B = "346", KREUTZ = "619", SEDNA = "865";

    static boolean astroColony(GameMap.Node n) { return n.astro; }

    private static int ownAstroColonies(GameState g, Player p) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.colony && s.claim != null && s.claim == p.idx && map().node(id).astro) n++;
        }
        return n;
    }

    private static int ownConnectedFactories(GameState g, Player p) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) if (g.sites.get(id).factory && g.sites.get(id).claim != null && g.sites.get(id).claim == p.idx && Elevators.connected(g, id)) n++;
        return n;
    }

    /** Factories (any player's) connected to a Space Elevator. */
    private static int connectedFactories(GameState g) {
        int n = 0;
        for (String id : StateOps.siteIds(g)) if (g.sites.get(id).factory && Elevators.connected(g, id)) n++;
        return n;
    }

    private static int builtElevators(GameState g) { return g.elevators == null ? 0 : g.elevators.size(); }

    private static boolean atElevatorEnd(GameState g, String node) {
        if (g.elevators == null) return false;
        for (String id : g.elevators) {
            var e = GameData.get().rules.elevators.stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
            if (e != null && (node.equals(e.a()) || node.equals(e.b()))) return true;
        }
        return false;
    }

    /** Promoted Colonists (Purple-Side) of the player at a Space, optionally Humans only. */
    private static int promotedColonistsAt(GameState g, Player p, String node, boolean humanOnly) {
        int n = 0;
        for (Colonists.Held h : Colonists.inPlay(p)) {
            if (!node.equals(StateOps.stackNode(p, h.key()))) continue;
            if ("p".equals(h.card().side) && (!humanOnly || Colonists.isHuman(g, h.card()))) n++;
        }
        return n;
    }

    /** The Humans of the player standing at a Space: their Crew (in any stack there) and their Human Colonists. */
    public static List<Unit> humans(GameState g, Player p, String node) {
        List<Unit> out = new ArrayList<>();
        for (Player q : g.players) {
            for (String k : StateOps.STACKS) {
                Stack s = q.stacks.get(k);
                if (s == null || !node.equals(StateOps.stackNode(q, k))) continue;
                for (int i = 0; i < s.cards.size(); i++) {
                    CardInst c = s.cards.get(i);
                    if (c.crew != null && StateOps.crewOwner(g, c, q.idx) == p.idx) out.add(new Unit(q.idx, k, i, Cards.stats(c).name));
                    else if (q == p && Colonists.isColonist(c) && Colonists.isHuman(g, c)) out.add(new Unit(q.idx, k, i, Cards.stats(c).name));
                }
            }
        }
        return out;
    }

    private static boolean operational(GameState g, Player p, String key, int idx) {
        Stack s = p.stacks.get(key);
        if (s == null || idx < 0 || idx >= s.cards.size()) return false;
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(StateOps.stackNode(p, key)), StateOps.hasPowersat(g, p)); // a Powersat keeps solar cards Operational in the Neptune zone
        return Cards.statusText(an, idx).equals("Operational");
    }

    private static boolean hasStar(Player p, String name) {
        if (p.stars != null) for (Player.Star s : p.stars) if (s.future.equals(name)) return true;
        return false;
    }

    private static boolean anyStar(GameState g, String name) {
        for (Player q : g.players) if (hasStar(q, name)) return true;
        return false;
    }

    /** Spend {@code n} isotope FTs from the player's stacks at {@code node}. */
    private static void takeIso(Player p, String node, int n) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (n <= 0) return;
            if (s == null || k.equals("leo") || !node.equals(StateOps.stackNode(p, k))) continue;
            int take = Math.min(n, s.isoFtsOr0());
            if (take > 0) { StateOps.addIsoFts(p, k, -take); n -= take; }
        }
    }

    private static int isoAt(Player p, String node) {
        int n = 0;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null && !k.equals("leo") && node.equals(StateOps.stackNode(p, k))) n += s.isoFtsOr0();
        }
        return n;
    }

    /* ---------------------------------------------------------------------------------------------- the Futures */

    private static void add(String card, String name, Kind kind, int vp, String vpKind, boolean endgame, boolean casus, boolean adAstra, List<String> effects, Req req) {
        BY_CARD.put(card, new Def(card, name, kind, vp, vpKind, endgame, casus, adAstra, effects, req));
    }

    /** The Ad Astra exits (1D1b): the Spacecraft stands at the Space an exit path leaves from; the attempt then sends the whole stack off the map. */
    private static void exitHere(Ctx c) {
        var exit = GameData.get().rules.exits.stream().filter(x -> x.anchor().equals(c.node)).findFirst().orElse(null);
        c.req("The Spacecraft stands where an Ad Astra exit leaves the map: " + String.join(", ", GameData.get().rules.exits.stream().map(x -> x.name() + " (from " + map().name(x.anchor()) + ")").toList()), exit != null);
    }

    /** Ad Astra (1D1b): the whole stack leaves the map - every card is decommissioned (Colonists are exported: not Murder or a Felony, exomigration follows), FTs and carried cubes go. */
    private static void departStack(GameState g, Player p, String key) {
        Stack s = p.stacks.get(key);
        if (s == null) return;
        String where = map().name(s.node);
        for (int i = s.cards.size() - 1; i >= 0; i--) Actions.decommission(g, p.idx, key, i, Actions.Decom.of(false, false, "ad astra"));
        if (p.stacks.get(key) != null) { p.stacks.get(key).loseFts(); p.stacks.set(key, null); }
        Dice.log(g, "The " + StateOps.STACK_NAME.get(key) + " leaves the map from " + where + " on an interstellar mission (Brave New World)!", p.idx, "good");
        StateOps.cleanupStacks(g, p); // exported Colonists: exomigration (2A6)
    }

    /* ---------------------------------------------------------------------------------------------- Manifest Destiny (1D1c) */

    /** The Sites a Future names (Triton, Mercury, Sedna, a centaur, a trojan Site...), for Manifest Destiny. */
    private static java.util.Set<String> namedSites(Def d) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        switch (d.name()) {
            case "mini-black hole" -> out.addAll(sites(n -> n.centaur));
            case "mass beam" -> out.addAll(sites(n -> namedLike(n, "Io:") || namedLike(n, "Triton:")));
            case "fusion candle" -> { out.addAll(sites(n -> namedLike(n, "Triton:"))); out.add("770"); }
            case "exoplanet hunt" -> out.add(SEDNA);
            case "golden apples" -> out.add(KREUTZ);
            case "dyson bubble" -> { out.add(MERCURY_A); out.add(MERCURY_B); }
            case "seti" -> { out.addAll(GREEK_CAMP); out.addAll(TROJAN_CAMP); }
            default -> { }
        }
        return out;
    }

    /** Manifest Destiny: a Future (its Purple-Side card) you hold names {@code site}, so you may Claim Jump an opponent's Claim there without Felonious (1D1c). */
    public static boolean manifestDestiny(GameState g, Player p, String site) {
        if (!enabled(g)) return false;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) { Def d = defOf(c); if (d != null && namedSites(d).contains(site)) return true; }
        }
        return false;
    }

    /** New Venus / Footfall: decommission an Operational thruster with its supports of net thrust 7+ at an Industrialized Synodic Comet of yours. */
    private static void cometStrike(Ctx c) {
        String node = c.node;
        GameMap.Node n = map().node(node);
        boolean comet = n != null && n.isSite() && n.syn != null;
        c.starSite = node;
        c.req("The Colonist is at one of your Industrialized Synodic Comets (a Site with your Claim and Factory)", comet && c.ownFactory(node));
        Movement.Plan best = null;
        int rocketIdx = -1;
        if (comet && c.p.stacks.rocket != null && node.equals(c.p.stacks.rocket.node) && c.g.current == c.p.idx && c.g.move == null) {
            for (Movement.Plan pl : Movement.thrustOptions(c.g, null)) if (pl.net >= 7 && (best == null || pl.net > best.net)) best = pl;
        }
        final Movement.Plan strike = best;
        c.spend("Your Rocket is there with an Operational thruster and its supports of net thrust 7+ (decommissioned by the attempt)"
                + (strike != null ? " - " + strike.name + ", net " + strike.net : ""), strike != null, () -> {
            Stack r = c.p.stacks.rocket;
            List<Integer> idxs = new ArrayList<>(strike.chain);
            if (!idxs.contains(strike.idx)) idxs.add(strike.idx);
            idxs.sort((a, b) -> b - a);
            for (int i : idxs) if (i < r.cards.size()) Actions.decommission(c.g, c.p.idx, "rocket", i, Actions.Decom.of(true, false, "future"));
            StateOps.cleanupStacks(c.g, c.p);
            Site s = c.g.sites.get(node);
            if (s.factory) GameEvents.factoryLost(c.g, node, "future");
            s.factory = false;
            s.colony = false;
            s.big = null;
            s.claim = null;
            s.busted = true;
        });
    }


    private static final String HAUMEA = "880";

    /** The stack of the Future card holds a card of this deck on its Purple-Side ({@code operational}: true = Operational Black/White-Side counts too, null = Purple-Side only). */
    private static boolean stackHas(Ctx c, String deck, Boolean operational) {
        Stack s = c.p.stacks.get(c.key);
        if (s == null) return false;
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(c.node));
        for (int i = 0; i < s.cards.size(); i++) {
            CardInst x = s.cards.get(i);
            if (x.crew != null || !deck.equals(Cards.stats(x).deck)) continue;
            if (operational == null ? "p".equals(x.side) : Cards.operational(an, i)) return true;
        }
        return false;
    }

    /** An Operational reactor card of this type (stationary / burst / exotic) in the Future card's stack. */
    private static boolean operationalReactor(Ctx c, String type) {
        Stack s = c.p.stacks.get(c.key);
        if (s == null) return false;
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(c.node));
        for (int i = 0; i < an.st.size(); i++) {
            CardStats st = an.st.get(i);
            if (st.prov != null && st.prov.reactor != null && st.prov.reactor.contains(type) && Cards.operational(an, i)) return true;
        }
        return false;
    }

    static {
        // ---- TW thruster Futures (1D3): the GW card on its Purple-Side, anywhere a Human is with it
        add("M1W156", "spacefaring", Kind.TW, 7, "fixed", false, false, false, List.of("extraColonist"), c -> {
            int best = 0;
            for (String bk : BernalStack.KEYS) if (BernalStack.isAnchored(c.p.stacks.get(bk)) && !BernalStack.isHomeOrbit(c.p.stacks.get(bk).node)) best = Math.max(best, hydration(c.g, c.p, bk));
            c.req("A Bernal of yours with 8+ dirtside hydration (your best: " + best + ")", best >= 8);
        });
        add("M1W157", "mini-black hole", Kind.TW, 10, "fixed", false, false, false, List.of("doubleIsotope"), c -> {
            GameMap.Node n = map().node(c.node);
            boolean centaur = n != null && n.isSite() && n.centaur;
            Site s = c.g.sites.get(c.node);
            c.req("The thruster is at an Industrialized centaur (a Site with a Factory)", centaur && s != null && s.factory);
            int have = isoAt(c.p, c.node);
            c.spend("10 isotope FTs of yours there, spent by the attempt (you have " + have + ")", have >= 10, () -> takeIso(c.p, c.node, 10));
        });
        add("M1W158", "mass beam", Kind.TW, 7, "fixed", false, false, false, List.of("massBeam"), c ->
            c.req("A promoted Anchored Bernal of yours with an Io or Triton Dirtside",
                    anyDirtside(c.g, c.p, promotedBernals(c.g, c.p), n -> namedLike(n, "Io:") || namedLike(n, "Triton:"))));
        add("M1W159", "fusion candle", Kind.TW, 14, "fixed", false, false, false, List.of("doubleIsotope"), c -> {
            boolean colony = false;
            for (String id : sites(n -> namedLike(n, "Triton:"))) { Site s = c.g.sites.get(id); if (s != null && s.colony && s.claim != null && s.claim == c.p.idx) colony = true; }
            c.req("Your Colony on Triton", colony);
            c.req("A promoted Anchored Bernal of yours with a Neptune Aerostat Dirtside", anyDirtside(c.g, c.p, promotedBernals(c.g, c.p), n -> n.id.equals("770")));
        });
        add("M1W160", "protium fusion", Kind.TW, 10, "fixed", false, false, false, List.of("doubleIsotope"), c ->
            c.req("A promoted Anchored Bernal of yours with an H Dirtside", anyDirtside(c.g, c.p, promotedBernals(c.g, c.p), n -> "H".equals(n.spec))));
        add("M1W161", "enzmann starship", Kind.TW, 12, "fixed", false, false, true, List.of("adAstra"), c -> {
            exitHere(c);
            Stack s = c.p.stacks.get(c.key);
            int col = 0;
            for (CardInst x : s.cards) if (Colonists.isColonist(x) && "p".equals(x.side)) col++;
            c.req("2 promoted Colonists in the Spacecraft (" + col + " aboard)", col >= 2);
            c.req("A Mobile Factory carried aboard (" + s.cubesOr0() + " now)", s.cubesOr0() >= 1);
        });
        add("M1W162", "lithiated ammonia ice starship", Kind.TW, 14, "fixed", false, false, true, List.of("adAstra"), c -> {
            exitHere(c);
            int iso = c.p.stacks.get(c.key).isoFtsOr0();
            c.req("10 isotope fuel aboard (" + iso + " now)", iso >= 10);
        });

        // ---- Freighter Futures (1D4): the Freighter card (Purple-Side) with a Human at the place named
        add("M1F163", "terraform", Kind.FREIGHTER, 8, "fixed", false, false, false, List.of(), c -> {
            boolean ok = false;
            for (String bk : promotedBernals(c.g, c.p)) {
                if (!c.node.equals(c.p.stacks.get(bk).node)) continue;
                for (String s : dirtsideSites(c.g, c.p, bk)) { GameMap.Node n = map().node(s); if (n.atmo && !"mars".equals(n.z)) ok = true; }
            }
            c.req("The Freighter is at a promoted Anchored Bernal of yours with a non-martian Atmospheric Dirtside", ok);
        });
        add("M1F164", "beehive ark", Kind.FREIGHTER, 7, "fixed", false, false, false, List.of(), c -> {
            boolean ok = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node) && map().node(c.node).isSite() && map().node(c.node).syn != null) ok = true;
            c.req("The Freighter is at a promoted Bernal of yours anchored at a Synodic Comet", ok);
        });
        add("M1F165", "exoplanet hunt", Kind.FREIGHTER, 12, "fixed", true, false, false, List.of(), c -> {
            Site s = c.g.sites.get(SEDNA);
            c.req("Your Claim on " + siteName(SEDNA) + " (it must still be there at the end of the game)", s != null && s.claim != null && s.claim == c.p.idx);
        });
        add("M1F166", "beanstalk", Kind.FREIGHTER, 0, "beanstalk", true, false, false, List.of(), c -> {
            c.req("3 or more Space Elevators built (" + builtElevators(c.g) + " now)", builtElevators(c.g) >= 3);
            c.req("The Freighter and a Human are at an end of a built Space Elevator", atElevatorEnd(c.g, c.node));
            c.once("No other player has a Beanstalk star (only one player may complete it)", !anyStar(c.g, "beanstalk"));
        });
        add("M1F167", "golden apples", Kind.FREIGHTER, 14, "fixed", false, false, false, List.of("ignoreFlares"), c -> {
            c.req("Your Factory on " + siteName(KREUTZ), c.ownFactory(KREUTZ));
            c.req("The Freighter and a Human are on " + siteName(KREUTZ), KREUTZ.equals(c.node));
        });
        add("M1F168", "antimatter", Kind.FREIGHTER, 10, "fixed", false, false, false, List.of("doubleIsotope"), c -> {
            boolean ok = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node) && dirtsideSites(c.g, c.p, bk).stream().anyMatch(s -> "S".equals(map().node(s).spec))) ok = true;
            c.req("The Freighter is at a promoted Anchored Bernal of yours with an S Dirtside", ok);
        });
        add("M1F169", "star wisp", Kind.FREIGHTER, 6, "starwisp", true, false, false, List.of(), c -> {
            var lens = GameData.get().rules.sunlens.stream().filter(l -> l.node().equals(c.node)).findFirst().orElse(null);
            c.req("The promoted Freighter and a Human are at the neutrino sunlens (6 VP) or the EM sunlens (11 VP)", lens != null);
            if (lens != null) c.starSite = lens.node();
        });

        // ---- Colonist Futures (1D5): the promoted Colonist card at the place named
        for (String id : List.of("M2C180", "M2C186")) {
            boolean footfall = id.equals("M2C186");
            add(id, footfall ? "footfall" : "new venus", Kind.COLONIST, footfall ? 10 : 12, "fixed", false, footfall, false, footfall ? List.of("casusBelli", "cometTokens") : List.of("venusTokens"), Futures::cometStrike);
        }
        add("M2C181", "supreme cult", Kind.COLONIST, 10, "fixed", true, false, false, List.of("freeLobby", "legacyToAuthority"), c ->
            c.req("The Active Law is in authority", c.g.assembly != null && "authority".equals(c.g.assembly.law)));
        add("M2C183", "artificial consciousness", Kind.COLONIST, 10, "fixed", false, false, false, List.of("freeMarketAny"), c -> {
            boolean ok = false;
            for (BernalStack.Dirtside d : BernalStack.dirtsides(c.g)) {
                if (map().node(d.site()).astro && c.node.equals(d.site()) && promotedColonistsAt(c.g, c.p, d.site(), false) >= 2) ok = true;
            }
            c.req("2 promoted Colonists of yours at an Astrobiology Dirtside", ok);
        });
        add("M2C184", "seti", Kind.COLONIST, 10, "fixed", false, false, false, List.of("freeInspirationHomestead"), c -> {
            c.req("Your Factory in the Greek camp of the jovian trojans (" + String.join(", ", GREEK_CAMP.stream().map(Futures::siteName).toList()) + ")", GREEK_CAMP.stream().anyMatch(c::ownFactory));
            c.req("Your Factory in the Trojan camp (" + String.join(", ", TROJAN_CAMP.stream().map(Futures::siteName).toList()) + ")", TROJAN_CAMP.stream().anyMatch(c::ownFactory));
        });
        add("M2C182", "secession", Kind.COLONIST, 7, "fixed", false, true, false, List.of("casusBelli"), c -> {
            boolean ok = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node) && promotedColonistsAt(c.g, c.p, c.node, true) >= 2) ok = true;
            c.req("2 promoted Human Colonists of yours at a promoted Anchored Bernal of yours", ok);
        });
        add("M2C185", "secession", Kind.COLONIST, 10, "fixed", false, true, false, List.of("casusBelli"), c -> {
            boolean ok = false;
            for (String bk : BernalStack.KEYS) {
                Stack b = c.p.stacks.get(bk);
                if (!BernalStack.isAnchored(b) || !c.node.equals(b.node) || promotedColonistsAt(c.g, c.p, c.node, true) < 2) continue;
                if (dirtsideSites(c.g, c.p, bk).stream().anyMatch(s -> map().node(s).size >= 5)) ok = true;
            }
            c.req("2 promoted Human Colonists of yours at an Anchored Bernal of yours with a Dirtside of Size 5+", ok);
        });
        add("M2C187", "et life", Kind.COLONIST, 0, "etlife", true, false, false, List.of(), c -> {
            int n = ownAstroColonies(c.g, c.p);
            c.req("2 or more Astrobiological Colonies of yours (" + n + " now)", n >= 2);
        });
        add("M2C188", "aerostat", Kind.COLONIST, 14, "fixed", false, false, false, List.of("freeHomestead"), c ->
            c.req("A promoted Anchored Bernal of yours with an Aerostat Dirtside", anyDirtside(c.g, c.p, promotedBernals(c.g, c.p), Futures::isAerostat)));
        add("M2C189", "pan sapiens", Kind.COLONIST, 0, "pansapiens", true, true, false, List.of("casusBelli"), c -> {
            int n = ownConnectedFactories(c.g, c.p);
            c.req("3 Factories of yours connected to Space Elevators (" + n + " now)", n >= 3);
        });
        add("M2C190", "dyson bubble", Kind.COLONIST, 0, "dyson", false, false, false, List.of(), c ->
            c.req("Both Sites of Mercury industrialized (by any player)", c.g.sites.get(MERCURY_A) != null && c.g.sites.get(MERCURY_A).factory && c.g.sites.get(MERCURY_B) != null && c.g.sites.get(MERCURY_B).factory));
        add("M2C191", "submariner", Kind.COLONIST, 0, "fixed", false, false, false, List.of("doubleHydration"), c -> {
            int n = 0;
            for (String id : StateOps.siteIds(c.g)) {
                Site s = c.g.sites.get(id);
                if ((s.factory || s.colony) && s.claim != null && s.claim == c.p.idx && map().node(id).sub) n++;
            }
            c.req("3 Submarine Factories or Colonies of yours (" + n + " now)", n >= 3);
        });
        add("M2C192", "beanstalk", Kind.COLONIST, 0, "beanstalk", true, false, false, List.of(), c -> {
            c.req("3 or more Space Elevators built (" + builtElevators(c.g) + " now)", builtElevators(c.g) >= 3);
            c.once("No other player has a Beanstalk star (only one player may complete it)", !anyStar(c.g, "beanstalk"));
        });
        add("M2C193", "tno", Kind.COLONIST, 12, "fixed", false, false, false, List.of("freeHomestead"), c -> {
            int n = ownFactoriesWhere(c.g, c.p, x -> "neptune".equals(x.z));
            c.req("2 Industrialized Sites of yours in the Neptune zone (" + n + " now)", n >= 2);
        });
        for (String id : List.of("M2C194", "M2C195", "M2C196", "M2C197")) {
            add(id, "uplift", Kind.COLONIST, 12, "fixed", false, true, false, List.of("emancipation", "casusBelli"), c -> {
                c.once("The Robots are not Emancipated yet", !Colonists.isEmancipated(c.g));
                boolean ok = false;
                for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node)) ok = true;
                c.req("A Human of yours at a promoted Anchored Bernal of yours", ok);
                c.spend("20 Aquas, spent by the attempt (you have " + c.p.aquas + ")", c.p.aquas >= 20, () -> c.p.aquas -= 20);
            });
        }
    }

    static {
        // ---- Module 4 (Exodus) Colonist Futures: the spaceborns (M4B258-267) and the Robots (M4B252-257)
        add("M4B258", "nanite goo", Kind.COLONIST, 11, "fixed", false, false, false, List.of("freeImplantHere"), c -> {
            GameMap.Node n = map().node(c.node);
            Site s = c.g.sites.get(c.node);
            c.starSite = c.node;
            c.req("The Colonist is at your Colonized Push Factory (a Push Site with your Factory and Colony)", n != null && n.isSite() && n.push && s != null && s.factory && s.colony && s.claim != null && s.claim == c.p.idx);
        });
        add("M4B259", "quantum entanglement", Kind.COLONIST, 10, "fixed", false, false, false, List.of("crashReroll"), c -> {
            c.req("The Colonist is at " + siteName(HAUMEA), HAUMEA.equals(c.node));
            c.req("An Operational X (exotic) reactor in its stack", operationalReactor(c, "exotic"));
        });
        add("M4B260", "interstellar exploration", Kind.COLONIST, 14, "fixed", false, false, false, List.of("freeResearchGrant"), c -> {
            var lens = GameData.get().rules.sunlens.stream().filter(l -> l.id().equals("em")).findFirst().orElse(null);
            c.req("The Colonist is at the EM Sunlens", lens != null && lens.node().equals(c.node));
            c.req("An augmented Colonist of yours is there too", Contracts.augmentedColonist(c.g, c.p, c.p.stacks.get(c.key)));
        });
        add("M4B261", "isotope cartel", Kind.COLONIST, 9, "fixed", true, false, false, List.of("isotopeRate12"), c -> {
            boolean at = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node)) at = true;
            c.req("The Colonist is at a promoted Anchored Bernal of yours", at);
            int have = isoAt(c.p, c.node);
            c.req("15 isotope FTs of yours there (" + have + " now)", have >= 15);
        });
        add("M4B262", "lic scan", Kind.COLONIST, 9, "fixed", false, false, false, List.of("licScan"), c -> {
            GameMap.Node n = map().node(c.node);
            boolean comet = n != null && n.isSite() && n.syn != null;
            c.req("The Colonist is at your Synodic Comet Factory", comet && c.ownFactory(c.node));
            c.req("Another promoted Colonist of yours is there too", promotedColonistsAt(c.g, c.p, c.node, false) >= 2);
        });
        add("M4B263", "avatar", Kind.COLONIST, 9, "fixed", false, false, false, List.of("felonyImmune"), c -> {
            boolean ok = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node) && anyDirtside(c.g, c.p, List.of(bk), x -> "neptune".equals(x.z))) ok = true;
            c.req("The Colonist is at a promoted Anchored Bernal of yours with a Dirtside in the Neptune zone", ok);
            c.req("The Active Law is Individuality", c.g.assembly != null && "individuality".equals(c.g.assembly.law));
        });
        add("M4B264", "warden starshot", Kind.COLONIST, 7, "fixed", false, false, true, List.of("freighterThrust1"), c -> {
            exitHere(c);
            c.req("A promoted TW thruster in the Spacecraft", stackHas(c, "gw", null));
            c.req("A promoted Freighter in the Spacecraft", stackHas(c, "freighter", null));
        });
        add("M4B265", "tw commander", Kind.COLONIST, 9, "fixed", false, false, false, List.of("delegatesDouble"), c -> {
            int mine = Isobank.contribution(c.g, c.p), best = 0;
            for (Player q : c.g.players) if (q != c.p) best = Math.max(best, Isobank.contribution(c.g, q));
            c.req("You contribute 8+ Isotopes to the isototal and more than any opponent (you " + mine + ", best opponent " + best + ")", mine >= 8 && mine > best);
        });
        add("M4B266", "exodus", Kind.COLONIST, 12, "fixed", false, true, true, List.of("casusBelli"), c -> {
            exitHere(c);
            c.req("A promoted TW thruster in the Spacecraft", stackHas(c, "gw", null));
            c.req("Your promoted Bernal in the Spacecraft", stackHas(c, "bernal", null));
        });
        add("M4B267", "vats", Kind.COLONIST, 9, "fixed", false, false, false, List.of(), c -> {
            boolean ok = false;
            for (Colonists.Held h : Colonists.inPlay(c.p)) if (Boolean.TRUE.equals(h.card().wunder) && Augmentations.shapesOf(h.card()).contains("lifesupport")) ok = true;
            c.req("A Colonist of yours with the life-support augmentation has a wunderkind (a child that came of age Promoted)", ok);
        });
        add("M4B252", "vinge", Kind.COLONIST, 10, "fixed", false, false, false, List.of("emancipation", "spaceEmpire"), c -> {
            boolean at = false;
            for (String bk : promotedBernals(c.g, c.p)) if (c.node.equals(c.p.stacks.get(bk).node)) at = true;
            c.req("The Colonist is at a promoted Bernal of yours", at);
            c.req("You have completed an Exodus contract", Contracts.hasExodusEnterprise(c.p));
        });
        add("M4B253", "exonet", Kind.COLONIST, 11, "fixed", true, false, false, List.of("anyContractDeck"), c -> {
            java.util.Set<String> zones = new java.util.LinkedHashSet<>();
            for (String id : StateOps.siteIds(c.g)) { Site s = c.g.sites.get(id); if (s.colony && s.claim != null && s.claim == c.p.idx) zones.add(map().node(id).z); }
            c.req("Colonies of yours in 4 Heliocentric Zones (" + zones.size() + " now)", zones.size() >= 4);
            Site here = c.g.sites.get(c.node);
            c.req("The Colonist is at one of those Colonies", here != null && here.colony && here.claim != null && here.claim == c.p.idx);
            c.req("An augmented Colonist of yours is with it", Contracts.augmentedColonist(c.g, c.p, c.p.stacks.get(c.key)));
        });
        add("M4B254", "space surveillance", Kind.COLONIST, 9, "fixed", false, false, false, List.of("spaceRepublic"), c ->
            c.req("The Active Law is Freedom", c.g.assembly != null && "freedom".equals(c.g.assembly.law)));
        add("M4B255", "union war", Kind.COLONIST, 9, "fixed", false, true, false, List.of("casusBelli"), c -> {
            GameMap.Node n = map().node(c.node);
            Site s = c.g.sites.get(c.node);
            int robots = 0;
            for (Colonists.Held h : Colonists.inPlay(c.p)) if (c.node.equals(StateOps.stackNode(c.p, h.key())) && Colonists.isPromoted(h.card()) && Colonists.isRobotCard(h.card()) && Augmentations.augmented(h.card())) robots++;
            c.req("Your Colony on a Site of Size 7+", n != null && n.isSite() && n.size >= 7 && s != null && s.colony && s.claim != null && s.claim == c.p.idx);
            c.req("2 promoted augmented Robots of yours there (" + robots + " now)", robots >= 2);
        });
        add("M4B256", "tno lab", Kind.COLONIST, 0, "tnolab", true, false, false, List.of(), c -> {
            GameMap.Node n = map().node(c.node);
            Site s = c.g.sites.get(c.node);
            c.req("Your Colony in the Neptune zone", n != null && n.isSite() && "neptune".equals(n.z) && s != null && s.colony && s.claim != null && s.claim == c.p.idx);
            c.req("2 other promoted Colonists of yours there (" + Math.max(0, promotedColonistsAt(c.g, c.p, c.node, false) - 1) + " now)", promotedColonistsAt(c.g, c.p, c.node, false) >= 3);
        });
        add("M4B257", "von neumann", Kind.COLONIST, 9, "fixed", false, false, false, List.of("robotsPromoted"), c -> {
            GameMap.Node n = map().node(c.node);
            boolean comet = n != null && n.isSite() && n.syn != null;
            c.req("The Colonist is at your Synodic Comet Factory", comet && c.ownFactory(c.node));
            c.req("An Operational refinery there", stackHas(c, "refinery", true));
            c.spend("This card is decommissioned by the attempt", true, () -> {
                Stack st = c.p.stacks.get(c.key);
                if (st != null && c.idx < st.cards.size()) { Actions.decommission(c.g, c.p.idx, c.key, c.idx, Actions.Decom.of(false, false, "future")); StateOps.cleanupStacks(c.g, c.p); }
            });
        });
    }

    /* ---------------------------------------------------------------------------------------------- evaluating */

    /** The outcome of a requirement check: the lines, whether all hold, and the spends the attempt makes. */
    public static final class Check {
        public Def def;
        public List<Item> items = new ArrayList<>();
        public boolean ok;
        public transient List<Runnable> spends = new ArrayList<>();
        public transient String starSite;
    }

    /**
     * Check the Future on the card at {@code key}/{@code idx} of player {@code p}: the general conditions (Operational card, a Human at its Space, once per
     * player, a Purple-Side card they hold) then the Future's own. {@code endgame}: the re-check at scoring.
     */
    public static Check evaluate(GameState g, Player p, String key, int idx, boolean endgame) {
        Check out = new Check();
        Stack s = p.stacks.get(key);
        CardInst card = s != null && idx >= 0 && idx < s.cards.size() ? s.cards.get(idx) : null;
        Def d = defOf(card);
        out.def = d;
        if (d == null || !enabled(g)) { out.items.add(new Item("This card has no Future in play", false, false)); return out; }
        Ctx c = new Ctx(g, p, key, idx, endgame);
        c.once("You have not completed the " + d.title() + " yet (once per player)", !hasStar(p, d.name));
        c.req("The " + Cards.stats(card).name + " card is Operational", operational(g, p, key, idx));
        c.req("A Human of yours (Crew or Human Colonist) is at its Space, " + siteOrSpace(c.node), !humans(g, p, c.node).isEmpty());
        d.req().check(c);
        out.items = c.items;
        out.spends = c.spends;
        out.starSite = c.starSite;
        out.ok = c.ok();
        return out;
    }

    private static String siteOrSpace(String node) { return map().name(node); }

    /* ---------------------------------------------------------------------------------------------- the Epic Hazard for a Future */

    /**
     * The Epic Hazard Operation for a Future (1A6, 1D): {@code unitKey}/{@code unitIdx} is the Human (Crew or Human Colonist) who risks their life. Spends
     * what the Future asks, then a Hazard Roll (or FINAO). A 1 decommissions that Human (the Future card stays unless it is that Colonist); a success
     * gives the star.
     */
    public static void attempt(GameState g, String key, int idx, String unitKey, int unitIdx, boolean finao) {
        Operations.requireOp(g);
        check(enabled(g), "Futures are not in play.");
        Player p = g.players.get(g.current);
        Check ch = evaluate(g, p, key, idx, false);
        check(ch.def != null, "That card has no Future.");
        for (Item it : ch.items) check(it.ok(), "Not yet possible: " + it.text() + ".");
        Stack st = p.stacks.get(key);
        CardInst card = st.cards.get(idx);
        Unit unit = null;
        for (Unit u : humans(g, p, StateOps.stackNode(p, key))) if (u.key().equals(unitKey) && u.idx() == unitIdx) unit = u;
        check(unit != null, "Choose a Human of yours at the Future's Space for the Epic Hazard.");
        if (finao) War.requireNoFinao(g);
        boolean uplift = ch.def.name().equals("uplift");
        if (finao) check(Actions.finaoPurse(g, p, true) >= Actions.epicFinaoCost(g, p) + (uplift && !Isobank.finaoInIsotopes(g) ? 20 : 0) && (!uplift || p.aquas >= 20), "FINAO costs " + Actions.epicFinaoCost(g, p) + " " + Actions.finaoUnit(g) + "(s)" + (uplift ? " besides the 20 Aquas" : "") + ".");
        final int uid = card.uid;
        Operations.done(g, "epicHazard");
        Dice.log(g, p.name + " attempts the " + ch.def.title() + " (Epic Hazard) with " + unit.name() + ".", p.idx, null);
        Stack unitStack = g.players.get(unit.pi()).stacks.get(unit.key());
        CardInst unitCard = unitStack != null && unit.idx() < unitStack.cards.size() ? unitStack.cards.get(unit.idx()) : null;
        for (Runnable r : ch.spends) r.run();
        final CardInst riskCard = unitCard;
        boolean failed = false;
        if (finao) {
            int cost = Actions.epicFinaoCost(g, p);
            Actions.payFinao(g, p, cost, true);
            Dice.log(g, p.name + " pays " + cost + " " + Actions.finaoUnit(g) + (cost == 1 ? "" : "s") + " for FINAO (Epic Hazard).", p.idx, null);
        } else failed = Dice.d6(g, "Epic Hazard Roll", p.idx) == 1;
        if (failed) {
            Dice.log(g, "Epic Hazard failed! " + unit.name() + " dies and no star is earned.", p.idx, "bad");
            Stack us = g.players.get(unit.pi()).stacks.get(unit.key());
            int ui = us == null || riskCard == null ? -1 : us.cards.indexOf(riskCard);
            if (ui >= 0) {
                Actions.decommission(g, unit.pi(), unit.key(), ui, Actions.Decom.of(true, false, "epic hazard"));
                StateOps.cleanupStacks(g, g.players.get(unit.pi()));
            }
            return;
        }
        Player.Star star = new Player.Star();
        star.future = ch.def.name();
        star.card = ch.def.card();
        star.uid = uid;
        star.vp = ch.def.vp();
        star.endgame = ch.def.endgame() ? Boolean.TRUE : null;
        star.site = ch.starSite;
        if (p.stars == null) p.stars = new ArrayList<>();
        p.stars.add(star);
        Dice.log(g, p.name + " completes the " + ch.def.title() + " and gains an orange star!", p.idx, "good");
        onStar(g, p, ch.def);
        if (ch.def.adAstra()) departStack(g, p, key);
    }

    /* ---------------------------------------------------------------------------------------------- effects (1D2) */

    /**
     * The effects of the Futures a player has completed (1D2: permanent, even when the card is later lost). Keys: extraColonist, doubleIsotope, massBeam, ignoreFlares,
     * freeHomestead, freeMarketAny, freeInspirationHomestead, freeLobby, legacyToAuthority, doubleHydration, emancipation, venusTokens, cometTokens, casusBelli.
     */
    public static int count(GameState g, Player p, String effect) {
        int n = 0;
        if (p != null && p.stars != null) for (Player.Star s : p.stars) { Def d = BY_CARD.get(s.card); if (d != null && d.effects().contains(effect)) n++; }
        return n;
    }

    public static boolean has(GameState g, Player p, String effect) { return count(g, p, effect) > 0; }

    /** Does any player have the effect (Supreme Cult moves every Seniority Disk, not only its owner's)? */
    public static boolean anyHas(GameState g, String effect) {
        for (Player p : g.players) if (has(g, p, effect)) return true;
        return false;
    }

    /** What an effect does, in words (for the Turn tab and the Players tab). */
    static final Map<String, String> EFFECT_TEXT = Map.ofEntries(
            Map.entry("extraColonist", "1 extra Colonist allowed"),
            Map.entry("doubleIsotope", "an extra isotope refuel"),
            Map.entry("massBeam", "your Powersat adds +2 thrust"),
            Map.entry("ignoreFlares", "ignores solar flares"),
            Map.entry("freeHomestead", "Homesteading as a free action"),
            Map.entry("freeMarketAny", "sells any number of cards on the Free Market"),
            Map.entry("freeInspirationHomestead", "a free Inspiration then Homesteading"),
            Map.entry("freeLobby", "lobbies without losing the delegate"),
            Map.entry("legacyToAuthority", "every Seniority Disk goes to authority"),
            Map.entry("doubleHydration", "doubled dirtside hydration"),
            Map.entry("emancipation", "the Robots are emancipated"),
            Map.entry("venusTokens", "the tokens on Venus and its comet are removed at the end"),
            Map.entry("cometTokens", "the tokens on its comet are removed at the end"),
            Map.entry("casusBelli", "Casus Belli (an Independent)"),
            Map.entry("freeImplantHere", "1 free implant Operation at its Site"),
            Map.entry("crashReroll", "1 reroll per Crash Hazard Roll"),
            Map.entry("freeResearchGrant", "an immediate research grant at no cost"),
            Map.entry("isotopeRate12", "the isotope exchange rate is 12 Aquas for every player"),
            Map.entry("licScan", "an isotope of a site refuel may go to your Bank"),
            Map.entry("felonyImmune", "immune to Felonies"),
            Map.entry("freighterThrust1", "Freighters and Mobile Factories get +1 thrust"),
            Map.entry("delegatesDouble", "your delegates count as 2 votes"),
            Map.entry("spaceEmpire", "the Space Empire is established"),
            Map.entry("spaceRepublic", "the Space Republic is established"),
            Map.entry("anyContractDeck", "any contract deck when fundraising"),
            Map.entry("robotsPromoted", "your Robots are always Promoted"));

    /** The effect lines of the player's stars as "Future: effect", for display. */
    public static List<String> effectLines(GameState g, Player p) {
        List<String> out = new ArrayList<>();
        if (p.stars != null) for (Player.Star s : p.stars) {
            Def d = BY_CARD.get(s.card);
            if (d == null) continue;
            for (String e : d.effects()) if (EFFECT_TEXT.containsKey(e) && !e.equals("casusBelli")) out.add(Character.toUpperCase(d.name().charAt(0)) + d.name().substring(1) + ": " + EFFECT_TEXT.get(e));
        }
        return out;
    }

    /** Sites whose tokens do not score at the end: Venus and the comet of a New Venus star, the comet of a Footfall star (any player's stars, any player's tokens). */
    public static java.util.Set<String> removedSites(GameState g) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (!enabled(g)) return out;
        for (Player p : g.players) {
            if (p.stars == null) continue;
            for (Player.Star s : p.stars) {
                Def d = BY_CARD.get(s.card);
                if (d == null) continue;
                if (d.effects().contains("venusTokens")) for (GameMap.Node n : map().nodes().values()) if (n.isSite() && n.name != null && n.name.startsWith("Venus")) out.add(n.id);
                if ((d.effects().contains("venusTokens") || d.effects().contains("cometTokens")) && s.site != null) out.add(s.site);
            }
        }
        return out;
    }

    private static boolean used(GameState g, String what) { return g.turn.futureFree != null && g.turn.futureFree.contains(what); }

    private static void markUsed(GameState g, String what) {
        if (g.turn.futureFree == null) g.turn.futureFree = new ArrayList<>();
        g.turn.futureFree.add(what);
    }

    /** Why the free Homesteading of the Futures (Aerostat, TNO) cannot be used now, or null. */
    public static String freeHomesteadBlock(GameState g) {
        Player p = g.players.get(g.current);
        if (!has(g, p, "freeHomestead")) return "Needs the Aerostat or the TNO Future.";
        if (used(g, "homestead")) return "Already used this Turn.";
        return null;
    }

    /** Why the free Inspiration + Homesteading of the Seti Future cannot be used now, or null. */
    public static String setiBlock(GameState g) {
        Player p = g.players.get(g.current);
        if (!has(g, p, "freeInspirationHomestead")) return "Needs the Seti Future.";
        if (used(g, "seti")) return "Already used this Turn.";
        return null;
    }

    /** A Homesteading as a free action (the Aerostat / TNO Futures), once per Turn. */
    public static void freeHomestead(GameState g, String key, int idx, String site, int colonistUid) {
        Actions.requireFree(g);
        String why = freeHomesteadBlock(g);
        check(why == null, why);
        Colonists.homestead(g, key, idx, site, colonistUid, true);
        markUsed(g, "homestead");
    }

    /** The Seti Future: one Inspiration, then one Homesteading, as a free action once per Turn. */
    public static void seti(GameState g, String key, int idx, String site, int colonistUid) {
        Actions.requireFree(g);
        String why = setiBlock(g);
        check(why == null, why);
        Events.inspiration(g);
        Dice.log(g, g.players.get(g.current).name + " performs an Inspiration (Seti Future): the top card of every patent deck goes to the bottom.", g.current, null);
        Colonists.homestead(g, key, idx, site, colonistUid, true);
        markUsed(g, "seti");
    }

    /** The effects that happen once, when a star is gained. */
    private static void onStar(GameState g, Player p, Def d) {
        if (d.casus()) War.casusBelli(g, p);                                         // Casus Belli: the War of Independence
        if (d.effects().contains("extraColonist")) Colonists.refill(g, p);          // 1 more Colonist is allowed: exomigration fills it
        if (d.effects().contains("emancipation")) Colonists.emancipateAll(g);       // Uplift: every Robot is emancipated
        if (d.effects().contains("freeResearchGrant")) Colonists.offer(g, com.hf4all.game.model.Pending.futureGrant(p.idx)); // Interstellar Exploration: a research grant at no cost
        if (d.effects().contains("robotsPromoted")) for (Colonists.Held h : Colonists.inPlay(p)) if (Colonists.isRobotCard(h.card())) h.card().side = "p"; // Von Neumann: Robots are always Promoted
        if (d.effects().contains("legacyToAuthority") && g.assembly != null) {      // Supreme Cult: the Seniority Disks placed so far migrate
            int n = 0;
            for (String id : Politics.ids()) { n += g.assembly.legacy.get(id); g.assembly.legacy.put(id, 0); }
            g.assembly.legacy.put("authority", g.assembly.legacy.get("authority") + n);
        }
    }

    /** Interstellar Exploration: the player takes the top card of a patent deck at no cost (a research grant without the Aqua, no auction). */
    public static void resolveGrant(GameState g, String deck) {
        com.hf4all.game.model.Pending pd = g.pending;
        check(pd != null && "futureGrant".equals(pd.type), "No research grant pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(deck != null && StateOps.patentDecks(g).contains(deck) && g.decks.get(deck) != null && !g.decks.get(deck).isEmpty(), "Choose a patent deck that has a card.");
        check(!Operations.limitReached(p, deck), "You already own " + Operations.limitText(deck) + ": you may not take another.");
        g.pending = null;
        String id = g.decks.get(deck).remove(0);
        p.hand.add(id);
        Dice.log(g, p.name + " takes " + cards().def(id).front().name + " in an immediate research grant at no cost (Interstellar Exploration).", p.idx, "good");
    }

    /* ---------------------------------------------------------------------------------------------- scoring (M2b) */

    /** The VP of a formula Future now (the stars of the formulas count live; an Endgame star is cancelled before this by {@link #endgameOk}). */
    static int formulaVp(GameState g, Player p, Def d) {
        return switch (d.vpKind()) {
            case "dyson" -> {
                int n = 0;
                for (String id : sites(x -> "mercury".equals(x.z))) if (g.sites.get(id) != null && g.sites.get(id).factory) n++;
                yield 5 * n;
            }
            case "beanstalk" -> 3 * connectedFactories(g);
            case "etlife" -> 2 * ownAstroColonies(g, p);
            case "pansapiens" -> 2 * Politics.gloryChits(g, p.idx);
            case "tnolab" -> 4 * ownFactoriesWhere(g, p, x -> "neptune".equals(x.z)); // TNO Lab (M4): +4 VP per Factory (yours) in the Neptune zone
            default -> d.vp();
        };
    }

    /** Is the Endgame star still valid: its promoted card Operational and with a Human at its Space and its lasting requirements fulfilled (1D2b)? */
    public static boolean endgameOk(GameState g, Player p, Player.Star star) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if (c.uid != null && star.uid != null && c.uid.equals(star.uid) && defOf(c) != null) return evaluate(g, p, k, i, true).ok;
            }
        }
        return false;
    }

    /** The VP a star scores now: its Future's VP, or 0 when it is an Endgame star whose requirements no longer hold (it is returned to the supply). */
    public static int starVp(GameState g, Player p, Player.Star star) {
        Def d = BY_CARD.get(star.card);
        if (d == null) return 0;
        if (d.endgame() && !endgameOk(g, p, star)) return 0;
        if (d.vpKind().equals("starwisp")) {   // 6 VP at the neutrino sunlens, 11 VP at the EM sunlens: the Freighter's Space now
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                for (CardInst c : s.cards) if (c.uid != null && c.uid.equals(star.uid)) for (var l : GameData.get().rules.sunlens) if (l.node().equals(s.node)) return l.vp();
            }
            return 0;
        }
        return formulaVp(g, p, d);
    }

    public static int totalVp(GameState g, Player p) {
        int n = 0;
        if (p.stars != null) for (Player.Star s : p.stars) n += starVp(g, p, s);
        return n;
    }

    /** Is the star counted now (not cancelled)? */
    public static boolean starActive(GameState g, Player p, Player.Star star) {
        Def d = BY_CARD.get(star.card);
        return d != null && (!d.endgame() || endgameOk(g, p, star));
    }

    /* ---------------------------------------------------------------------------------------------- the client's view */

    /** One Future card of the current player as the Turn tab shows it. */
    public static final class View {
        public String key;
        public int idx;
        public String card;
        public String name;
        public String title;
        public String text;
        public int vp;
        public String vpKind;
        public boolean endgame;
        public boolean casus;
        public boolean adAstra;
        public boolean done;
        public boolean ok;
        public List<Item> items;
        public List<Unit> units;
        public String block;
    }

    /** The Futures of the cards the current player holds on their Purple-Side; null without Futures. */
    public static List<View> views(GameState g) {
        if (!enabled(g)) return null;
        Player p = g.players.get(g.current);
        List<View> out = new ArrayList<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                Def d = defOf(s.cards.get(i));
                if (d == null) continue;
                Check ch = evaluate(g, p, k, i, false);
                View v = new View();
                v.key = k;
                v.idx = i;
                v.card = d.card();
                v.name = d.name();
                v.title = d.title();
                v.text = Cards.stats(s.cards.get(i)).future;
                v.vp = d.vp();
                v.vpKind = d.vpKind();
                v.endgame = d.endgame();
                v.casus = d.casus();
                v.adAstra = d.adAstra();
                v.done = hasStar(p, d.name());
                v.ok = ch.ok;
                v.items = ch.items;
                v.units = humans(g, p, StateOps.stackNode(p, k));
                v.block = g.move != null ? "Not during movement." : g.pending != null ? "Resolve the pending decision." : g.turn.op != null ? "You already performed an Operation this turn." : null;
                out.add(v);
            }
        }
        return out;
    }
}
