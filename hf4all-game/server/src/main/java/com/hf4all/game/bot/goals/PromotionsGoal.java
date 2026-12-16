package com.hf4all.game.bot.goals;

import com.hf4all.game.bot.Boost;
import com.hf4all.game.bot.BotParams;
import com.hf4all.game.bot.Currency;
import com.hf4all.game.bot.Goal;
import com.hf4all.game.bot.GoalContext;
import com.hf4all.game.bot.goals.leaf.BoostLeaf;
import com.hf4all.game.bot.goals.leaf.EtProduceLeaf;
import com.hf4all.game.bot.goals.leaf.PromoteLeaf;
import com.hf4all.game.data.CardDb;
import com.hf4all.game.data.GameData;
import com.hf4all.game.engine.BernalStack;
import com.hf4all.game.engine.Cards;
import com.hf4all.game.engine.Contracts;
import com.hf4all.game.engine.Isotope;
import com.hf4all.game.engine.Operations;
import com.hf4all.game.engine.Promotion;
import com.hf4all.game.engine.StateOps;
import com.hf4all.game.model.CardInst;
import com.hf4all.game.model.GameState;
import com.hf4all.game.model.Player;
import com.hf4all.game.model.Site;
import com.hf4all.game.model.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Promotions (BOT-KONCEPCJA-3, section 8.6, layer 1; Module 1 1A5, Module 2 2A3): the cards of ours on the map that have a dome to
 * promote with ({@link Promotion#domeOf}: a Black-Side Module 1 card, a Colonist).
 * <pre>
 *   importance = promotions.priority per such card, gwRocket.priority per GW card (change 163)
 *   distance   = vp(promotions.value) per such card not promoted yet       (the one stage: promoted)
 * </pre>
 * Boosts: the promotion where the engine offers it ({@code promote[card=uid, at]} HIGH), else the Rocket's flight with the card to a
 * Colony of the dome's type that stands on the map ({@code transport[cargo=promote, stack=rocket, to=SITE]}), else a Factory of the
 * card's dome type ({@code factory-network[type=X]} MID).
 * <p>Change 112 (the user's rule of 2026-11-08: the GW is upgraded to a TW thruster - the goal promotes a Factory on the right Site, a Colony
 * there, the GW brought there and its supports): a GW card counts from the Hand too, once a Factory of ours makes it; its distance is
 * {@code vp(promotions.twValue)} (other cards {@code vp(value)}) times the share of the steps left - our Factory on a Site of the dome
 * ({@code factory}), a Colony on it ({@code colony}), the card there ({@code there}), each {@link #STEP_SHARE}, and the promotion. The asks
 * follow the steps: the Factory ({@code factory-network[type]}), the Colony on our bare Factory of the dome ({@code colony[site]}) and the
 * Rocket's flight there with the Crew to found it, the card's flight there, and the supports of its Purple-Side
 * ({@code support-chain[card, side=p]}).
 */
public final class PromotionsGoal implements Goal {

    public static final String ID = "promotions";

    private final BotParams params;
    private final Currency cur;

    public PromotionsGoal(BotParams params) {
        this.params = params;
        this.cur = new Currency(params);
    }

    @Override public String id() { return ID; }
    @Override public int layer() { return STRATEGIC; }
    @Override public Set<String> boostsTo() { return Set.of(PromoteLeaf.NAME, FactoryNetworkGoal.ID, TransportGoal.NAME, SupportChainGoal.NAME, com.hf4all.game.bot.goals.leaf.ColonyLeaf.NAME, BoostLeaf.NAME, EtProduceLeaf.NAME, com.hf4all.game.bot.goals.leaf.TransferLeaf.NAME); }

    /** Our cards on the map with a dome to promote with. */
    static List<CardInst> promotable(GameState g, int me) {
        Player p = g.players.get(me);
        List<CardInst> out = new ArrayList<>();
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && Promotion.domeOf(c) != null) out.add(c);
        }
        String gw = GwRocketGoal.gwInHand(g, me); // change 112: the GW to make counts from the Hand (its Black-Side, uid null)
        if (gw != null && GwRocketGoal.gwStack(g, me) == null && !GwRocketGoal.makers(g, me, gw).isEmpty()) {
            CardInst c = new CardInst();
            c.id = gw;
            c.side = "b";
            out.add(c);
        }
        return out;
    }

    /** Each step before the promotion: our Factory on a Site of the dome, a Colony on it, the card there (change 112). */
    static final double STEP_SHARE = 0.25;

    /** Our Factories on a Site where a card with this dome promotes once a Colony stands there (1A5a). */
    static List<String> domeFactories(GameState g, int me, CardDb.Dome dome) {
        List<String> out = new ArrayList<>();
        if (dome == null) return out;
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site s = g.sites.get(id);
            if (s != null && s.factory && s.claim != null && s.claim == me && Promotion.colonyKind(dome, com.hf4all.game.data.GameData.get().map.node(id)) != null) out.add(id);
        }
        return out;
    }

    /** Our Colony where a card with this dome promotes, or null. */
    static String ownPlace(GameState g, int me, CardDb.Dome dome) {
        for (String id : domeFactories(g, me, dome)) if (g.sites.get(id).colony) return id;
        return null;
    }

    /** The node of the card's stack, or null (a Hand card). */
    private static String nodeOf(Player p, CardInst card) {
        if (card.uid == null) return null;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (card.uid.equals(c.uid)) return s.node;
        }
        return null;
    }

    /** The share of the card's promotion still open: 1 less {@link #STEP_SHARE} per step done (change 112). */
    static double shareLeft(GameState g, int me, CardInst card) { return shareLeft(g, me, card, false); }

    /**
     * {@code barAware} (GT-01, {@code projects.gw.twContract}): while Module 4 bars the promotion of a GW (4C7e: no gold-side or Exodus
     * contract of ours yet) the card standing at the place is no step done - the Rocket is not held there (m2-s73784 P1: Y57-Y84 at Hektor).
     */
    static double shareLeft(GameState g, int me, CardInst card, boolean barAware) {
        CardDb.Dome dome = Promotion.domeOf(card);
        double left = 1;
        if (dome == null) return left;
        boolean factory = !domeFactories(g, me, dome).isEmpty();
        String place = ownPlace(g, me, dome);
        if (place == null) place = promotionPlace(g, me, dome);
        if (factory || place != null) left -= STEP_SHARE;
        if (place != null) left -= STEP_SHARE;
        String at = nodeOf(g.players.get(me), card);
        // Change 162 (gw-tw-03): the card on our bare Factory of the dome with the Crew there to found the Colony is there too - the flight that brings
        // them is the step, the Colony a free action on arrival. Seed 131 (loop g10) P1: the Levitated Dipole in the Rocket from Y58, our bare S Factory
        // on Karin B 1 Turn away; the flight there gained the goal nothing until a Colony stood, scored +0.003 against the Crew's way home, and the
        // Colony and the TW came in Y74 with the endgame's Colonies.
        boolean founder = at != null && place == null && domeFactories(g, me, dome).contains(at) && crewAt(g, me, at);
        boolean barred = barAware && com.hf4all.game.engine.Isotope.isGw(card) && GwProject.twBar(g, me, card, place != null ? place : at) != null;
        if (at != null && (at.equals(place) || founder) && !barred) left -= STEP_SHARE;
        else if (card.uid != null && !com.hf4all.game.engine.Isotope.isGw(card) && place != null && inRocket(g.players.get(me), card.uid)) left -= 0.10;
        return left;
    }

    /** Our Crew stands on {@code node} (in a stack there), free to found a Colony (no glory chit aboard, WNIOSKI 6). */
    private static boolean crewAt(GameState g, int me, String node) {
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        CardInst crew = RocketKit.crewCard(g.players.get(me));
        return loc != null && node.equals(loc.node()) && crew != null && crew.glory == null;
    }

    private double valueOf(CardInst card) {
        return com.hf4all.game.engine.Isotope.isGw(card) ? params.promotions.twValue : params.promotions.value;
    }

    /**
     * Change 257 (gw-tw-09, B025; the user's rule of 2026-11-11: a working TW weighs very much, at least 10 VP): {@code promotions.twValue} is
     * the value of the TW at work, half its promotion ({@link #shareLeft}), half its Purple-Side supports ({@link #supportShare}) - one owner for
     * both (GwRocketGoal's "operational" stage stops at the promotion). Seed 3327 (loop g37) P1 Y60-Y73: the TW's pulsed generator, boosted from
     * the Hand into the Rocket at the Bank (change 228), scored -0.014 on its Aquas with the TW at 4 VP and no share for its supports.
     */
    static final double TW_SUPPORT_SHARE = 0.5;

    /** The share of the TW's Purple-Side supports still missing where {@code card} stands: what it lacks there over what it lacks alone (0 at work). */
    public static double supportShare(GameState g, int me, CardInst card) {
        Player p = g.players.get(me);
        String key = null;
        if (card.uid != null) for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st != null) for (CardInst c : st.cards) if (card.uid.equals(c.uid)) key = k;
        }
        CardInst tw = CardInst.patent(card.id, "p", card.uid != null ? card.uid : 728504);
        if (key == null) return 1;
        Stack st = p.stacks.get(key);
        String zone = com.hf4all.game.data.GameData.get().map.zoneOf(st.node);
        List<CardInst> asTw = new ArrayList<>();
        for (CardInst c : st.cards) asTw.add(card.uid.equals(c.uid) ? tw : c);
        int now = GwRocketGoal.lack(asTw, zone), alone = GwRocketGoal.lack(List.of(tw), zone);
        if (now == 0) return 0;
        if (now == Integer.MAX_VALUE || alone <= 0 || alone == Integer.MAX_VALUE) return 1;
        return Math.min(1, (double) now / alone);
    }

    /** Our promoted TW cards not at work yet (change 257): their supports are still this goal's. */
    static List<CardInst> idleTws(GameState g, int me) {
        Player p = g.players.get(me);
        List<CardInst> out = new ArrayList<>();
        for (String k : StateOps.STACKS) {
            Stack st = p.stacks.get(k);
            if (st != null) for (CardInst c : st.cards) if (c.uid != null && "p".equals(c.side) && com.hf4all.game.engine.Isotope.isGw(c) && supportShare(g, me, c) > 0) out.add(c);
        }
        return out;
    }

    @Override public boolean active(GameState g, int me) { return (StateOps.hasModule(g, "m1") || StateOps.hasModule(g, "m2")) && (!promotable(g, me).isEmpty() || !idleTws(g, me).isEmpty()); }

    /**
     * {@code promotions.priority} per promotable card; a GW card (its TW promotion, the last stage of the GW path) at {@code gwRocket.priority}
     * (change 163, gw-tw-03): the user's target is a TW flying two cycles before the end, promoted "at the same time" as the network expands. At
     * promotions.priority the TW's Colony trip (seed 131 loop g10 P1: 0.017 of the importances against the network's 0.053) lost every Turn
     * from Y58 to the third Factory and the endgame; the TW came in Y74 and never flew.
     */
    @Override public double importance(GameState g, int me) {
        double imp = 0;
        for (CardInst c : promotable(g, me)) imp += com.hf4all.game.engine.Isotope.isGw(c) ? params.gwRocket.priority : params.promotions.priority;
        imp += idleTws(g, me).size() * params.gwRocket.priority; // change 257
        return imp;
    }

    @Override public double distance(GameState g, int me) {
        double d = 0;
        for (CardInst c : promotable(g, me)) {
            boolean gw = com.hf4all.game.engine.Isotope.isGw(c); // change 257: a GW's TW counts its supports too
            d += cur.vp(valueOf(c) * (gw ? (1 - TW_SUPPORT_SHARE) * shareLeft(g, me, c, params.projects.gw.twContract) + TW_SUPPORT_SHARE * supportShare(g, me, c) : shareLeft(g, me, c)));
        }
        for (CardInst c : idleTws(g, me)) d += cur.vp(params.promotions.twValue * TW_SUPPORT_SHARE * supportShare(g, me, c));
        return d;
    }

    @Override public String status(GameState g, int me) { return promotable(g, me).size() + " card(s) to promote"; }

    /** Protects Hand supports needed by any GW's Purple-Side TW from being sold as spare cards. */
    @Override public double cardValue(GameState g, int me, String cardId) {
        if (Contracts.isContract(cardId) || !StateOps.hasModule(g, "m1") || !SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(cardId))) return 0;
        return twSupportHelps(g, me, cardId) ? cur.vp(params.promotions.twValue * TW_SUPPORT_SHARE) : 0;
    }

    @Override public Set<String> reservedCards(GameState g, int me) {
        if (!StateOps.hasModule(g, "m1")) return Set.of();
        Player p = g.players.get(me);
        Set<String> out = new java.util.HashSet<>();
        for (String id : p.hand) {
            if (!Contracts.isContract(id) && SupportChainGoal.SUPPORTS.contains(GameData.get().cards.deckOf(id)) && twSupportHelps(g, me, id)) out.add(id);
        }
        return out;
    }

    private static boolean twSupportHelps(GameState g, int me, String cardId) {
        Player p = g.players.get(me);
        CardInst gw = null;
        Stack host = null;
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s == null) continue;
            for (CardInst c : s.cards) {
                if (Isotope.isGw(c) && ("b".equals(c.side) || "p".equals(c.side))) { gw = c; host = s; break; }
            }
            if (gw != null) break;
        }
        if (gw == null || host == null) return false;
        String zone = GameData.get().map.zoneOf(host.node);
        CardInst tw = CardInst.patent(gw.id, "p", gw.uid != null ? gw.uid : 728508);
        List<CardInst> asTw = new ArrayList<>();
        for (CardInst c : host.cards) asTw.add(c == gw ? tw : c);
        int now = GwRocketGoal.lack(asTw, zone);
        if (now == 0 || now == Integer.MAX_VALUE) return false;
        List<CardInst> wPlus = new ArrayList<>(asTw);
        wPlus.add(CardInst.patent(cardId, "w", 728509));
        if (GwRocketGoal.lack(wPlus, zone) < now) return true;
        if (GameData.get().cards.def(cardId).b != null) {
            List<CardInst> bPlus = new ArrayList<>(asTw);
            bPlus.add(CardInst.patent(cardId, "b", 728510));
            if (GwRocketGoal.lack(bPlus, zone) < now) return true;
        }
        return false;
    }

    @Override public List<Boost> boosts(GameState g, int me, GoalContext c) {
        List<Boost> out = new ArrayList<>();
        if (g.current != me || g.move != null || g.pending != null) return out;
        Player p = g.players.get(me);
        List<Integer> offered = new ArrayList<>();
        for (Promotion.Opt o : Promotion.options(g)) {
            if (o.owner != null || o.block != null) continue;
            CardInst card = p.stacks.get(o.key).cards.get(o.idx);
            if (card.uid == null) continue;
            if (Isotope.isGw(card) && "b".equals(card.side) && params.promotions.twValue >= 12.0
                    && g.config.cycles * 12 - g.year > 1 && supportShare(g, me, card) > 0) continue;
            offered.add(card.uid);
            out.add(Asks.to(this, params, PromoteLeaf.NAME, Map.of("card", String.valueOf(card.uid), "at", o.node), "promote " + o.why));
        }
        for (CardInst card : promotable(g, me)) {
            if (offered.contains(card.uid)) continue;
            CardDb.Dome dome = Promotion.domeOf(card);
            if (com.hf4all.game.engine.Isotope.isGw(card)) { // change 112: the TW thruster's way
                out.addAll(twAsks(g, me, card, dome));
                continue;
            }
            // Colonist / Freighter promotion: board Rocket when at same Space as a matching Colony, fly there, found Colony at bare Factory, or build Factory.
            String place = promotionPlace(g, me, dome);
            if (inRocket(p, card.uid)) {
                if (place != null) {
                    out.add(Asks.transport(this, params, TransportGoal.args("promote", "rocket", place, null), null,
                            "fly the Rocket with " + com.hf4all.game.engine.Cards.stats(card).name + " to " + com.hf4all.game.data.GameData.get().map.name(place) + " to promote it"));
                } else {
                    List<String> bare = domeFactories(g, me, dome);
                    if (!bare.isEmpty()) {
                        String site = bare.get(0);
                        out.add(Asks.colony(this, params, site, "a Colony at " + com.hf4all.game.data.GameData.get().map.name(site) + " to promote " + com.hf4all.game.engine.Cards.stats(card).name));
                        StateOps.CrewLoc loc = RocketKit.crew(g, me);
                        if (loc != null && !site.equals(loc.node()) && !StateOps.hasMoved(g, "rocket") && com.hf4all.game.bot.goals.leaf.ColonyLeaf.crewMayFound(g, me))
                            out.add(Asks.transport(this, params, TransportGoal.args("crew", "rocket", site, null), null,
                                    "fly the Crew to " + com.hf4all.game.data.GameData.get().map.name(site) + " to promote " + com.hf4all.game.engine.Cards.stats(card).name));
                    } else if (dome != null && dome.spec != null) {
                        out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", dome.spec), "a Factory of the type to promote at"));
                    }
                }
            } else {
                String srcKey = stackKeyOf(p, card.uid);
                if (place != null && p.stacks.rocket != null && srcKey != null
                        && p.stacks.get(srcKey).node != null && p.stacks.get(srcKey).node.equals(p.stacks.rocket.node)) {
                    out.add(Asks.transfer(this, params, srcKey, "rocket", List.of(card.uid),
                            "board " + com.hf4all.game.engine.Cards.stats(card).name + " into the Rocket to promote it"));
                } else if (place == null && dome != null && dome.spec != null) {
                    out.add(Asks.to(this, params, FactoryNetworkGoal.ID, Map.of("type", dome.spec), "a Factory of the type to promote at"));
                }
            }
        }
        for (CardInst tw : idleTws(g, me)) {
            out.addAll(twAsks(g, me, tw, null));
        }
        return out;
    }

    private static String stackKeyOf(Player p, int uid) {
        for (String k : StateOps.STACKS) {
            Stack s = p.stacks.get(k);
            if (s != null) for (CardInst c : s.cards) if (c.uid != null && c.uid == uid) return k;
        }
        return null;
    }

    /**
     * The asks of a GW's promotion to its TW Purple-Side (change 112): the supports of the Purple-Side; with our Colony of the dome the Rocket's flight
     * there with the card; with our bare Factory of the dome the Colony on it and the Crew's flight there (in the Rocket, with the card); else the
     * Factory of the dome's type.
     */
    private List<Boost> twAsks(GameState g, int me, CardInst card, CardDb.Dome dome) {
        List<Boost> out = new ArrayList<>();
        Player p = g.players.get(me);
        String name = com.hf4all.game.engine.Cards.sideStats(card.id, "p").name;
        out.add(Asks.to(this, params, SupportChainGoal.NAME, Map.of("card", card.id, "side", "p"), "the supports of " + name));
        String place = ownPlace(g, me, dome);
        if (place == null) place = promotionPlace(g, me, dome);
        boolean inRocket = card.uid != null && inRocket(p, card.uid);
        if (inRocket) {
            List<String> bare0 = place == null ? domeFactories(g, me, dome) : List.of();
            String to = place != null ? place : bare0.isEmpty() ? null : bare0.get(0);
            String zone = GameData.get().map.zoneOf(to != null ? to : p.stacks.rocket.node);
            boolean gotSupportHere = false;
            if (supportShare(g, me, card) > 0) {
                Stack r = p.stacks.rocket;
                String rNode = r.node;
                String rZone = GameData.get().map.zoneOf(rNode);
                CardInst tw = CardInst.patent(card.id, "p", card.uid);
                List<CardInst> asTw = new ArrayList<>();
                for (CardInst c : r.cards) asTw.add(card.uid.equals(c.uid) ? tw : c);
                int nowLack = GwRocketGoal.lack(asTw, rZone);
                CardDb db = GameData.get().cards;
                for (String k : StateOps.STACKS) {
                    if ("rocket".equals(k)) continue;
                    Stack o = p.stacks.get(k);
                    if (o == null || !rNode.equals(o.node)) continue;
                    Set<Integer> kept = GwRocketGoal.bernalChain(o);
                    for (CardInst c : o.cards) {
                        if (c.crew != null || c.uid == null || kept.contains(c.uid) || !SupportChainGoal.SUPPORTS.contains(db.deckOf(c.id))) continue;
                        List<CardInst> plus = new ArrayList<>(asTw);
                        plus.add(c);
                        if (GwRocketGoal.lack(plus, rZone) < nowLack) {
                            out.add(Asks.transfer(this, params, k, "rocket", List.of(c.uid), "transfer " + Cards.stats(c).name + " into the Rocket for the TW " + name));
                            gotSupportHere = true;
                        }
                    }
                }
                Site rSite = g.sites.get(rNode);
                if (rSite != null && rSite.factory && rSite.claim != null && rSite.claim == me) {
                    for (String id : p.hand) {
                        if (Contracts.isContract(id) || !SupportChainGoal.SUPPORTS.contains(db.deckOf(id)) || !Operations.etMatches(g, p, rNode, id)) continue;
                        List<CardInst> plus = new ArrayList<>(asTw);
                        plus.add(CardInst.patent(id, "b", 728505));
                        if (GwRocketGoal.lack(plus, rZone) < nowLack) {
                            out.add(Asks.to(this, params, EtProduceLeaf.NAME, Map.of("site", rNode, "card", id, "into", "rocket"),
                                    "ET-produce " + Cards.sideStats(id, "b").name + " into the Rocket for the TW " + name));
                            gotSupportHere = true;
                        }
                    }
                }
                if (!gotSupportHere && !StateOps.atBank(p, rNode) && !StateOps.hasMoved(g, "rocket")) {
                    String bank = StateOps.bankNode(p);
                    String bankZone = GameData.get().map.zoneOf(bank);
                    int bankLack = GwRocketGoal.lack(asTw, bankZone);
                    boolean bankHelps = false;
                    for (String id : p.hand) {
                        if (Contracts.isContract(id) || !SupportChainGoal.SUPPORTS.contains(db.deckOf(id))) continue;
                        List<CardInst> plus = new ArrayList<>(asTw);
                        plus.add(CardInst.patent(id, "w", 728506));
                        if (GwRocketGoal.lack(plus, bankZone) < bankLack) { bankHelps = true; break; }
                    }
                    if (!bankHelps) {
                        for (String k : StateOps.STACKS) {
                            Stack o = p.stacks.get(k);
                            if (o == null || "rocket".equals(k) || !bank.equals(StateOps.stackNode(p, k))) continue;
                            Set<Integer> kept = GwRocketGoal.bernalChain(o);
                            for (CardInst c : o.cards) {
                                if (c.crew != null || c.uid == null || kept.contains(c.uid) || !SupportChainGoal.SUPPORTS.contains(db.deckOf(c.id))) continue;
                                List<CardInst> plus = new ArrayList<>(asTw);
                                plus.add(c);
                                if (GwRocketGoal.lack(plus, bankZone) < bankLack) { bankHelps = true; break; }
                            }
                            if (bankHelps) break;
                        }
                    }
                    if (bankHelps) {
                        out.add(Asks.transport(this, params, TransportGoal.args("tw-support", "rocket", bank, null), null,
                                "fly the Rocket to the Bank for the TW's supports"));
                        return out;
                    }
                }
            }
            for (String id : GwRocketGoal.twAlong(g, me, card, zone)) {
                out.add(Asks.to(this, params, BoostLeaf.NAME, BoostLeaf.args(List.of(id),
                        BernalStack.hasHome(p) ? "home" : "leo", "rocket"),
                        "boost " + GameData.get().cards.def(id).front().name + " into the rocket for the TW " + name));
                gotSupportHere = true;
            }
            if (gotSupportHere && supportShare(g, me, card) > 0 && StateOps.atBank(p, p.stacks.rocket.node)) return out;
        }
        if (dome == null) return out;
        if (place != null) {
            // GT-01: no flight to the promotion place while Module 4 bars the promotion (4C7e) - the Rocket has the contract to fly first
            if (params.projects.gw.twContract && GwProject.twBar(g, me, card, place) != null) return out;
            if (inRocket && !place.equals(p.stacks.rocket.node))
                out.add(Asks.transport(this, params, TransportGoal.args("promote", "rocket", place, null), null, "fly the Rocket with the GW to " + com.hf4all.game.data.GameData.get().map.name(place) + " to promote it to " + name));
            return out;
        }
        List<String> bare = domeFactories(g, me, dome);
        if (bare.isEmpty()) {
            // Change 160: the TW's type is the GW path's wish (gw=yes, it wins over the rocket's own) once the GW is Operational - before that the
            // network chasing the dome's type (D: comets, Trojans, the outer moons) left the Rocket on kit trips while the GW waited for its supports.
            if (dome != null && dome.spec != null)
                out.add(Asks.to(this, params, FactoryNetworkGoal.ID, GwRocketGoal.operational(g, me) ? Map.of("type", dome.spec, FactoryNetworkGoal.GW_ASK, "yes") : Map.of("type", dome.spec),
                        "a Factory of type " + dome.spec + " to promote the GW to " + name));
            return out;
        }
        String site = bare.get(0);
        out.add(Asks.colony(this, params, site, "a Colony at " + com.hf4all.game.data.GameData.get().map.name(site) + " to promote the GW to " + name));
        StateOps.CrewLoc loc = RocketKit.crew(g, me);
        if (loc != null && !site.equals(loc.node()) && !StateOps.hasMoved(g, "rocket") && com.hf4all.game.bot.goals.leaf.ColonyLeaf.crewMayFound(g, me)) // change 194: not before the parade
            out.add(Asks.transport(this, params, TransportGoal.args("crew", "rocket", site, null), null, "fly the Crew to " + com.hf4all.game.data.GameData.get().map.name(site) + " for the Colony that promotes the GW"));
        return out;
    }

    /** Is the card with this uid in the Rocket? */
    private static boolean inRocket(Player p, int uid) {
        Stack r = p.stacks.rocket;
        if (r == null) return false;
        for (CardInst c : r.cards) if (c.uid != null && c.uid == uid) return true;
        return false;
    }

    /**
     * A Site with a Colony of ours where a card with this dome promotes (1A5a); null when none stands. Change 160: a rival's Colony no longer
     * counts - the promotion there needs the owner's permission (N6), which {@link PromoteLeaf} never asks (it takes our own places only).
     * Seed 131 (loop g01) P1: the Operational Amat-catalyzed Fission-fusion (dome D) flew to P0's Colony on Comet Wilson-Harrington in Y78 and
     * stood there to the end unpromoted; with that "place" found the goal never asked for a D Factory of our own.
     */
    static String promotionPlace(GameState g, int me, CardDb.Dome dome) {
        if (dome == null) return null;
        for (String id : StateOps.siteIds(g)) {
            com.hf4all.game.model.Site s = g.sites.get(id);
            if (s != null && s.colony && s.claim != null && s.claim == me && Promotion.colonyKind(dome, com.hf4all.game.data.GameData.get().map.node(id)) != null) return id;
        }
        Player p = g.players.get(me);
        for (String k : com.hf4all.game.engine.BernalStack.KEYS) {
            Stack s = p.stacks.get(k);
            if (com.hf4all.game.engine.BernalStack.isAnchored(s)) {
                for (CardInst c : s.cards) {
                    if (com.hf4all.game.engine.BernalStack.isBernalCard(c) && "p".equals(c.side)) return s.node;
                }
            }
        }
        return null;
    }
}
