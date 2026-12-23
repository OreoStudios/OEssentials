package fr.elias.oessentials.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * What the modules keep about one player, as plain values. For readers such as a Discord bot or a
 * web page that only show it and should not depend on the classes of each module.
 *
 * <p>Pass the API of a module you got from {@link OEssentialsAPI}; it is {@code null} while the module
 * is disabled, so check that first. Except for {@link #kitCooldowns}, these may read the storage.</p>
 */
public final class PlayerRecords {
    private PlayerRecords() {}

    /** @param currencyId {@code null} for the main economy */
    public record Listing(@NotNull ItemStack item, double price, @Nullable String currencyId, long expiresAt) {}

    /** @param currencyId {@code null} for the main economy */
    public record OpenOrder(String item, int wanted, int remaining, double unitPrice, @Nullable String currencyId) {}

    /** @param text {@code null} when the letter only carries an item */
    public record Letter(String sender, @Nullable String text, long sentAt, boolean read, boolean itemWaiting) {}

    /** @param until epoch milliseconds, 0 or less for no end */
    public record Sanction(String type, @Nullable String reason, long issuedAt, long until) {}

    /** A trade in progress, from one player's side. */
    public record OpenTrade(String partner, List<ItemStack> given, List<ItemStack> received,
                            boolean confirmed, boolean partnerConfirmed) {}

    public record NamedPlace(String name, @Nullable Location location) {}

    public static @NotNull List<Listing> activeListings(@NotNull IAuctionHouseAPI auctions, @NotNull UUID playerId) {
        return auctions.getPlayerActiveListings(playerId).stream()
                .map(a -> new Listing(a.getItem(), a.getPrice(), a.getCurrencyId(), a.getExpirationTime())).toList();
    }

    public static @NotNull List<OpenOrder> openOrders(@NotNull IOrdersAPI orders, @NotNull UUID playerId) {
        return orders.getActiveOrdersByPlayer(playerId).stream()
                .map(o -> new OpenOrder(o.getDisplayItemName(), o.getTotalQty(), o.getRemainingQty(),
                        o.getUnitPrice(), o.getCurrencyId())).toList();
    }

    /** Letters that have not expired. */
    public static @NotNull CompletableFuture<List<Letter>> letters(@NotNull IMailAPI mail, @NotNull UUID playerId) {
        return mail.getMail(playerId).thenApply(all -> all.stream().filter(m -> !m.isExpired())
                .map(m -> new Letter(m.getSenderName(), m.hasMessage() ? m.getMessage() : null, m.getSentAt(),
                        m.isRead(), m.hasItem() && !m.isItemClaimed())).toList());
    }

    public static @NotNull List<Sanction> activeWarnings(@NotNull IWarningsAPI warnings, @NotNull UUID playerId) {
        return warnings.getActive(playerId).stream()
                .map(w -> new Sanction("WARN", w.reason(), w.issuedAt(), w.expiresAt())).toList();
    }

    /** Every punishment on record, in the order the punishment log returns them. */
    public static @NotNull List<Sanction> punishments(@NotNull IPunishmentAPI punishments, @NotNull UUID playerId) {
        return punishments.getHistory(playerId).stream()
                .map(p -> new Sanction(p.type().name(), p.reason(), p.issuedAt(), p.expiresAt())).toList();
    }

    /** The sentence being served, or {@code null}. Its start is not recorded. */
    public static @Nullable Sanction jailSentence(@NotNull IJailAPI jail, @NotNull UUID playerId) {
        var sentence = jail.isJailed(playerId) ? jail.getSentence(playerId) : null;
        return sentence == null ? null : new Sanction("JAIL", sentence.reason, 0, sentence.endEpochMs);
    }

    public static @NotNull List<NamedPlace> playerWarps(@NotNull IPlayerWarpsAPI warps, @NotNull UUID ownerId) {
        return warps.listByOwner(ownerId).stream().map(w -> new NamedPlace(w.getName(), w.getLocation())).toList();
    }

    /** The trade the player is in, or {@code null}. */
    public static @Nullable OpenTrade openTrade(@NotNull ITradeAPI trades, @NotNull UUID playerId) {
        UUID id = trades.isInTrade(playerId) ? trades.getTradeIdByPlayer(playerId) : null;
        var trade = id == null ? null : trades.getSession(id);
        if (trade == null) return null;
        boolean first = playerId.equals(trade.getAId());
        List<ItemStack> a = offer(trade.getOfferACompact()), b = offer(trade.getOfferBCompact());
        return new OpenTrade(first ? trade.getBName() : trade.getAName(), first ? a : b, first ? b : a,
                trade.isConfirmed(first), trade.isConfirmed(!first));
    }

    private static List<ItemStack> offer(ItemStack[] items) {
        return items == null ? List.of() : java.util.Arrays.stream(items)
                .filter(item -> item != null && !item.getType().isAir()).map(ItemStack::clone).toList();
    }

    /** Custom recipe name to whether the player may craft it. Call it on the player's thread. */
    public static @NotNull Map<String, Boolean> recipes(@NotNull ICustomCraftAPI crafting, @NotNull Player player) {
        var known = new java.util.TreeMap<String, Boolean>(String.CASE_INSENSITIVE_ORDER);
        for (String name : crafting.allNames()) {
            known.put(name, crafting.getPermissionFor(name).filter(p -> !p.isBlank()).map(player::hasPermission).orElse(true));
        }
        return known;
    }

    /** Kit name to the seconds until the player can take it again. Call it on the player's thread. */
    public static @NotNull Map<String, Long> kitCooldowns(@NotNull IKitsAPI kits, @NotNull Player player) {
        var left = new LinkedHashMap<String, Long>();
        for (var kit : kits.getKits().values()) left.put(kit.getDisplayName(), kits.getSecondsLeft(player, kit));
        return left;
    }
}
