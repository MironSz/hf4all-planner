package com.hf4all.game.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hf4all.game.engine.Actions;
import com.hf4all.game.engine.Augmentations;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Colonists;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Isobank;
import com.hf4all.game.engine.Starship;
import com.hf4all.game.engine.Elevators;
import com.hf4all.game.engine.Events;
import com.hf4all.game.engine.Futures;
import com.hf4all.game.engine.MobileFactory;
import com.hf4all.game.engine.Movement;
import com.hf4all.game.engine.Nanofacture;
import com.hf4all.game.engine.Negotiation;
import com.hf4all.game.engine.OpenAuction;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Politics;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.QuickStart;
import com.hf4all.game.engine.RuleError;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.GameState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every engine function the client may call, by the name of the browser
 * engine function ("movement.step", "ops.boost", ...) with the same positional
 * arguments minus the game. Commands change the game; queries only read it.
 * A few internal primitives are callable only by the parity tests.
 */
public final class Rpc {

    public enum Kind { COMMAND, QUERY, INTERNAL }

    @FunctionalInterface
    public interface Fn { Object call(GameState g, Args a); }

    public record Entry(String name, Kind kind, Fn fn) {}

    private static final Map<String, Entry> ALL = new LinkedHashMap<>();

    private static void cmd(String name, Fn fn) { ALL.put(name, new Entry(name, Kind.COMMAND, fn)); }
    private static void query(String name, Fn fn) { ALL.put(name, new Entry(name, Kind.QUERY, fn)); }
    private static void internal(String name, Fn fn) { ALL.put(name, new Entry(name, Kind.INTERNAL, fn)); }

    private Rpc() {}

    public static Entry get(String name) { return ALL.get(name); }

    /** One line of the API reference: a registered command or query, its argument list and what / when. */
    public record Doc(String name, String kind, String args, String description) {}

    private static Map<String, String[]> docLines;

    private static synchronized Map<String, String[]> docLines() {
        if (docLines == null) {
            Map<String, String[]> m = new LinkedHashMap<>();
            try (var in = Rpc.class.getResourceAsStream("/rpc-docs.tsv")) {
                if (in != null) {
                    String[] lines = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\r?\n");
                    for (int i = 1; i < lines.length; i++) {
                        String[] c = lines[i].split("\t", 3);
                        if (c.length == 3) m.put(c[0], c);
                    }
                }
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            docLines = m;
        }
        return docLines;
    }

    /** The documented commands and queries (internal test primitives are not part of the API), in registration order; entries without a doc line have an empty description. */
    public static List<Doc> docs() {
        List<Doc> out = new ArrayList<>();
        for (Entry e : ALL.values()) {
            if (e.kind() == Kind.INTERNAL) continue;
            String[] d = docLines().get(e.name());
            out.add(new Doc(e.name(), e.kind() == Kind.COMMAND ? "command" : "query", d == null ? "" : d[1], d == null ? "" : d[2]));
        }
        return out;
    }

    public static Map<String, Entry> all() { return ALL; }

    /** Run a function by name; throws RuleError for an unknown name. */
    public static Object call(GameState g, String name, JsonArray args) {
        Entry e = ALL.get(name);
        RuleError.check(e != null, "Unknown command " + name + ".");
        // Quick Start (Appendix V1): during the draft and the bonus round nothing else can be done.
        RuleError.check(e.kind() != Kind.COMMAND || !QuickStart.active(g) || name.startsWith("qs."),
                "Quick Start: until the draft and the bonus round are over, only " + ("bonus".equals(g.quickStart) ? "selling Hand cards" : "taking a card") + " is possible.");
        Object r = e.fn().call(g, new Args(args));
        if (e.kind() == Kind.COMMAND) Politics.promote(g); // Module 0: a queued Representation / Martial Law decision becomes pending once nothing else is
        return r;
    }

    static Movement.PlanOpts planOpts(JsonElement e) {
        Movement.PlanOpts o = new Movement.PlanOpts();
        if (e != null && e.isJsonObject()) {
            JsonObject j = e.getAsJsonObject();
            o.push = Args.truthy(j.get("push"));
            o.chain = Args.intMap(j.get("chain"));
            o.beltSkip = Args.truthy(j.get("beltSkip"));
        }
        return o;
    }

    static Movement.StepChoices stepChoices(JsonElement e) {
        Movement.StepChoices c = new Movement.StepChoices();
        if (e != null && e.isJsonObject()) {
            JsonObject j = e.getAsJsonObject();
            c.finao = Args.truthy(j.get("finao"));
            c.permission = Args.truthy(j.get("permission"));
            c.hijack = Args.truthy(j.get("hijack"));
            c.tophat = Args.truthy(j.get("tophat"));
            c.assist = Args.truthy(j.get("assist"));
            if (j.has("payer") && !j.get("payer").isJsonNull()) c.payer = j.get("payer").getAsInt();
        }
        return c;
    }

    static List<Operations.BoostItem> boostItems(JsonArray arr) {
        List<Operations.BoostItem> out = new ArrayList<>();
        for (JsonElement x : arr) {
            JsonObject o = x.getAsJsonObject();
            out.add(new Operations.BoostItem(o.get("handIdx").getAsInt(), o.has("orient") && !o.get("orient").isJsonNull() ? o.get("orient").getAsString() : null));
        }
        return out;
    }

    static Map<Integer, Double> bids(JsonObject o) {
        Map<Integer, Double> m = new LinkedHashMap<>();
        for (var en : o.entrySet()) {
            JsonElement v = en.getValue();
            if (v.isJsonNull()) continue;
            if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                String s = v.getAsString().trim();
                if (s.isEmpty()) continue;
                try { m.put(Integer.parseInt(en.getKey()), Double.parseDouble(s)); } catch (NumberFormatException ex) { /* isNaN: skip */ }
                continue;
            }
            m.put(Integer.parseInt(en.getKey()), v.getAsDouble());
        }
        return m;
    }

