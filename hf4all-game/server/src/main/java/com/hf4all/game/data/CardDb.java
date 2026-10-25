package com.hf4all.game.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.util.Json;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The 77 core patent cards, the 14 Module 1 cards and 6 Crew cards of
 * {@code data/cards.js} (strict JSON, shared with the browser client and
 * tools/extract_cards.py).
 */
public final class CardDb {

    /** The six core patent decks. */
    public static final List<String> DECKS = List.of("thruster", "robonaut", "refinery", "generator", "reactor", "radiator");

    /** The patent decks an expansion module adds, by module id (1A2: Module 1 = GW/TW thrusters and Freighters). */
    public static final Map<String, List<String>> MODULE_DECKS = Map.of("m1", List.of("gw", "freighter"), "m2", List.of("bernal"));

    /** The deck id of the Module 2 Colonists: not a patent deck (2A2b) - they come from the shuffled colonist queue {@code G.colonists}. */
    public static final String COLONIST_DECK = "colonist";

    /** The patent decks in play with these modules (null = core only): the core decks, then each module's decks. */
    public static List<String> decksFor(List<String> modules) {
        if (modules == null || modules.isEmpty()) return DECKS;
        List<String> out = new ArrayList<>(DECKS);
        for (String m : modules) out.addAll(MODULE_DECKS.getOrDefault(m, List.of()));
        return out;
    }

    private final Map<String, CardDef> defs = new LinkedHashMap<>();
    private final Map<String, String> deckOf = new LinkedHashMap<>();
    private final Map<String, List<CardDef>> decks = new LinkedHashMap<>();
    private final Map<String, Crew> crews = new LinkedHashMap<>();

    /**
     * One patent card: its sides are complete descriptions. A core card has a White-Side
     * {@code w} and a Black-Side {@code b}; a Module 1 card has a Black-Side {@code b} and a
     * Purple-Side {@code p} and no White-Side; a Module 2 Bernal or Human Colonist has {@code w} and {@code p},
     * a Robot Colonist {@code b} and {@code p}.
     */
    public static final class CardDef {
        public String id;
        public String vassal;
        /** The expansion module the card belongs to ("m1", "m2"); null for a core card. */
        public String module;
        /** Module cards: the card face files inside the Vassal module, by side ("b", "p"). */
        public Map<String, String> images;
        public CardSide w;
        public CardSide b;
        public CardSide p;

        /** The key of the side a Hand card shows and an auction offers: "w", or "b" for a card without a White-Side. */
        public String frontKey() { return w != null ? "w" : "b"; }

        /** The side a Hand card shows and an auction offers: the White-Side, or the Black-Side of a module card. */
        public CardSide front() { return w != null ? w : b; }

        /**
         * The key {@code side(key)} resolves to: "b" and "p" as given, anything else (the Hand's "w")
         * is the front side.
         */
        public String sideKey(String key) { return "b".equals(key) || "p".equals(key) ? key : frontKey(); }

        /** The side under key "w", "b" or "p"; "w" is the front side. Null when the card has no such side. */
        public CardSide side(String key) {
            return switch (sideKey(key)) {
                case "b" -> b;
                case "p" -> p;
                default -> w;
            };
        }
    }

    /** One side of a patent card (field names as in data/cards.js). */
    public static final class CardSide {
        public String name;
        public Integer mass;
        public Integer rad;
        public String spec;
        public Thrust thrust;
        public Isru isru;
        public Req req;
        public Prov prov;
        public Mod mod;
        public Boolean solar;
        public Boolean sail;
        public Boolean magSail;
        public JsonObject ab;
        public String text;
        public Integer therms;
        public Light light;
        /** Module 1: the title bar ("GW Thruster", "TW Thruster", "Freighter", "Freighter Fleet"). */
        public String kind;
        /** Module 1, Black-Side: the colony the card promotes at. */
        public Dome dome;
        /** Module 1 Freighters: Load-limit, Bonus Pivots, Factory loading only. */
        public Freighter freighter;
        /** Module 1: the Futures text (Futures are not played; display only). */
        public String future;
        /** Module 2 Colonists: "miner" | "prospector" | "industrialist" | "engineer" (the title bar). */
        public String profession;
        /** Module 2: the Human (triangle) / Robot (cogwheel) icon; a Bernal is Human too. */
        public Boolean human;
        public Boolean robot;
        /** Module 2 Colonists: the colour of the Ideology cube (Module 0: the Ideology of the Representation, O2c; a display chip without Module 0). */
        public String ideology;
    }

    /** A promotion colony dome: {@code k} = "spectral" (with {@code spec}) | "push" | ... */
    public static final class Dome {
        public String k;
        public String spec;
    }

    /** A Freighter side: Load-limit (the Mass it can carry, 1B3a), Bonus Pivots, "Factory loading only". */
    public static final class Freighter {
        public int load;
        public int pivots;
        public Boolean factoryOnly;
    }

    public static final class Thrust {
        public int t;
        public double f;
        public String g;
        public Integer ab;
        /** A GW Thruster's afterburn "+X": the thrust gained ({@code ab} is the steps it costs). */
        public Integer abGain;
        public Boolean push;
        public Integer pivots;
    }

    public static final class Isru {
        public int r;
        public String k;
    }

    public static final class Req {
        public List<String> gen;
        public List<String> reactor;
        /** How many reactor supports are needed (default 1; two on M1W161's Purple-Side, 1C3a). */
        public Integer reactors;
        public Integer therms;
    }

    public static final class Prov {
        public List<String> gen;
        public List<String> reactor;
    }

    public static final class Mod {
        public Integer thrust;
        public Double fuelMul;
        public Boolean solar;
    }

    public static final class Light {
        public Integer mass;
        public Integer rad;
        public Integer therms;
    }

    public static final class Crew {
        public String id;
        public String num;
        public String color;
        public String vassal;
        public List<CrewSide> sides = new ArrayList<>();
    }

    public static final class CrewSide {
        public String faction;
        public String privilege;
        public String clout;
        public int mass;
        public int rad;
        public Isru isru;
        public String engine;
        public Thrust thrust;
    }

    public CardDb(Path cardsJs) {
        JsonObject root = Json.readJsData(cardsJs).getAsJsonObject();
        JsonObject d = root.getAsJsonObject("decks");
        for (String deck : d.keySet()) {
            List<CardDef> list = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray(deck)) {
                CardDef c = Json.GSON.fromJson(e, CardDef.class);
                list.add(c);
                defs.put(c.id, c);
                deckOf.put(c.id, deck);
            }
            decks.put(deck, list);
        }
        for (JsonElement e : root.getAsJsonArray("crews")) {
            Crew c = Json.GSON.fromJson(e, Crew.class);
            crews.put(c.id, c);
        }
    }

    public CardDef def(String id) { return defs.get(id); }
    public String deckOf(String id) { return deckOf.get(id); }
    public Crew crew(String id) { return crews.get(id); }
    public List<String> allIds() { return new ArrayList<>(defs.keySet()); }
    public List<CardDef> deck(String deck) { return decks.get(deck); }
    public List<Crew> crews() { return new ArrayList<>(crews.values()); }
}
