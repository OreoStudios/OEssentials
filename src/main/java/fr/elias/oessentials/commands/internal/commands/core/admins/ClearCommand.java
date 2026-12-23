package fr.elias.oessentials.commands.internal.commands.core.admins;

import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.platform.commands.OreoCommand;
import fr.elias.oessentials.storage.api.PlayerLocator;
import fr.elias.oessentials.sync.api.InventoryService;
import fr.elias.oessentials.shared.Lang;
import fr.elias.oessentials.shared.Uuids;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ClearCommand implements OreoCommand {

    @Override public String name() { return "clear"; }
    @Override public List<String> aliases() { return List.of("ci"); }
    @Override public String permission() { return "oreo.clear"; }
    @Override public String usage() { return "[player]"; }
    @Override public boolean playerOnly() { return false; }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {

        InventoryService invService = Bukkit.getServicesManager()
                .load(InventoryService.class);

        if (invService == null) {
            Lang.send(sender,
                    "admin.clear.no-service",
                    "<yellow>Note: Inventory service unavailable - clearing local only.</yellow>");
        }

        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                Lang.send(sender,
                        "admin.clear.console-usage",
                        "<red>Usage: /%label% <player></red>",
                        Map.of("label", label));
                return true;
            }

            UUID uuid = p.getUniqueId();

            clearLiveInventory(p);

            if (invService != null) {
                clearPersistentInventory(invService, uuid);
                Lang.send(p,
                        "admin.clear.self.all-servers",
                        "<green>Inventory cleared on all servers.</green>");
            } else {
                Lang.send(p,
                        "admin.clear.self.this-server",
                        "<green>Inventory cleared on this server.</green>");
            }

            return true;
        }

        if (!sender.hasPermission("oreo.clear.others")) {
            Lang.send(sender,
                    "admin.clear.others-no-permission",
                    "<red>You don't have permission to clear other players' inventories.</red>");
            return true;
        }

        String targetName = args[0];

        UUID targetUuid = resolveTargetId(targetName);
        if (targetUuid == null) {
            Lang.send(sender,
                    "admin.clear.target-not-found",
                    "<red>Player not found: <yellow>%target%</yellow></red>",
                    Map.of("target", targetName));
            return true;
        }

        Player online = Bukkit.getPlayer(targetUuid);
        if (online == null && invService == null) {
            Lang.send(sender,
                    "admin.clear.target-offline",
                    "<red><yellow>%target%</yellow> is offline, their inventory can't be cleared from here.</red>",
                    Map.of("target", targetName));
            return true;
        }
        if (online != null) {
            clearLiveInventory(online);

            if (invService != null) {
                Lang.send(online,
                        "admin.clear.target-notified-all",
                        "<yellow>Your inventory was cleared on all servers by <aqua>%player%</aqua>.</yellow>",
                        Map.of("player", sender.getName()));
            } else {
                Lang.send(online,
                        "admin.clear.target-notified-local",
                        "<yellow>Your inventory was cleared on this server by <aqua>%player%</aqua>.</yellow>",
                        Map.of("player", sender.getName()));
            }
        }

        if (invService != null) {
            clearPersistentInventory(invService, targetUuid);
            Lang.send(sender,
                    "admin.clear.sender-confirm-all",
                    "<green>Cleared <aqua>%target%</aqua>'s inventory on all servers.</green>",
                    Map.of("target", targetName));
        } else {
            Lang.send(sender,
                    "admin.clear.sender-confirm-local",
                    "<green>Cleared <aqua>%target%</aqua>'s inventory on this server.</green>",
                    Map.of("target", targetName));
        }

        return true;
    }

    /** The network directory only exists with MongoDB. */
    private static UUID resolveTargetId(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();

        PlayerLocator directory = OEssentials.get().getPlayerLocator();
        if (directory != null) {
            UUID known = directory.lookupUuidByName(name);
            if (known != null) return known;
        }
        return Uuids.resolve(name);
    }

    private void clearLiveInventory(Player p) {
        p.getInventory().clear();
        p.getInventory().setArmorContents(null);
        p.getInventory().setItemInOffHand(null);
        p.updateInventory();
    }

    private void clearPersistentInventory(InventoryService invService, UUID uuid) {
        InventoryService.Snapshot snap = new InventoryService.Snapshot();
        snap.contents = new ItemStack[41];
        snap.armor = new ItemStack[4];
        snap.offhand = null;

        invService.save(uuid, snap);
    }
}