package com.hf4all.game.model;

import java.util.List;

/**
 * A decision that blocks play until resolved ({@code G.pending}):
 * a research auction ({@code type: "auction"}: deck, card, initiator), the
 * Budget Cuts event ({@code type: "budgetCuts"}: queue of players to discard) or
 * a Glitch event tie ({@code type: "glitchEvent"}: queue of players who choose
 * among their tied stacks; {@code stacks} = the choices of the first one, K2b) or
 * a pad explosion tie ({@code type: "padExplosion"}: {@code cards} = "stack:index"
 * of the first player's heaviest LEO cards, K2c) or a Module 0 vote tally tie
 * ({@code type: "politicsTally"}: {@code queue} = [the player who moves the Active Law], {@code stacks} = the Ideology ids it may
 * move into, O3a).
 */
public final class Pending {
    public String type;
    public String deck;
    public String card;
    public Integer initiator;
    public List<Integer> queue;
    public List<String> stacks;
    public List<String> cards;
    /** Module 4: the starting (highest allowed) bid of a contract auction in years, or the late fee a player is asked to pay. */
    public Integer amount;
    /** Module 4: the most the player can pay toward a late fee now (min of the fee, the debt left and their Aquas). */
    public Integer max;

    /*
     * The open auction played seat by seat over the API ({@code engine.OpenAuction}; research I2 and contract 4B3). Null until the first per-seat bid or pass;
     * the hot-seat client resolves the same auction in one command instead.
     */
    /** The eligible bidders, in turn order from the initiator. */
    public List<Integer> order;
    /** Each bidder's current bid (player index as text -> Aquas, or years for a contract). */
    public java.util.Map<String, Integer> bids;
    /** The bidders who passed (out of the auction). */
    public List<Integer> passed;
    /** The bidders who have acted since the last raise (research) / lowering (contract). */
    public List<Integer> acted;
    /** The best bid so far: the highest in Aquas (research, -1 before the opening) or the lowest in years (contract). */
    public Integer high;
    /** The bidder whose turn it is. */
    public Integer turn;
    /** When the bidding is over with a tie the initiator must break: the tied players; null otherwise. */
    public List<Integer> tied;

    /** Module 4 (4B3): a contract auction for the top card of {@code deck}; bids are in years, at most {@code start}. */
    public static Pending contractAuction(String deck, String card, int initiator, int start) {
        Pending p = new Pending();
        p.type = "contractAuction";
        p.deck = deck;
        p.card = card;
        p.initiator = initiator;
        p.amount = start;
        return p;
    }

    /** Module 4 (4B5b): player {@code pi} may pay up to {@code max} Aquas of the late fee {@code fee} onto the late contract {@code card}. */
    public static Pending contractLate(int pi, String card, int fee, int max) {
        Pending p = new Pending();
        p.type = "contractLate";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.card = card;
        p.amount = fee;
        p.max = max;
        return p;
    }

    /** Module 4 (4B5b): Mishap Insurance may be lobbied by these players whose timepiece just flipped to deadbeat. */
    /** Module 4: after fulfilling Planetary Protection / TW Evaluation Committee player {@code pi} places up to {@code n} delegates into one Ideology. */
    public static Pending contractDelegates(int pi, int n) {
        Pending p = new Pending();
        p.type = "contractDelegates";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.amount = n;
        return p;
    }

    /** Module 4: Drug Smuggling was fulfilled at {@code site}: its Colony's owner {@code owner} discards {@code aquas} Aquas or the Colony. */
    public static Pending contractColonyTax(int owner, String site, int aquas) {
        Pending p = new Pending();
        p.type = "contractColonyTax";
        p.queue = new java.util.ArrayList<>(List.of(owner));
        p.stacks = new java.util.ArrayList<>(List.of(site));
        p.amount = aquas;
        return p;
    }

    public static Pending contractInsure(List<Integer> queue) {
        Pending p = new Pending();
        p.type = "contractInsure";
        p.queue = queue;
        return p;
    }

    public static Pending auction(String deck, String card, int initiator) {
        Pending p = new Pending();
        p.type = "auction";
        p.deck = deck;
        p.card = card;
        p.initiator = initiator;
        return p;
    }

    public static Pending glitchEvent(List<Integer> queue, List<String> stacks) {
        Pending p = new Pending();
        p.type = "glitchEvent";
        p.queue = queue;
        p.stacks = stacks;
        return p;
    }

    public static Pending padExplosion(List<Integer> queue, List<String> cards) {
        Pending p = new Pending();
        p.type = "padExplosion";
        p.queue = queue;
        p.cards = cards;
        return p;
    }

    /**
     * A promoted Freighter was decommissioned (Module 1, 1B7a): {@code queue} = the players who decide, {@code stacks}
     * = the small cubes of the first one that the big cube could replace ({@code "mfc:<site>"} for a Factory cube on
     * its Claim, {@code "mf:<id>"} for a Mobile Factory off a Claim); the other choice is to leave the figure in the
     * Reserves and return the card to the Hand.
     */
    public static Pending freighterDecom(List<Integer> queue, List<String> stacks) {
        Pending p = new Pending();
        p.type = "freighterDecom";
        p.queue = queue;
        p.stacks = stacks;
        return p;
    }

    public static Pending politicsTally(int chooser, List<String> ideologies) {
        Pending p = new Pending();
        p.type = "politicsTally";
        p.queue = new java.util.ArrayList<>(List.of(chooser));
        p.stacks = ideologies;
        return p;
    }

