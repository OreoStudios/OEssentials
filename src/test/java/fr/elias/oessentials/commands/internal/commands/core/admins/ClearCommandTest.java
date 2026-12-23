package fr.elias.oessentials.commands.internal.commands.core.admins;

import fr.elias.oessentials.OEssentials;
import fr.elias.oessentials.shared.Lang;
import fr.elias.oessentials.storage.api.PlayerLocator;
import fr.elias.oessentials.sync.api.InventoryService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClearCommandTest {

    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private final OEssentials plugin = mock(OEssentials.class);
    private final ServicesManager services = mock(ServicesManager.class);
    private final CommandSender console = mock(CommandSender.class);
    private MockedStatic<OEssentials> plugins;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<Lang> lang;

    @BeforeEach
    void open() {
        plugins = mockStatic(OEssentials.class);
        bukkit = mockStatic(Bukkit.class);
        lang = mockStatic(Lang.class);
        plugins.when(OEssentials::get).thenReturn(plugin);
        bukkit.when(Bukkit::getServicesManager).thenReturn(services);
        when(console.hasPermission("oreo.clear.others")).thenReturn(true);
        when(console.getName()).thenReturn("CONSOLE");
    }

    @AfterEach
    void close() {
        lang.close();
        bukkit.close();
        plugins.close();
    }

    @Test
    void clearsAnOnlinePlayerWithoutTheNetworkDirectory() {
        PlayerInventory inventory = online("Alex");

        clear("Alex");

        verify(inventory).clear();
        said("admin.clear.sender-confirm-local");
    }

    @Test
    void reportsAnUnknownPlayerWithoutTheNetworkDirectory() {
        clear("Nobody");

        said("admin.clear.target-not-found");
    }

    @Test
    void doesNotClaimToHaveClearedAnOfflinePlayerWithoutStorage() {
        playedBefore("Alex");

        clear("Alex");

        said("admin.clear.target-offline");
    }

    @Test
    void clearsTheStoredInventoryOfAnOfflinePlayer() {
        InventoryService storage = mock(InventoryService.class);
        when(services.load(InventoryService.class)).thenReturn(storage);
        playedBefore("Alex");

        clear("Alex");

        verify(storage).save(eq(ID), any());
        said("admin.clear.sender-confirm-all");
    }

    @Test
    void stillFindsPlayersThroughTheNetworkDirectory() {
        InventoryService storage = mock(InventoryService.class);
        PlayerLocator directory = mock(PlayerLocator.class);
        when(services.load(InventoryService.class)).thenReturn(storage);
        when(plugin.getPlayerLocator()).thenReturn(directory);
        when(directory.lookupUuidByName("Alex")).thenReturn(ID);

        clear("Alex");

        verify(storage).save(eq(ID), any());
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
    }

    private void clear(String name) {
        assertTrue(new ClearCommand().execute(console, "clear", new String[]{name}));
    }

    private void said(String key) {
        lang.verify(() -> Lang.send(eq(console), eq(key), anyString(), any()));
    }

    private PlayerInventory online(String name) {
        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getUniqueId()).thenReturn(ID);
        when(player.getInventory()).thenReturn(inventory);
        bukkit.when(() -> Bukkit.getPlayerExact(name)).thenReturn(player);
        bukkit.when(() -> Bukkit.getPlayer(ID)).thenReturn(player);
        return inventory;
    }

    private void playedBefore(String name) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(ID);
        bukkit.when(() -> Bukkit.getOfflinePlayer(name)).thenReturn(player);
    }
}
