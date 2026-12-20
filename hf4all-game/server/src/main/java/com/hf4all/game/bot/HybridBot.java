package com.hf4all.game.bot;

import com.hf4all.game.util.Json;

/**
 * Layer-4 Hybrid AI Bot (v5.0 — M4 Contracts + noIsobank + noPromotionImplants):
 * <ul>
 *   <li>Delegates turn execution and committed multi-turn {@link GoalBot} project planning
 *       (contracts, GW/TW project, Dirtside Bernal path, ship quality, factory network) with
 *       zero-Gson {@link com.hf4all.game.model.StateCopy} and bounded static LRU route caching;</li>
 *   <li>Enables {@link FreeActions#freePromotions} inside planning simulations for Colonists, Labs, and TWs;</li>
 *   <li>Applies {@link #tuneForHybrid(BotParams)} enabling the full Module 4 contract/project/dirtside/GW
 *       architecture tuned for the contracts + noIsobank + noPromotionImplants ruleset while leaving
 *       {@link GoalBot} defaults completely untouched.</li>
 * </ul>
 */
public final class HybridBot implements BotPlayer {

    private final GoalBot delegate;
    private final StateEvaluator stateEvaluator;
    private final HomeLab homeLab;

    /** Weight of forward-looking heuristic {@code ΔEval} shaping in free planning. */
    static final double EVAL_WEIGHT = 0.008;

    public HybridBot(int pi, BotParams params, RoutePlanner routes) {
        this(pi, params, routes, new DecisionLog());
    }

    public HybridBot(int pi, BotParams baseParams, RoutePlanner routes, DecisionLog log) {
        this(pi, baseParams, routes, log, true);
    }

    /** Creates a {@link HybridBot} using {@code exactParams} as-is (normalized, without re-applying {@link #tuneForHybrid}). */
    public static HybridBot withExactParams(int pi, BotParams exactParams, RoutePlanner routes, DecisionLog log) {
        return new HybridBot(pi, exactParams, routes, log, false);
    }

    /** Returns the normalized default parameter set of {@link HybridBot} (for external weight tuners). */
    public static BotParams hybridDefaults() {
        return tuneForHybrid(BotParams.defaults());
    }

    private HybridBot(int pi, BotParams baseParams, RoutePlanner routes, DecisionLog log, boolean applyHybridTune) {
        BotParams tuned = applyHybridTune ? tuneForHybrid(baseParams) : Normalizer.normalize(baseParams);
        RoutePlanner effectiveRoutes = routes instanceof InProcessRoutePlanner ? new InProcessRoutePlanner(tuned) : routes;
        this.delegate = new GoalBot(pi, tuned, effectiveRoutes, log);
        this.delegate.setFreePromotions(true);
        this.stateEvaluator = new StateEvaluator(tuned);
        this.delegate.setEvalBonus(this.stateEvaluator::eval, EVAL_WEIGHT);
        this.homeLab = new HomeLab(pi, tuned, log);
        this.delegate.muteHomeBernal(this.homeLab::muting);
        this.delegate.muteDirtsideBernal(this.homeLab::muting);
    }

