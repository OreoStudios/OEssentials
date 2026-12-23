package fr.elias.oessentials.nametag.internal;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Hides vanilla player names on Folia, whose Bukkit scoreboard API always throws.
 * <p>
 * Each viewer is sent, by packet, a client-side team that never shows name tags and that holds the
 * online players. No server scoreboard is involved. NMS is reached by reflection because the plugin
 * compiles against paper-api only; if a server version does not match, names simply stay visible.
 */
final class FoliaNameHider {

    private static final Logger LOG = Logger.getLogger("OEssentials/Nametag");

    /** viewer UUID → names already in the team on that viewer's client */
    private final Map<UUID, Set<String>> sentNames = new ConcurrentHashMap<>();
    private final String teamName;
    private volatile Nms nms;
    private volatile boolean unavailable;

    FoliaNameHider(String teamName) {
        this.teamName = teamName;
    }

    /** Adds every online player to the viewer's team. Call from the viewer's region. */
    void apply(Player viewer) {
        Nms access = access();
        if (access == null) return;
        try {
            Set<String> known = sentNames.get(viewer.getUniqueId());
            if (known == null) {
                known = ConcurrentHashMap.newKeySet();
                for (Player online : Bukkit.getOnlinePlayers()) known.add(online.getName());
                access.send(viewer, access.createPacket(teamName, known));
                sentNames.put(viewer.getUniqueId(), known);
                return;
            }
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (known.add(online.getName())) {
                    access.send(viewer, access.joinPacket(teamName, online.getName()));
                }
            }
        } catch (ReflectiveOperationException e) {
            disable(e);
        }
    }

    /** Removes the team from the viewer's client. Call from the viewer's region. */
    void restore(Player viewer) {
        if (sentNames.remove(viewer.getUniqueId()) == null) return;
        Nms access = access();
        if (access == null) return;
        try {
            access.send(viewer, access.removePacket(teamName));
        } catch (ReflectiveOperationException e) {
            disable(e);
        }
    }

    /** The client drops its teams when it disconnects, so the next join starts over. */
    void forget(UUID viewerId) {
        sentNames.remove(viewerId);
    }

    private Nms access() {
        if (unavailable) return null;
        Nms access = nms;
        if (access == null) {
            try {
                nms = access = new Nms();
            } catch (ReflectiveOperationException e) {
                disable(e);
            }
        }
        return access;
    }

    private void disable(ReflectiveOperationException e) {
        unavailable = true;
        LOG.warning("[Nametag] Vanilla names cannot be hidden on this server version: " + e);
    }

    private static final class Nms {
        private final Class<?> scoreboard = Class.forName("net.minecraft.world.scores.Scoreboard");
        private final Class<?> team = Class.forName("net.minecraft.world.scores.PlayerTeam");
        private final Class<?> visibility = Class.forName("net.minecraft.world.scores.Team$Visibility");
        private final Class<?> packet = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket");
        private final Class<?> action = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket$Action");
        private final Method send = Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl")
                .getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));

        Nms() throws ReflectiveOperationException {}

        private Object team(String name) throws ReflectiveOperationException {
            Object board = scoreboard.getConstructor().newInstance();
            Object result = team.getConstructor(scoreboard, String.class).newInstance(board, name);
            team.getMethod("setNameTagVisibility", visibility)
                    .invoke(result, visibility.getField("NEVER").get(null));
            return result;
        }

        @SuppressWarnings("unchecked")
        Object createPacket(String name, Collection<String> players) throws ReflectiveOperationException {
            Object result = team(name);
            ((Collection<String>) team.getMethod("getPlayers").invoke(result)).addAll(players);
            return packet.getMethod("createAddOrModifyPacket", team, boolean.class).invoke(null, result, true);
        }

        Object joinPacket(String name, String player) throws ReflectiveOperationException {
            return packet.getMethod("createPlayerPacket", team, String.class, action)
                    .invoke(null, team(name), player, action.getField("ADD").get(null));
        }

        Object removePacket(String name) throws ReflectiveOperationException {
            return packet.getMethod("createRemovePacket", team).invoke(null, team(name));
        }

        void send(Player viewer, Object message) throws ReflectiveOperationException {
            Object handle = viewer.getClass().getMethod("getHandle").invoke(viewer);
            Object connection = handle.getClass().getField("connection").get(handle);
            if (connection != null) send.invoke(connection, message);
        }
    }
}
