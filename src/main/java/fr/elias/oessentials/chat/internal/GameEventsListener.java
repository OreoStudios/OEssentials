package fr.elias.oessentials.chat.internal;

import fr.elias.oessentials.api.OEssentialsAPI;
import fr.elias.oessentials.platform.scheduling.OreScheduler;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Tells OreoBot who joins, leaves, dies or completes an advancement. Never about vanished players. */
public final class GameEventsListener implements Listener {
    /** Vanish is restored while a player joins; wait until it is known. */
    private static final long JOIN_DELAY_TICKS = 20;

    private final Plugin plugin;
    private final ChatSyncManager sync;
    private final Set<UUID> announced = ConcurrentHashMap.newKeySet();

    public GameEventsListener(Plugin plugin, ChatSyncManager sync) {
        this.plugin = plugin;
        this.sync = sync;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String kind = player.hasPlayedBefore() ? "JOIN" : "FIRST_JOIN";
        // Not on the player's own scheduler: that one stops while the player is dead.
        OreScheduler.runLater(plugin, () -> {
            if (!player.isOnline() || vanished(player)) return;
            announced.add(player.getUniqueId());
            publish(kind, player, "");
        }, JOIN_DELAY_TICKS);
    }

    /** Before the vanish module forgets the player. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (announced.remove(player.getUniqueId()) && !vanished(player)) publish("QUIT", player, "");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        var message = event.deathMessage();
        if (message != null && !vanished(event.getEntity())) {
            publish("DEATH", event.getEntity(), PlainTextComponentSerializer.plainText().serialize(message));
        }
    }

    /** Only what the game itself announces, so no recipes and no hidden advancements. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        var display = event.getAdvancement().getDisplay();
        if (event.message() == null || display == null || !display.doesAnnounceToChat() || vanished(event.getPlayer())) return;
        publish("ADVANCEMENT", event.getPlayer(), PlainTextComponentSerializer.plainText().serialize(display.title()));
    }

    private void publish(String kind, Player player, String text) {
        UUID id = player.getUniqueId();
        String name = player.getName();
        OreScheduler.runAsync(plugin, () -> sync.publishGameEvent(kind, id, name, text));
    }

    private static boolean vanished(Player player) {
        var api = OEssentialsAPI.get();
        var vanish = api == null ? null : api.vanish();
        return vanish != null && vanish.isVanished(player);
    }
}