    static {
        /* ---------------- free actions (G) ---------------- */
        cmd("actions.transfer", (g, a) -> { Actions.transfer(g, a.str(0), a.str(1), a.intList(2), a.integer(3, 0), a.integer(4, 0)); return null; });
        cmd("actions.loadFuel", (g, a) -> { Actions.loadFuel(g, a.str(0), a.integer(1, 0), a.str(2), a.str(3)); return null; });
        cmd("actions.ftToFuel", (g, a) -> { Actions.ftToFuel(g, a.integer(0, 0), a.str(1), a.str(2)); return null; });
        cmd("actions.fuelToFt", (g, a) -> { Actions.fuelToFt(g, a.integer(0, 0), a.str(1)); return null; });
        cmd("actions.jettisonFuel", (g, a) -> { Actions.jettisonFuel(g, a.integer(0, 0), a.str(1)); return null; });
        cmd("actions.jettisonFts", (g, a) -> { Actions.jettisonFts(g, a.str(0), a.integer(1, 0), a.str(2)); return null; });
        cmd("actions.voluntaryDecommission", (g, a) -> { Actions.voluntaryDecommission(g, a.str(0), a.integer(1, -1)); return null; });
        cmd("actions.radiatorToLight", (g, a) -> { Actions.radiatorToLight(g, a.str(0), a.integer(1, -1), a.bool(2)); return null; });
        cmd("actions.discardFactory", (g, a) -> { Actions.discardFactory(g, a.str(0)); return null; });
        cmd("actions.discardClaim", (g, a) -> { Actions.discardClaim(g, a.str(0)); return null; });
        cmd("actions.phileasFogg", (g, a) -> { Actions.phileasFogg(g, a.intList(0)); return null; });
        cmd("actions.dirtRefuel", (g, a) -> { Actions.dirtRefuel(g, a.integer(0, 0)); return null; });
        cmd("actions.mooncable", (g, a) -> { Actions.mooncable(g); return null; });
        cmd("actions.swapRocket", (g, a) -> { Actions.swapRocket(g, a.str(0)); return null; });
        cmd("actions.swapStacks", (g, a) -> { Actions.swapStacks(g, a.str(0), a.str(1)); return null; });
        cmd("actions.buildColony", (g, a) -> { Actions.buildColony(g, a.has(0) ? a.integer(0, 0) : null); return null; });
        cmd("actions.claimJump", (g, a) -> { Actions.claimJump(g); return null; });
        cmd("actions.loadGlory", (g, a) -> { Actions.loadGlory(g); return null; });
        cmd("actions.glitchRepair", (g, a) -> { Actions.glitchRepair(g, a.str(0)); return null; });
        cmd("actions.murder", (g, a) -> { Actions.murder(g, a.integer(0, -1), a.str(1), a.integer(2, -1)); return null; });
        cmd("actions.discardHand", (g, a) -> { Actions.discardHand(g, a.integer(0, -1)); return null; });
        query("actions.dirtRefuelInfo", (g, a) -> Actions.dirtRefuelInfo(g));
        query("actions.murderOptions", (g, a) -> Actions.murderOptions(g));
        query("actions.finaoCost", (g, a) -> Actions.finaoCost(g, a.player(g, 0)));

        /* ---------------- operations (I) ---------------- */
        cmd("ops.income", (g, a) -> { Operations.income(g); return null; });
        cmd("ops.startAuction", (g, a) -> { Operations.startAuction(g, a.str(0), a.str(1), a.has(2) ? a.strList(2) : null); return null; });
        // The research auction seat by seat (API play): the bidder to act bids (Aquas) or passes; after a tie the initiator chooses the winner.
        cmd("ops.bid", (g, a) -> { OpenAuction.bid(g, a.integer(0, -1)); return null; });
        cmd("ops.pass", (g, a) -> { OpenAuction.pass(g); return null; });
        cmd("ops.chooseWinner", (g, a) -> { OpenAuction.chooseWinner(g, a.integer(0, -1)); return null; });
        cmd("ops.resolveAuction", (g, a) -> { Operations.resolveAuction(g, bids(a.obj(0)), a.integer(1)); return null; });
        cmd("qs.draft", (g, a) -> { QuickStart.draft(g, a.str(0)); return null; });
        cmd("qs.pass", (g, a) -> { QuickStart.pass(g); return null; });
        cmd("qs.sell", (g, a) -> { QuickStart.sell(g, a.integer(0, -1)); return null; });
        cmd("qs.done", (g, a) -> { QuickStart.done(g); return null; });
        cmd("ops.research", (g, a) -> { Operations.research(g, a.str(0), a.has(1) ? a.strList(1) : null); return null; });
        cmd("ops.sellTwo", (g, a) -> { Operations.sellTwo(g, a.str(0), a.str(1)); return null; });
        cmd("events.resolveRegime", (g, a) -> { Events.resolveRegime(g, a.bool(0)); return null; });
        query("ops.researchOffer", (g, a) -> Operations.researchOffer(g, a.str(0)));
        cmd("ops.sellHand", (g, a) -> { Operations.sellHand(g, a.integer(0, -1), a.integer(1, -1)); return null; });
        cmd("ops.sellBlack", (g, a) -> {
            // (leoIdx) as recorded by the browser, or (stack key, index) for any stack in the Bank.
            if (a.get(0).isJsonPrimitive() && a.get(0).getAsJsonPrimitive().isString()) Operations.sellBlack(g, a.str(0), a.integer(1, -1));
            else Operations.sellBlack(g, a.integer(0, -1));
            return null;
        });
        cmd("ops.boost", (g, a) -> { Operations.boost(g, boostItems(a.arr(0)), a.str(1), a.bool(2), a.str(3)); return null; });
        cmd("ops.nanofacture", (g, a) -> { Nanofacture.nanofacture(g, a.str(0), a.str(1), a.integer(2, -1), a.integer(3, -1), a.bool(4)); return null; });
        cmd("ops.anchor", (g, a) -> { BernalStack.anchor(g, a.str(0), planOpts(a.get(1)).push, a.bool(2), a.bool(3)); return null; });
        cmd("ops.dirtsideAscent", (g, a) -> { BernalStack.ascend(g, a.str(0), a.str(1), a.has(2) ? a.intList(2) : null, a.integer(3, 0), a.integer(4, 0)); return null; });
        cmd("actions.unanchor", (g, a) -> { BernalStack.unanchor(g, a.str(0), a.integer(1, 0), a.has(2) ? a.intList(2) : null); return null; });
        cmd("ops.homestead", (g, a) -> { Colonists.homestead(g, a.str(0), a.integer(1, -1), a.str(2), a.integer(3, -1)); return null; });
        cmd("actions.buildBernal", (g, a) -> { BernalStack.buildBernal(g, a.integer(0, -1), a.str(1)); return null; });
        cmd("ops.refuel", (g, a) -> { Operations.refuel(g, a.integer(0, -1), a.str(1), a.bool(2), a.str(3)); return null; });
        cmd("ops.prospect", (g, a) -> { Operations.prospect(g, a.integer(0, -1), a.strList(1), a.bool(2), a.strList(3), a.strList(4), a.bool(5)); return null; });
        cmd("ops.industrialize", (g, a) -> { Operations.industrialize(g, a.integer(0, -1), a.integer(1), a.integer(2, -1), Args.intMap(a.get(3))); return null; });
        cmd("ops.etProduce", (g, a) -> { Operations.etProduce(g, a.str(0), a.integer(1, -1), a.str(2), a.str(3), a.str(4), a.has(5) ? a.intList(5) : null); return null; });
        cmd("ops.deliver", (g, a) -> { Operations.deliver(g, a.integer(0, -1)); return null; });
        cmd("ops.mineRevival", (g, a) -> { Operations.mineRevival(g, a.integer(0, -1), a.strList(1)); return null; });
        cmd("ops.promote", (g, a) -> { Promotion.promote(g, a.integer(0, -1), a.str(1), a.bool(2)); return null; });
        query("ops.canBid", (g, a) -> a.has(1) ? Operations.canBid(g, a.integer(0, -1), a.str(1)) : Operations.canBid(g, a.integer(0, -1)));
        query("ops.boostCost", (g, a) -> Operations.boostQuote(g, boostItems(a.arr(0)), a.bool(1), a.str(2)));
        query("ops.deliveryCost", (g, a) -> Operations.deliveryCost(a.str(0)));
        query("ops.isLuna", (g, a) -> Operations.isLuna(a.str(0)));
        query("ops.refuelOptions", (g, a) -> Operations.refuelOptions(g));
        query("ops.prospectOptions", (g, a) -> Operations.prospectOptions(g));
        query("ops.industrializeOptions", (g, a) -> Operations.industrializeOptions(g));
        query("ops.etOptions", (g, a) -> Operations.etOptions(g));
        query("ops.deliveryOptions", (g, a) -> Operations.deliveryOptions(g));
        query("ops.mineRevivalOptions", (g, a) -> Operations.mineRevivalOptions(g));
        query("ops.promoteOptions", (g, a) -> Promotion.options(g));
        internal("ops.sizeRollMod", (g, a) -> Operations.sizeRollMod(g, a.player(g, 0), a.str(1), a.str(2), a.bool(3)));
        internal("ops.siteWater", (g, a) -> Operations.siteWater(g, a.player(g, 0), a.str(1)));

        /* ---------------- movement (H) ---------------- */
        // Each takes an optional trailing stack key of the moving Spacecraft (1A3); omitted = the Rocket.
        cmd("movement.start", (g, a) -> { Movement.start(g, a.integer(0, -1), a.bool(1), planOpts(a.get(2)), a.str(3)); return null; });
        cmd("movement.saveEngine", (g, a) -> Movement.saveEngine(g, a.integer(0, -1), Args.intMap(a.get(1)), a.str(2)));
        cmd("movement.deleteEngine", (g, a) -> { Movement.deleteEngine(g, a.str(0), a.str(1)); return null; });
        cmd("movement.startEngine", (g, a) -> { Movement.startEngine(g, a.str(0), a.bool(1), planOpts(a.get(2)), a.str(3)); return null; });
        query("movement.engines", (g, a) -> Movement.engines(g, a.str(0)));
        cmd("movement.step", (g, a) -> { Movement.step(g, a.str(0), stepChoices(a.get(1))); return null; });
        cmd("movement.end", (g, a) -> { Movement.end(g); return null; });
        cmd("movement.cancel", (g, a) -> { Movement.cancel(g); return null; });
        query("movement.thrustOptions", (g, a) -> Movement.thrustOptions(g, planOpts(a.get(0)), a.str(1)));
        query("movement.plan", (g, a) -> {
            String craft = Movement.resolveCraft(a.str(3));
            RuleError.check(g.players.get(g.current).stacks.get(craft) != null, "You have no " + StateOps.STACK_NAME.getOrDefault(craft, craft) + ".");
            return Movement.plan(g, a.integer(0, -1), a.bool(1), planOpts(a.get(2)), craft);
        });
        query("movement.options", (g, a) -> Movement.options(g));
        query("movement.canEnd", (g, a) -> Movement.canEnd(g));
        query("movement.aeroSafe", (g, a) -> Movement.aeroSafe(g));
        query("movement.thrusterAlive", (g, a) -> g.move != null && Movement.thrusterAlive(g));
        // The Freighter Stack (Module 1, 1B4) moves with its Freighter card: no thrust triangle, no Fuel. Argument: {push}.
        cmd("movement.startFreighter", (g, a) -> { Movement.startFreighter(g, planOpts(a.get(0))); return null; });
        query("movement.freighterPlan", (g, a) -> Movement.freighterPlan(g, planOpts(a.get(0))));
        // A Mobile Factory cube (Module 1, 1B6) moves like the Freighter: arguments (cube key "mfc:<site>" | "mf:<id>", {push}).
        cmd("movement.startMobile", (g, a) -> { Movement.startMobile(g, a.str(0), planOpts(a.get(1))); return null; });
        query("movement.mobilePlan", (g, a) -> Movement.freighterPlan(g, planOpts(a.get(1)), a.str(0)));
        // Mobile Factories as Cargo (1B6a) and the big cube swap (1B8).
        cmd("actions.loadCube", (g, a) -> { MobileFactory.load(g, a.str(0), a.str(1)); return null; });
        cmd("actions.unloadCube", (g, a) -> { MobileFactory.unload(g, a.str(0)); return null; });
        cmd("actions.swapBigCube", (g, a) -> { MobileFactory.swapBigCube(g, a.str(0)); return null; });
        // Epic Hazard (1A6) builds a Space Elevator (1B9): (elevator id, unit key, finao). Crossing one is a free action (1B9c):
        // (from, to, card indices, FTs, isotope FTs, elevator id, the permitting Factory owner or null) and (elevator id, Mobile Factory key, permitting owner).
        cmd("ops.epicHazard", (g, a) -> { Elevators.epicHazard(g, a.str(0), a.str(1), a.bool(2)); return null; });
        // The Epic Hazard for a Future (1D): (stack key, card index of the Future card, the Human's stack key, its index, finao).
        cmd("ops.sellMany", (g, a) -> { Operations.sellMany(g, a.intList(0)); return null; });
        cmd("actions.futureHomestead", (g, a) -> { Futures.freeHomestead(g, a.str(0), a.integer(1, -1), a.str(2), a.integer(3, -1)); return null; });
        cmd("actions.seti", (g, a) -> { Futures.seti(g, a.str(0), a.integer(1, -1), a.str(2), a.integer(3, -1)); return null; });
        cmd("ops.epicFuture", (g, a) -> { Futures.attempt(g, a.str(0), a.integer(1, -1), a.str(2), a.integer(3, -1), a.bool(4)); return null; });
        query("ops.epicOptions", (g, a) -> Elevators.options(g));
        cmd("actions.elevatorTransfer", (g, a) -> { Actions.transfer(g, a.str(0), a.str(1), a.intList(2), a.integer(3, 0), a.integer(4, 0), a.str(5), a.integer(6)); return null; });
        cmd("actions.elevatorCube", (g, a) -> { Elevators.moveCube(g, a.str(0), a.str(1), a.integer(2)); return null; });
        cmd("events.resolveFreighterDecom", (g, a) -> { MobileFactory.resolveFreighterDecom(g, a.str(0)); return null; });

        /* ---------------- turn, events, scoring ---------------- */
        cmd("events.endTurn", (g, a) -> { Events.endTurn(g); return null; });
        cmd("events.resolveBudgetCut", (g, a) -> { Events.resolveBudgetCut(g, a.integer(0, -1)); return null; });
        cmd("events.resolveGlitch", (g, a) -> { Events.resolveGlitch(g, a.str(0)); return null; });
        cmd("events.resolvePadExplosion", (g, a) -> { Events.resolvePadExplosion(g, a.str(0)); return null; });
        cmd("events.awardHeroism", (g, a) -> { Events.awardHeroism(g, a.str(0), a.integer(1, -1)); return null; });
        query("events.endTurnProblems", (g, a) -> Events.endTurnProblems(g));
        query("events.score", (g, a) -> Events.score(g, a.integer(0, -1)));

        /* ---------------- Module 0: politics (O) ---------------- */
        cmd("politics.resolveTally", (g, a) -> { Politics.resolveTally(g, a.str(0)); return null; });
        cmd("ops.fundraise", (g, a) -> { Politics.fundraise(g, a.str(0), a.str(1), a.str(2), a.str(3), a.bool(4), a.str(5), a.str(6), a.str(7), a.str(8)); return null; });
        cmd("politics.resolveRepresentation", (g, a) -> { Politics.resolveRepresentation(g, a.bool(0), a.str(1)); return null; });
        cmd("politics.resolveMartial", (g, a) -> { Politics.resolveMartial(g, a.str(0)); return null; });
        cmd("politics.resolveInsurance", (g, a) -> { Politics.resolveInsurance(g, a.bool(0)); return null; });
        cmd("politics.resolveLegacy", (g, a) -> { Politics.resolveLegacy(g, a.str(0)); return null; });
        cmd("politics.resolveBaton", (g, a) -> { Politics.resolveBaton(g, a.integer(0, -1)); return null; });
        cmd("politics.resolveCubeSwap", (g, a) -> { Politics.resolveCubeSwap(g, a.str(0)); return null; });
        cmd("politics.lobby", (g, a) -> { Politics.lobby(g, a.str(0)); return null; });
        cmd("politics.discardDelegate", (g, a) -> { Politics.discardDelegate(g, a.str(0)); return null; });
        query("politics.cubesInUse", (g, a) -> Politics.cubesInUse(g, a.integer(0, -1)));
        // Primitives for tests (the Operations that use them come with Fundraise, Representation and the Laws): (player, ideology), (player, from, to), ().
        internal("politics.addDelegate", (g, a) -> { Politics.addDelegate(g, a.integer(0, -1), a.str(1)); return null; });
        internal("politics.removeDelegate", (g, a) -> { Politics.removeDelegate(g, a.integer(0, -1), a.str(1)); return null; });
        internal("politics.moveDelegate", (g, a) -> { Politics.moveDelegate(g, a.integer(0, -1), a.str(1), a.str(2)); return null; });
        internal("politics.tally", (g, a) -> { Politics.tally(g); return null; });

        /* ---------------- Module 4: contracts (4B) ---------------- */
        // The auction step of a Fundraise: Proposal Review (discard the top card), start the auction (deck), resolve it (bids in years by player, tie winner), give up.
        cmd("contracts.discardTop", (g, a) -> { Contracts.discardTop(g, a.str(0)); return null; });
        cmd("contracts.startAuction", (g, a) -> { Contracts.startAuction(g, a.str(0)); return null; });
        cmd("contracts.bid", (g, a) -> { OpenAuction.bid(g, a.integer(0, -1)); return null; });
        cmd("contracts.pass", (g, a) -> { OpenAuction.pass(g); return null; });
        cmd("contracts.chooseWinner", (g, a) -> { OpenAuction.chooseWinner(g, a.integer(0, -1)); return null; });
        cmd("contracts.resolveAuction", (g, a) -> { Contracts.resolveAuction(g, bids(a.obj(0)), a.integer(1)); return null; });
        cmd("contracts.abandon", (g, a) -> { Contracts.abandon(g); return null; });
        // Fulfillment free action (stack key, card index), the late fee payment (Aquas, 0 = none) and the Mishap Insurance lobbying (yes / no).
        cmd("contracts.fulfill", (g, a) -> { Contracts.fulfill(g, a.str(0), a.integer(1, -1)); return null; });
        cmd("contracts.resolveLate", (g, a) -> { Contracts.resolveLate(g, a.integer(0, 0)); return null; });
        cmd("contracts.resolveInsurance", (g, a) -> { Contracts.resolveInsurance(g, a.bool(0)); return null; });
        // "When Fulfilling" decisions: delegates (an Ideology id, or null for none) and the Drug Smuggling Colony choice (true = discard the Aquas).
        cmd("contracts.resolveDelegates", (g, a) -> { Contracts.resolveDelegates(g, a.str(0)); return null; });
        cmd("contracts.resolveColonyTax", (g, a) -> { Contracts.resolveColonyTax(g, a.bool(0)); return null; });
        /* ---------------- Module 4: spaceborns (4C) ---------------- */
        cmd("politics.discardPartner", (g, a) -> { Politics.discardPartner(g, a.str(0)); return null; });
        query("contracts.partnerOptions", (g, a) -> Contracts.partnerOptions(g, a.integer(0, g.current)));
        query("contracts.portfolio", (g, a) -> Contracts.portfolio(g, g.players.get(a.integer(0, g.current))));
        cmd("colonists.resolveQueue", (g, a) -> { Colonists.resolveQueue(g, a.str(0)); return null; });
        cmd("colonists.resolveFreeze", (g, a) -> { Colonists.resolveFreeze(g, a.bool(0)); return null; });
        cmd("ops.implant", (g, a) -> { Augmentations.implant(g, a.str(0), a.has(1) ? a.integer(1) : null, a.bool(2), a.str(3), a.strList(4), a.strList(5)); return null; });
        cmd("colonists.resolveAge", (g, a) -> { Augmentations.resolveAge(g, a.str(0)); return null; });
        cmd("futures.resolveGrant", (g, a) -> { Futures.resolveGrant(g, a.str(0)); return null; });
        cmd("contracts.resolveChipjack", (g, a) -> { Contracts.resolveChipjack(g, a.bool(0)); return null; });
        cmd("isobank.deposit", (g, a) -> { Isobank.deposit(g, a.str(0), a.integer(1, 0)); return null; });
        cmd("isobank.withdraw", (g, a) -> { Isobank.withdraw(g, a.str(0), a.integer(1, 0)); return null; });
        cmd("isobank.exchange", (g, a) -> { Isobank.exchange(g, a.str(0)); return null; });
        cmd("starship.launch", (g, a) -> { Starship.launch(g); return null; });
        cmd("starship.load", (g, a) -> { Starship.load(g, a.str(0), a.has(1) ? a.integer(1) : null, a.integer(2, 0)); return null; });
        cmd("starship.resolvePassenger", (g, a) -> { Starship.resolvePassenger(g, a.str(0)); return null; });
        cmd("movement.startStarship", (g, a) -> { Starship.start(g, a.bool(0)); return null; });
        cmd("isobank.rival", (g, a) -> { Isobank.rival(g, a.str(0)); return null; });
        cmd("contracts.resolveSwap", (g, a) -> { Contracts.resolveSwap(g, a.bool(0)); return null; });
        cmd("contracts.resolveDiscard", (g, a) -> { Contracts.resolveDiscard(g, a.str(0)); return null; });
        cmd("contracts.resolveWarden", (g, a) -> { Contracts.resolveWarden(g, a.str(0)); return null; });
        cmd("negotiation.giveIsotopes", (g, a) -> { Negotiation.giveIsotopes(g, a.integer(0, -1), a.integer(1, -1), a.integer(2, 0)); return null; });
        cmd("negotiation.giveVault", (g, a) -> { Negotiation.giveVault(g, a.integer(0, -1), a.integer(1, -1), a.integer(2, 0)); return null; });
        cmd("colonists.resolveRobots", (g, a) -> { Colonists.resolveRobots(g, a.str(0)); return null; });
        // Abilities: Transport (from, to stack keys, card indices, FTs, isotope FTs, the Space the cargo goes to) and the free Air-eater refuel (option, target stack, FINAO).
        cmd("actions.roadTransfer", (g, a) -> { Actions.transfer(g, a.str(0), a.str(1), a.intList(2), a.integer(3, 0), a.integer(4, 0), "road:" + a.str(5), null); return null; });
        cmd("actions.airEaterFree", (g, a) -> { Operations.airEaterFree(g, a.integer(0, -1), a.str(1), a.bool(2)); return null; });

        /* ---------------- negotiation (N) ---------------- */
        cmd("negotiation.giveAquas", (g, a) -> { Negotiation.giveAquas(g, a.integer(0, -1), a.integer(1, -1), a.number(2) == null ? 0 : a.number(2)); return null; });
        cmd("negotiation.giveHandCards", (g, a) -> { Negotiation.giveHandCards(g, a.integer(0, -1), a.integer(1, -1), a.intList(2)); return null; });
        cmd("negotiation.giveStackItems", (g, a) -> {
            Negotiation.giveStackItems(g, a.integer(0, -1), a.str(1), a.intList(2), a.number(3) == null ? 0 : a.number(3), a.integer(4, -1), a.str(5), a.integer(6, 0));
            return null;
        });
        cmd("negotiation.giveStack", (g, a) -> { Negotiation.giveStack(g, a.integer(0, -1), a.str(1), a.integer(2, -1), a.str(3)); return null; });
        cmd("negotiation.giveSite", (g, a) -> { Negotiation.giveSite(g, a.integer(0, -1), a.str(1), a.integer(2, -1)); return null; });
        query("negotiation.canTrade", (g, a) -> Negotiation.canTrade(g));
        query("negotiation.tradeLock", (g, a) -> Negotiation.tradeLock(g, a.str(0)));
        query("negotiation.stackTargets", (g, a) -> Negotiation.stackTargets(g, a.integer(0, -1), a.str(1), a.integer(2, -1)));
        query("negotiation.freeSlots", (g, a) -> Negotiation.freeSlots(g, a.integer(0, -1)));
        query("negotiation.ownedSites", (g, a) -> Negotiation.ownedSites(g, a.integer(0, -1)));

        /* ---------------- state queries ---------------- */
        query("state.humansAt", (g, a) -> new ArrayList<>(StateOps.humansAt(g, a.str(0))));
        query("state.crewLocation", (g, a) -> StateOps.crewLocation(g, a.player(g, 0)));
        query("state.felonyAt", (g, a) -> StateOps.felonyAt(g, a.player(g, 0), a.str(1), a.bool(2)));
        query("state.hasPowersat", (g, a) -> StateOps.hasPowersat(g, a.player(g, 0)));
        query("state.counts", (g, a) -> StateOps.counts(g, a.integer(0, -1)));
        query("state.stockPrice", (g, a) -> StateOps.stockPrice(g, a.str(0)));
        query("state.factoryCount", (g, a) -> StateOps.factoryCount(g, a.str(0)));
        query("state.season", (g, a) -> StateOps.season(g));
        query("state.order", (g, a) -> StateOps.order(g));
        query("state.nextPlayer", (g, a) -> StateOps.nextPlayer(g));
        query("state.stacksAt", (g, a) -> StateOps.stacksAt(g, a.str(0)));
        internal("state.site", (g, a) -> StateOps.site(g, a.str(0)));
        internal("actions.decommission", (g, a) -> {
            JsonObject o = a.obj(3);
            return Actions.decommission(g, a.integer(0, -1), a.str(1), a.integer(2, -1),
                    Actions.Decom.of(Args.truthy(o.get("involuntary")), Args.truthy(o.get("ablate")), o.has("why") && !o.get("why").isJsonNull() ? o.get("why").getAsString() : null));
        });
    }
}
