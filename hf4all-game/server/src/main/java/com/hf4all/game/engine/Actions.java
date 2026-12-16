package com.hf4all.game.engine;

import com.hf4all.game.data.GameMap;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;
import com.hf4all.game.util.Fmt;
import com.hf4all.game.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.hf4all.game.engine.RuleError.check;
import static com.hf4all.game.engine.StateOps.STACK_NAME;

/**
 * Free actions (G) and the decommission / glitch / hazard primitives shared
 * by movement, operations and events (ported from the former browser engine).
 */
public final class Actions {

    private Actions() {}

    private static GameMap map() { return GameData().map; }
    private static com.hf4all.game.data.GameData GameData() { return com.hf4all.game.data.GameData.get(); }

    static Player me(GameState g) { return g.players.get(g.current); }

    static void requireFree(GameState g) {
        check(g.gameOver == null, "The game is over.");
        check(g.move == null, "Free actions cannot interrupt movement (H1c).");
        check(g.pending == null, "Resolve the pending decision first.");
    }

    /** Options of a decommission (E7). */
    public static final class Decom {
        boolean involuntary, ablate;
        String why;
        public static Decom of(boolean involuntary, boolean ablate, String why) {
            Decom d = new Decom();
            d.involuntary = involuntary;
            d.ablate = ablate;
            d.why = why;
            return d;
        }
    }

    /**
     * Decommission a card (E7): patent -> owner's Hand, Crew -> its owner's LEO.
     * Involuntary: heavy radiators ablate to light instead (E7d, with ablate),
     * a lost last thruster empties the Fuel Strip (E7a), FTs of an emptied stack are lost (E7b).
     */
    public static String decommission(GameState g, int pi, String key, int idx, Decom opts) {
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        CardInst card = s.cards.get(idx);
        CardStats st = Cards.stats(card);
        if (opts.involuntary && "radiator".equals(st.deck) && !card.isLight() && opts.ablate) {
            card.orient = "light";
            Dice.log(g, p.name + "'s " + st.name + " ablates to its light orientation.", pi, null);
            StateOps.syncFuelDry(p, key);
            return "ablated";
        }
        s.cards.remove(idx);
        if (opts.involuntary) {
            if (g.booms == null) g.booms = new ArrayList<>();
            g.booms.add(new GameState.Boom(pi, key, StateOps.stackNode(p, key), st.name, opts.why, Json.read(Json.write(card), CardInst.class)));
        }
        if (card.crew != null) {
            Player owner = g.players.get(StateOps.crewOwner(g, card, pi));
            if (card.glory != null) {
                owner.glories.add(new Player.Glory(card.glory, 1));
                Dice.log(g, "Tragedy: " + owner.name + "'s Crew dies carrying the " + GameData().rules.zone(card.glory).name() + " glory (1 VP).", owner.idx, null);
                card.glory = null;
            }
            StateOps.bankStack(owner).cards.add(card); // E7c: LEO, or the Home Bernal (2B3a)
            if (!key.equals("leo") || owner != p) Dice.log(g, owner.name + "'s Crew is returned to " + (BernalStack.hasHome(owner) ? "the Home Bernal (the Bank)" : "LEO") + ".", owner.idx, null);
        } else if (Contracts.isContractCard(card) && g.contracts != null) {
            Contracts.decommissioned(g, p, card); // a manned contract becomes a default contract (4B5d, 4B6a)
        } else if (Colonists.isColonist(card) && StateOps.hasModule(g, "m2")) {
            Colonists.lost(g, p, card, opts.why); // 2C2b
        } else if (FreighterStack.isFreighterCard(card) && Promotion.isPromoted(card) && StateOps.hasModule(g, "m1")) {
            // 1B7a: a promoted Freighter is kept aside until its owner decides what the big cube does (MobileFactory.afterCleanup).
            MobileFactory.freighterDecommissioned(g, p, card);
        } else {
            p.hand.add(card.id);
            Dice.log(g, p.name + ": " + st.name + " decommissioned to Hand" + (opts.why != null && !opts.why.isEmpty() ? " (" + opts.why + ")" : "") + ".", pi, null);
        }
        if (opts.involuntary && s.cards.isEmpty() && !key.equals("leo")) {
            if (s.ftsOr0() > 0) Dice.log(g, s.fts + " FTs are lost with the stack.", pi, null);
            if (s.isoFtsOr0() > 0) Dice.log(g, s.isoFts + " isotope FTs are lost with the stack.", pi, null);
            s.loseFts();
        }
        if (StateOps.isFueled(key)) {
            if (opts.involuntary && s.cards.stream().noneMatch(Cards::hasThrust) && s.fuel != null && FuelTrack.fuelSteps(s.fuel) > 0) {
                Dice.log(g, p.name + "'s " + STACK_NAME.get(key) + " lost its last thruster: its Fuel is lost.", pi, null);
                s.fuel = null;
            }
            StateOps.syncDry(p, key);
        }
        return "decommissioned";
    }

