package com.hf4all.game.engine;

import com.hf4all.game.data.GameData;
import com.hf4all.game.data.GameMap;
import com.hf4all.game.data.Rules;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Pending;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Score;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;

import static com.hf4all.game.engine.RuleError.check;
import static com.hf4all.game.engine.StateOps.STACK_NAME;

/**
 * Turn and year sequence (D), Sunspot Cycle events (K), heroism (L c) and
 * endgame scoring (M), ported from the former browser engine.
 */
public final class Events {

    private Events() {}

    private static GameMap map() { return GameData.get().map; }
    private static Rules rules() { return GameData.get().rules; }

    public static List<String> endTurnProblems(GameState g) {
        List<String> out = new ArrayList<>();
        if (g.move != null) out.add("Finish your movement first.");
        if (g.pending != null) out.add("Resolve the pending decision first.");
        return out;
    }

    public static void endTurn(GameState g) {
        List<String> probs = endTurnProblems(g);
        check(probs.isEmpty(), probs.isEmpty() ? null : probs.get(0));
        Player p = g.players.get(g.current);
        StateOps.cleanupStacks(g, p);
        Elevators.destroyUnsupported(g); // 1B9f: at the end of a Turn
        Dice.log(g, p.name + " ends the turn.", null, "system");
        Starship.turnEnded(g, p); // 4D3g: the Turns at the solar oberth
        if (g.gameOver != null) return; // the starship's victorious exit ended a solitaire game (4G4)
        Integer next = StateOps.nextPlayer(g);
        g.rolls = new ArrayList<>();
        if (next != null) StateOps.beginTurn(g, next);
        else endYear(g);
    }

    /** D2: advance the Sunspot Cube; events, seniority, end of game. */
    static void endYear(GameState g) {
        if (Starship.endsNow(g)) { // 4D3c: the Sunspot Cube would move beyond the Exodus Seniority Disk
            Dice.log(g, "The Sunspot Cube reaches the Exodus Seniority Disk: the last Seniority Disk is gone.", null, "system");
            g.seniority = 0;
            if (g.assembly != null) { Politics.seniorityThreshold(g); return; }
            finish(g);
            return;
        }
        int from = g.cyclePos;
        int to = (from + 1) % 12;
        String oldSeason = rules().seasonAt(from);
        g.cyclePos = to;
        String newSeason = rules().seasonAt(to);
        Dice.log(g, "The Sunspot Cube advances to space " + (to + 1) + " (season " + newSeason + ").", null, "system");
        if (!oldSeason.equals(newSeason)) {
            if (g.anarchy && !newSeason.equals("blue") && !Starship.flying(g)) { // Exodus Anarchy lasts until the starship exits (4D3e)
                g.anarchy = false;
                Dice.log(g, "Anarchy ends: faction privileges are restored.", null, "system");
            }
            if (g.assembly != null) g.assembly.intlAssist = null; // International Assistance ends with the season (4G3f)
            if (g.war != null) War.end(g); // the Sunspot Cube leaves the season: the War is over (like Anarchy)
            if (oldSeason.equals("yellow")) kreutzMelts(g);
        }
        if (to == 0 && !(g.starship != null && g.starship.endYear != null)) { // the Exodus Seniority Disk replaces the track (4D3c)
            g.seniority--;
            Dice.log(g, "Seniority threshold crossed: " + g.seniority + " Seniority Disk" + (g.seniority == 1 ? "" : "s") + " left.", null, "system");
            if (g.assembly != null) { Politics.seniorityThreshold(g); return; } // Module 0 (O6): legacy, final vote, baton pass - the year continues via continueYear
            if (g.seniority <= 0) { finish(g); return; }
        }
        continueYear(g);
    }

    /** The rest of D2 after the seniority threshold: the new year, its first Turn and the event of the space the cube stands on. */
    static void continueYear(GameState g) {
        g.year++;
        GameEvents.emit(g, "YearStart", null);
        Contracts.yearAdvanced(g); // Module 4: the Sunspot Cube left a year: timepieces flip to deadbeat (4A6a)
        g.yearFirst = null; // a 1st Player who changed during the last year leads from now on (D, 2B4c)
        StateOps.beginTurn(g, g.firstPlayer);
        if (rules().cycle.get(g.cyclePos).event()) {
            if (g.sim != null && g.sim.skipEventRolls) Dice.log(g, "Event Roll skipped (simulation).", null, "system");
            else eventRoll(g);
        }
        Dice.log(g, "Year " + g.year + " begins.", null, "system");
    }