    /**
     * Enables the full M4 contract, committed project, Dirtside Bernal path, GW->TW project,
     * opening-tempo, and ship-upgrade architecture and tunes priorities/values across all pillars.
     */
    private static BotParams tuneForHybrid(BotParams base) {
        BotParams p = Json.copy(base, BotParams.class);

        // Multi-turn DAG lookahead (kept at 2 for speed alongside committed Projects) & 5-turn route search
        p.planner.horizon = 2;
        p.planner.maxTurns = 5;
        p.planner.routeCacheNodes = 1_500_000;

        // Module 4 Contracts (noIsobank + noPromotionImplants)
        p.contractPlans.enabled = true;
        p.contractPlans.built = true;
        p.contractPlans.builtTwOnly = false;
        p.contractPlans.open = true;
        p.contractPlans.implants = true;
        p.contractPlans.horizon = 6;
        p.contractPlans.minValueVp = 1.2;
        p.contractPlans.openFirstVp = 2.2;
        p.contractPlans.reviewFirstVp = 2.0;
        p.contractPlans.reviewEveryYears = 6;
        p.contractPlans.reviewEveryYearsTw = 6;
        p.contractPlans.reviewTwShare = 0.5;
        p.contractPlans.revalueYears = 6;
        p.contractPlans.twTurnVp = 0.5;
        p.contractPlans.twUnlockVp = 10.0;

        // Committed multi-turn Projects (fast builder-backed projects + single-pass factory commit)
        p.projects.enabled = true;
        p.projects.weight = 1.0;
        p.projects.turnsPerFactory = 12.0;
        p.projects.aquasPerOp = 1.5;
        p.projects.commit.enabled = true;
        p.projects.commit.order = java.util.List.of("tw", "gw", "gw-op", "gw-made", "gw-card", "dirtside-up", "dirtside", "ship-trip", "factory");
        p.projects.commit.horizon = 5;
        p.projects.commit.riskSites = 1;
        p.projects.commit.retryTurns = 8;
        p.projects.commit.idleGate = true;
        p.projects.commit.typeSlack = -1;
        p.projects.commit.newTypeSlack = -1;
        p.projects.commit.typeTurns = 0.5;
        p.projects.commit.typeSlackGwDome = 6;

        p.projects.gw.enabled = true;
        p.projects.gw.weight = 0.35;
        p.projects.gw.useTurns = 0;
        p.projects.gw.cardOverlap = true;
        p.projects.gw.ownMakerFirst = true;
        p.projects.gw.promoteFirst = true;
        p.projects.gw.shelterFirst = true;
        p.projects.gw.tripFuel = true;
        p.projects.gw.twBuilt = true;
        p.projects.gw.twContract = true;
        p.projects.gw.twParade = true;
        p.projects.gw.domeFirst = true;
        p.projects.gw.domeFirstYears = 20;
        p.projects.gw.freeDiscard = true;
        p.projects.gw.cycleRoom = true;
        p.projects.gw.maroonedFree = true;
        p.projects.gw.chainSupports = true;
        p.projects.gw.beltGuard = 0.25;
        p.projects.gw.beltStake = 2.0;

        // Dirtside Bernal Path (DP-01..DP-07) + front-loaded stage credit + Lab promotion under noPromotionImplants
        p.dirtside.pathEnabled = true;
        p.dirtside.pathBuilt = true;
        p.dirtside.pathHomeCarrier = true;
        p.dirtside.pathFundraise = true;
        p.dirtside.pathMinFactories = 2;
        p.dirtside.pathCardYearsLeft = 10;
        p.dirtside.pathSiteWant = 4.5;
        p.dirtside.pathCardWait = 2;
        p.dirtside.pathSetAside = 2;
        p.dirtside.pathFillerWait = 2;
        p.dirtside.pathTripTurns = 16;
        p.dirtside.priority *= 1.50;
        p.dirtside.value = 10.0;
        p.dirtside.stageValue.put("card", 1.4);
        p.dirtside.stageValue.put("built", 1.4);
        p.dirtside.stageValue.put("supported", 1.4);
        p.dirtside.stageValue.put("aboard", 1.4);
        p.dirtside.stageValue.put("atAnchorage", 1.2);
        p.dirtside.stageValue.put("anchored", 1.6);
        p.dirtside.stageValue.put("promoted", 1.6);

        // The Home Bernal upgraded into a Lab (HomeLab): unanchored, flown to a Colony of its dome type, promoted, home again or a Dirtside
        p.homeLab.enabled = true;

        // GW -> TW & Promotions (Colonists + TW)
        p.gwRocket.priority *= 1.35;
        p.promotions.priority *= 1.50;
        p.promotions.value = Math.max(p.promotions.value, 4.0);
        p.promotions.twValue = Math.max(p.promotions.twValue, 13.0);

        // Diverse Factory network + GW/Dirtside dome steering + Rocket upgrades
        p.factoryNetwork.fewTypesPenalty = 10.0;
        p.factoryNetwork.kitKeepsGw = true;
        p.factoryNetwork.planDirtsideDome = 1.5;
        p.factoryNetwork.planOrdinal = true;
        p.factoryNetwork.upgradePull = 0.25;
        p.factoryNetwork.upgradeMinCards = 99; // disable redundant slow factory-up project (factory + ship-up/ship-trip handle upgrades)
        p.factoryNetwork.planGwMaker = Math.max(p.factoryNetwork.planGwMaker, 8.0);
        p.factoryNetwork.planGwDome = Math.max(p.factoryNetwork.planGwDome, 10.0);
        p.factoryNetwork.planGwDomeOp = 14.0;
        p.factoryNetwork.planGwDomeOpYears = 8;
        p.factoryNetwork.planGwPair = 8.0;
        p.factoryNetwork.planGwNeed = 8.0;
        p.factoryNetwork.planGwPairYears = 20;

        p.goodRocket.upBlackMinNet = 3;
        p.goodRocket.upBlackShare = 0.1;
        p.goodRocket.upFadeByUse = true;
        p.goodRocket.upHereMinVp = 0.25;
        p.goodRocket.upKitWaitTurns = 3;
        p.goodRocket.upSingleShare = 0.5;
        p.goodRocket.minYearsLeft = Math.min(p.goodRocket.minYearsLeft, 10);

        p.freighter.minYearsLeft = 20;
        p.economy.blackSaleKeepsHeld = true;
        p.hand.cutsKeepPlanned = true;

        // Idle recovery & opening tempo
        p.idle.etaMade = true;
        p.idle.etaStranded = true;
        p.idle.homeBest = true;
        p.idle.kitShipShared = true;
        p.idle.waitReplan = true;

        p.opening.beltCalm = true;
        p.opening.bundleFirst = true;
        p.opening.contractAfterFactory = true;
        p.opening.contractAfterHome = true;
        p.opening.cutsResearch = true;
        p.opening.etaMoney = true;
        p.opening.etaRoom = true;
        p.opening.etaStop = true;
        p.opening.firstKitShare = 0.0;
        p.opening.firstMissTurns = 40.0;
        p.opening.firstSiteTypeShare = 0.25;
        p.opening.kitInParts = true;
        p.opening.kitOtherTop = true;
        p.opening.kitSubset = true;
        p.opening.sellForRoom = true;

        return Normalizer.normalize(applyTuned(p));
    }

