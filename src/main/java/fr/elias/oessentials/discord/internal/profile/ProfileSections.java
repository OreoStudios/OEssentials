package fr.elias.oessentials.discord.internal.profile;

import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.api.OEssentialsAPI;
import fr.elias.oessentials.api.PlayerRecords;
import fr.elias.oessentials.mute.api.MuteService;
import fr.elias.oessentials.storage.api.HomeLocation;
import fr.elias.oessentials.storage.api.Homes;
import fr.elias.oessentials.storage.api.PlayerLocator;
import fr.elias.oessentials.sync.api.InventoryService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.inventory.ItemStack;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static fr.elias.oessentials.discord.internal.profile.ProfileText.label;
import static fr.elias.oessentials.discord.internal.profile.ProfileText.plain;
import static fr.elias.oessentials.discord.internal.profile.ProfileText.readable;
import static fr.elias.oessentials.discord.internal.profile.ProfileText.when;

/**
 * One section for each module that keeps something about a player. A disabled module has no section.
 * Addresses and staff notes are never part of a profile.
 */
public final class ProfileSections {
    private static final int LINES = 40;

    /** @param self the linked player asks, not a member of staff: only then private texts are included */
    record Request(UUID uuid, boolean self, LivePlayer live, OEssentialsAPI api, Double vault) {}

    private final OEssentials plugin;
    private final Homes homes;
    private final Supplier<PlayerLocator> locator;
    private final MuteService mutes;

    public ProfileSections(OEssentials plugin, Homes homes, Supplier<PlayerLocator> locator, MuteService mutes) {
        this.plugin = plugin;
        this.homes = homes;
        this.locator = locator;
        this.mutes = mutes;
    }

    /** Vault providers of other plugins expect the server thread, so this is read before the rest. */
    Double vaultBalance(UUID uuid, OEssentialsAPI api) {
        if (api.economy() != null) return null;
        var vault = plugin.getVaultEconomy();
        return vault == null ? null : vault.getBalance(Bukkit.getOfflinePlayer(uuid));
    }

    String name(UUID uuid) {
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        var players = locator.get();
        if (name == null && players != null) name = players.lookupNameByUuid(uuid);
        return name == null ? uuid.toString() : name;
    }

    /** In the order Discord shows them. A source may return {@code null}: nothing to show. */
    Map<String, Supplier<ProfileSection>> all(Request r) {
        var all = new LinkedHashMap<String, Supplier<ProfileSection>>();
        all.put("overview", () -> overview(r));
        all.put("economy", () -> economy(r));
        all.put("homes", () -> homes(r));
        all.put("inventory", () -> inventory(r));
        all.put("ender-chest", () -> enderChest(r));
        all.put("vaults", () -> vaults(r));
        all.put("playtime", () -> playtime(r));
        all.put("daily", () -> daily(r));
        all.put("kits", () -> kits(r));
        all.put("auctions", () -> auctions(r));
        all.put("orders", () -> orders(r));
        all.put("trade", () -> trade(r));
        all.put("travel", () -> travel(r));
        all.put("crafting", () -> crafting(r));
        all.put("chat", () -> chat(r));
        all.put("mail", () -> mail(r));
        all.put("sanctions", () -> sanctions(r));
        all.put("display", () -> display(r));
        all.put("statistics", () -> statistics(r));
        return all;
    }

