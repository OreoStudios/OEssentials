package fr.elias.oessentials.discord.internal.profile;

import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.api.IPlaytimeAPI;
import fr.elias.oessentials.api.OEssentialsAPI;
import fr.elias.oessentials.api.PlayerRecords;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;

/** What only the online player knows. Read on the thread that owns the player, used on others. */
record LivePlayer(String displayName, Location location, String gameMode, double health, double maxHealth,
                  int food, int level, int ping, boolean afk, long afkSeconds, boolean vanished, int tempFlySeconds,
                  ItemStack[] contents, ItemStack[] armor, ItemStack offhand,
                  Map<String, Long> kits, List<IPlaytimeAPI.RewardProgress> rewards, boolean dailyReady,
                  int maxHomes, long rtpSeconds, String channel, Boolean scoreboard, Boolean bossBar,
                  Map<String, Boolean> recipes) {

    static LivePlayer read(OEssentials plugin, Player player, OEssentialsAPI api) {
        var afk = api.afk();
        var vanish = api.vanish();
        var fly = api.tempFly();
        var daily = api.daily();
        var playtime = api.playtime();
        var kitsApi = api.kits();
        Map<String, Long> kits = kitsApi != null && kitsApi.isEnabled()
                ? PlayerRecords.kitCooldowns(kitsApi, player) : Map.of();
        var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        var inventory = player.getInventory();
        return new LivePlayer(player.getDisplayName(), player.getLocation(), player.getGameMode().name(),
                player.getHealth(), maxHealth == null ? 20 : maxHealth.getValue(),
                player.getFoodLevel(), player.getLevel(), player.getPing(),
                afk != null && afk.isAfk(player), afk == null ? 0 : afk.getAfkForSeconds(player),
                vanish != null && vanish.isVanished(player), fly == null ? 0 : fly.getTimeRemaining(player),
                copy(inventory.getStorageContents()), copy(inventory.getArmorContents()),
                inventory.getItemInOffHand().clone(), kits,
                playtime == null || !playtime.isRewardsEnabled() ? List.of() : playtime.progress(player),
                daily != null && daily.isEnabled() && daily.canClaimToday(player),
                plugin.getServerConfig().getMaxHomesFor(player), plugin.rtpSecondsLeft(player),
                api.chat() == null ? null : api.chat().channelOf(player),
                api.scoreboard() == null ? null : api.scoreboard().isShown(player),
                api.bossBar() == null ? null : api.bossBar().isShown(player),
                api.customCraft() == null ? Map.of() : PlayerRecords.recipes(api.customCraft(), player));
    }

    private static ItemStack[] copy(ItemStack[] items) {
        var copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) copy[i] = items[i] == null ? null : items[i].clone();
        return copy;
    }
}
