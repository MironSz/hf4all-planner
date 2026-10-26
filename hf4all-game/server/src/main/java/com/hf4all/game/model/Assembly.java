package com.hf4all.game.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Module 0 (O): the Sol Political Assembly ({@code GameState.assembly}), null unless Module 0 is in play.
 * Every map is keyed by the Ideology ids of {@code Rules.ideologies} (freedom, honor, unity, authority, equality, individuality, centrist)
 * and always holds all seven keys, in placard order.
 */
public final class Assembly {
    /** The Ideology holding the Active Law (the gold star, O1a): its Law is the one in force (O3b). */
    public String law;
    /** Delegates (O2a) per Ideology: one count per player, indexed by player index (cubes of that player colour in the Ideology). */
    public Map<String, int[]> delegates = new LinkedHashMap<>();
    /**
     * The 12-year legacy (O6): Seniority Disks per Ideology, in the circular spot of each; they count as votes only in the final
     * vote and never move. Always zero until the legacy is implemented.
     */
    public Map<String, Integer> legacy = new LinkedHashMap<>();
    /**
     * The player who finished a Fundraise and may use Martial Law right after the vote tally completes (O5d); null otherwise.
     * Cleared when that tally is completed, whether or not the Law was in force.
     */
    public Integer martial;
    /**
     * Decisions (Representation, Martial Law) waiting for {@code GameState.pending} to be free; promoted by {@code Politics.promote}
     * after every command. Null when none.
     */
    public java.util.List<Pending> queue;
    /**
     * Module 0 (O5g): the cards a pad explosion / space debris event takes, planned but not yet decommissioned while the players may lobby Mishap
     * Insurance; null outside that event.
     */
    public java.util.List<PadLoss> pad;
    /** A vote tally is due after the pad explosion event (a lobbied centrist delegate was discarded); null otherwise. */
    public Boolean retally;
    /**
     * The year end waiting for Module 0 decisions (O6): "final" = the final disk was placed and the game ends once the final vote tally is complete;
     * "year" = the next year begins once the baton pass and its cube swap are done. Null otherwise.
     */
    public String yearEnd;
    /** Module 4 (4G3): the solitaire political assembly (one player with Modules 0 and 4): the changed setup and the new Laws; null in every other game. */
    public Boolean solitaire;
    /** Solitaire Unity Law "Sol Unification": International Assistance (FINAO costs half) replaced a season-blue Anarchy, until the season ends; null otherwise. */
    public Boolean intlAssist;
    /** Solitaire Authority Law "Regime Change": the player lobbied authority this Turn, so that discarded delegate may serve the Regime Change of the next Event Roll; null otherwise. */
    public Boolean lobbiedAuthority;

    /** One card lost to the pad explosion: the player, "stack:index", its name and Mass, and whether they lobbied the insurance. */
    public static final class PadLoss {
        public int pi;
        public String ref;
        public String card;
        public int mass;
        public Boolean insured;
        public PadLoss() {}
        public PadLoss(int pi, String ref, String card, int mass) { this.pi = pi; this.ref = ref; this.card = card; this.mass = mass; }
    }
}