    static void kreutzMelts(GameState g) {
        String id = map().idByName("Kreutz Sungrazer");
        if (id == null) return;
        for (int pi = 0; pi < g.players.size(); pi++) {
            Player p = g.players.get(pi);
            for (String k : StateOps.STACKS) {
                if (p.stacks.get(k) == null || !id.equals(StateOps.stackNode(p, k))) continue;
                for (int i = p.stacks.get(k).cards.size() - 1; i >= 0; i--) {
                    Actions.decommission(g, pi, k, i, Actions.Decom.of(true, false, "kreutz sungrazer"));
                }
                if (p.stacks.get(k) != null) p.stacks.get(k).loseFts();
            }
            MobileFactory.melt(g, p, id);
            StateOps.cleanupStacks(g, p);
        }
        // Cards, cubes and FTs are decommissioned (glossary: Synodic Comet b); the Claim disk stays.
        Site site = g.sites.get(id);
        if (site != null && (site.factory || site.colony)) {
            Dice.log(g, "The kreutz sungrazer passes perihelion: its Factory is lost (the Claim stays).", null, "bad");
            if (site.factory) GameEvents.factoryLost(g, id, "kreutz");
            site.factory = false;
            site.colony = false;
            site.big = null;
        }
    }

    /** Inspiration (K2): the top card of every patent deck - and, with Module 2, of the Colonist queue - goes to the bottom. */
    static void inspiration(GameState g) {
        for (String d : StateOps.patentDecks(g)) {
            List<String> deck = g.decks.get(d);
            if (deck != null && !deck.isEmpty()) deck.add(deck.remove(0));
        }
        if (g.colonists != null && !g.colonists.isEmpty()) g.colonists.add(g.colonists.remove(0)); // Module 2: the Colonist queue too
        if (g.spaceborn != null && !g.spaceborn.isEmpty()) g.spaceborn.add(g.spaceborn.remove(0)); // Module 4 (4A6b): both Colonist queues
        Contracts.inspiration(g); // Module 4: the contract decks too (4A6b)
    }

    /** K2 */
    static void eventRoll(GameState g) {
        int v = Dice.d6(g, "Event Roll", null);
        // 4G3e: the solitaire Authority Law "Regime Change" may change the roll to Inspiration or cancel an Inspiration, at the cost of an authority delegate
        if (Politics.solo(g) && !g.players.isEmpty() && regimeAvailable(g)) {
            Dice.log(g, "Event Roll " + v + ": Regime Change may change it to Inspiration or cancel an Inspiration (4G3e).", null, "event");
            Politics.setPendingFirst(g, Pending.regimeChange(0, v));
            return;
        }
        applyEvent(g, v);
    }

    /** Is Regime Change usable now: authority is the Active Law and the player has an authority delegate, or they lobbied authority this Turn (the same delegate)? */
    public static boolean regimeUsable(GameState g) { return Politics.solo(g) && regimeAvailable(g); }

    static boolean regimeAvailable(GameState g) {
        if (Boolean.TRUE.equals(g.assembly.lobbiedAuthority)) return true;
        return Politics.lawActive(g, "authority") && Politics.count(g, "authority", 0) > 0;
    }

