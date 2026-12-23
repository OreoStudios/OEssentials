package fr.elias.oessentials.discord.internal.profile;

import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.discord.api.BotQuestions;
import fr.elias.oessentials.platform.scheduling.OreScheduler;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The questions of OreoBot, answered from the server thread like a console command. */
public final class ProfileAnswers implements BotQuestions {
    private final OEssentials plugin;
    private final PlayerProfiles profiles;

    public ProfileAnswers(OEssentials plugin, PlayerProfiles profiles) {
        this.plugin = plugin;
        this.profiles = profiles;
    }

    @Override
    public CompletableFuture<String> answer(String question) {
        String[] words = question.split(" ");
        if (words[0].equals("players")) return onServer(() -> CompletableFuture.completedFuture(profiles.onlinePlayers()));
        if (!words[0].equals("profile") || words.length < 2) return null;
        UUID player;
        try {
            player = UUID.fromString(words[1]);
        } catch (IllegalArgumentException noUuid) {
            return null;
        }
        boolean self = words.length > 2 && words[2].equals("self");
        String section = words.length > 3 ? words[3] : "";
        return onServer(() -> profiles.get(player, self, section));
    }

    private CompletableFuture<String> onServer(java.util.function.Supplier<CompletableFuture<String>> work) {
        var answer = new CompletableFuture<String>();
        OreScheduler.run(plugin, () -> {
            try {
                work.get().whenComplete((json, problem) -> {
                    if (problem == null) answer.complete(json);
                    else answer.completeExceptionally(problem);
                });
            } catch (RuntimeException problem) {
                answer.completeExceptionally(problem);
            }
        });
        return answer;
    }
}
