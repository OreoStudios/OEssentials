package fr.elias.oessentials.discord.api;

import dev.oreo.modulith.core.ModuleApi;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The links between Minecraft and Discord accounts that OreoBot keeps. Both answers fail when the bot cannot be asked. */
@ModuleApi("services")
public interface AccountLinks {
    /** The Discord id of the player, or {@code null} without a link. */
    CompletableFuture<String> linkedTo(UUID player);

    /** Links the player with a code of {@code /mc link}. The Discord id, or {@code null} when the code is not valid. */
    CompletableFuture<String> confirm(UUID player, String name, String code);
}