    /** Regime Change (4G3e): {@code change} true = change the Event Roll to Inspiration (or cancel it when it already is one); false = leave it. */
    public static void resolveRegime(GameState g, boolean change) {
        Pending pd = g.pending;
        check(pd != null && "regimeChange".equals(pd.type), "No Regime Change decision pending.");
        int v = pd.amount;
        g.pending = null;
        boolean free = Boolean.TRUE.equals(g.assembly.lobbiedAuthority);
        g.assembly.lobbiedAuthority = null;
        if (!change) { applyEvent(g, v); return; }
        if (!free) {
            Politics.removeDelegate(g, 0, "authority");
            Dice.log(g, g.players.get(0).name + " discards an authority delegate for Regime Change.", 0, null);
        } else Dice.log(g, g.players.get(0).name + " uses the delegate discarded to lobby authority for Regime Change.", 0, null);
        if (v <= 2) {
            Dice.log(g, "Regime Change cancels the Inspiration.", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Inspiration cancelled", "Regime Change cancelled the Inspiration.");
        } else {
            Dice.log(g, "Regime Change changes the Event Roll to Inspiration.", null, "event");
            applyEvent(g, 1);
        }
        Politics.tally(g);
    }

    /** The outcome of an Event Roll of {@code v} (K2). */
    static void applyEvent(GameState g, int v) {
        if (g.assembly != null) g.assembly.lobbiedAuthority = null;
        String season = StateOps.season(g);
        List<Integer> order = StateOps.order(g);
        if (v <= 2) {
            inspiration(g);
            Dice.log(g, "Event: Inspiration - the top card of every patent deck" + (g.contracts != null ? " and contract deck" : "") + " goes to the bottom.", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Inspiration", "The top card of each patent deck was put on the bottom.");
        } else if (v == 3) {
            List<String> hits = new ArrayList<>();
            List<Integer> choosers = new ArrayList<>();
            for (int pi : order) {
                Player p = g.players.get(pi);
                List<String> best = glitchCandidates(g, pi);
                if (best.size() == 1) {
                    p.stacks.get(best.get(0)).glitch = true;
                    hits.add(p.name + ": " + STACK_NAME.get(best.get(0)));
                } else if (best.size() > 1) choosers.add(pi);
            }
            List<String> tied = new ArrayList<>();
            for (int pi : choosers) tied.add(g.players.get(pi).name);
            String choose = tied.isEmpty() ? "" : String.join(", ", tied) + " choose" + (tied.size() == 1 ? "s" : "") + " among tied stacks";
            Dice.log(g, "Event: Glitch - " + (hits.isEmpty() && tied.isEmpty() ? "no eligible stacks"
                    : String.join(", ", hits) + (hits.isEmpty() || tied.isEmpty() ? "" : "; ") + choose) + ".", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Glitch", hits.isEmpty() && tied.isEmpty() ? "No stack was eligible."
                    : (hits.isEmpty() ? "" : "Glitched: " + String.join(", ", hits)) + (tied.isEmpty() ? "" : (hits.isEmpty() ? "" : ". ") + choose + "."));
            if (!choosers.isEmpty()) Politics.setPendingFirst(g, Pending.glitchEvent(choosers, glitchCandidates(g, choosers.get(0))));
        } else if (v == 4 && Boolean.TRUE.equals(g.config.noPadExplosion)) { // the house rule of test games: nothing is lost
            Dice.log(g, "Event: Pad Explosion / Space Debris - ignored (house rule: no Pad Explosions in this game).", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Pad Explosion", "Ignored: this game plays without Pad Explosions (house rule).");
        } else if (v == 4) {
            List<String> hits = new ArrayList<>();
            List<Integer> choosers = new ArrayList<>();
            boolean m0 = g.assembly != null; // Module 0: the cards are only planned until Mishap Insurance may be lobbied (O5g)
            for (int pi : order) {
                List<String> best = padCandidates(g, pi);
                if (best.size() == 1) {
                    if (m0) { Politics.planPadLoss(g, pi, best.get(0)); hits.add(g.players.get(pi).name + ": " + g.assembly.pad.get(g.assembly.pad.size() - 1).card); }
                    else hits.add(g.players.get(pi).name + ": " + padDecommission(g, pi, best.get(0)));
                }
                else if (best.size() > 1) choosers.add(pi);
            }
            List<String> tied = new ArrayList<>();
            for (int pi : choosers) tied.add(g.players.get(pi).name);
            String choose = tied.isEmpty() ? "" : String.join(", ", tied) + " choose" + (tied.size() == 1 ? "s" : "") + " among their heaviest cards";
            Dice.log(g, "Event: Pad Explosion / Space Debris - " + (hits.isEmpty() && tied.isEmpty() ? "nothing in LEO"
                    : String.join(", ", hits) + (hits.isEmpty() || tied.isEmpty() ? "" : "; ") + choose) + ".", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Pad Explosion", hits.isEmpty() && tied.isEmpty() ? "Nothing vulnerable in LEO."
                    : (hits.isEmpty() ? "" : "Lost: " + String.join(", ", hits)) + (tied.isEmpty() ? "" : (hits.isEmpty() ? "" : ". ") + choose + "."));
            if (!choosers.isEmpty()) Politics.setPendingFirst(g, Pending.padExplosion(choosers, padCandidates(g, choosers.get(0))));
            else if (m0) Politics.padInsurance(g);
        } else if (season.equals("blue") && Politics.solo(g) && Politics.lawActive(g, "unity")) {
            g.assembly.intlAssist = true; // 4G3f: Sol Unification replaces the season-blue Anarchy Event Roll with International Assistance
            Dice.log(g, "Event: International Assistance (Sol Unification) - FINAO costs half (rounded up) until the end of season blue.", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "International Assistance", "Sol Unification: FINAO costs half until the end of season blue; no Anarchy.");
        } else if (season.equals("blue")) {
            g.anarchy = true;
            Dice.log(g, "Event: Anarchy - until season blue ends, every faction privilege is replaced by Felonious" + (g.assembly != null ? " and no Law is in force (Lawlessness)" : "") + ".", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Anarchy", "Until the cube leaves season blue all players are Felonious and lose their privileges.");
            if (g.assembly != null) g.lastEvent.text += " Lawlessness: no Law is in force. " + Politics.purge(g);
        } else if (season.equals("yellow")) {
            List<Integer> queue = budgetCutQueue(g, order); // Cancer Hospital: immune (2B4b); a contract is no patent: immune (4B2c)
            Dice.log(g, "Event: Budget Cuts - each player discards a Hand card.", null, "event");
            g.lastEvent = new GameState.EventInfo(v, "Budget Cuts", "Each player discards a Hand card of their choice.");
            if (!queue.isEmpty()) Politics.setPendingFirst(g, Pending.budgetCuts(queue));
        } else {
            solarFlare(g, v);
        }
    }

    /** The players who discard a Hand card to budget cuts, in player order: those with a patent card, but not the Cancer Hospital (2B4b) or a Bailout contract (4B2f). */
    static List<Integer> budgetCutQueue(GameState g, List<Integer> order) {
        List<Integer> queue = new ArrayList<>();
        for (int pi : order) {
            Player p = g.players.get(pi);
            if (Contracts.patentHand(p) > 0 && !BernalAbilities.has(g, p, "budgetImmune") && !Contracts.budgetImmune(g, p)) queue.add(pi);
        }
        return queue;
    }

    /**
     * K2b: the player's stacks with the most cards among those with neither a Glitch nor
     * Colocated Humans (a Crew in any stack on the Space, a Colony, LEO). Several = a tie
     * the player resolves.
     */
    public static List<String> glitchCandidates(GameState g, int pi) {
        Player p = g.players.get(pi);
        List<String> best = new ArrayList<>();
        if (Colonists.has(g, p, "glitchFree")) return best; // 2C4: all your stacks are Glitch-free
        int most = -1;
        for (String k : List.of("rocket", "out1", "out2", FreighterStack.KEY, BernalStack.KALPANA, BernalStack.STANFORD)) { // the Freighter Stack is a stack like the others (1B)
            Stack s = p.stacks.get(k);
            if (s == null || s.glitch || !StateOps.humansAt(g, StateOps.stackNode(p, k)).isEmpty() || BernalStack.isAnchored(s)) continue; // an Anchored Bernal is Human: immune to glitches (2B3f)
            if (s.cards.size() > most) { most = s.cards.size(); best.clear(); }
            if (s.cards.size() == most) best.add(k);
        }
        return best;
    }

    /** The first player of a Glitch event tie picks which of their tied stacks gets the Glitch. */
    public static void resolveGlitch(GameState g, String key) {
        Pending pd = g.pending;
        check(pd != null && "glitchEvent".equals(pd.type), "No Glitch choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(pd.stacks != null && pd.stacks.contains(key), "Choose one of the tied stacks.");
        p.stacks.get(key).glitch = true;
        Dice.log(g, p.name + " places the Glitch on " + STACK_NAME.get(key) + " (K2b).", p.idx, null);
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) g.pending = null;
        else pd.stacks = glitchCandidates(g, pd.queue.get(0));
    }

    /**
     * K2c: the player's vulnerable cards in LEO (any stack there; not Crew or Black-Side)
     * with the highest Mass, as "stack:index". Several = a tie the player resolves.
     */
    public static List<String> padCandidates(GameState g, int pi) {
        Player p = g.players.get(pi);
        List<String> best = new ArrayList<>();
        int most = -1;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null || !map().leo.equals(StateOps.stackNode(p, k))) continue;
            for (int i = 0; i < s.cards.size(); i++) {
                CardInst c = s.cards.get(i);
                if (c.crew != null || "b".equals(c.side) || Promotion.isPromoted(c) || BernalStack.isBernalCard(c) || Contracts.isContractCard(c)) continue; // contracts are immune to pad explosions (4B2c) // Bernal cards are immune (2B2, Module 2); White-Side cards only (not Black, nor a promoted Purple-Side one, 1A5d)
                int m = Cards.massOf(c);
                if (m > most) { most = m; best.clear(); }
                if (m == most) best.add(k + ":" + i);
            }
        }
        return best;
    }

    static String padDecommission(GameState g, int pi, String ref) {
        Player p = g.players.get(pi);
        String key = ref.substring(0, ref.indexOf(':'));
        int idx = Integer.parseInt(ref.substring(ref.indexOf(':') + 1));
        String name = Cards.stats(p.stacks.get(key).cards.get(idx)).name;
        Actions.decommission(g, pi, key, idx, Actions.Decom.of(true, false, "pad explosion"));
        StateOps.cleanupStacks(g, p);
        return name;
    }

    /** The first player of a pad explosion tie picks which of their heaviest LEO cards is lost (K2c). */
    public static void resolvePadExplosion(GameState g, String ref) {
        Pending pd = g.pending;
        check(pd != null && "padExplosion".equals(pd.type), "No pad explosion choice pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(pd.cards != null && pd.cards.contains(ref), "Choose one of the tied cards.");
        if (g.assembly != null) { // Module 0: planned now, decommissioned after the insurance lobbying
            Politics.planPadLoss(g, p.idx, ref);
            Dice.log(g, p.name + " chooses to lose " + g.assembly.pad.get(g.assembly.pad.size() - 1).card + " to the pad explosion (K2c).", p.idx, null);
        } else {
            String name = padDecommission(g, p.idx, ref);
            Dice.log(g, p.name + " loses " + name + " to the pad explosion (K2c).", p.idx, null);
        }
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) {
            g.pending = null;
            if (g.assembly != null) Politics.padInsurance(g);
        } else pd.cards = padCandidates(g, pd.queue.get(0));
    }

    public static void resolveBudgetCut(GameState g, int handIdx) {
        Pending pd = g.pending;
        check(pd != null && "budgetCuts".equals(pd.type), "No budget cuts pending.");
        Player p = g.players.get(pd.queue.get(0));
        check(handIdx >= 0 && handIdx < p.hand.size(), "Choose a Hand card.");
        check(!Contracts.isContract(p.hand.get(handIdx)), "A contract is immune to budget cuts: choose a patent card.");
        String id = p.hand.remove(handIdx);
        StateOps.returnToDeck(g, id);
        Dice.log(g, p.name + " loses " + GameData.get().cards.def(id).front().name + " to budget cuts.", p.idx, null);
        pd.queue.remove(0);
        if (pd.queue.isEmpty()) g.pending = null;
    }

    static void solarFlare(GameState g, int eventRoll) {
        int sev = Dice.d6(g, "CME Roll (flare severity)", null);
        List<String> hits = new ArrayList<>();
        for (int pi = 0; pi < g.players.size(); pi++) {
            Player p = g.players.get(pi);
            if (Futures.has(g, p, "ignoreFlares")) continue; // Golden Apples Future: this player ignores solar flares
            int shield = Contracts.shieldedBy(g, p); // Shielded: -2 to the CME Roll of every Stack per copy (Radiation Shield Prototype: immune)
            for (String k : StateOps.STACKS) {
                Stack s = p.stacks.get(k);
                if (s == null) continue;
                String node = StateOps.stackNode(p, k);
                GameMap.Node N = map().node(node);
                // K2d shielding: Van Allen (LEO and the cycler Space), Bunker (Sites), magnetic field (planetary belts).
                if (node.equals(map().leo) || node.equals(rules().cycler) || N.t.equals("site") || map().isPlanetBelt(node)) continue;
                if (BernalStack.anchoredAt(p, node)) continue; // 2B3f: cards Colocated with an Anchored Bernal are immune to solar flares
                int eff = sev + rules().zone(N.z).flare() - shield;
                // An Ability works only while its card is Operational (J2e): a sail in the Neptune zone is not immune.
                Cards.Analysis an = Cards.analyze(s.cards, N.z);
                List<Integer> failed = new ArrayList<>();
                for (int i = s.cards.size() - 1; i >= 0; i--) {
                    CardStats st = Cards.stats(s.cards.get(i));
                    if (st.ab("flareImmune") && Cards.operational(an, i)) continue;
                    if (st.radOr0() < eff) {
                        // 1B6e: a Cargo card failing in a Freighter Stack glitches the stack (only its Freighter card is decommissioned).
                        if (k.equals(FreighterStack.KEY)) { failed.add(i); continue; }
                        hits.add(p.name + ": " + st.name);
                        Actions.decommission(g, pi, k, i, Actions.Decom.of(true, false, "solar flare"));
                    }
                }
                if (k.equals(FreighterStack.KEY)) FreighterStack.failRadCheck(g, p, failed, false, "solar flare", hits);
            }
            MobileFactory.flare(g, p, sev, hits); // 1B6e: the Mobile Factories in the open
            StateOps.cleanupStacks(g, p);
        }
        Dice.log(g, "Event: Solar Flare severity " + sev + (hits.isEmpty() ? " - no damage" : " - lost: " + String.join(", ", hits)) + ".", null, "event");
        g.lastEvent = new GameState.EventInfo(eventRoll, "Solar Flare", "CME severity " + sev + " (modified by zone). " + (hits.isEmpty() ? "No damage." : "Lost: " + String.join(", ", hits)));
    }

    public static void awardHeroism(GameState g, String chit, int pi) {
        check(g.config.heroism, "Heroism chits are used only with 3+ players.");
        check(g.year < g.config.cycles * 12, "Heroism chits can only be awarded before the last year of the game (L c).");
        check(g.heroism.containsKey(chit) && g.heroism.get(chit) == null, "That heroism chit was already awarded.");
        check(pi >= 0 && pi < g.players.size(), "No such player.");
        g.heroism.put(chit, pi);
        g.players.get(pi).heroism.add(chit);
        Rules.Heroism h = rules().heroism(chit);
        Dice.log(g, "By vote, " + g.players.get(pi).name + " is awarded the heroism chit \"" + h.name() + "\" (2 VP).", pi, "good");
    }

    /** M2 endgame scoring (also the live VP preview). */
    public static Score score(GameState g, int pi) {
        Player p = g.players.get(pi);
        Score b = new Score();
        int elevatorBonus = 0;
        java.util.Set<String> removed = Futures.removedSites(g); // New Venus / Footfall: the tokens there do not score
        for (String id : StateOps.siteIds(g)) {
            Site s = g.sites.get(id);
            if (s.claim == null || s.claim != pi || removed.contains(id)) continue;
            GameMap.Node N = map().node(id);
            b.claims++;
            if (s.factory) {
                b.factories++;
                int price = g.war != null && g.players.size() > 1 ? 2 : StateOps.stockPrice(g, N.spec); // a game that ends in War: 2 VP a Factory
                b.stock += price;
                if (Elevators.connected(g, id)) { b.stock += price; elevatorBonus += price; } // 1B9d: a Factory connected by a Space Elevator counts double
            }
            if (s.colony) { b.colonies++; b.colonyBonus += N.sub ? 2 : (N.astro ? 1 : 0); }
        }
        if (p.stacks.rocket != null && !removed.contains(p.stacks.rocket.node)) b.rocket = 1;
        for (Player.Glory gl : p.glories) b.glory += gl.vp;
        // A glory chit still carried by the Crew counts its low side (wherever the Crew rides, N3d).
        StateOps.CrewLoc loc = StateOps.crewLocation(g, p);
        if (loc != null && g.players.get(loc.pi()).stacks.get(loc.key()).cards.get(loc.idx()).glory != null) b.glory += 1;
        b.heroism = 2 * p.heroism.size();
        // 1E2: Mobile Factories (the big cube included) count as Factory cubes for the token VP; off a Claim they are no Factory (no stock VP, 1B6c).
        if (elevatorBonus > 0) b.elevator = elevatorBonus;
        int mobile = MobileFactory.tokenCubes(g, p);
        if (mobile > 0) b.mobile = mobile;
        b.tokens = b.claims + b.factories + b.colonies + b.rocket + mobile;
        int abilityVp = BernalAbilities.bonusVp(g, p); // 2B4: +2 VP per Dirtside, +1 per Colony dome
        if (abilityVp > 0) b.bernal = abilityVp;
        int hydration = 0;
        if (StateOps.hasModule(g, "m2")) { // 2D2: each Bernal Figure 1 token VP (M2a), each Colony dome on a Bernal 2 (M2b), the dirtside hydration (2B5)
            int bt = 0;
            for (String bk : BernalStack.KEYS) {
                Stack bs = p.stacks.get(bk);
                if (bs == null) continue;
                bt += 1;
                if (BernalStack.isAnchored(bs)) {
                    bt += 2;
                    if (BernalStack.isHomeOrbit(bs.node)) hydration += 6; // an Anchored Home Bernal: 6, never modified (2B5a)
                    else for (BernalStack.Dirtside d : BernalStack.dirtsidesOf(g, pi, bk)) hydration += map().node(d.site()).water * (Futures.has(g, p, "doubleHydration") ? 2 : 1); // foreign Factories count too (2Ba); the Submariner Future doubles it (not the Home Bernal's 6)
                }
            }
            if (bt > 0) { b.bernalTokens = bt; b.tokens += bt; }
            if (hydration > 0) b.hydration = hydration;
        }
        int politics = 0;
        if (g.assembly != null) { // Module 0: delegates are token VP (M2a), the politics VP follow the Active Law unless Anarchy (M2c, O7)
            int del = Politics.delegates(g, pi);
            b.delegates = del;
            b.tokens += del;
            politics = Politics.politicsVp(g, pi, b.factories + mobile, b.claims, b.colonies);
            b.politics = politics;
            b.politicsLaw = g.anarchy || g.war != null && g.players.size() > 1 ? null : g.assembly.law;
        }
        int futures = 0;
        if (Futures.enabled(g) && p.stars != null) { // M2b: the orange stars (1D2a); an Endgame star whose requirements no longer hold is returned (1D2b)
            b.stars = new ArrayList<>();
            for (Player.Star star : p.stars) {
                Score.StarScore ss = new Score.StarScore();
                ss.future = star.future;
                ss.card = star.card;
                ss.endgame = Boolean.TRUE.equals(star.endgame);
                ss.active = Futures.starActive(g, p, star);
                ss.vp = Futures.starVp(g, p, star);
                futures += ss.vp;
                b.stars.add(ss);
            }
        }
        if (Futures.enabled(g)) b.futures = futures;
        b.total = b.tokens + b.stock + b.colonyBonus + b.glory + b.heroism + abilityVp + hydration + politics + futures;
        Contracts.score(g, pi, b); // Module 4 (4E2): contract VP, the debt of an unfulfilled contract, the default chit
        int[] ex = Starship.score(g, pi); // Module 4 (4E4): Project Exodus
        if (ex != null) {
            b.exodusRank = ex[0];
            b.exodusMedals = ex[1];
            b.exodusAug = ex[2];
            b.exodus = ex[0] + ex[1] + ex[2];
            b.total += b.exodus;
        }
        return b;
    }

    static void finish(GameState g) {
        Starship.mutiny(g); // 4D3h: the starship that never exited
        List<Score> scores = new ArrayList<>();
        for (int i = 0; i < g.players.size(); i++) {
            Score s = score(g, i);
            s.player = i;
            s.aquas = g.players.get(i).aquas;
            scores.add(s);
        }
        List<Score> ranked = new ArrayList<>(scores);
        ranked.sort((a, b) -> b.total != a.total ? b.total - a.total : b.aquas - a.aquas);
        g.gameOver = new GameState.GameOver();
        g.gameOver.scores = scores;
        for (Score s : ranked) g.gameOver.ranking.add(s.player);
        g.gameOver.result = Starship.solitaireResult(g);
        GameEvents.emit(g, "GameOver", null).put("scores", scores).put("ranking", g.gameOver.ranking);
        Dice.log(g, "The last Seniority Disk is gone: the game ends. " + g.players.get(ranked.get(0).player).name + " wins with " + ranked.get(0).total + " VP!", null, "system");
    }
}