    private ProfileSection overview(Request r) {
        var section = ProfileSection.of("overview", label("sections.overview", "Overview"), "👤");
        OfflinePlayer player = Bukkit.getOfflinePlayer(r.uuid);
        var live = r.live;
        if (live != null) {
            section.add(label("status", "Status"), "🟢 " + label("online", "Online")
                    + " (" + plain(plugin.getServerConfig().serverName()) + ")");
            section.add(label("nickname", "Nickname"), plain(live.displayName()));
            section.add(label("health", "Health"), number(live.health()) + " / " + number(live.maxHealth()));
            section.add(label("food", "Food"), live.food() + " / 20");
            section.add(label("level", "Level"), live.level());
            section.add(label("game-mode", "Game mode"), readable(live.gameMode()));
            section.add(label("position", "Position"), place(live.location()));
            section.add(label("ping", "Ping"), live.ping() + " ms");
            if (live.afk()) section.add("AFK", ProfileText.duration(live.afkSeconds()));
            if (live.vanished()) section.add(label("vanished", "Vanished"), "✔");
        } else {
            var players = locator.get();
            String server = players == null ? null : players.lookupCurrentServer(r.uuid);
            section.add(label("status", "Status"), server == null
                    ? "🔴 " + label("offline", "Offline") : "🟢 " + label("online", "Online") + " (" + plain(server) + ")");
            if (server == null) section.add(label("last-seen", "Last seen"), when(player.getLastPlayed()));
        }
        section.add(label("first-joined", "First joined"), when(player.getFirstPlayed()));
        var playtime = r.api.playtime();
        if (playtime != null) section.add(label("playtime", "Playtime"), ProfileText.duration(playtime.getSeconds(r.uuid)));
        section.add(label("rank", "Rank"), plain(rank(r.uuid)));
        return section.build();
    }