    /**
     * Glitch Roll: before a glitched stack performs a Glitch Trigger. Every card in the
     * player's stacks Colocated with the Glitch whose rad-hardness equals the roll is
     * decommissioned (glossary: Glitch Roll), not only the glitched stack's.
     */
    public static Integer glitchRoll(GameState g, int pi, String key, String label) {
        Player p = g.players.get(pi);
        Stack s = p.stacks.get(key);
        if (s == null || !s.glitch) return null;
        String node = StateOps.stackNode(p, key);
        int v = Dice.d6(g, "Glitch Roll (" + (label != null && !label.isEmpty() ? label : STACK_NAME.get(key)) + ")", pi);
        for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st == null || !node.equals(StateOps.stackNode(p, k))) continue;
            for (int i = st.cards.size() - 1; i >= 0; i--) {
                if (i >= st.cards.size()) continue;
                CardInst c = st.cards.get(i);
                if (k.equals("leo") && c.crew != null) continue; // a Crew in LEO would only return to LEO
                CardStats cs = Cards.stats(c);
                if (cs.rad != null && cs.rad == v) decommission(g, pi, k, i, Decom.of(true, true, "glitch"));
            }
        }
        StateOps.cleanupStacks(g, p);
        return v;
    }

    /** The unit FINAO is paid in: Isotopes after isotope monetization (4D1c), else Aquas. */
    public static String finaoUnit(GameState g) { return Isobank.finaoInIsotopes(g) ? "Isotope" : "Aqua"; }

    /** What the player can spend on FINAO: their Aquas, and with the jars augmentation (4C3) also the water FTs of their stacks anywhere. */
    public static int finaoPurse(GameState g, Player p) { return finaoPurse(g, p, false); }

    public static int finaoPurse(GameState g, Player p, boolean epic) {
        if (Isobank.finaoInIsotopes(g)) return Isobank.finaoPurse(g, p, epic);
        int n = p.aquas;
        if (Augmentations.ftsPayFinao(g, p)) for (String k : StateOps.STACKS) if (!k.equals("leo") && p.stacks.get(k) != null) n += StateOps.stackFts(p, k);
        return n;
    }

    /** Pay a FINAO cost: Aquas first, then (jars) water FTs from the player's stacks. */
    public static void payFinao(GameState g, Player p, int cost) { payFinao(g, p, cost, false); }

    public static void payFinao(GameState g, Player p, int cost, boolean epic) {
        if (Isobank.finaoInIsotopes(g)) { Isobank.payFinao(g, p, cost, epic); return; }
        int fromAquas = Math.min(cost, p.aquas);
        p.aquas -= fromAquas;
        int left = cost - fromAquas;
        for (String k : StateOps.STACKS) {
            if (left <= 0) break;
            if (k.equals("leo") || p.stacks.get(k) == null) continue;
            int take = Math.min(left, StateOps.stackFts(p, k));
            if (take > 0) {
                StateOps.addFts(p, k, -take);
                StateOps.syncFuelDry(p, k);
                left -= take;
                Dice.log(g, p.name + " spends " + take + " water FT" + (take == 1 ? "" : "s") + " of the " + STACK_NAME.get(k) + " for FINAO (jars augmentation).", p.idx, null);
            }
        }
    }

    /** FINAO of an Epic Hazard Roll: Apex Algorithms (M4) halves it, dropping fractions. */
    public static int epicFinaoCost(GameState g, Player p) { if (Isobank.finaoInIsotopes(g)) return 1; int c = finaoCost(g, p); return Colonists.has(g, p, "finaoEpicHalf") ? c / 2 : c; }

    public static int finaoCost(GameState g, Player p) {
        int c = Isobank.finaoInIsotopes(g) ? 1 : Colonists.finao(g, p, StateOps.privilegeActive(g, p, "openSourceFinao") ? 3 : 4);
        if (g.assembly != null && Boolean.TRUE.equals(g.assembly.intlAssist)) c = (c + 1) / 2; // International Assistance (solitaire Unity, 4G3f): half, rounded up
        return c;
    }

    public record Hazard(boolean finao, Integer roll, boolean lost) {}

    /** Hazard Roll (H7): on a 1 every card and FT in the stack is lost; FINAO buys safety. */
    public static Hazard hazardRoll(GameState g, int pi, String key, boolean finao, String label) {
        Player p = g.players.get(pi);
        if (finao) {
            War.requireNoFinao(g);
            int cost = finaoCost(g, p);
            check(finaoPurse(g, p) >= cost, "FINAO costs " + cost + " Aquas" + (Augmentations.ftsPayFinao(g, p) ? " (or water FTs)" : "") + ".");
            payFinao(g, p, cost);
            Dice.log(g, p.name + " pays " + cost + " " + finaoUnit(g) + (cost == 1 ? "" : "s") + " for FINAO (" + label + ").", pi, null);
            return new Hazard(true, null, false);
        }
        int v = Dice.d6(g, "Hazard Roll (" + label + ")", pi);
        if (v == 1 && "crash hazard".equals(label) && Futures.has(g, p, "crashReroll")) { // Quantum Entanglement (M4): 1 reroll per Crash Hazard Roll
            Dice.log(g, p.name + " re-rolls the Crash Hazard Roll (Quantum Entanglement).", pi, null);
            v = Dice.d6(g, "Hazard Roll re-roll (" + label + ")", pi);
        }
        if (g.contracts != null) { // Module 4: Extreme Sports asks whether the Stack made a Hazard Roll this Turn
            if (g.turn.hazRoll == null) g.turn.hazRoll = new ArrayList<>();
            if (!g.turn.hazRoll.contains(key)) g.turn.hazRoll.add(key);
        }
        if (v != 1) return new Hazard(false, v, false);
        if (MobileFactory.isEntryKey(key)) { // a Mobile Factory has no cards: the cube is lost (1B6, H7)
            MobileFactory.lose(g, p, key, label);
            return new Hazard(false, v, true);
        }
        Stack s = p.stacks.get(key);
        Dice.log(g, "Disaster! " + p.name + "'s " + STACK_NAME.get(key) + " is lost.", pi, "bad");
        for (int i = s.cards.size() - 1; i >= 0; i--) decommission(g, pi, key, i, Decom.of(true, true, "hazard"));
        if (p.stacks.get(key) != null) p.stacks.get(key).loseFts();
        if (StateOps.isFueled(key) && p.stacks.get(key) != null) p.stacks.get(key).fuel = null;
        StateOps.cleanupStacks(g, p);
        return new Hazard(false, v, true);
    }

    /** Ticker tape parade (L a): a glory-carrying Human back in LEO. */
    public static void checkParade(GameState g, Player p) {
        if (g.war != null) return; // no ticker tape parades during War: the chit stays on the Human's card
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || !StateOps.atBank(p, StateOps.stackNode(p, k))) continue;
            for (CardInst c : s.cards) {
                if (c.crew != null && c.glory != null) {
                    int vp = GameData().rules.zone(c.glory).gloryVp();
                    Player owner = g.players.get(StateOps.crewOwner(g, c, p.idx));
                    owner.glories.add(new Player.Glory(c.glory, vp));
                    Dice.log(g, "Ticker tape parade! " + owner.name + " brings the " + GameData().rules.zone(c.glory).name() + " glory home (" + vp + " VP)" +
                            (owner != p ? " aboard " + p.name + "'s " + STACK_NAME.get(k) : "") + ".", owner.idx, "good");
                    c.glory = null;
                }
            }
        }
    }

    /* ---------------- G1 Cargo transfer ---------------- */

    /** Move cards and/or FTs between two colocated stacks; `to` may be an empty slot, created here (E2c). */
    public static void transfer(GameState g, String from, String to, List<Integer> cardIdxs, int fts) {
        transfer(g, from, to, cardIdxs, fts, 0);
    }

    /**
     * {@link #transfer(GameState, String, String, List, int)} with isotope FTs (gold beads) too:
     * a Spacecraft can carry both colours (F4d). LEO holds none (its FTs are Aquas, water).
     */
    public static void transfer(GameState g, String from, String to, List<Integer> cardIdxs, int fts, int isoFts) {
        transfer(g, from, to, cardIdxs, fts, isoFts, null, null);
    }

    /**
     * {@link #transfer(GameState, String, String, List, int, int)} through a Space Elevator (Module 1, 1B9c): with
     * {@code elevator} (its id) the destination stack is at the other end of the elevator from {@code from}, not on the same
     * Space. The player needs a Factory at one of its ends, or the permission of a player who has one ({@code by}).
     */
    public static void transfer(GameState g, String from, String to, List<Integer> cardIdxs, int fts, int isoFts, String elevator, Integer by) {
        requireFree(g);
        Player p = me(g);
        check(!from.equals(to), "Pick two different stacks.");
        Stack src = p.stacks.get(from);
        check(src != null, "No " + STACK_NAME.get(from) + " stack.");
        String node = StateOps.stackNode(p, from);
        // 2B3a: with a Home Bernal the Aquas are in the Bank there, not in LEO - an Aquas transfer happens at the Home Bernal's Space.
        boolean aquasHome = (fts != 0 || isoFts != 0) && (from.equals("leo") || to.equals("leo")) && BernalStack.hasHome(p);
        if (aquasHome) {
            check(cardIdxs == null || cardIdxs.isEmpty(), "Aquas move on their own: your Aquas are in the Bank at the Home Bernal, the cards of the LEO stack are in LEO (2B3a).");
            node = StateOps.ftNode(p, from);
        }
        if ("home".equals(elevator)) node = Colonists.homeLeoCross(g, p, node); // Shipbrain (M4): between the Home Bernal and LEO
        else if (elevator != null && elevator.startsWith("road:")) node = Contracts.transport(g, p, node, elevator.substring(5)); // Transport (4B2f): along a buggy road or between a Dirtside and its Bernal
        else if (elevator != null) node = Elevators.crossing(g, p, elevator, node, by); // the destination is at the far end (1B9c)
        if (p.stacks.get(to) == null) {
            check(!to.equals("leo"), "LEO always exists.");
            if (to.equals(FreighterStack.KEY)) {
                // 1Ba: a Freighter Stack is created by moving the Freighter card into the empty Freighter slot.
                check(cardIdxs != null && cardIdxs.stream().anyMatch(i -> i != null && i >= 0 && i < src.cards.size() && FreighterStack.isFreighterCard(src.cards.get(i))),
                        "A Freighter Stack must contain your Freighter card (1B2): transfer the Freighter card into it.");
            }
            if (BernalStack.isKey(to)) {
                // 2B1: a Bernal Stack is created by moving a Bernal card into a free Bernal Figure's slot.
                check(cardIdxs != null && cardIdxs.stream().anyMatch(i -> i != null && i >= 0 && i < src.cards.size() && BernalStack.isBernalCard(src.cards.get(i))),
                        "A Bernal Stack must contain a Bernal card (2B1): transfer the Bernal card into it.");
            }
            p.stacks.set(to, Stack.at(node));
            Dice.log(g, p.name + " creates a new " + STACK_NAME.get(to) + (to.equals(FreighterStack.KEY) || BernalStack.isKey(to) ? " Stack" : "") + " at " + map().name(node) + "."); 
        }
        Stack dst = p.stacks.get(to);
        check(node.equals(aquasHome ? StateOps.ftNode(p, to) : StateOps.stackNode(p, to)),
                aquasHome ? "Your Aquas are in the Bank at the Home Bernal (2B3a): they are not available in LEO - the stacks must be Colocated there." : "Stacks must be Colocated for cargo transfer.");
        List<Integer> idxs = new ArrayList<>(cardIdxs == null ? List.of() : cardIdxs);
        idxs.sort((a, b) -> b - a);
        check(!idxs.isEmpty() || fts != 0 || isoFts != 0, "Nothing selected to transfer.");
        check(fts <= StateOps.stackFts(p, from), "Not enough FTs.");
        check(isoFts >= 0 && isoFts <= StateOps.stackIsoFts(p, from), "Not enough isotope FTs.");
        check(isoFts == 0 || !to.equals("leo") || Isobank.on(g), "Isotope FTs cannot be kept in LEO before isotope monetization: its FTs are Aquas, which are water (F4, G1).");
        if (to.equals(FreighterStack.KEY) || from.equals(FreighterStack.KEY)) {
            List<CardInst> intent = new ArrayList<>();
            for (int i : idxs) if (i >= 0 && i < src.cards.size()) intent.add(src.cards.get(i));
            if (to.equals(FreighterStack.KEY)) {
                FreighterStack.checkFactoryLoading(g, dst.cards, intent, node); // 1B3b
                FreighterStack.checkLoad(dst, intent, fts, isoFts);             // 1B3a
            }
            if (from.equals(FreighterStack.KEY)) FreighterStack.checkCanRelease(p, src, intent, fts, isoFts, 0); // 1B2
        }
        if (src.glitch || dst.glitch) {
            glitchRoll(g, p.idx, from, STACK_NAME.get(from));
            if (p.stacks.get(to) != null) glitchRoll(g, p.idx, to, STACK_NAME.get(to));
            if (p.stacks.get(from) != null) p.stacks.get(from).glitch = true;
            if (p.stacks.get(to) != null) p.stacks.get(to).glitch = true;
            if (p.stacks.get(from) == null || p.stacks.get(to) == null) { StateOps.cleanupStacks(g, p); return; }
        }
        List<CardInst> moved = new ArrayList<>();
        for (int i : idxs) {
            if (i >= src.cards.size()) continue;
            moved.add(0, src.cards.get(i));
            src.cards.remove(i);
        }
        dst.cards.addAll(moved);
        if (fts != 0) { StateOps.addFts(p, from, -fts); StateOps.addFts(p, to, fts); }
        if (isoFts != 0) { StateOps.addIsoFts(p, from, -isoFts); StateOps.addIsoFts(p, to, isoFts); }
        StateOps.syncFuelDry(p, from);
        StateOps.syncFuelDry(p, to);
        List<String> what = new ArrayList<>();
        for (CardInst c : moved) what.add(Cards.stats(c).name);
        if (fts != 0) what.add(Fmt.plural(fts, "FT"));
        if (isoFts != 0) what.add(Fmt.plural(isoFts, "isotope FT"));
        Dice.log(g, p.name + " transfers " + String.join(", ", what) + ": " + STACK_NAME.get(from) + " -> " + STACK_NAME.get(to) + ".");
        checkParade(g, p);
        StateOps.cleanupStacks(g, p);
    }

    /** G1b: FTs from a colocated stack (Aquas in LEO) become Wet Mass Fuel. */
    public static void loadFuel(GameState g, String from, int n) { loadFuel(g, from, n, "water"); }

    /**
     * G1b with the FTs' colour: {@code grade} "water" (blue FTs, Aquas in LEO; the default) or
     * "isotope" (gold FTs). Fuel of another grade than the Wet Mass chit mixes down to the
     * lower grade (F4d); an empty tank takes the grade loaded.
     */
    public static void loadFuel(GameState g, String from, int n, String grade) { loadFuel(g, from, n, grade, StateOps.ROCKET); }

    /**
     * {@link #loadFuel(GameState, String, int, String)} onto the Fuel Strip of the stack {@code to}: the Rocket, or (Module 2, 2B2) a Bernal
     * Stack, which is a dirt rocket - FTs loaded into it become dirt Fuel (F4d).
     */
    public static void loadFuel(GameState g, String from, int n, String grade, String to) {
        requireFree(g);
        Player p = me(g);
        String tk = to == null || to.isEmpty() ? StateOps.ROCKET : to;
        check(StateOps.isFueled(tk), "Only a Rocket or a Bernal Stack has a Fuel Strip.");
        Stack r = p.stacks.get(tk);
        String gr = ftGrade(grade);
        check(r != null, "You have no " + STACK_NAME.get(tk) + ".");
        check(n > 0, "Choose how many FTs to load.");
        if (from.equals(tk)) { ftToFuel(g, n, gr, tk); return; }
        check(p.stacks.get(from) != null && r.node.equals(StateOps.ftNode(p, from)),
                from.equals("leo") && BernalStack.hasHome(p) ? "Your Aquas are in the Bank at the Home Bernal (2B3a): they are not available in LEO." : "That stack is not Colocated with your " + STACK_NAME.get(tk) + ".");
        boolean iso = gr.equals("isotope");
        check((iso ? StateOps.stackIsoFts(p, from) : StateOps.stackFts(p, from)) >= n, iso ? "Not enough isotope FTs." : "Not enough FTs.");
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, tk)));
        boolean dirt = BernalStack.isKey(tk);
        boolean mixes = !dirt && mixesIsotope(r.fuel, gr);
        FuelTrack.addFuel(r.fuel, n, dirt ? "dirt" : gr);
        if (dirt) r.fuel.grade = "dirt"; // a Bernal is a dirt rocket: all its Fuel is dirt
        if (iso) StateOps.addIsoFts(p, from, -n);
        else StateOps.addFts(p, from, -n);
        Dice.log(g, p.name + " loads " + Fmt.plural(n, "tank") + " of " + (dirt ? "dirt fuel" : iso ? "isotope fuel" : "water") + " from " + STACK_NAME.get(from) + " (Wet Mass " + FuelTrack.label(r.fuel.wet) + ").");
        if (mixes) Dice.log(g, "Fuel mixing: all Fuel becomes " + r.fuel.grade + " grade (F4d).");
        StateOps.cleanupStacks(g, p);
    }

    /** Does adding Fuel of grade {@code add} mix down a tank holding another grade, isotope being one of the two (F4d)? */
    private static boolean mixesIsotope(com.hf4all.game.model.Fuel f, String add) {
        return FuelTrack.fuelSteps(f) > 0 && !add.equals(f.grade) && (add.equals("isotope") || "isotope".equals(f.grade));
    }

    /** The grade of the FTs a command names: null or "water" = blue, "isotope" = gold (F4a). */
    private static String ftGrade(String grade) {
        check(grade == null || grade.equals("water") || grade.equals("isotope"), "FTs are water (blue) or isotope (gold) (F4).");
        return grade == null ? "water" : grade;
    }

    /* ---------------- G2 Internal tankage ---------------- */

    public static void ftToFuel(GameState g, int n) { ftToFuel(g, n, "water"); }

    /** G2a with the FTs' colour ("water" or "isotope"): FT beads of that colour become Wet Mass Fuel. */
    public static void ftToFuel(GameState g, int n, String grade) { ftToFuel(g, n, grade, StateOps.ROCKET); }

    /** {@link #ftToFuel(GameState, int, String)} for the Fuel Strip of the stack {@code key}: the Rocket or a Bernal Stack (dirt Fuel). */
    public static void ftToFuel(GameState g, int n, String grade, String key) {
        requireFree(g);
        Player p = me(g);
        String tk = key == null || key.isEmpty() ? StateOps.ROCKET : key;
        check(StateOps.isFueled(tk), "Only a Rocket or a Bernal Stack has a Fuel Strip.");
        Stack r = p.stacks.get(tk);
        String gr = BernalStack.isKey(tk) ? ftGrade(grade) : ftGrade(grade);
        boolean iso = gr.equals("isotope");
        check(r != null && n > 0 && (iso ? r.isoFtsOr0() : r.ftsOr0()) >= n, iso ? "Not enough isotope FTs carried as Cargo." : "Not enough FTs carried as Cargo.");
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, tk)));
        boolean had = FuelTrack.fuelSteps(r.fuel) > 0;
        boolean dirt = BernalStack.isKey(tk);
        boolean mixes = !dirt && mixesIsotope(r.fuel, gr);
        if (iso) r.setIsoFts(r.isoFts - n);
        else r.fts -= n;
        FuelTrack.setDry(r.fuel, Math.max(1, StateOps.cargoMass(p, tk)), "fixed");
        r.fuel.grade = dirt ? "dirt" : had ? FuelTrack.lowerGrade(r.fuel.grade, gr) : gr;
        Dice.log(g, p.name + " converts " + Fmt.plural(n, iso ? "isotope FT" : "FT") + " into Wet Mass Fuel.");
        if (mixes) Dice.log(g, "Fuel mixing: all Fuel becomes " + r.fuel.grade + " grade (F4d).");
    }

    /** G2b: Fuel becomes FT beads of the Wet Mass chit's colour (isotope fuel gives gold FTs). */
    public static void fuelToFt(GameState g, int n) { fuelToFt(g, n, StateOps.ROCKET); }

    public static void fuelToFt(GameState g, int n, String key) {
        requireFree(g);
        Player p = me(g);
        Stack r = key == null || key.isEmpty() || !StateOps.isFueled(key) ? p.stacks.rocket : p.stacks.get(key);
        check(r != null && r.fuel != null && n > 0, "No Fuel to convert.");
        check(!"dirt".equals(r.fuel.grade), "Dirt fuel cannot be changed into FTs (G2b).");
        int newDry = r.fuel.dry + n;
        check(r.fuel.wet >= FuelTrack.massToStep(newDry), "Not enough Fuel for " + Fmt.plural(n, "FT") + ".");
        boolean iso = "isotope".equals(r.fuel.grade);
        if (iso) r.setIsoFts(r.isoFtsOr0() + n);
        else r.fts = r.ftsOr0() + n;
        FuelTrack.setDry(r.fuel, newDry, "fixed");
        Dice.log(g, p.name + " converts Fuel into " + Fmt.plural(n, iso ? "isotope FT" : "FT") + " carried as Cargo.");
    }

    /** G1f */
    public static void jettisonFuel(GameState g, int steps) { jettisonFuel(g, steps, StateOps.ROCKET); }

    public static void jettisonFuel(GameState g, int steps, String key) {
        requireFree(g);
        Player p = me(g);
        Stack r = key == null || key.isEmpty() || !StateOps.isFueled(key) ? p.stacks.rocket : p.stacks.get(key);
        check(r != null && r.fuel != null && steps > 0 && steps <= FuelTrack.fuelSteps(r.fuel), "Invalid amount of Fuel.");
        FuelTrack.burn(r.fuel, steps);
        Dice.log(g, p.name + " jettisons " + Fmt.plural(steps, "step") + " of Fuel (Wet Mass " + FuelTrack.label(r.fuel.wet) + ").");
    }

    /** G1g: jettison FT beads. */
    public static void jettisonFts(GameState g, String key, int n) { jettisonFts(g, key, n, "water"); }

    /** G1g: jettison FT beads of one colour ("water" blue or "isotope" gold). */
    public static void jettisonFts(GameState g, String key, int n, String grade) {
        requireFree(g);
        Player p = me(g);
        boolean iso = ftGrade(grade).equals("isotope");
        check(!key.equals("leo"), iso ? "Isotope FTs cannot be kept in LEO." : "Aquas in LEO are money - spend them instead.");
        check(n > 0 && (iso ? StateOps.stackIsoFts(p, key) : StateOps.stackFts(p, key)) >= n, iso ? "Not enough isotope FTs." : "Not enough FTs.");
        if (iso) StateOps.addIsoFts(p, key, -n);
        else StateOps.addFts(p, key, -n);
        StateOps.syncFuelDry(p, key);
        Dice.log(g, p.name + " jettisons " + Fmt.plural(n, iso ? "isotope FT" : "FT") + " from " + STACK_NAME.get(key) + ".");
        StateOps.cleanupStacks(g, p);
    }

    /** G6 / G1g: voluntary decommission of a stack card to the Hand. */
    public static void voluntaryDecommission(GameState g, String key, int idx) {
        requireFree(g);
        Player p = me(g);
        CardInst c = StateOps.cardAt(p, key, idx);
        check(c != null, "No such card.");
        check(c.crew == null, "A Crew can only be voluntarily decommissioned by Murder/Suicide (a Felony).");
        check(!(BernalStack.isKey(key) && BernalStack.isBernalCard(c) && Isobank.isIsobankBernal(g, p, key)), "The isobank Bernal may never be voluntarily Decommissioned (4D2d).");
        check(!Colonists.isHuman(g, c), Contracts.isContractCard(c) ? "Decommissioning a manned contract is a Felony: use Murder/Suicide (4B2d)." : "Decommissioning a Human Colonist is a Felony: use Murder/Suicide (2C2b).");
        decommission(g, p.idx, key, idx, Decom.of(false, false, "voluntary"));
        StateOps.cleanupStacks(g, p);
    }

    /** G1g / Orientation b: rotate a heavy radiator to light, shedding mass. */
    public static void radiatorToLight(GameState g, String key, int idx) { radiatorToLight(g, key, idx, false); }

    /**
     * Rotate a heavy radiator to light. As a jettison (G1g) both chits move left; with
     * {@code fogg} (Phileas Fogg, G2c, Rocket with a gray Wet Mass chit) only the Dry
     * chit moves, so the shed mass becomes Fuel.
     */
    public static void radiatorToLight(GameState g, String key, int idx, boolean fogg) {
        requireFree(g);
        Player p = me(g);
        CardInst c = StateOps.cardAt(p, key, idx);
        check(c != null && c.crew == null && "radiator".equals(GameData().cards.deckOf(c.id)) && !c.isLight(), "Not a heavy radiator.");
        if (fogg) {
            Stack r = p.stacks.rocket;
            check(key.equals("rocket") && r.fuel != null && "dirt".equals(r.fuel.grade), "Fogg's heavy radiators need the Rocket's gray (dirt) Wet Mass chit (G2c).");
            c.orient = "light";
            FuelTrack.setDry(r.fuel, Math.max(1, StateOps.cargoMass(p, "rocket")), "fixed");
            Dice.log(g, p.name + " (Phileas Fogg) rotates " + Cards.stats(c).name + " to light: the shed mass becomes dirt fuel (Wet Mass " + FuelTrack.label(r.fuel.wet) + ").");
            return;
        }
        c.orient = "light";
        StateOps.syncFuelDry(p, key);
        Dice.log(g, p.name + " rotates " + Cards.stats(c).name + " to its light orientation.");
    }

    /**
     * A card chain uses {@code needed} Therms of cooling (J4b), {@code extra} of them from
     * afterburn: Heatsink Fountains cover only what the other radiators cannot, and flip to
     * light the first time they provide a Therm (Orientation c).
     */
    public static void useCooling(GameState g, Player p, String key, int needed, int extra, boolean pushed) {
        Stack s = p.stacks.get(key);
        if (s == null || needed <= 0) return;
        Cards.Analysis an = Cards.analyze(s.cards, map().zoneOf(StateOps.stackNode(p, key)), pushed);
        int shortfall = needed - extra;
        List<Integer> fountains = new ArrayList<>();
        for (int i = 0; i < an.st.size(); i++) {
            CardStats st = an.st.get(i);
            if (!"radiator".equals(st.deck) || !an.supported[i]) continue;
            if (st.ab("fountain") && !s.cards.get(i).isLight()) fountains.add(i);
            else shortfall -= st.therms == null ? 0 : st.therms;
        }
        boolean flipped = false;
        for (int i : fountains) {
            if (shortfall <= 0) break;
            shortfall -= an.st.get(i).therms == null ? 0 : an.st.get(i).therms;
            s.cards.get(i).orient = "light";
            flipped = true;
        }
        if (flipped) StateOps.syncFuelDry(p, key);
    }

    /** G2c Phileas Fogg: grind cards into dirt fuel. */
    public static void phileasFogg(GameState g, List<Integer> idxs) {
        requireFree(g);
        Player p = me(g);
        Stack r = p.stacks.rocket;
        check(r != null && idxs != null && !idxs.isEmpty(), "Select Rocket cards to feed the hopper.");
        List<Integer> sorted = new ArrayList<>(idxs);
        sorted.sort((a, b) -> b - a);
        check(sorted.stream().allMatch(i -> i >= 0 && i < r.cards.size() && r.cards.get(i).crew == null), "Your Crew cannot be fed into the hopper.");
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, "rocket")));
        List<String> names = new ArrayList<>();
        for (int i : sorted) {
            names.add(Cards.stats(r.cards.get(i)).name);
            p.hand.add(r.cards.get(i).id);
            r.cards.remove(i);
        }
        FuelTrack.setDry(r.fuel, Math.max(1, StateOps.cargoMass(p, "rocket")), "fixed");
        r.fuel.grade = "dirt";
        Dice.log(g, p.name + " (Phileas Fogg) feeds " + String.join(", ", names) + " into the hopper: Fuel is now dirt grade.");
        StateOps.cleanupStacks(g, p);
    }

    /** G1c info: dirt refuel on a Site with a Factory or an Operational ISRU card. */
    public static final class DirtInfo {
        public boolean ok;
        public String reason;
        public String source;
        public Boolean crewOnly;
        static DirtInfo no(String why) { DirtInfo d = new DirtInfo(); d.reason = why; return d; }
    }

    public static DirtInfo dirtRefuelInfo(GameState g) {
        Player p = me(g);
        Stack r = p.stacks.rocket;
        if (r == null) return DirtInfo.no("No Rocket.");
        // 2A7d: a dirt-thruster Spacecraft Colocated with an Anchored Bernal may dirt refuel from one of its Dirtside Factories.
        boolean atBernal = !map().isSite(r.node) && StateOps.hasModule(g, "m2") && BernalStack.hasDirtsideAt(g, p, r.node);
        if (!map().isSite(r.node) && !atBernal) return DirtInfo.no("Rocket is not on a Site.");
        Cards.Analysis an = Cards.analyze(r.cards, map().zoneOf(r.node));
        int dirtIdx = -1;
        for (int i = 0; i < an.st.size(); i++) {
            CardStats s = an.st.get(i);
            if (s.thrust != null && "dirt".equals(s.thrust.g) && s.thrust.f > 0 && an.supported[i]) { dirtIdx = i; break; }
        }
        if (dirtIdx < 0) return DirtInfo.no("Needs an Operational dirt thruster.");
        Site site = g.sites.get(r.node);
        String source = site != null && site.factory ? "Factory" : atBernal ? "Dirtside Factory" : null;
        if (source == null) {
            outer:
            for (String k : StateOps.ownStackKeysAt(p, r.node)) {
                Cards.Analysis a2 = Cards.analyze(p.stacks.get(k).cards, map().zoneOf(r.node));
                for (int i = 0; i < a2.st.size(); i++) {
                    if (a2.st.get(i).isru != null && Cards.operational(a2, i)) { source = "ISRU card"; break outer; }
                }
            }
        }
        if (source == null) return DirtInfo.no("Needs a Factory or an Operational ISRU card here.");
        boolean crewOnly = true;
        for (int i = 0; i < an.st.size(); i++) {
            CardStats s = an.st.get(i);
            boolean dirtAlive = s.thrust != null && "dirt".equals(s.thrust.g) && an.supported[i];
            if (dirtAlive && !"crew".equals(s.deck)) { crewOnly = false; break; }
        }
        if (crewOnly && g.turn.crewDirt) return DirtInfo.no("Crew dirt refuel already used this turn.");
        DirtInfo d = new DirtInfo();
        d.ok = true;
        d.source = source;
        d.crewOnly = crewOnly;
        return d;
    }

    public static void dirtRefuel(GameState g, int tanks) {
        requireFree(g);
        DirtInfo info = dirtRefuelInfo(g);
        check(info.ok, info.reason);
        Player p = me(g);
        Stack r = p.stacks.rocket;
        if (Boolean.TRUE.equals(info.crewOnly)) { tanks = 1; g.turn.crewDirt = true; }
        check(tanks > 0, "Choose how many tanks.");
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, "rocket")));
        if (FuelTrack.fuelSteps(r.fuel) > 0 && !"dirt".equals(r.fuel.grade)) Dice.log(g, "Fuel mixing: all Fuel becomes dirt grade.");
        FuelTrack.addFuel(r.fuel, tanks, "dirt");
        r.fuel.grade = "dirt";
        Dice.log(g, p.name + " dirt refuels " + Fmt.plural(tanks, "tank") + " (" + info.source + ").");
    }

    /** Mooncable privilege: dirt refuel at LEO. */
    public static void mooncable(GameState g) {
        requireFree(g);
        Player p = me(g);
        check(StateOps.privilegeActive(g, p, "mooncable"), "Requires the Mooncable privilege.");
        check(!g.turn.mooncable, "Mooncable already used this turn.");
        Stack r = p.stacks.rocket;
        check(r != null && map().leo.equals(r.node), "Your Rocket must be in LEO.");
        Cards.Analysis an = Cards.analyze(r.cards, "earth");
        boolean any = false, nonCrew = false;
        for (int i = 0; i < an.st.size(); i++) {
            CardStats s = an.st.get(i);
            if (s.thrust != null && "dirt".equals(s.thrust.g) && an.supported[i]) {
                any = true;
                if (!"crew".equals(s.deck)) nonCrew = true;
            }
        }
        check(any, "Needs an Operational dirt thruster.");
        int tanks = nonCrew ? 7 : 1;
        if (r.fuel == null) r.fuel = FuelTrack.create(Math.max(1, StateOps.cargoMass(p, "rocket")));
        FuelTrack.addFuel(r.fuel, Math.min(tanks, FuelTrack.MAX_MASS - FuelTrack.stepToPos(r.fuel.wet).mass()), "dirt");
        r.fuel.grade = "dirt";
        g.turn.mooncable = true;
        Dice.log(g, p.name + " uses the Mooncable: +" + tanks + " dirt tanks.");
    }

    /** G1e: swap the Rocket with an Outpost (or turn the Rocket into an Outpost). */
    public static void swapRocket(GameState g, String outKey) {
        requireFree(g);
        Player p = me(g);
        check(outKey.equals("out1") || outKey.equals("out2"), "Pick an Outpost.");
        Stack r = p.stacks.rocket, o = p.stacks.get(outKey);
        check(r != null || o != null, "Nothing to swap.");
        if (r != null && r.fuel != null && FuelTrack.fuelSteps(r.fuel) > 0) Dice.log(g, "Fuel left on the Fuel Strip is flushed (convert it to FTs first to keep it).");
        if (r != null) r.fuel = null;
        if (o != null) o.fuel = null;
        p.stacks.rocket = o;
        p.stacks.set(outKey, r);
        if (p.stacks.rocket != null) StateOps.syncRocketDry(p);
        Dice.log(g, p.name + " swaps Rocket and " + STACK_NAME.get(outKey) + ".");
        StateOps.cleanupStacks(g, p);
    }

    /** The slots of the playmat whose stacks may be swapped (G1e): the Rocket, the Outposts and, with Module 1, the Freighter Stack. */
    public static final List<String> SWAP_SLOTS = List.of("rocket", "out1", "out2", FreighterStack.KEY);

    /**
     * G1e with the Freighter Stack (1Ba): exchange any two of your Rocket, Outpost and Freighter slots
     * ({@code a} and {@code b}; one may be empty, then the stack just moves). A stack becomes the
     * Freighter Stack only if it holds your Freighter card (1B2) and its Cargo fits the Load-limit (1B3a);
     * a stack leaving the Rocket slot flushes its Fuel as in {@link #swapRocket}, one entering it gets its
     * Dry Mass from its Cargo. The Freighter Stack has no Fuel Strip.
     */
    public static void swapStacks(GameState g, String a, String b) {
        requireFree(g);
        Player p = me(g);
        check(SWAP_SLOTS.contains(a) && SWAP_SLOTS.contains(b) && !a.equals(b), "Pick two different slots among the Rocket, Outposts and Freighter Stack.");
        Stack x = p.stacks.get(a), y = p.stacks.get(b);
        check(x != null || y != null, "Nothing to swap.");
        for (String[] slot : new String[][]{{a, "y"}, {b, "x"}}) {
            Stack incoming = slot[1].equals("y") ? y : x; // what the slot receives
            if (!slot[0].equals(FreighterStack.KEY) || incoming == null) continue;
            check(FreighterStack.holdsCard(incoming), "Only a stack holding your Freighter card can become the Freighter Stack (1B2).");
            check(FreighterStack.load(incoming) <= FreighterStack.loadLimit(incoming.cards),
                    "Load limit exceeded: that stack carries " + FreighterStack.load(incoming) + " Mass, the Freighter " + FreighterStack.loadLimit(incoming.cards) + " (1B3a).");
        }
        for (Stack s : new Stack[]{x, y}) {
            if (s == null) continue;
            if (s == p.stacks.rocket && s.fuel != null && FuelTrack.fuelSteps(s.fuel) > 0) Dice.log(g, "Fuel left on the Fuel Strip is flushed (convert it to FTs first to keep it).");
            s.fuel = null;
        }
        p.stacks.set(a, y);
        p.stacks.set(b, x);
        if (p.stacks.rocket != null) StateOps.syncRocketDry(p);
        Dice.log(g, p.name + " swaps " + STACK_NAME.get(a) + " and " + STACK_NAME.get(b) + ".");
        StateOps.cleanupStacks(g, p);
    }

    /* ---------------- G3-G7 ---------------- */

    public static void buildColony(GameState g) { buildColony(g, null); }

    /** Is {@code node} a Factory of {@code p} without a Colony, where G3 can place a dome. */
    public static boolean colonySiteOk(GameState g, Player p, String node) {
        if (node == null || !map().isSite(node)) return false;
        Site site = g.sites.get(node);
        return site != null && site.factory && site.claim != null && site.claim == p.idx && !site.colony;
    }

    /** G3a: the player's Human Colonists standing on a Factory of theirs without a Colony - each one can found it instead of the Crew. */
    public static List<Colonists.Held> colonyColonists(GameState g, Player p) {
        List<Colonists.Held> out = new ArrayList<>();
        for (Colonists.Held h : Colonists.inPlay(p))
            if (Colonists.isHuman(g, h.card()) && colonySiteOk(g, p, StateOps.stackNode(p, h.key()))) out.add(h);
        return out;
    }

    /**
     * G3 / 2A7b: build a Colony at your Factory by decommissioning your Crew there, or (Module 2) a Human Colonist of yours on it ({@code colonistUid}):
     * it goes to the bottom of the Colonist queue and exomigration follows if that leaves you under the limit.
     */
    public static void buildColony(GameState g, Integer colonistUid) {
        requireFree(g);
        Player p = me(g);
        if (colonistUid != null) {
            Colonists.Held h = Colonists.find(p, colonistUid);
            check(h != null && Colonists.isHuman(g, h.card()), "Pick one of your Human Colonists.");
            String node = StateOps.stackNode(p, h.key());
            check(map().isSite(node), "Your Colonist must be on a Site.");
            Site site = g.sites.get(node);
            check(site != null && site.factory && site.claim != null && site.claim == p.idx, "You need your own Factory here.");
            check(!site.colony, "This Factory already has a Colony.");
            check(!"Kreutz Sungrazer".equals(map().node(node).name) || StateOps.canFelony(g, p), "Colonising the kreutz sungrazer is a Felony.");
            decommission(g, p.idx, h.key(), h.idx(), Decom.of(false, false, "settlers"));
            site.colony = true;
            Contracts.colonyBuilt(g, node);
            Dice.log(g, p.name + " founds a Colony on " + map().name(node) + " with a Colonist (2A7b)!", null, "good");
            String repCube = Cards.stats(h.card()).ideology;
            StateOps.cleanupStacks(g, p);
            Politics.offerRepresentation(g, p, Politics.colonistIdeology(repCube));
            return;
        }
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        check(loc != null && map().isSite(loc.node()), "Your Crew must be on a Site.");
        Site site = g.sites.get(loc.node());
        check(site != null && site.factory && site.claim != null && site.claim == p.idx, "You need your own Factory here.");
        check(!site.colony, "This Factory already has a Colony.");
        check(!"Kreutz Sungrazer".equals(map().node(loc.node()).name) || StateOps.canFelony(g, p), "Colonising the kreutz sungrazer is a Felony.");
        decommission(g, loc.pi(), loc.key(), loc.idx(), Decom.of(false, false, "settlers"));
        site.colony = true;
        Contracts.colonyBuilt(g, loc.node());
        Dice.log(g, p.name + " founds a Colony on " + map().name(loc.node()) + "!", null, "good");
        StateOps.cleanupStacks(g, g.players.get(loc.pi()));
        Politics.offerRepresentation(g, p, Politics.factionIdeology(p)); // the Crew's player colour (O2c)
    }

    public static void claimJump(GameState g) {
        requireFree(g);
        Player p = me(g);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        check(StateOps.canFelony(g, p) || loc != null && Futures.manifestDestiny(g, p, loc.node()), Futures.enabled(g) ? "Claim Jump is a Felony (Felonious privilege or Anarchy), unless a Future of yours names this Site (Manifest Destiny)." : "Claim Jump is a Felony (Felonious privilege or Anarchy).");
        check(loc != null && map().isSite(loc.node()), "Your Crew must be on the Site.");
        Site site = g.sites.get(loc.node());
        check(site != null && site.claim != null && site.claim != p.idx, "There is no opponent Claim here.");
        check(!site.factory, "Industrialized Claims cannot be jumped.");
        boolean opposed = StateOps.humansAt(g, loc.node()).stream().anyMatch(x -> x != p.idx);
        check(!opposed, "An opposing Human defends this Claim.");
        check(!Contracts.felonyImmune(g, site.claim), g.players.get(site.claim).name + " is immune to Felonies (Secured).");
        Player victim = g.players.get(site.claim);
        site.claim = p.idx;
        g.turn.felony = true;
        Dice.log(g, p.name + " jumps " + victim.name + "'s Claim on " + map().name(loc.node()) + "!", null, "bad");
    }

    public static void loadGlory(GameState g) {
        requireFree(g);
        Player p = me(g);
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        check(loc != null && map().isSite(loc.node()), "Your Crew must be on a Site.");
        check(loc.node().equals(g.turn.gloryEligible), "Glory is only taken when landing a Human on a Site no Human visited before.");
        String zone = map().zoneOf(loc.node());
        check(Boolean.TRUE.equals(g.glory.get(zone)), "The " + GameData().rules.zone(zone).name() + " glory is already taken.");
        CardInst crew = g.players.get(loc.pi()).stacks.get(loc.key()).cards.get(loc.idx());
        check(crew.glory == null, "A Crew can carry only one glory chit.");
        crew.glory = zone;
        g.glory.put(zone, false);
        Dice.log(g, p.name + "'s Crew takes the " + GameData().rules.zone(zone).name() + " glory chit!", null, "good");
    }

    public static void glitchRepair(GameState g, String key) {
        requireFree(g);
        Player p = me(g);
        Stack s = p.stacks.get(key);
        check(s != null && s.glitch, "That stack has no Glitch.");
        String node = StateOps.stackNode(p, key);
        boolean scrum = StateOps.privilegeActive(g, p, "scrumTroubleshooters");
        check(scrum || StateOps.humansAt(g, node).contains(p.idx) || s.cards.stream().anyMatch(c -> c.crew != null),
                "A Glitch is repaired by your Human on the same Space (G7).");
        s.glitch = false;
        Dice.log(g, p.name + " repairs the Glitch on " + STACK_NAME.get(key) + (scrum ? " (Scrum Troubleshooters)" : "") + ".");
    }

    /** A Human the current player may decommission by Murder/Suicide. */
    public static final class MurderOpt {
        public int pi;
        public String key;
        public int idx;
        public String node;
        public int victim;
        public String kind;
        public boolean ok;
        public String reason;
    }

    public static List<MurderOpt> murderOptions(GameState g) {
        Player p = me(g);
        List<MurderOpt> out = new ArrayList<>();
        for (Player q : g.players) {
            for (String k : StateOps.STACKS) {
                Stack s = q.stacks.get(k);
                if (s == null) continue;
                String node = StateOps.stackNode(q, k);
                for (int i = 0; i < s.cards.size(); i++) {
                    CardInst c = s.cards.get(i);
                    if (c.crew == null && !Colonists.isHuman(g, c)) continue; // the Crew, or a Human Colonist (2C2b)
                    int victim = c.crew != null ? StateOps.crewOwner(g, c, q.idx) : q.idx;
                    if (victim != p.idx && q.idx != p.idx) continue;
                    if (victim != p.idx && Contracts.felonyImmune(g, victim)) continue; // Secured: immune to other players' Felonies
                    Set<Integer> humans = StateOps.humansAt(g, node);
                    Site site = g.sites.get(node);
                    boolean others = humans.stream().anyMatch(x -> x != victim) || (site != null && site.colony && site.claim != null && site.claim == victim);
                    MurderOpt o = new MurderOpt();
                    o.pi = q.idx;
                    o.key = k;
                    o.idx = i;
                    o.node = node;
                    o.victim = victim;
                    o.kind = others ? "Murder" : "Suicide";
                    o.ok = true;
                    if (StateOps.atBank(q, node)) { o.ok = false; o.reason = "the Crew is already in " + (node.equals(map().leo) ? "LEO" : "the Bank"); }
                    else if (victim != p.idx && !humans.contains(p.idx)) { o.ok = false; o.reason = "your own Human must be on the Space"; }
                    out.add(o);
                }
            }
        }
        return out;
    }

    /** Murder/Suicide (Felony, once per Turn): decommission a Human; it returns to its owner's LEO. */
    public static void murder(GameState g, int pi, String key, int idx) {
        requireFree(g);
        Player p = me(g);
        check(StateOps.canFelony(g, p) || Contracts.murderAllowed(g, p), "Murder/Suicide is a Felony (Felonious privilege or Anarchy).");
        check(!g.turn.murder, "Murder/Suicide is limited to once per Turn.");
        MurderOpt o = null;
        for (MurderOpt x : murderOptions(g)) if (x.pi == pi && x.key.equals(key) && x.idx == idx) { o = x; break; }
        check(o != null, "That is not a Human you can decommission.");
        check(o.ok, o.kind + " is not possible: " + o.reason + ".");
        Player victim = g.players.get(o.victim);
        g.turn.murder = true;
        g.turn.felony = true;
        Dice.log(g, o.kind + " (Felony): " + p.name + " decommissions " + (victim == p ? "their own" : victim.name + "'s") + (g.players.get(pi).stacks.get(key).cards.get(idx).crew != null ? " Crew" : " Colonist " + Cards.stats(g.players.get(pi).stacks.get(key).cards.get(idx)).name) + " at " + map().name(o.node) + ".", null, "bad");
        decommission(g, pi, key, idx, Decom.of(false, false, o.kind.toLowerCase(java.util.Locale.ROOT)));
        StateOps.cleanupStacks(g, g.players.get(pi));
    }

    /** G6a: discard your Factory cube from a Site; the Claim stays and can be industrialized again. */
    public static void discardFactory(GameState g, String siteId) {
        requireFree(g);
        discardFactoryCube(g, me(g), siteId);
    }

    /** G6a: the Factory cube of {@code p} on a Site returns to the Reserve (never a colonized Factory or the big cube); no free-action check. */
    static void discardFactoryCube(GameState g, Player p, String siteId) {
        Site site = g.sites.get(siteId);
        check(site != null && site.factory && site.claim != null && site.claim == p.idx, "You have no Factory there.");
        check(!site.colony, "A colonized Factory is permanent (G6b).");
        check(!Boolean.TRUE.equals(site.big), "That Factory is your big cube (the Freighter Stack's figure): move it away or swap it (1B6c, 1B8).");
        check(BernalStack.dirtsides(g).stream().noneMatch(d -> d.site().equals(siteId)), "A Dirtside Factory can never be discarded (I7f, 2B).");
        GameEvents.factoryLost(g, siteId, "discarded");
        site.factory = false;
        Dice.log(g, p.name + " discards the Factory cube on " + map().name(siteId) + " (G6a).");
    }

    /** G6a: discard your Claim disk from a Site without a Factory; the Site can be prospected again. */
    public static void discardClaim(GameState g, String siteId) {
        requireFree(g);
        Player p = me(g);
        Site site = g.sites.get(siteId);
        check(site != null && site.claim != null && site.claim == p.idx, "You have no Claim there.");
        check(!site.factory, "Discard the Factory cube first (G6a).");
        site.claim = null;
        Dice.log(g, p.name + " discards the Claim disk on " + map().name(siteId) + " (G6a).");
    }

    public static void discardHand(GameState g, int handIdx) {
        requireFree(g);
        Player p = me(g);
        check(handIdx >= 0 && handIdx < p.hand.size(), "No such Hand card.");
        check(!Contracts.isContract(p.hand.get(handIdx)), "A contract cannot be discarded (4B2a).");
        String id = p.hand.remove(handIdx);
        StateOps.returnToDeck(g, id);
        Dice.log(g, p.name + " discards " + GameData().cards.def(id).front().name + " to the bottom of its deck.");
    }
}
