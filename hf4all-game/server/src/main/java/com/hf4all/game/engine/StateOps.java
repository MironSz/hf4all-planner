package com.hf4all.game.engine;

import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.model.Turn;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Game creation and shared state queries (the browser's js/state.js). */
public final class StateOps {

    private StateOps() {}

    /** The playmat's stacks; "freighter" is the Module 1 Freighter Stack (1B), null unless the player has one. */
    public static final List<String> STACKS = List.of("leo", "rocket", "out1", "out2", FreighterStack.KEY, BernalStack.KALPANA, BernalStack.STANFORD);
    public static final Map<String, String> STACK_NAME = Map.of("leo", "LEO", "rocket", "Rocket", "out1", "Outpost 1", "out2", "Outpost 2", FreighterStack.KEY, "Freighter", BernalStack.KALPANA, "Kalpana Bernal", BernalStack.STANFORD, "Stanford Bernal", "starship", "Starship");

    static GameData data() { return GameData.get(); }
    static GameMap map() { return GameData.get().map; }
    static Rules rules() { return GameData.get().rules; }

    /** A player at setup: name (blank = faction), Crew card and its face. */
    public record PlayerConfig(String name, String crew, int face) {}

    /** Module ids a game may use, in any combination: Module 0 (Politics), Module 1 (Terawatt), Module 2 (Colonization). */
    public static final List<String> MODULES = List.of("m0", "m1", "m2", "m4");

    /** Is expansion module {@code id} ("m1") in play in this game? */
    public static boolean hasModule(GameState g, String id) {
        return g.config != null && g.config.modules != null && g.config.modules.contains(id);
    }

    /** The patent decks of this game: the six core decks, then those of its modules (Module 1: gw, freighter). */
    /**
     * A card leaves the Hand for good (sold, discarded, Budget Cuts): a patent card goes to the bottom of its deck, a Colonist
     * to the bottom of the Colonist queue (2C2b).
     */
    public static void returnToDeck(GameState g, String id) {
        String deck = data().cards.deckOf(id);
        if (CardDb.isColonistDeck(deck)) {
            Colonists.queueFor(g, id).add(id);
        } else if (Contracts.isContract(id)) Contracts.discard(g, id);
        else g.decks.get(deck).add(id);
    }

    public static List<String> patentDecks(GameState g) {
        return CardDb.decksFor(g.config == null ? null : g.config.modules);
    }

    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players) {
        return newGame(seed, cycles, players, null);
    }

    /** A new game; {@code modules} lists the expansion modules in play (null or empty = core only). */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules) {
        return newGame(seed, cycles, players, modules, false);
    }

    /** A new game; {@code quickStart} plays the Quick Start variant (Appendix V1). */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart) {
        return newGame(seed, cycles, players, modules, quickStart, false);
    }

    /** The cycles of a game with Futures (1D, 1E1): 7 Solar Cycles = 84 years. */
    public static final int FUTURES_CYCLES = 7;

    /** A new game; {@code futures} plays the Futures of Module 1 (1D) - only with Modules 0, 1 and 2 together, and then 7 cycles. */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart, boolean futures) {
        return newGame(seed, cycles, players, modules, quickStart, futures, null);
    }

    /** {@code heroism}: false plays without the heroism chits even with 3+ players (none are set up or awardable); null = with 3+ players. */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart, boolean futures, Boolean heroism) {
        return newGame(seed, cycles, players, modules, quickStart, futures, heroism, false);
    }

    /** {@code noPadExplosion}: the house rule of the bots' test games - a Pad Explosion Event Roll takes nothing ({@code config.noPadExplosion}). */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart, boolean futures, Boolean heroism, boolean noPadExplosion) {
        return newGame(seed, cycles, players, modules, quickStart, futures, heroism, noPadExplosion, false);
    }

    /** {@code noIsobank}: Module 4 without the isobank ({@code config.noIsobank}, see {@link Isobank#noIsobank}); needs Module 4. */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart, boolean futures, Boolean heroism, boolean noPadExplosion, boolean noIsobank) {
        return newGame(seed, cycles, players, modules, quickStart, futures, heroism, noPadExplosion, noIsobank, false);
    }

    /** {@code noPromotionImplants}: Module 4 option - Promotions need no augmentations ({@code config.noPromotionImplants}, see {@link Augmentations#promotionReq}); needs Module 4. */
    public static GameState newGame(long seed, int cycles, List<PlayerConfig> players, List<String> modules, boolean quickStart, boolean futures, Boolean heroism, boolean noPadExplosion, boolean noIsobank, boolean noPromotionImplants) {
        boolean m4 = modules != null && modules.contains("m4");
        if (noPromotionImplants) RuleError.check(m4, "Promotions without implants is an option of Module 4 (Exodus).");
        if (noIsobank) RuleError.check(m4, "The variant without the isobank needs Module 4 (Exodus).");
        if (m4) RuleError.check(modules.contains("m0"), "Module 4 (Exodus) needs Module 0 (Politics) (4A1).");
        if (futures) {
            RuleError.check(modules != null && modules.containsAll(List.of("m0", "m1", "m2")), "Futures need Modules 0, 1 and 2 together (1Da).");
            if (!(m4 && cycles == 6)) cycles = FUTURES_CYCLES; // Module 4: a game with Futures lasts 6 or 7 cycles (4A1b)
        } else if (m4) RuleError.check(cycles >= 4 && cycles <= 5, "Module 4 lasts 4 or 5 Solar Cycles (6 or 7 with Futures) (4A1).");
        GameState g = new GameState();
        long s = seed & 0xFFFFFFFFL;
        g.rng = s != 0 ? s : 1;
        g.seed = g.rng;
        g.config = new GameState.Config();
        g.config.cycles = cycles > 0 ? cycles : 4;
        g.config.heroism = heroism != null ? heroism && players.size() >= 3 : players.size() >= 3;
        if (modules != null && !modules.isEmpty()) {
            for (String m : modules) RuleError.check(MODULES.contains(m), "Unknown module " + m + ".");
            g.config.modules = new ArrayList<>(MODULES.stream().filter(modules::contains).toList()); // any combination, in a fixed order
        }
        if (futures) g.config.futures = true;
        if (noPadExplosion) g.config.noPadExplosion = true;
        if (noIsobank) g.config.noIsobank = true;
        if (noPromotionImplants) g.config.noPromotionImplants = true;
        g.year = 1;
        g.cyclePos = 0;
        g.seniority = g.config.cycles;
        // The core decks are shuffled first, so a module never changes how a core game's decks fall.
        for (String d : patentDecks(g)) {
            List<String> ids = new ArrayList<>();
            for (CardDb.CardDef c : data().cards.deck(d)) ids.add(c.id);
            g.decks.put(d, Dice.shuffle(g, ids));
        }
        // Module 2 (2A2b): the Colonists are not a patent deck but a shuffled queue, made after every patent deck so that the
        // decks of a core / Module 1 game fall as before.
        if (hasModule(g, "m2")) {
            Colonists.setupQueues(g);
        }
        for (int i = 0; i < players.size(); i++) {
            PlayerConfig pc = players.get(i);
            CardDb.Crew crew = data().cards.crew(pc.crew());
            RuleError.check(crew != null, "Unknown Crew card " + pc.crew() + ".");
            RuleError.check(pc.face() == 0 || pc.face() == 1, "A Crew card has faces 0 and 1.");
            CardDb.CrewSide side = crew.sides.get(pc.face());
            Player p = new Player();
            p.idx = i;
            p.name = pc.name() == null || pc.name().isBlank() ? side.faction : pc.name();
            p.color = crew.color;
            p.crew = pc.crew();
            p.face = pc.face();
            p.faction = side.faction;
            p.privilege = side.privilege;
            p.clout = side.clout;
            p.aquas = patentDecks(g).size() + ("secretaryGeneral".equals(side.privilege) && !hasModule(g, "m2") ? 2 : 0); // C5: one Aqua per patent deck in play (6 core, +GW +Freighter with Module 1, +Bernal with Module 2; not the Colonist queue nor contract decks); Module 2: the Secretary-General bonus is paid when the Home Bernal is first anchored (2B3b)
            p.stacks.leo.cards.add(CardInst.crew(pc.crew(), pc.face(), i + 1));
            g.players.add(p);
        }
        // C8: most clout (A best) becomes the 1st Player.
        int best = 0;
        for (int i = 0; i < g.players.size(); i++) if (g.players.get(i).clout.compareTo(g.players.get(best).clout) < 0) best = i;
        g.firstPlayer = best;
        g.current = best;
        for (Rules.Zone z : rules().zones) g.glory.put(z.id(), true);
        if (g.config.heroism) for (Rules.Heroism h : rules().heroism) g.heroism.put(h.id(), null);
        if (hasModule(g, "m0")) Politics.setup(g);
        if (hasModule(g, "m4")) Contracts.setup(g);   // after every other shuffle: a game without Module 4 deals as before
        if (quickStart) QuickStart.setup(g);
        g.turn = Turn.fresh();
        Colonists.recordBeo(g);
        List<String> names = new ArrayList<>();
        for (Player p : g.players) names.add(p.name + " (" + p.faction + ")");
        Dice.log(g, "New game: " + String.join(", ", names) + ". " + g.players.get(best).name + " has the most clout and is 1st Player.", best, "system");
        Dice.log(g, "Year 1 begins." + (quickStart ? " Quick Start: for 12 years each Turn is taking the top card of a patent deck into the Hand." : ""), null, "system");
        return g;
    }

    /** Hand the turn to player pi (D1); pi's Hand-card trade locks expire now (N2a). */
    public static void beginTurn(GameState g, int pi) {
        g.current = pi;
        g.turn = Turn.fresh();
        g.turnNo++;
        GameEvents.emit(g, "TurnStart", pi);
        Colonists.recordBeo(g); // Module 4 (4C2a): who owns a BEO Colony since this Turn began
        if (hasModule(g, "m2")) Colonists.refill(g, g.players.get(pi));
        Augmentations.turnStart(g, g.players.get(pi)); // Module 4 (4C5c): a child that came of age
        if (g.tradeLocks != null) g.tradeLocks.removeIf(l -> l.owner == pi);
        Player bp = g.players.get(pi);
        if (War.independent(g, pi)) War.unanchorHome(g, bp);   // an Independent's Home Bernal unanchors at the first opportunity
        if (hasModule(g, "m2") && (BernalStack.hasHome(bp) || Isobank.isobanker(g, bp)) && !War.loyalist(g, pi)) { // 2B3d: profits of the Home Bernal (canceled for Loyalists in a War)
            bp.aquas += 1;
            Dice.log(g, bp.name + " collects 1 Aqua in profits from the Home Bernal (2B3d).", pi, null);
        }
        Contracts.turnStart(g, bp); // Module 4: the late fee of a late contract may be paid now, after Bernal profits (4B5b)
    }

    /** The stack key of the Rocket, the default Spacecraft that moves (1A3). */
    public static final String ROCKET = "rocket";

    /**
     * Has the Spacecraft on stack {@code craft} (null = the Rocket) moved this Turn? Each
     * Spacecraft may move once per Turn (H1b, 1A3). The Rocket's flag is {@code Turn.moved}
     * (wire format); any other craft is listed in {@code Turn.movedCraft}.
     */
    public static boolean hasMoved(GameState g, String craft) {
        if (craft == null || craft.equals(ROCKET)) return g.turn.moved;
        return g.turn.movedCraft != null && g.turn.movedCraft.contains(craft);
    }

    /** Record that the Spacecraft on stack {@code craft} (null = the Rocket) has moved this Turn (H1b). */
    public static void markMoved(GameState g, String craft) {
        if (craft == null || craft.equals(ROCKET)) { g.turn.moved = true; return; }
        if (g.turn.movedCraft == null) g.turn.movedCraft = new ArrayList<>();
        if (!g.turn.movedCraft.contains(craft)) g.turn.movedCraft.add(craft);
    }

    /**
     * H1b "no component moves twice": after a move of at least one Space, remember the cards of the Spacecraft on
     * stack {@code craft}. Only a Module 1 game keeps this (its Freighters let cargo change Spacecraft within a Turn);
     * a core game's state stays as it was.
     */
    public static void markCardsMoved(GameState g, Player p, String craft) {
        Stack s = p.stacks.get(craft);
        if (s == null || !hasModule(g, "m1")) return;
        for (CardInst c : s.cards) {
            if (c.uid == null) continue;
            if (g.turn.movedCards == null) g.turn.movedCards = new ArrayList<>();
            if (!g.turn.movedCards.contains(c.uid)) g.turn.movedCards.add(c.uid);
        }
    }

    /** The first card of {@code cards} that already moved this Turn in a Spacecraft (H1b), or null. */
    public static CardInst alreadyMovedCard(GameState g, List<CardInst> cards) {
        if (g.turn.movedCards == null) return null;
        for (CardInst c : cards) if (c.uid != null && g.turn.movedCards.contains(c.uid)) return c;
        return null;
    }

    public static boolean privilegeActive(GameState g, Player p, String key) {
        if (g.anarchy || g.war != null) { // Anarchy and the War of Independence: Felonious replaces the faction privilege
            if (key.equals("felonious")) return true;
            // Module 2 (2C4): Eugenic Pilgrims keep the faction privilege in Anarchy (the Home Bernal still unlocks it).
            if (g.anarchy && Contracts.has(g, p, "secured") > 0 && listed(g, p, key)) return true; // Secured (4B2f): the faction privilege stays in Anarchy
            return hasModule(g, "m2") && BernalStack.hasHome(p) && Colonists.has(g, p, "anarchyKeep") && listed(g, p, key);
        }
        // Module 2 (2B4): a Collimator / Pharmaceutics Bernal gives the Powersat / Skunkworks privilege.
        if (hasModule(g, "m2") && (key.equals("powersat") && BernalAbilities.has(g, p, "powersat") || key.equals("skunkworks") && BernalAbilities.has(g, p, "skunkworks"))) return true;
        // Module 2 (2A7a, 2B3b): the privilege listed on the Crew is locked until the player has a Home Bernal anchored.
        if (hasModule(g, "m2") && !BernalStack.hasHome(p) && !Isobank.isobanker(g, p)) return false; // the isobanker keeps the privilege (4D2g)
        return listed(g, p, key);
    }

    /** Is {@code key} a faction privilege the player may use: the one on their Crew card, or (Group Mind Immortalists, 2C4) the other side's too? */
    private static boolean listed(GameState g, Player p, String key) {
        if (key.equals(p.privilege)) return true;
        if (p.crew == null || p.privilege == null) return false;
        return Colonists.has(g, p, "bothPrivileges") && data().cards.crew(p.crew).sides.stream().anyMatch(s -> key.equals(s.privilege));
    }

    /**
     * The Space of the player's Bank (2B3a): their Home Bernal's Space while one is anchored, else LEO. The Aquas and the Crew live in
     * the Bank; the "leo" stack itself stays in LEO (boosting to LEO still puts cards there).
     */
    public static String bankNode(Player p) {
        String h = BernalStack.homeNode(p);
        return h != null ? h : map().leo;
    }

    /**
     * Where the FTs of stack {@code key} are: for the "leo" stack they are the player's Aquas, which live in the Bank (2B3a) - at the Home Bernal's Space
     * while one is anchored, and then are NOT available in LEO - else the stack's own Space.
     */
    public static String ftNode(Player p, String key) { return key.equals("leo") ? bankNode(p) : stackNode(p, key); }

    /** The stack the player's Crew returns to when decommissioned (E7c): the Home Bernal Stack while one is anchored, else the LEO stack (2B3a). */
    public static Stack bankStack(Player p) {
        String h = BernalStack.homeKey(p);
        return h != null ? p.stacks.get(h) : p.stacks.leo;
    }

    /** Can an action or Operation that works "in LEO" be done at {@code node}: LEO itself, or (LEO bypassed, 2B3g) the Home Bernal's Space. */
    public static boolean atBank(Player p, String node) {
        return node != null && (node.equals(map().leo) || node.equals(BernalStack.homeNode(p)));
    }

    public static String stackNode(Player p, String key) {
        if (key.equals("leo")) return map().leo;
        Stack s = p.stacks.get(key);
        return s != null ? s.node : null;
    }

    public static int stackFts(Player p, String key) {
        if (key.equals("leo")) return p.aquas;
        Stack s = p.stacks.get(key);
        return s != null ? s.ftsOr0() : 0;
    }

    public static void addFts(Player p, String key, int n) {
        if (key.equals("leo")) {
            p.aquas += n;
            RuleError.check(p.aquas >= 0, "Not enough Aquas.");
            return;
        }
        Stack s = p.stacks.get(key);
        s.fts = s.ftsOr0() + n;
        RuleError.check(s.fts >= 0, "Not enough FTs in " + STACK_NAME.get(key) + ".");
    }

    /** Isotope FTs (gold beads) in a stack; the LEO stack's are the Isotopes at the Bank (Module 4, after isotope monetization; none before: its FTs are Aquas, water). */
    public static int stackIsoFts(Player p, String key) {
        Stack s = p.stacks.get(key);
        return s != null ? s.isoFtsOr0() : 0;
    }

    public static void addIsoFts(Player p, String key, int n) {
        Stack s = p.stacks.get(key);
        int now = s.isoFtsOr0() + n;
        RuleError.check(now >= 0, "Not enough isotope FTs in " + STACK_NAME.get(key) + ".");
        s.setIsoFts(now);
    }

    /** Cargo mass of a stack: cards + FT beads, water and isotope (F2, each FT has Mass 1). */
    public static int cargoMass(Player p, String key) {
        Stack s = p.stacks.get(key);
        if (s == null) return 0;
        int m = 0;
        for (CardInst c : s.cards) m += Cards.massOf(c);
        // 1B6a: a Mobile Factory carried as Cargo weighs what the promoted Freighter card does.
        if (s.cubesOr0() > 0) m += s.cubesOr0() * MobileFactory.cubeMass(p);
        return m + (key.equals("leo") ? 0 : s.allFts());
    }

    /** Does the stack {@code key} have a Fuel Strip: the Rocket and (Module 2, 2B2) a Bernal Stack? */
    public static boolean isFueled(String key) { return ROCKET.equals(key) || BernalStack.isKey(key); }

    /** {@link #syncDry} when the stack has a Fuel Strip, else nothing (cargo changed in stack {@code key}). */
    public static void syncFuelDry(Player p, String key) { if (isFueled(key)) syncDry(p, key); }

    /** Recompute the Rocket's Dry Mass chit after cargo changed (F2b). */
    public static void syncRocketDry(Player p) { syncDry(p, ROCKET); }

    /** {@link #syncRocketDry} for the Spacecraft on stack {@code key} (the moving craft, 1A3). */
    public static void syncDry(Player p, String key) {
        Stack r = p.stacks.get(key);
        if (r == null || key.equals(FreighterStack.KEY) || MobileFactory.isEntryKey(key)) return;
        if (BernalStack.isAnchored(r)) { r.fuel = null; return; } // an Anchored Bernal has no Fuel Strip (2A5) // a Freighter Stack and a Mobile Factory have no Fuel Strip (1B3)
        int dry = Math.max(1, cargoMass(p, key));
        if (r.fuel == null) r.fuel = FuelTrack.create(dry);
        else if (dry != r.fuel.dry) FuelTrack.setDry(r.fuel, dry, "red");
    }

    public record StackAt(int p, String key, Stack stack) {}

    public static List<StackAt> stacksAt(GameState g, String nodeId) {
        List<StackAt> out = new ArrayList<>();
        for (int pi = 0; pi < g.players.size(); pi++) {
            Player p = g.players.get(pi);
            for (String k : STACKS) {
                if (p.stacks.get(k) == null || !nodeId.equals(stackNode(p, k))) continue;
                out.add(new StackAt(pi, k, p.stacks.get(k)));
            }
        }
        return out;
    }

    public static List<String> ownStackKeysAt(Player p, String nodeId) {
        List<String> out = new ArrayList<>();
        for (String k : STACKS) if (p.stacks.get(k) != null && nodeId != null && nodeId.equals(stackNode(p, k))) out.add(k);
        return out;
    }

    public static boolean stackIsEmpty(Player p, String key) {
        Stack s = p.stacks.get(key);
        return s == null || (s.cards.isEmpty() && !(s.allFts() > 0) && s.cubesOr0() == 0);
    }

    /** E2e: an empty non-LEO stack loses its Figure. */
    public static void cleanupStacks(GameState g, Player p) {
        for (String k : List.of("rocket", "out1", "out2")) {
            if (p.stacks.get(k) != null && stackIsEmpty(p, k)) {
                Dice.log(g, p.name + "'s " + STACK_NAME.get(k) + " is empty and leaves the map.", p.idx, null);
                p.stacks.set(k, null);
            }
        }
        Starship.afterCleanup(g, p);   // 4D3i: no passenger or no TW thruster left - the starship is decommissioned
        FreighterStack.dissolve(g, p); // 1B2: no Freighter card, no Freighter Stack
        BernalStack.dissolve(g, p);    // 2B1: no Bernal card, no Bernal Stack
        MobileFactory.afterCleanup(g, p); // 1B7a: a decommissioned promoted Freighter
        if (hasModule(g, "m2")) {
            BernalStack.checkDirtsides(g); // 2B6f: a Bernal that lost all its Dirtsides is unanchored
            Colonists.refill(g, p);        // 2A6: exomigration when fewer Colonists than the Anchored Bernals allow
            Augmentations.sync(g, p);      // Module 4 (4C5f): no parenthood chit, no child chit
            BernalAbilities.sync(g);       // 2B4: derived effects of the Bernal abilities (Crew reactor, rad-hard, 1st Player)
        }
    }

    /** The player controlling a Crew card (a Crew in an opponent's stack stays its owner's, N3d). */
    public static int crewOwner(GameState g, CardInst card, int fallback) {
        for (int i = 0; i < g.players.size(); i++) if (g.players.get(i).crew.equals(card.crew)) return i;
        return fallback;
    }

    /** Humans of each player at a node: Crew in any stack (by controller), Colonies, LEO (always manned). */
    public static Set<Integer> humansAt(GameState g, String nodeId) {
        Set<Integer> set = new LinkedHashSet<>();
        for (int pi = 0; pi < g.players.size(); pi++) {
            Player p = g.players.get(pi);
            if (nodeId.equals(map().leo)) set.add(pi);
            if (BernalStack.anchoredAt(p, nodeId)) set.add(pi); // an Anchored Bernal is a Human colony (2B)
            for (String k : STACKS) {
                if (p.stacks.get(k) == null || !nodeId.equals(stackNode(p, k))) continue;
                for (CardInst c : p.stacks.get(k).cards) {
                    if (c.crew != null) set.add(crewOwner(g, c, pi));
                    else if (Colonists.isHuman(g, c)) set.add(pi); // a Human Colonist is a Human like the Crew (2C2)
                }
            }
        }
        Site site = g.sites.get(nodeId);
        if (site != null && site.colony && site.claim != null) set.add(site.claim);
        return set;
    }

    /** Where p's Crew is. */
    public record CrewLoc(int pi, String key, int idx, String node) {}

    public static CrewLoc crewLocation(GameState g, Player p) {
        for (Player q : g.players) {
            for (String k : STACKS) {
                Stack s = q.stacks.get(k);
                if (s == null) continue;
                for (int i = 0; i < s.cards.size(); i++) {
                    CardInst c = s.cards.get(i);
                    if (c.crew != null && c.crew.equals(p.crew)) return new CrewLoc(q.idx, k, i, stackNode(q, k));
                }
            }
        }
        return null;
    }

    /** Why the player's faction privilege is locked (a Module 2 game without an Anchored Home Bernal, 2B3b; Anarchy), or null. */
    public static String privilegeLock(GameState g, Player p) {
        if (!hasModule(g, "m2") || BernalStack.hasHome(p) || Isobank.isobanker(g, p)) return null;
        return g.anarchy ? "Anarchy: privileges are lost" : "Locked until you anchor a Home Bernal in a Home Orbit (2B3b)";
    }

    /** The privilege keys in force for the player now: the faction's (or both sides', 2C4), Felonious in Anarchy / War, Powersat / Skunkworks from a Bernal. */
    public static List<String> activePrivileges(GameState g, Player p) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>(List.of("felonious", "powersat", "skunkworks"));
        if (p.privilege != null) keys.add(p.privilege);
        var crew = p.crew == null ? null : data().cards.crew(p.crew);
        if (crew != null) for (var s : crew.sides) if (s.privilege != null) keys.add(s.privilege);
        List<String> out = new ArrayList<>();
        for (String k : keys) if (privilegeActive(g, p, k)) out.add(k);
        return out;
    }

    /** I2a: may the player hold 4+ Hand cards in auctions: the Skunkworks privilege, unless an opponent's Pharmaceutics Lab imposes the limit on all (2B4g). */
    public static boolean academiaExempt(GameState g, Player p) {
        return privilegeActive(g, p, "skunkworks") && !BernalAbilities.hasOpponent(g, p, "academiaLimit");
    }

    public static boolean canFelony(GameState g, Player p) { return privilegeActive(g, p, "felonious") || Colonists.has(g, p, "felonyAlways") || Contracts.felonyIcon(p); } // a felony-icon contract in a stack (4B2e)

    /** Result of a check, with the reason when it fails. */
    public static final class Check {
        public boolean ok;
        public String reason;
        public Check() {}
        public Check(boolean ok, String reason) { this.ok = ok; this.reason = reason; }
    }

    /** Can p commit a Felony at a node? Needs the privilege, p's Human there (or aboard) and no enemy Human. */
    public static Check felonyAt(GameState g, Player p, String nodeId, boolean aboard) {
        Site there = g.sites.get(nodeId);
        // Jarhead Insurgents (M4): Felonies against a player (the owner of the Claim here) with no spaceborn
        boolean jarhead = !canFelony(g, p) && Colonists.has(g, p, "felonySpaceborn") && there != null && there.claim != null && there.claim != p.idx && !Colonists.holdsSpaceborn(g, g.players.get(there.claim));
        if (!canFelony(g, p) && !jarhead) return new Check(false, "Felonies need the Felonious privilege or Anarchy");
        Set<Integer> humans = humansAt(g, nodeId);
        if (there != null && there.claim != null && there.claim != p.idx && Contracts.felonyImmune(g, there.claim)) return new Check(false, g.players.get(there.claim).name + " is immune to Felonies (Secured)");
        if (!humans.contains(p.idx) && !aboard) return new Check(false, "your Human must be on the Space");
        for (int x : humans) {
            if (x != p.idx) return new Check(false, g.players.get(x).name + "'s Human defends it");
        }
        return new Check(true, null);
    }

    /** Does the player have the Powersat Ability (privilege, push Factory, or card)? */
    public static boolean hasPowersat(GameState g, Player p) {
        if (privilegeActive(g, p, "powersat")) return true;
        // Gained from a card (Power Girdle, Ionosat): Anarchy replaces only the faction
        // privilege listed on the Crew (K2e; glossary Powersat d, h).
        if (Boolean.TRUE.equals(p.powersat)) return true;
        if (Contracts.has(g, p, "push") > 0) return true; // the Push Ability of a fulfilled contract (4B2f)
        for (String id : siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.factory && s.claim != null && s.claim == p.idx && map().node(id).push) return true;
        }
        for (String k : STACKS) {
            Stack st = p.stacks.get(k);
            if (st == null) continue;
            Cards.Analysis an = Cards.analyze(st.cards, map().zoneOf(stackNode(p, k)));
            for (int i = 0; i < an.st.size(); i++) if (an.st.get(i).ab("powersat") && Cards.operational(an, i)) return true;
        }
        return false;
    }

    public static Site site(GameState g, String id) {
        return g.sites.computeIfAbsent(id, k -> new Site());
    }

    /** Site ids in JS object key order (numeric ids ascending). */
    public static List<String> siteIds(GameState g) {
        List<String> ids = new ArrayList<>(g.sites.keySet());
        ids.sort(GameMap::jsKeyOrder);
        return ids;
    }

    public static int factoryCount(GameState g, String spec) {
        int n = 0;
        for (String id : siteIds(g)) if (g.sites.get(id).factory && spec.equals(map().node(id).spec)) n++;
        return n;
    }

    public static int stockPrice(GameState g, String spec) {
        return rules().stockPrice[Math.min(factoryCount(g, spec), 3)];
    }

    public record Counts(int claims, int factories, int colonies) {}

    public static Counts counts(GameState g, int pi) {
        int claims = 0, factories = 0, colonies = 0;
        for (String id : siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.claim == null || s.claim != pi) continue;
            claims++;
            if (s.factory) factories++;
            if (s.colony) colonies++;
        }
        return new Counts(claims, factories, colonies);
    }

    /**
     * Small cubes the player has on the map against the 7 Factory cubes (I7f): Factories (not the big cube),
     * Mobile Factories off a Claim, cubes carried as Cargo (Module 1). In a core game this is the Factory count.
     */
    /** Claim disks out of the 9: on Claims, and (TW Evaluation Committee) used as delegates beyond the 7 cubes (4B2f). */
    public static int claimDisksUsed(GameState g, int pi) { return counts(g, pi).claims() + Politics.diskDelegates(g, pi); }

    public static int smallCubesInUse(GameState g, int pi) {
        int n = 0;
        for (String id : siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.factory && s.claim != null && s.claim == pi && !Boolean.TRUE.equals(s.big)) n++;
        }
        Player p = g.players.get(pi);
        if (p.stacks.mobile != null) n += p.stacks.mobile.size();
        for (String k : STACKS) if (p.stacks.get(k) != null) n += p.stacks.get(k).cubesOr0();
        return n;
    }

    public static String season(GameState g) { return rules().seasonAt(g.cyclePos); }

    public static List<Integer> order(GameState g) {
        int n = g.players.size();
        List<Integer> out = new ArrayList<>();
        for (int k = 0; k < n; k++) out.add((g.firstPlayer + k) % n);
        return out;
    }

    /**
     * The player after the current one in this year's Turn order (D: from the 1st Player the year began with, clockwise), or
     * null at the end of the year. A 1st Player who changes during the year (2B4c) leads from the next year on.
     */
    public static Integer nextPlayer(GameState g) {
        int n = g.players.size();
        int start = g.yearFirst != null ? g.yearFirst : g.firstPlayer;
        List<Integer> ord = new ArrayList<>();
        for (int k = 0; k < n; k++) ord.add((start + k) % n);
        int k = ord.indexOf(g.current);
        return k + 1 < ord.size() ? ord.get(k + 1) : null;
    }

    public static CardInst cardAt(Player p, String key, int idx) {
        Stack s = p.stacks.get(key);
        return s != null && idx >= 0 && idx < s.cards.size() ? s.cards.get(idx) : null;
    }
}
