package com.hf4all.game.bot;

import com.hf4all.game.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The bot's parameters: thresholds, utility weights and style switches, one JSON file ({@code bot/bot-params.json} on
 * the classpath, or any file given to {@link #load(Path)}). Every section is a plain field holder so Gson fills it and a
 * tuning harness can write the file back. The starting values come from WNIOSKI-GRA3.
 */
public final class BotParams {

    public static final String RESOURCE = "/bot/bot-params.json";

    public Weights weights = new Weights();
    public Bernal bernal = new Bernal();
    public Contract contract = new Contract();
    public Research research = new Research();
    public Hazard hazard = new Hazard();
    public Hand hand = new Hand();
    public Landing landing = new Landing();
    public Economy economy = new Economy();
    public Politics politics = new Politics();
    public Endgame endgame = new Endgame();
    public Factory factory = new Factory();
    public Terawatt terawatt = new Terawatt();
    public Planner planner = new Planner();

    public static final class Weights {
        public double vp = 1.0, turn = 0.2, aqua = 0.08, risk = 2.0, continuation = 3.0, uniqueType = 4.0, elevator = 6.0, hydration = 1.0;
    }

    public static final class Bernal {
        public int maxYear = 7;
        public List<String> homeOrbits = List.of("91", "80");
        public double priority = 14.0;
        public double estimatedVp = 10.0;
        public int maxResearchTries = 4;
        public int minNetThrust = 1;
        public int abandonAfterYear = 40;
        public int maxFuelTanks = 4;
    }

    public static final class Contract {
        public int maxTurnsToTarget = 4;
        public int maxTurnsTotal = 7;
        public int slackYears = 2;
        public int maxFuelTanks = 24;
        public int minAdvance = 5;
        public boolean loanAllowed = false;
        public boolean boostToHome = true;
        public int maxHazards = 1;
        public int finaoReserve = 4;
        public int candidateNodesPerStep = 12;
    }

    public static final class Research {
        public int maxBidOwn = 2;
        public int maxBidRival = 1;
    }

    public static final class Hazard {
        public double maxPWithoutFinao = 0.0;
    }

    public static final class Hand {
        public int maxCardsYellowEven = 1;
    }

    public static final class Landing {
        public int minBurnsReserve = 1;
    }

    public static final class Economy {
        public int reserveAquas = 1;
        public boolean sellSpareCards = true;
    }

    public static final class Politics {
        public boolean enabled = true;
        public int minFreeCubesForDelegate = 5;
    }

    public static final class Endgame {
        public int years = 12;
    }

    public static final class Factory {
        public int minSize = 6;
    }

    public static final class Terawatt {
        public String mode = "off";
    }

    public static final class Planner {
        public int maxTurns = 6;
    }

    /** The bundled defaults. */
    public static BotParams defaults() {
        try (InputStream in = BotParams.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing " + RESOURCE);
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parameters from a JSON file of the same shape (missing keys keep their defaults). */
    public static BotParams load(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static BotParams parse(String json) {
        BotParams p = Json.GSON.fromJson(json, BotParams.class);
        if (p == null) throw new IllegalStateException("Empty bot parameters.");
        return p;
    }

    public String toJson() { return Json.GSON.toJson(this); }
}