    private String rank(UUID uuid) {
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) return "";
        try {
            return net.luckperms.api.LuckPermsProvider.get().getUserManager().loadUser(uuid)
                    .get(5, TimeUnit.SECONDS).getPrimaryGroup();
        } catch (Exception | LinkageError problem) {
            return "";
        }
    }

    private ProfileSection economy(Request r) {
        var section = ProfileSection.of("economy", label("sections.economy", "Economy"), "💰");
        var economy = r.api.economy();
        Double money = economy != null ? Double.valueOf(economy.getBalance(r.uuid)) : r.vault;
        if (money != null) section.add(label("balance", "Balance"), number(money));
        for (var currency : r.api.currencies()) {
            section.add(plain(currency.getName()), plain(currency.format(wait(currency.getBalance(r.uuid)))));
        }
        var auctions = r.api.auctionHouse();
        if (auctions != null && auctions.isEnabled()) {
            for (var row : auctions.getPlayerFinancialTotals(r.uuid).entrySet()) {
                section.add(label("auction-totals", "Auctions") + " · " + plain(row.getKey()),
                        "📈 " + number(row.getValue().profit()) + "\n📉 " + number(row.getValue().expend()));
            }
        }
        return shown(section.build());
    }

    private ProfileSection homes(Request r) {
        var section = ProfileSection.of("homes", label("sections.homes", "Homes and warps"), "🏠");
        var lines = new ArrayList<String>();
        Map<String, ? extends HomeLocation> found = homes.listHomes(r.uuid);
        if (found != null) {
            found.entrySet().stream().sorted(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER)).forEach(home -> {
                var at = home.getValue();
                String server = at.getServer();
                // Storage without a network names the software, "Paper", in place of the server.
                if (server == null || server.isBlank() || server.equals(Bukkit.getServer().getName())) server = homes.localServer();
                lines.add("**" + plain(home.getKey()) + "** — " + plain(server) + " · " + plain(at.getWorld())
                        + " " + (int) Math.floor(at.getX()) + ", " + (int) Math.floor(at.getY()) + ", " + (int) Math.floor(at.getZ()));
            });
        }
        section.list(label("homes", "Homes") + " (" + lines.size() + (r.live == null ? "" : " / " + r.live.maxHomes()) + ")", lines);
        var warps = r.api.playerWarps();
        if (warps != null) {
            var own = PlayerRecords.playerWarps(warps, r.uuid).stream()
                    .map(warp -> "**" + plain(warp.name()) + "** — " + place(warp.location())).toList();
            section.list(label("player-warps", "Player warps") + " (" + own.size() + ")", own);
        }
        return section.build();
    }

    private ProfileSection inventory(Request r) {
        ItemStack[] contents, armor;
        ItemStack offhand;
        if (r.live != null) {
            contents = r.live.contents();
            armor = r.live.armor();
            offhand = r.live.offhand();
        } else {
            var stored = Bukkit.getServicesManager().load(InventoryService.class);
            var snapshot = stored == null ? null : stored.load(r.uuid);
            if (snapshot == null || snapshot.contents == null) return null;
            // The saved contents may repeat armour and off hand after the 36 storage slots.
            contents = java.util.Arrays.copyOf(snapshot.contents, Math.min(36, snapshot.contents.length));
            armor = snapshot.armor;
            offhand = snapshot.offhand;
        }
        var worn = new ArrayList<String>();
        if (armor != null) for (int i = armor.length - 1; i >= 0; i--) if (present(armor[i])) worn.add(item(armor[i]));
        if (present(offhand)) worn.add(item(offhand));
        return ProfileSection.of("inventory", label("sections.inventory", "Inventory"), "🎒")
                .list(label("equipment", "Armour and off hand"), worn)
                .list(label("items", "Items"), items(contents)).build();
    }

    private ProfileSection enderChest(Request r) {
        var chest = r.api.enderChest();
        if (chest == null) return null;
        return ProfileSection.of("ender-chest", label("sections.ender-chest", "Ender chest"), "🟪")
                .list(label("items", "Items"), items(chest.loadFor(r.uuid, 6))).build();
    }

    private ProfileSection vaults(Request r) {
        var vaults = r.api.playerVaults();
        if (vaults == null || !vaults.isEnabled()) return null;
        var section = ProfileSection.of("vaults", label("sections.vaults", "Vaults"), "🗄️");
        int shown = 0;
        for (var vault : vaults.contents(r.uuid).entrySet()) {
            var items = items(vault.getValue());
            if (items.isEmpty() || ++shown > 6) continue;
            section.list(label("vault", "Vault") + " " + vault.getKey(), items.size() > 12
                    ? java.util.stream.Stream.concat(items.stream().limit(12), java.util.stream.Stream.of("… +" + (items.size() - 12))).toList()
                    : items);
        }
        if (shown == 0) section.list(label("items", "Items"), List.of());
        return section.build();
    }

    private ProfileSection playtime(Request r) {
        var playtime = r.api.playtime();
        if (playtime == null) return null;
        var section = ProfileSection.of("playtime", label("sections.playtime", "Playtime and rewards"), "⏱️")
                .add(label("playtime", "Playtime"), ProfileText.duration(playtime.getSeconds(r.uuid)));
        if (!playtime.isRewardsEnabled()) return section.build();
        if (r.live == null) return onlineOnly(section, label("rewards", "Rewards"));
        var lines = r.live.rewards().stream().map(reward -> {
            boolean finished = !reward.repeating() && reward.claimed() > 0;
            String state = finished ? "✔ " + label("claimed", "Claimed") : reward.ready() ? "🎁 " + label("ready", "Ready")
                    : ProfileText.bar(reward.done(), reward.needed()) + " " + ProfileText.duration(reward.done())
                            + " / " + ProfileText.duration(reward.needed());
            return "**" + plain(reward.name()) + "**" + (reward.repeating() ? " 🔁 ×" + reward.claimed() : "") + "\n" + state;
        }).toList();
        return section.list(label("rewards", "Rewards"), lines).build();
    }

    private ProfileSection daily(Request r) {
        var daily = r.api.daily();
        if (daily == null || !daily.isEnabled()) return null;
        var section = ProfileSection.of("daily", label("sections.daily", "Daily rewards"), "📅")
                .add(label("daily-streak", "Daily streak"), daily.getStreak(r.uuid));
        if (r.live != null) section.add(label("daily-reward", "Daily reward"),
                r.live.dailyReady() ? "🎁 " + label("ready", "Ready") : "✔ " + label("claimed", "Claimed"));
        var days = daily.calendar(r.uuid);
        section.add(label("progress", "Progress"),
                ProfileText.bar(days.stream().filter(day -> day.claimed()).count(), days.size()));
        return section.list(label("calendar", "Calendar"), days.stream().map(day ->
                (day.claimed() ? "✅ " : day.next() ? "➡️ " : "▫️ ") + day.day() + ". " + plain(day.name())).toList()).build();
    }

    /** Cooldowns depend on permissions, so kits are only known for an online player. */
    private ProfileSection kits(Request r) {
        var kits = r.api.kits();
        if (kits == null || !kits.isEnabled()) return null;
        var section = ProfileSection.of("kits", label("sections.kits", "Kits"), "📦");
        if (r.live == null) return onlineOnly(section, label("sections.kits", "Kits"));
        return section.list(label("sections.kits", "Kits"), r.live.kits().entrySet().stream().map(kit -> "**" + plain(kit.getKey()) + "** — "
                + (kit.getValue() <= 0 ? "✅ " + label("ready", "Ready") : "⏳ " + ProfileText.duration(kit.getValue()))).toList()).build();
    }

    private ProfileSection auctions(Request r) {
        var auctions = r.api.auctionHouse();
        if (auctions == null || !auctions.isEnabled()) return null;
        var active = new ArrayList<String>();
        for (var auction : PlayerRecords.activeListings(auctions, r.uuid)) {
            active.add(item(auction.item()) + " — " + price(r.api, auction.currencyId(), auction.price())
                    + " · " + when(auction.expiresAt()));
        }
        return ProfileSection.of("auctions", label("sections.auctions", "Auctions"), "🛒")
                .list(label("auctions-active", "On sale") + " (" + active.size() + ")", active)
                .add(label("auctions-expired", "Expired, to collect"), auctions.getPlayerExpired(r.uuid).size())
                .add(label("auctions-sold", "Sold"), auctions.getPlayerSold(r.uuid).size()).build();
    }

    private ProfileSection orders(Request r) {
        var orders = r.api.orders();
        if (orders == null) return null;
        var open = PlayerRecords.openOrders(orders, r.uuid).stream().map(order -> {
            int got = order.wanted() - order.remaining();
            return "**" + plain(order.item()) + "** — " + price(r.api, order.currencyId(), order.unitPrice())
                    + "\n" + ProfileText.bar(got, order.wanted()) + " " + got + " / " + order.wanted();
        }).toList();
        return ProfileSection.of("orders", label("sections.orders", "Orders"), "📋")
                .list(label("orders", "Orders") + " (" + open.size() + ")", open).build();
    }

    private ProfileSection trade(Request r) {
        var trades = r.api.trade();
        if (trades == null) return null;
        var section = ProfileSection.of("trade", label("sections.trade", "Trade"), "🤝");
        var trade = PlayerRecords.openTrade(trades, r.uuid);
        if (trade == null) return section.list(label("trade-current", "Current trade"), List.of()).build();
        return section.add(label("trade-partner", "Trading with"), plain(trade.partner()))
                .list(label("trade-given", "You give") + (trade.confirmed() ? " ✅" : ""), items(trade.given().toArray(ItemStack[]::new)))
                .list(label("trade-received", "You get") + (trade.partnerConfirmed() ? " ✅" : ""), items(trade.received().toArray(ItemStack[]::new)))
                .build();
    }

    private ProfileSection travel(Request r) {
        var section = ProfileSection.of("travel", label("sections.travel", "Teleports"), "🧭");
        if (r.live != null && r.live.rtpSeconds() >= 0) section.add("/rtp", r.live.rtpSeconds() == 0
                ? "✅ " + label("ready", "Ready") : "⏳ " + ProfileText.duration(r.live.rtpSeconds()));
        if (r.live != null && r.live.tempFlySeconds() > 0) {
            section.add(label("temp-fly", "Temporary flight"), ProfileText.duration(r.live.tempFlySeconds()));
        }
        var back = r.api.back();
        if (back != null) section.add(label("back", "Last position (/back)"), place(back.getLastLocal(r.uuid)));
        var death = r.api.deathBack();
        if (death != null) section.add(label("last-death", "Last death"), place(death.getLastDeath(r.uuid)));
        return shown(section.build());
    }

    private ProfileSection crafting(Request r) {
        if (r.api.customCraft() == null || r.api.customCraft().getRecipeCount() == 0) return null;
        var section = ProfileSection.of("crafting", label("sections.crafting", "Custom recipes"), "🛠️");
        if (r.live == null) return onlineOnly(section, label("sections.crafting", "Custom recipes"));
        long known = r.live.recipes().values().stream().filter(allowed -> allowed).count();
        return section.add(label("unlocked", "Unlocked"), ProfileText.bar(known, r.live.recipes().size())
                        + " " + known + " / " + r.live.recipes().size())
                .list(label("sections.crafting", "Custom recipes"), r.live.recipes().entrySet().stream()
                        .map(recipe -> (recipe.getValue() ? "✅ " : "🔒 ") + plain(recipe.getKey())).toList()).build();
    }

    private ProfileSection chat(Request r) {
        var section = ProfileSection.of("chat", label("sections.chat", "Chat"), "💬");
        if (r.live != null) {
            section.add(label("nickname", "Nickname"), plain(r.live.displayName()));
            section.add(label("channel", "Channel"), plain(r.live.channel()));
        }
        var ignore = r.api.ignore();
        // Whom somebody ignores is their own business.
        if (ignore != null && r.self) {
            var names = ignore.getIgnoredBy(r.uuid).stream().map(id -> plain(name(id))).sorted().toList();
            section.list(label("ignored", "Ignored players") + " (" + names.size() + ")", names);
        }
        return shown(section.build());
    }

    private ProfileSection display(Request r) {
        if (r.api.scoreboard() == null && r.api.bossBar() == null) return null;
        var section = ProfileSection.of("display", label("sections.display", "Display"), "🖥️");
        if (r.live == null) return onlineOnly(section, label("sections.display", "Display"));
        if (r.live.scoreboard() != null) section.add("Scoreboard", onOff(r.live.scoreboard()));
        if (r.live.bossBar() != null) section.add("Boss bar", onOff(r.live.bossBar()));
        return section.build();
    }

    private ProfileSection statistics(Request r) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(r.uuid);
        long centimetres = 0;
        for (var way : List.of(Statistic.WALK_ONE_CM, Statistic.SPRINT_ONE_CM, Statistic.SWIM_ONE_CM, Statistic.FLY_ONE_CM,
                Statistic.AVIATE_ONE_CM, Statistic.BOAT_ONE_CM, Statistic.HORSE_ONE_CM, Statistic.MINECART_ONE_CM)) {
            centimetres += player.getStatistic(way);
        }
        return ProfileSection.of("statistics", label("sections.statistics", "Statistics"), "📊")
                .add(label("kills", "Kills"), player.getStatistic(Statistic.PLAYER_KILLS))
                .add(label("mob-kills", "Mobs killed"), player.getStatistic(Statistic.MOB_KILLS))
                .add(label("deaths", "Deaths"), player.getStatistic(Statistic.DEATHS))
                .add(label("distance", "Distance"), number(centimetres / 100_000.0) + " km")
                .add(label("jumps", "Jumps"), player.getStatistic(Statistic.JUMP))
                .add(label("fish", "Fish caught"), player.getStatistic(Statistic.FISH_CAUGHT))
                .add(label("enchanted", "Items enchanted"), player.getStatistic(Statistic.ITEM_ENCHANTED))
                .add(label("villager-trades", "Villager trades"), player.getStatistic(Statistic.TRADED_WITH_VILLAGER)).build();
    }

    private ProfileSection mail(Request r) {
        var mail = r.api.mail();
        if (mail == null) return null;
        var section = ProfileSection.of("mail", label("sections.mail", "Mail"), "✉️");
        section.add(label("unread", "Unread"), wait(mail.unreadCount(r.uuid)));
        var messages = new ArrayList<String>();
        for (var message : wait(PlayerRecords.letters(mail, r.uuid))) {
            if (messages.size() >= 10) break;
            String line = (message.read() ? "" : "🔹 ") + "**" + plain(message.sender()) + "** " + when(message.sentAt());
            if (message.itemWaiting()) line += " 📎";
            if (r.self && message.text() != null) line += "\n> " + clip(plain(message.text()), 150);
            messages.add(line);
        }
        return section.list(label("messages", "Messages"), messages).build();
    }

    private ProfileSection sanctions(Request r) {
        var section = ProfileSection.of("sanctions", label("sections.sanctions", "Sanctions"), "⚖️");
        var mute = mutes == null ? null : mutes.get(r.uuid);
        if (mute != null) section.add("🔇 " + label("muted", "Muted"), until(mute.until) + reason(mute.reason));
        var jail = r.api.jail();
        var sentence = jail == null ? null : PlayerRecords.jailSentence(jail, r.uuid);
        if (sentence != null) section.add("⛓️ " + label("jailed", "Jailed"), until(sentence.until()) + reason(sentence.reason()));
        var freeze = r.api.freeze();
        if (freeze != null && freeze.isFrozen(r.uuid)) section.add("🧊 " + label("frozen", "Frozen"), "✔");
        var warnings = r.api.warnings();
        if (warnings != null) {
            var active = new ArrayList<String>();
            for (var warning : PlayerRecords.activeWarnings(warnings, r.uuid)) {
                active.add(when(warning.issuedAt()) + " " + clip(plain(warning.reason()), 150));
            }
            section.list(label("warnings", "Warnings") + " (" + active.size() + " / " + warnings.getMaxWarnings() + ")", active);
        }
        var punishments = r.api.punishment();
        if (punishments != null) {
            var history = new ArrayList<String>();
            var entries = PlayerRecords.punishments(punishments, r.uuid);
            for (int i = entries.size() - 1; i >= 0 && history.size() < 10; i--) {
                var entry = entries.get(i);
                history.add("**" + readable(entry.type()) + "** " + when(entry.issuedAt()) + " " + clip(plain(entry.reason()), 150));
            }
            section.list(label("history", "History") + " (" + entries.size() + ")", history);
        }
        return shown(section.build());
    }

    // ---- values ----

    private static <T> T wait(java.util.concurrent.CompletableFuture<T> value) {
        return value.orTimeout(5, TimeUnit.SECONDS).join();
    }

    private static ProfileSection shown(ProfileSection section) {
        return section.fields().isEmpty() ? null : section;
    }

    /** Depends on permissions or on the running game, so the server cannot say it for an absent player. */
    private static ProfileSection onlineOnly(ProfileSection.Builder section, String name) {
        return section.list(name, List.of(label("online-only", "Join the game to see this."))).build();
    }

    private static String onOff(boolean on) {
        return on ? "✅ " + label("on", "On") : "❌ " + label("off", "Off");
    }

    private static String until(long epochMillis) {
        return epochMillis <= 0 ? label("permanent", "Permanent") : when(epochMillis);
    }

    private static String reason(String text) {
        return text == null || text.isBlank() ? "" : "\n" + clip(plain(text), 200);
    }

    private static String price(OEssentialsAPI api, String currencyId, double amount) {
        var currency = currencyId == null ? null : api.currency(currencyId);
        return currency == null ? number(amount) : plain(currency.format(amount));
    }

    static String number(double value) {
        var format = NumberFormat.getNumberInstance(Locale.US);
        format.setMaximumFractionDigits(2);
        return format.format(value);
    }

    private static String clip(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length) + "…";
    }

    private static String place(Location at) {
        if (at == null) return "";
        String world = at.isWorldLoaded() && at.getWorld() != null ? at.getWorld().getName() : "?";
        return plain(world) + " " + at.getBlockX() + ", " + at.getBlockY() + ", " + at.getBlockZ();
    }

    private static boolean present(ItemStack item) {
        return item != null && !item.getType().isAir() && item.getAmount() > 0;
    }

    private static String item(ItemStack item) {
        var meta = item.getItemMeta();
        String type = readable(item.getType().name());
        String name = meta != null && meta.hasDisplayName() ? plain(meta.getDisplayName()) + " (" + type + ")" : type;
        return name + " ×" + item.getAmount();
    }

    /** Equal items together, most first. */
    static List<String> items(ItemStack[] contents) {
        if (contents == null) return List.of();
        var amounts = new LinkedHashMap<String, Integer>();
        for (ItemStack item : contents) {
            if (!present(item)) continue;
            String name = item(item);
            amounts.merge(name.substring(0, name.lastIndexOf(" ×")), item.getAmount(), Integer::sum);
        }
        var lines = amounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .map(entry -> entry.getKey() + " ×" + entry.getValue()).toList();
        if (lines.size() <= LINES) return lines;
        var cut = new ArrayList<>(lines.subList(0, LINES));
        cut.add("… +" + (lines.size() - LINES));
        return cut;
    }
}
