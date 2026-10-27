package com.hf4all.game.bot;

import com.hf4all.game.model.GameState;

/**
 * A multi-Turn plan with a price (layer 2) and a state machine of steps (layer 3). The bot picks the project with the
 * best utility every Turn (plus a continuation bonus for the one already running) and performs its next step; a step is
 * a few commands sent through the {@link Bot.Ctx}. A project reacts to divergence (a lost card, a refused command, a
 * taken orbit) inside its own state.
 */
interface Project {

    enum Step {
        /** Commands were sent; the Turn goes on. */
        ACTED,
        /** Nothing legal to do for this project now (another project or the safe Turn fills in). */
        NOTHING,
        /** A decision (an auction) is pending; the Turn resumes once it is resolved. */
        WAITING
    }

    String id();

    /** The utility of pursuing the project now; {@code Double.NEGATIVE_INFINITY} when it is done or impossible. */
    DecisionLog.Candidate evaluate(Bot.Ctx ctx);

    /** Perform the next step this Turn. */
    Step step(Bot.Ctx ctx);

    /** Is this card (seen in a research auction) something the project needs? */
    default boolean wantsCard(GameState g, String cardId, String deck) { return false; }

    /** The Ideology whose Law the project would like active (a contract deck to open), or null. */
    default String wantedIdeology(GameState g) { return null; }

    /** How much the project values keeping this Hand card (0 = spare). */
    default double cardValue(GameState g, String cardId) { return 0; }
}
