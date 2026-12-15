package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The whole game, field for field the JSON object {@code G} of the browser
 * client (same names, same nesting), so the state travels to the client and
 * into save files unchanged. Optional JS fields ({@code uid}, {@code rollSeq},
 * {@code tradeLocks}, {@code lastEvent}) are null until first used.
 */
public final class GameState {
    public int v = 1;
    /** mulberry32 state (unsigned 32-bit). */
    public long rng;
    public long seed;
    public Config config;
    public int year;
    public int cyclePos;
    public int seniority;
    public int firstPlayer;
    public int current;
    public int turnNo;
    public Turn turn;
    public MoveState move;
    public Pending pending;
    public boolean anarchy;
    /** The War of Independence (glossary, Futures 1D2c) in progress, null otherwise and in every game without a Casus Belli Future. */
    public WarState war;
    /** True once a War of Independence has happened and ended: it can happen only once. Null otherwise. */
    public Boolean warOver;
    public List<Player> players = new ArrayList<>();
    /** Patent decks, top card first, keyed by deck id in {@code StateOps.patentDecks} order (core decks, then a module's). */
    public Map<String, List<String>> decks = new LinkedHashMap<>();
    /** Site state by node id (created lazily). Iterate with {@code StateOps.siteIds} for JS key order. */
    public Map<String, Site> sites = new LinkedHashMap<>();
    /** Glory chit still on the map, by zone id. */
    public Map<String, Boolean> glory = new LinkedHashMap<>();
    /** Heroism chit -> awarded player (null = unawarded). */
    public Map<String, Integer> heroism = new LinkedHashMap<>();
    public List<LogEntry> log = new ArrayList<>();
    public List<Roll> rolls = new ArrayList<>();
    public Integer rollSeq;
    public boolean diceLocked;
    public GameOver gameOver;
    /** Last issued card-instance uid (ops.newUid). */
    public Integer uid;
    public List<TradeLock> tradeLocks;
    /** Module 1 (1B9): the ids ({@code Rules.elevators}) of the Space Elevators built so far; null until the first (always in a core game). */
    public List<String> elevators;
    /**
     * Module 2 (2A2b): the Colonist queue - the ids of the Colonist cards in order, top first; shuffled at the start, not auctioned.
     * Null unless Module 2 is in play (so a core or Module 1 game never carries it). Inspiration moves its top card to the bottom.
     */
    public List<String> colonists;
    /** Module 2 (2A6b): true once the Colonist queue ran out and the Robots were emancipated: they are Humans for all purposes and never enter a Hand. Null until then (always in a core game). */
    public Boolean emancipated;
    /**
     * Module 4 (4A5g, 4C1-4C2): the Robot / spaceborn Colonist queue - the M4 spaceborns and Robots plus every Module 2 Robot; {@link #colonists} then holds the
     * earthborn Humans only. Null unless Modules 2 and 4 are both in play.
     */
    public List<String> spaceborn;
    /** Module 4 (4C2e): Rank & File happened - the Spacer Union is dissolved, so a player may hold Colonists of both queues. Null until then. */
    public Boolean unionDissolved;
    /** Module 2 (2B4c): the 1st Player before the Climate Control Bernal overrode it (restored when it stops); null otherwise. */
    public Integer firstBase;
    /**
     * The 1st Player the year started with, kept when the 1st Player changes during the year (2B4c: an Anchored Climate Control
     * Bernal at L1): the year's Turn order stays (D: each player takes one Turn a year); null otherwise. Cleared when a year begins.
     */
    public Integer yearFirst;
    /** Quick Start (Appendix V1): the phase in progress, "draft" or "bonus" ({@code QuickStart}); null otherwise and after it. */
    public String quickStart;
    /** Module 0 (O): the Political Assembly (Active Law, delegates, legacy disks); null unless Module 0 is in play. */
    public Assembly assembly;
    /** Module 4 (Exodus): the contract decks, the default chit and the Exodus lock; null unless Module 4 is in play. */
    public ContractsState contracts;
    /** Module 4 (4D): isotope monetization has happened and the isobank was founded; null before (and in every game without Modules 1, 2 and 4). */
    public IsobankState isobank;
    /** Module 4 (4D3): the desperation starship, from its launch; null before. */
    public StarshipState starship;
    /** Test hook of Module 4 (Part 1): contract ids whose destination counts as reached ({@code Contracts.destinationMet}); never part of the state JSON. */
    public transient java.util.Set<String> forcedDestinations;
    /** A bot's dry simulation on a copy of the game ({@link SimHooks}): skipped Event Rolls, chosen dice; null on every real game, never part of the state JSON. */
    public transient SimHooks sim;
    /** Sunspot event to show once (cleared by the client after display). */
    public EventInfo lastEvent;
    /**
     * Cards lost against their owner's will during the current command batch (hazard,
     * flare, radiation...), for the client's explosion effects. Transient: never part
     * of the state JSON or save files.
     */
    public transient List<Boom> booms;
    /**
     * Typed events of the command being executed ({@code engine.GameEvents}), set by a recorder before the command and taken after it; null when
     * nothing records - always on a copy. Transient: never part of the state JSON.
     */
    public transient List<java.util.Map<String, Object>> events;

    /**
     * One lost card: whose, from which stack, where, and why ("hazard", "solar flare"...); {@code inst} is a copy of the card as it was
     * (for its picture), null for a lost Factory cube.
     */
    public record Boom(int player, String key, String node, String card, String why, CardInst inst) {
        public Boom(int player, String key, String node, String card, String why) { this(player, key, node, card, why, null); }
    }

    public static final class Config {
        public int cycles;
        public boolean heroism;
        /** Expansion modules in play ("m0" = Politics, "m1" = Terawatt, "m2" = Colonization, "m4" = Exodus); null in a core-only game. */
        public List<String> modules;
        /** The Quick Start variant (Appendix V1) was chosen at setup; null otherwise. */
        public Boolean quickStart;
        /** Futures (Module 1, 1D) are played: needs Modules 0, 1 and 2; the game lasts 7 Solar Cycles. Null otherwise. */
        public Boolean futures;
        /** House rule for test games: an Event Roll of 4 (Pad Explosion / Space Debris, K2c) takes nothing. Null otherwise. */
        public Boolean noPadExplosion;
        /**
         * Module 4 played without the isobank (a variant of this engine): isotope monetization still happens, but no isobank is ever founded - no starship chit,
         * no isobanker, no isovaults, no starship - and FINAO stays in Aquas. The contracts change as in full Module 4 (Exodus deck unlocked, gold flip), without the cards that refer to the isobank. Null otherwise.
         */
        public Boolean noIsobank;
        /** Module 4 option: a Promotion to the Purple-Side needs no augmentations (implants) and a GW thruster no gold-side / Exodus contract - 4C7e's chit counts and its contract are waived; a Bernal's Dirtside Colony stays. Null otherwise. */
        public Boolean noPromotionImplants;
    }

    public static final class GameOver {
        public List<Score> scores = new ArrayList<>();
        public List<Integer> ranking = new ArrayList<>();
        /** Module 4 (4G4): the solitaire verdict - the New World victory level, or why there is none; null in other games. */
        public String result;
    }

    public static final class TradeLock {
        public String id;
        public int owner;
        public TradeLock() {}
        public TradeLock(String id, int owner) { this.id = id; this.owner = owner; }
    }

    public static final class EventInfo {
        public int roll;
        public String name;
        public String text;
        public EventInfo() {}
        public EventInfo(int roll, String name, String text) { this.roll = roll; this.name = name; this.text = text; }
    }

    public Player me() { return players.get(current); }
}
