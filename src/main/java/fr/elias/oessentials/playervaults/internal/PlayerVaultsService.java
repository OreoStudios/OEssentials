package fr.elias.oessentials.playervaults.internal;

import com.mongodb.client.MongoClient;
import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.playervaults.internal.gui.VaultMenu;
import fr.elias.oessentials.playervaults.internal.gui.VaultView;
import fr.elias.oessentials.playervaults.internal.storage.MongoPlayerVaultsStorage;
import fr.elias.oessentials.playervaults.internal.storage.YamlPlayerVaultsStorage;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PlayerVaultsService {

    private final OEssentials plugin;
    private PlayerVaultsConfig cfg;
    private PlayerVaultsStorage storage;

    // PV-3: Track open vault sessions to prevent concurrent double-open (item loss)
    private final Set<UUID> openSessions = ConcurrentHashMap.newKeySet();


    public PlayerVaultsService(OEssentials plugin) {
        this.plugin = plugin;
        reload();
    }
    /** Re-read config and (re)create storage if needed. Safe to call at runtime. */
    public synchronized void reload() {
        PlayerVaultsConfig newCfg = new PlayerVaultsConfig(plugin);

        // If disabled now, drop storage and update cfg
        if (!newCfg.enabled()) {
            try { if (storage != null) storage.flush(); } catch (Throwable ignored) {}
            storage = null;
            cfg = newCfg;
            plugin.getLogger().info("[Vaults] Disabled by config.");
            return;
        }

        final String pvMode   = newCfg.storage().toLowerCase();
        final String mainMode = plugin.getConfig().getString("essentials.storage", "yaml").toLowerCase();
        final boolean wantMongo = pvMode.equals("mongodb") || (pvMode.equals("auto") && "mongodb".equals(mainMode));

        PlayerVaultsStorage newStorage;
        if (wantMongo) {
            com.mongodb.client.MongoClient client = getHomesMongoClient(plugin);
            if (client != null) {
                String db   = plugin.getConfig().getString("storage.mongo.database", "oreo");
                String coll = newCfg.collection();
                newStorage  = new MongoPlayerVaultsStorage(client, db, coll, "global");
            } else {
                newStorage = new YamlPlayerVaultsStorage(plugin);
            }
        } else {
            newStorage = new YamlPlayerVaultsStorage(plugin);
        }

        PlayerVaultsStorage old = this.storage;
        this.storage = newStorage;
        this.cfg = newCfg;

        if (old != null && old.getClass() != newStorage.getClass()) {
            try { old.flush(); } catch (Throwable ignored) {}
        }

        plugin.getLogger().info("[Vaults] Reloaded (storage=" +
                (newStorage instanceof MongoPlayerVaultsStorage ? "mongodb" : "yaml") + ").");
    }


    public boolean enabled() { return cfg != null && cfg.enabled() && storage != null; }


    public void openMenu(Player p) {
        if (!enabled()) return;
        if (!p.hasPermission("oreo.vault.menu") && !p.hasPermission("oreo.vault.bypass")) {
            deny(p, cfg.denyMessage().replace("%id%", "menu"));
            return;
        }
        var inv = VaultMenu.build(plugin, this, cfg, getAvailableIds());
        inv.open(p);
        p.playSound(p.getLocation(), cfg.openSound(), 1f, 1f);
    }

    public void openVault(Player p, int id) {
        if (!enabled()) return;

        // PV-4: Reject vault IDs outside the valid range
        if (id < 1 || id > cfg.maxVaults()) {
            p.sendMessage("\u00a7cInvalid vault number.");
            return;
        }

        // PV-3: Prevent double-open / concurrent sessions for the same player
        if (!openSessions.add(p.getUniqueId())) {
            p.sendMessage("\u00a7cYour vault is already open.");
            return;
        }

        if (!canAccess(p, id)) {
            openSessions.remove(p.getUniqueId());
            deny(p, cfg.denyMessage().replace("%id%", String.valueOf(id)));
            return;
        }

        int allowedSlots = resolveSlots(p, id);
        allowedSlots = Math.max(1, Math.min(cfg.slotsCap(), allowedSlots));

        int rowsVisible = Math.max(1, (int) Math.ceil(allowedSlots / 9.0));
        int size = rowsVisible * 9;

        var snap = storage.load(p.getUniqueId(), id);
        org.bukkit.inventory.ItemStack[] contents = new org.bukkit.inventory.ItemStack[size];
        if (snap != null && snap.contents() != null) {
            System.arraycopy(snap.contents(), 0, contents, 0, Math.min(allowedSlots, snap.contents().length));
        }

        VaultView.open(plugin, this, cfg, p, id, rowsVisible, allowedSlots, contents);
        p.playSound(p.getLocation(), cfg.openSound(), 1f, 1f);
    }

    /** Every vault of a player that was used, by its number. */
    public java.util.Map<Integer, org.bukkit.inventory.ItemStack[]> contents(UUID owner) {
        var current = storage;
        var found = new java.util.LinkedHashMap<Integer, org.bukkit.inventory.ItemStack[]>();
        if (!enabled() || current == null) return found;
        for (int id = 1; id <= cfg.maxVaults(); id++) {
            var snapshot = current.load(owner, id);
            if (snapshot != null && snapshot.contents() != null && snapshot.contents().length > 0) {
                found.put(id, snapshot.contents());
            }
        }
        return found;
    }

    /** First N vault IDs unlocked by rank unless explicit perm nodes grant access. */
    public boolean canAccess(Player p, int id) {
        if (hasUsePermission(p, id)) return true;
        String rank = getPrimaryGroup(p);
        int unlocked = cfg.unlockedCountFor(rank);
        return id >= 1 && id <= unlocked;
    }

    /** Called by the view when saving; strips blocked cells before persisting. */
    public void saveLimited(Player p, int id, int rowsVisible, int allowedSlots, org.bukkit.inventory.ItemStack[] inv) {
        org.bukkit.inventory.ItemStack[] toSave = new org.bukkit.inventory.ItemStack[allowedSlots];
        System.arraycopy(inv, 0, toSave, 0, Math.min(allowedSlots, inv.length));
        storage.save(p.getUniqueId(), id, rowsVisible, toSave);
        // PV-3: Release the session lock after save so the player can reopen their vault
        openSessions.remove(p.getUniqueId());
    }

    /**
     * PV-3: Release the session lock without saving (e.g. player kicked mid-session).
     * Called by VaultView when the player quits before inventory close is fired.
     */
    public void releaseSession(UUID uuid) {
        openSessions.remove(uuid);
    }

    public void stop() {
        try { if (storage != null) storage.flush(); } catch (Throwable ignored) {}
    }


    public boolean hasUsePermission(Player p, int id) {
        if (p.hasPermission("oreo.vault.bypass")
                || p.hasPermission("oreo.vault.use." + id)
                || p.hasPermission("oreo.vault.use.*")) return true;

        // rank-based auto unlocks
        String group = getPrimaryGroup(p);
        int unlocked = cfg.unlockedCountFor(group);
        return id >= 1 && id <= unlocked;
    }

    /** Resolve allowed **slots** (config rank rules first, then permission fallbacks, then default). */
    public int resolveSlots(Player p, int vaultId) {
        String rank = getPrimaryGroup(p);
        int fromCfg = cfg.slotsFromConfig(vaultId, rank);
        if (fromCfg > 0) return fromCfg;

        for (int n = cfg.slotsCap(); n >= 1; n--) {
            if (p.hasPermission("oreo.vault.slots." + vaultId + "." + n)) return n;
        }
        for (int n = cfg.slotsCap(); n >= 1; n--) {
            if (p.hasPermission("oreo.vault.slots.global." + n)) return n;
        }
        return cfg.defaultSlots();
    }


    private static MongoClient getHomesMongoClient(OEssentials plugin) {
        // The client lives in the storage module; a reflective lookup of a removed OEssentials field
        // returned null, so vaults never used MongoDB.
        return plugin.getHomesMongoClient();
    }

    private void deny(Player p, String msg) {
        p.sendMessage(ChatColor.translateAlternateColorCodes('&', msg));
        p.playSound(p.getLocation(), cfg.denySound(), 1f, 0.7f);
    }

    private List<Integer> getAvailableIds() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 1; i <= cfg.maxVaults(); i++) ids.add(i);
        return ids;
    }

    private String getPrimaryGroup(Player p) {
        try {
            net.luckperms.api.LuckPerms api = net.luckperms.api.LuckPermsProvider.get();
            var user = api.getUserManager().getUser(p.getUniqueId());
            if (user != null && user.getPrimaryGroup() != null) return user.getPrimaryGroup();
        } catch (Throwable ignored) {}
        return "default";
    }
}
