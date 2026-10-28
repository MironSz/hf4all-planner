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
    public Goals goals = new Goals();
    /** Dotted keys ({@code "planner.horizon"}) a tuning harness must leave alone: configuration, not strategy. */
    public List<String> notTunable = List.of("goals.maxProposals", "planner.horizon", "planner.logCandidates", "planner.planMemory");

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
        /** The Home Bernal goal's time factor at {@code abandonAfterYear} (1.0 up to {@code maxYear}, linear in between). */
        public double importanceAtAbandon = 0.3;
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
        /** Aquas a research of our own is assumed to cost when a goal prices a missing card (we open our auctions at 0). */
        public int assumedCost = 0;
        public int maxBidOwn = 2;
        public int maxBidRival = 1;
    }

    public static final class Hazard {
        public double maxPWithoutFinao = 0.0;
    }

    public static final class Hand {
        /** Importance of the hand hygiene goal. */
        public double priority = 1.0;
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
        /** The in-process route planner's search depth in Turns. */
        public int maxTurns = 6;
        /** The goal planner (BOT-KONCEPCJA-2, section 2): simulated Turns per plan. */
        public int horizon = 10;
        /** Keep executing the stored plan while its next Turn validates, instead of planning every Turn. */
        public boolean planMemory = true;
        /** Importance added on the first planned Turn to the goal the last executed Turn served (0 = off). */
        public double continuationBonus = 1.0;
        /** Weight of the risk penalty: riskWeight x (drop of P(all rolls succeed)) x the stake. */
        public double riskWeight = 1.0;
        /** Candidate lines per planned Turn in the decision log. */
        public int logCandidates = 8;
    }

    public static final class Goals {
        /** Macro-actions one goal may propose per decision (configuration, not tuned). */
        public int maxProposals = 3;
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

    /** May a tuning harness change the parameter at this dotted key ({@code "weights.turn"})? */
    public boolean isTunable(String dottedKey) { return notTunable == null || !notTunable.contains(dottedKey); }

    public String toJson() { return Json.GSON.toJson(this); }
}