    /**
     * Representation (Module 0, O2c): player {@code pi} may place one cube as a delegate into {@code ideology} (the Ideology of the Crew or
     * Colonist used); {@code stacks} = [ideology].
     */
    public static Pending politicsRepresent(int pi, String ideology) {
        Pending p = new Pending();
        p.type = "politicsRepresent";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = new java.util.ArrayList<>(List.of(ideology));
        return p;
    }

    /** Martial Law (Module 0, O5d): player {@code pi} may discard one opponent's delegate; {@code stacks} = "ideology:player" options. */
    public static Pending politicsMartial(int pi, List<String> options) {
        Pending p = new Pending();
        p.type = "politicsMartial";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = options;
        return p;
    }

    /**
     * Mishap Insurance (Module 0, O5g): {@code queue} = the players who may lobby it, in player order from the 1st Player, each deciding in turn;
     * the card at stake is their entry in {@code Assembly.pad}.
     */
    public static Pending politicsInsure(List<Integer> queue) {
        Pending p = new Pending();
        p.type = "politicsInsure";
        p.queue = queue;
        return p;
    }

    /** Marker in the Module 0 decision queue: a vote tally that was due while another decision was pending runs again when its turn comes. */
    /** Module 4 (4G3): the solitaire Authority Law "Regime Change" after an Event Roll of {@code die}: the player may change it to Inspiration or cancel an Inspiration. */
    public static Pending regimeChange(int pi, int die) {
        Pending p = new Pending();
        p.type = "regimeChange";
        p.queue = new java.util.ArrayList<>(java.util.List.of(pi));
        p.amount = die;
        return p;
    }

    public static Pending politicsRetally(int chooser, boolean legacy) {
        Pending p = new Pending();
        p.type = "politicsRetally";
        p.queue = new java.util.ArrayList<>(List.of(chooser));
        p.cards = legacy ? new java.util.ArrayList<>(List.of("legacy")) : null;
        return p;
    }

    /** 12-year legacy (Module 0, O6): the 1st Player {@code pi} places the removed Seniority Disk into one of {@code ideologies} (the six with a circular spot). */
    public static Pending politicsLegacy(int pi, List<String> ideologies) {
        Pending p = new Pending();
        p.type = "politicsLegacy";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = ideologies;
        return p;
    }

    /** Term Limits Baton Pass (Module 0, O6b): the 1st Player {@code pi} names another player as 1st Player; {@code stacks} = the player indices that may be chosen. */
    public static Pending politicsBaton(int pi, List<String> eligible) {
        Pending p = new Pending();
        p.type = "politicsBaton";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = eligible;
        return p;
    }

    /** Cube Swap (Module 0, O6b): the new 1st Player {@code pi} has no free cube and discards one of {@code options} ("delegate:IDEOLOGY" / "factory:SITE"). */
    public static Pending politicsCubeSwap(int pi, List<String> options) {
        Pending p = new Pending();
        p.type = "politicsCubeSwap";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = options;
        return p;
    }

    /** Module 4 (4C2b): player {@code pi} may exomigrate from the earthborn or the spaceborn queue ({@code stacks} = the two options "earth" / "space"). */
    public static Pending colonistQueue(int pi) {
        Pending p = new Pending();
        p.type = "colonistQueue";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = new java.util.ArrayList<>(List.of("earth", "space"));
        return p;
    }

    /** Module 4 (Deep Freeze): before exomigrating from {@code queue} player {@code pi} may discard its top card {@code card} (to the bottom of that queue). */
    public static Pending colonistFreeze(int pi, String queue, String card) {
        Pending p = new Pending();
        p.type = "colonistFreeze";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.stacks = new java.util.ArrayList<>(List.of(queue));
        p.cards = new java.util.ArrayList<>(List.of(card));
        return p;
    }

    /** Module 4 (4A6i): player {@code pi} drew several Robots in one exomigration ({@code cards}) and keeps one in the Hand; the others return to the spaceborn queue. */
    public static Pending colonistRobots(int pi, List<String> robots) {
        Pending p = new Pending();
        p.type = "colonistRobots";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.cards = new java.util.ArrayList<>(robots);
        return p;
    }

    /** Module 4 (4C5c): player {@code pi}'s parent Colonist {@code parent} (uid) comes of age: they look at the {@code queue} ("earth" / "space") and choose the child. */
    public static Pending colonistAge(int pi, int parent, String queue) {
        Pending p = new Pending();
        p.type = "colonistAge";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        p.amount = parent;
        p.stacks = new java.util.ArrayList<>(List.of(queue));
        return p;
    }

    /** Module 4 (Chipjack): the owner {@code owner} of the target Colonist {@code uid} discards {@code aquas} Aquas or the Colonist moves to LEO. */
    public static Pending contractChipjack(int owner, int uid, int aquas) {
        Pending p = new Pending();
        p.type = "contractChipjack";
        p.queue = new java.util.ArrayList<>(List.of(owner));
        p.max = uid;
        p.amount = aquas;
        return p;
    }

    /** Module 4 (Interstellar Exploration): player {@code pi} takes the top card of a patent deck of their choice at no cost. */
    public static Pending futureGrant(int pi) {
        Pending p = new Pending();
        p.type = "futureGrant";
        p.queue = new java.util.ArrayList<>(List.of(pi));
        return p;
    }

    public static Pending budgetCuts(List<Integer> queue) {
        Pending p = new Pending();
        p.type = "budgetCuts";
        p.queue = queue;
        return p;
    }
}
