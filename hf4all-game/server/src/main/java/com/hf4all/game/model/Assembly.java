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
}
