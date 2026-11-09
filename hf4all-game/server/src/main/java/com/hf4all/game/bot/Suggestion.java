package com.hf4all.game.bot;

import java.util.Map;

/**
 * What a bot would do in a seat's place, with its score and the contributions of the weights to that score: the hook of the
 * imitation fitting ({@link BotPlayer#suggest}). The server stores a bot's suggestions beside every human command in the
 * game's trace, so the weights can later be fitted to the human's decisions.
 */
public record Suggestion(String label, Cmd cmd, double score, Map<String, Double> contributions) {}
