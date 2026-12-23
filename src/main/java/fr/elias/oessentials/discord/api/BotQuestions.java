package fr.elias.oessentials.discord.api;

import dev.oreo.modulith.core.ModuleApi;

import java.util.concurrent.CompletableFuture;

/** Answers what OreoBot asks over its WebSocket or RabbitMQ. */
@ModuleApi("services")
@FunctionalInterface
public interface BotQuestions {
    /**
     * @param question words separated by spaces, for example {@code profile <uuid> self} or
     *                 {@code profile <uuid> self inventory} for the present state of one section
     * @return JSON, or {@code null} for an unknown question
     */
    CompletableFuture<String> answer(String question);
}