    /** The bundled tuning result: {@value #TUNED} holds dotted keys set over the hand-set values above. */
    static final String TUNED = "/bot/hybrid-tuned.json";

    private static BotParams applyTuned(BotParams p) {
        try (java.io.InputStream in = HybridBot.class.getResourceAsStream(TUNED)) {
            if (in == null) return p;
            com.google.gson.JsonObject over = com.google.gson.JsonParser
                    .parseReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("params");
            com.google.gson.JsonObject tree = Json.GSON.toJsonTree(p).getAsJsonObject();
            for (var e : over.entrySet()) {
                String[] path = e.getKey().split("\\.");
                com.google.gson.JsonObject o = tree;
                for (int i = 0; i < path.length - 1; i++) {
                    if (!o.has(path[i]) || !o.get(path[i]).isJsonObject())
                        throw new IllegalStateException(TUNED + ": no section for " + e.getKey());
                    o = o.getAsJsonObject(path[i]);
                }
                String leaf = path[path.length - 1];
                if (!o.has(leaf)) throw new IllegalStateException(TUNED + ": unknown key " + e.getKey());
                o.add(leaf, e.getValue());
            }
            return Json.GSON.fromJson(tree, BotParams.class);
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    @Override public int seat() { return delegate.seat(); }

    public int plansMade() { return delegate.plansMade(); }

    public GoalPlanner.Plan plan() { return delegate.plan(); }

    @Override public boolean act(GameChannel channel) {
        com.hf4all.game.model.GameState g = channel.state();
        if (g.gameOver == null && g.pending == null && g.move == null && g.current == delegate.seat())
            homeLab.turn(delegate.realOps(channel), delegate.routePlanner());
        return delegate.act(channel);
    }
}
