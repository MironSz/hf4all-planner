package com.hf4all.game.model;

import java.util.ArrayList;
import java.util.List;

/** One faction at the table ({@code G.players[i]}). */
public final class Player {
    public int idx;
    public String name;
    public String color;
    /** Crew card id (CW, CY, ...) and the face (faction side) picked at setup. */
    public String crew;
    public int face;
    public String faction;
    public String privilege;
    public String clout;
    /** Aquas: the FTs in LEO, also the money. */
    public int aquas;
    public List<String> hand = new ArrayList<>();
    public Stacks stacks = new Stacks();
    public List<Glory> glories = new ArrayList<>();
    public List<String> heroism = new ArrayList<>();
    /** Permanent Powersat privilege (POWER GIRDLE / IONOSAT). */
    public Boolean powersat;
    /**
     * The player's iso-standard (1C-b, 1C1c): the spectral type of the isotope FTs they produce and
     * hold, set by the Black-Side spectral type of the GW/TW thruster they have in space; null until then.
     */
    public String isoStd;
    /**
     * Module 1 (1B7a): the promoted Freighter card that was just decommissioned, kept aside (Purple-Side up) until the
     * player has decided whether the big cube replaces one of their small cubes (card stays in play) or the card
     * returns to the Hand. Null otherwise, always in a core game.
     */
    public CardInst heldFreighter;
    /** With {@link #heldFreighter}: the Space of the Freighter Stack it was decommissioned from, or null when it was not in one. */
    public String heldAt;
    /** Module 2 (2B3b): true once the player has anchored a Home Bernal (the Secretary-General's 2 Aquas are paid only the first time). Null otherwise. */
    public Boolean homeSeen;

    /** Module 4 (4B): the player's unfulfilled contract (their timepiece is on the Sunspot Cycle while it is set); null otherwise and in every game without Module 4. */
    public ContractRec contract;
    /** Module 4 (4C5b): the child chit on the Sunspot Cycle - the year it comes of age and the uid of the parent Colonist whose heart chit made it; null when there is none. */
    public Child child;

    /** The child chit (4A2m, 4C5): the Colonist {@code uid} came of age once the Sunspot Cube is past year {@code year}. */
    public static final class Child {
        public int year;
        public int uid;
        public Child() {}
        public Child(int year, int uid) { this.year = year; this.uid = uid; }
    }

    /** Module 4 (4B8): the fulfilled contracts (enterprises) next to the playmat; null until the first. */
    public java.util.List<Enterprise> enterprises;

    /**
     * Futures (Module 1, 1D): the orange stars the player has earned, null without Futures and until the first. Permanent, except that an Endgame star is
     * returned to the supply at scoring when its requirements no longer hold ({@code Futures.starVp}).
     */
    public List<Star> stars;

    /** An orange star: the Future's name ("uplift"), the card id and uid it was earned with, its printed VP and whether it is an Endgame star. */
    public static final class Star {
        public String future;
        public String card;
        public Integer uid;
        public int vp;
        public Boolean endgame;
        /** The Site the Future acted on (the Synodic Comet of New Venus / Footfall), for its Endgame token removal; null otherwise. */
        public String site;
    }

    public static final class Glory {
        public String zone;
        public int vp;
        public Glory() {}
        public Glory(String zone, int vp) { this.zone = zone; this.vp = vp; }
    }

    /**
     * The stacks of the playmat; rocket and outposts are null when not in play. {@code freighter} is the
     * Module 1 Freighter Stack (1B): null in a core game and whenever the player has none.
     */
    public static final class Stacks {
        public Stack leo = new Stack();
        public Stack rocket;
        public Stack out1;
        public Stack out2;
        public Stack freighter;
        /**
         * Module 2 (2B): the two Bernal Stacks, one per Bernal Figure (Kalpana = finned sphere, Stanford = torus; mechanically
         * identical). Each must hold its Bernal card and has a Fuel Strip like the Rocket. Null in a core game and when not in play.
         */
        public Stack kalpana;
        public Stack stanford;
        /** Module 4 (4D3): the desperation starship's Stack (the commander's), key "starship"; it is not one of the playmat's stack slots ({@code StateOps.STACKS}). Null otherwise. */
        public Stack starship;
        /**
         * Module 1 (1B6): the Mobile Factory cubes that are not the Factory of a Claim (in space, or next to a Claim
         * disk), as stacks with no cards under the keys {@code "mf:<uid>"}. Null when there are none (a core game).
         */
        public List<Mobile> mobile;

        public Stack get(String key) {
            if (key.startsWith(MOBILE_PREFIX)) {
                if (mobile != null) for (Mobile m : mobile) if (m.id.equals(key)) return m;
                return null;
            }
            if (key.startsWith(CLAIM_CUBE_PREFIX)) return null; // a Factory cube on its Claim is no stack (Site.factory)
            return switch (key) {
                case "leo" -> leo;
                case "rocket" -> rocket;
                case "out1" -> out1;
                case "out2" -> out2;
                case "freighter" -> freighter;
                case "kalpana" -> kalpana;
                case "stanford" -> stanford;
                case "starship" -> starship;
                default -> throw new IllegalArgumentException("No stack " + key);
            };
        }

        /** Key prefix of a Mobile Factory entry ({@link Mobile#id}). */
        public static final String MOBILE_PREFIX = "mf:";
        /** Key prefix of the Factory cube standing on its owner's Claim at a Site ({@code "mfc:<site>"}); not a stack. */
        public static final String CLAIM_CUBE_PREFIX = "mfc:";

        public void set(String key, Stack s) {
            if (key.startsWith(MOBILE_PREFIX)) {
                if (mobile != null) mobile.removeIf(m -> m.id.equals(key));
                if (mobile != null && mobile.isEmpty()) mobile = null;
                if (s != null) {
                    if (mobile == null) mobile = new ArrayList<>();
                    mobile.add((Mobile) s);
                }
                return;
            }
            switch (key) {
                case "leo" -> leo = s;
                case "rocket" -> rocket = s;
                case "out1" -> out1 = s;
                case "out2" -> out2 = s;
                case "freighter" -> freighter = s;
                case "kalpana" -> kalpana = s;
                case "stanford" -> stanford = s;
                case "starship" -> starship = s;
                default -> throw new IllegalArgumentException("No stack " + key);
            }
        }
    }
}
