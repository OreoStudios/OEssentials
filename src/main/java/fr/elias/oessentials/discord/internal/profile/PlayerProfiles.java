package fr.elias.oessentials.discord.internal.profile;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.api.OEssentialsAPI;
import fr.elias.oessentials.platform.scheduling.OreScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Collects everything OEssentials knows about a player for OreoBot.
 *
 * <p>The answer to a console command must be there at once, but balances, homes or mail can sit in
 * a database. So the first request only starts the work and answers {@code WAIT}; the bot asks again
 * until the profile is ready. Nothing here makes the server wait for a database.</p>
 */
public final class PlayerProfiles {
    static final long KEEP_MILLIS = 15_000;
    private static final long SECTION_SECONDS = 8;

    /** One section alone is for watching it live. */
    private static final long KEEP_SECTION_MILLIS = 1_500;

    /** @param section "" for the whole profile */
    private record Key(UUID player, boolean self, String section) {
        long keep() { return section.isEmpty() ? KEEP_MILLIS : KEEP_SECTION_MILLIS; }
    }
    private record Entry(CompletableFuture<String> answer, long startedAt) {}

    private final OEssentials plugin;
    private final ProfileSections sections;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();

    public PlayerProfiles(OEssentials plugin, ProfileSections sections) {
        this.plugin = plugin;
        this.sections = sections;
    }

    /** The profile as JSON, or {@code null} while it is being collected. */
    public String poll(UUID uuid, boolean self, String section) {
        return get(uuid, self, section).getNow(null);
    }

    /** Call it on the server thread. A profile is kept for some seconds, for the pages of one message. */
    CompletableFuture<String> get(UUID uuid, boolean self, String section) {
        long now = System.currentTimeMillis();
        // While it is being collected it is kept: a console request asks until the answer is there.
        entries.entrySet().removeIf(entry -> entry.getValue().answer().isCompletedExceptionally()
                || now - entry.getValue().startedAt() > (entry.getValue().answer().isDone() ? entry.getKey().keep() : KEEP_MILLIS));
        return entries.computeIfAbsent(new Key(uuid, self, section), key -> new Entry(collect(uuid, self, section), now)).answer();
    }

    /** Who is on this server. Vanished players are left out. */
    public String onlinePlayers() {
        var api = OEssentialsAPI.get();
        var vanish = api == null ? null : api.vanish();
        var afk = api == null ? null : api.afk();
        var players = new JsonArray();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (vanish != null && vanish.isVanished(player.getUniqueId())) continue;
            var entry = new JsonObject();
            entry.addProperty("name", player.getName());
            entry.addProperty("afk", afk != null && afk.isAfk(player));
            players.add(entry);
        }
        var root = new JsonObject();
        root.addProperty("server", plugin.getServerConfig().serverName());
        root.addProperty("max", Bukkit.getMaxPlayers());
        root.add("players", players);
        return ProfileJson.ascii(root);
    }

    private CompletableFuture<String> collect(UUID uuid, boolean self, String section) {
        var api = OEssentialsAPI.get();
        if (api == null) return CompletableFuture.failedFuture(new IllegalStateException("OEssentials is starting"));
        Player player = Bukkit.getPlayer(uuid);
        Double vault = sections.vaultBalance(uuid, api);
        var live = new CompletableFuture<LivePlayer>();
        if (player == null) {
            live.complete(null);
        } else {
            Runnable read = () -> {
                try {
                    live.complete(LivePlayer.read(plugin, player, api));
                } catch (Throwable problem) {
                    live.completeExceptionally(problem);
                }
            };
            // On the death screen the player's own scheduler does not run.
            if (player.isDead()) read.run();
            else OreScheduler.runForEntity(plugin, player, read);
        }
        return live.completeOnTimeout(null, 3, TimeUnit.SECONDS).exceptionally(problem -> {
            plugin.getLogger().warning("[Discord] Could not read online player " + uuid + ": " + problem);
            return null;
        }).thenCompose(known -> {
            var parts = sections.all(new ProfileSections.Request(uuid, self, known, api, vault))
                    .entrySet().stream().filter(part -> section.isEmpty() || part.getKey().equals(section)).map(part -> section(part.getKey(), part.getValue())).toList();
            return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).thenApply(done -> {
                List<ProfileSection> found = parts.stream().map(CompletableFuture::join).filter(Objects::nonNull).toList();
                return ProfileJson.profile(uuid.toString(), sections.name(uuid), plugin.getServerConfig().serverName(),
                        known != null, found);
            });
        });
    }

    /** A module that fails or hangs costs only its own section. */
    private CompletableFuture<ProfileSection> section(String id, Supplier<ProfileSection> source) {
        return CompletableFuture.supplyAsync(source, work -> OreScheduler.runAsync(plugin, work))
                .orTimeout(SECTION_SECONDS, TimeUnit.SECONDS)
                .exceptionally(problem -> {
                    plugin.getLogger().warning("[Discord] Profile section " + id + " failed: " + problem);
                    return ProfileSection.of(id, ProfileText.readable(id), "⚠️")
                            .add(ProfileText.label("unavailable", "Unavailable"),
                                    ProfileText.label("unavailable-text", "This could not be read right now."))
                            .build();
                });
    }
}
