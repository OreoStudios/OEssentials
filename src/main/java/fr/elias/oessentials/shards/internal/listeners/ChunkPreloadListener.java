package fr.elias.oessentials.shards.internal.listeners;

import fr.elias.oessentials.platform.scheduling.OreScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPubSub;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ChunkPreloadListener implements Listener {

    private final Plugin plugin;
    private final String redisHost;
    private final int redisPort;
    private final String redisPassword;

    // Store pending teleports: UUID -> Location
    private final Map<UUID, PendingTeleport> pendingTeleports = new ConcurrentHashMap<>();
    // S5: flag to break the retry loop on intentional shutdown
    private volatile boolean running = true;
    private Thread subscriberThread;

    public ChunkPreloadListener(Plugin plugin, String redisHost, int redisPort, String redisPassword) {
        this.plugin = plugin;
        this.redisHost = redisHost;
        this.redisPort = redisPort;
        this.redisPassword = redisPassword;

        startRedisListener();
    }

    /** S5: Retry loop — reconnects automatically if the Redis pub/sub thread dies. */
    private void startRedisListener() {
        subscriberThread = new Thread(() -> {
            while (running) {
                try (Jedis sub = new Jedis(redisHost, redisPort)) {
                    if (redisPassword != null && !redisPassword.isEmpty()) {
                        sub.auth(redisPassword);
                    }
                    plugin.getLogger().info("[ShardPreload] Listening for chunk preload requests...");
                    sub.subscribe(new JedisPubSub() {
                        @Override
                        public void onMessage(String channel, String message) {
                            handlePreloadRequest(message);
                        }
                    }, "shard_preload_chunks");
                } catch (Exception e) {
                    if (!running) break;
                    plugin.getLogger().warning("[ChunkPreload] Redis subscriber died, reconnecting in 3s: " + e.getMessage());
                    try { Thread.sleep(3000); } catch (InterruptedException ie) { break; }
                }
            }
        }, "ShardPreload-Redis");
        subscriberThread.setDaemon(true);
        subscriberThread.start();
    }

    /** Call this on plugin disable to stop the retry loop. */
    public void shutdown() {
        running = false;
        if (subscriberThread != null) subscriberThread.interrupt();
    }

    private void handlePreloadRequest(String message) {
        // Message format: "UUID|targetShard|x|z"
        String[] parts = message.split("\\|");
        if (parts.length != 4) return;

        try {
            UUID playerId = UUID.fromString(parts[0]);
            String targetShard = parts[1];
            double x = Double.parseDouble(parts[2]);
            double z = Double.parseDouble(parts[3]);

            // Check if this is OUR shard
            String currentShard = System.getProperty("shardId", "shard-0-0");
            if (!currentShard.equals(targetShard)) {
                return; // Not for us
            }

            plugin.getLogger().info(String.format("[ShardPreload] Pre-loading chunks for %s at (%.2f, %.2f)",
                    playerId, x, z));

            // Store the pending teleport
            pendingTeleports.put(playerId, new PendingTeleport(x, 100, z)); // Y=100 temp, will be adjusted

            // Pre-load chunks on main thread
            OreScheduler.run(plugin, () -> {
                // S6: Don't hardcode "world" — use the server's primary world.
                String worldName = plugin.getServer().getWorlds().isEmpty()
                        ? "world" : plugin.getServer().getWorlds().get(0).getName();
                World world = Bukkit.getWorld(worldName);
                if (world != null) {
                    // Load chunk (async: on Folia this thread does not own it)
                    world.getChunkAtAsync((int) x >> 4, (int) z >> 4).thenAccept(chunk ->
                            plugin.getLogger().info(String.format("[ShardPreload] ✓ Chunks loaded for %s", playerId)));
                }
            });

        } catch (Exception e) {
            plugin.getLogger().severe("[ShardPreload] Error handling preload: " + e.getMessage());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PendingTeleport teleport = pendingTeleports.remove(player.getUniqueId());

        if (teleport != null) {
            // This player just transferred! Teleport them to the correct position
            OreScheduler.runLaterForEntity(plugin, player, () -> {
                World world = player.getWorld();
                if (!OreScheduler.isFolia()) {
                    player.teleport(surfaceAt(world, teleport));
                    logTeleported(player);
                    return;
                }

                // Only the destination region may read its blocks.
                Location column = new Location(world, teleport.x, 0, teleport.z);
                world.getChunkAtAsync(column).thenRun(() -> OreScheduler.runAtLocation(plugin, column, () ->
                        player.teleportAsync(surfaceAt(world, teleport)).thenAccept(ok -> {
                            if (ok) logTeleported(player);
                        })));
            }, 5L); // Wait 5 ticks for player to fully load
        }
    }

    /** On top of the highest block of the column. */
    private static Location surfaceAt(World world, PendingTeleport teleport) {
        double y = world.getHighestBlockYAt((int) teleport.x, (int) teleport.z) + 1;
        return new Location(world, teleport.x, y, teleport.z);
    }

    private void logTeleported(Player player) {
        plugin.getLogger().info(String.format("[ShardPreload] ✓ Teleported %s to correct position after transfer",
                player.getName()));
    }

    private static class PendingTeleport {
        final double x, y, z;

        PendingTeleport(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}