package fr.elias.oessentials.holograms.internal.hologram.version;

import fr.elias.oessentials.holograms.internal.OHolograms;
import fr.elias.oessentials.holograms.internal.api.data.BlockHologramData;
import fr.elias.oessentials.holograms.internal.api.data.DisplayHologramData;
import fr.elias.oessentials.holograms.internal.api.data.HologramData;
import fr.elias.oessentials.holograms.internal.api.data.ItemHologramData;
import fr.elias.oessentials.holograms.internal.api.data.TextHologramData;
import fr.elias.oessentials.holograms.internal.api.events.HologramHideEvent;
import fr.elias.oessentials.holograms.internal.api.events.HologramShowEvent;
import fr.elias.oessentials.holograms.internal.api.hologram.Hologram;
import fr.elias.oessentials.holograms.internal.nms.NmsBridgeLoader;
import fr.elias.oessentials.holograms.internal.nms.NmsHologramBridge;
import fr.elias.oessentials.platform.scheduling.OreScheduler;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.Collection;
import java.util.UUID;

/**
 * Hologram backed by a server-side display entity.
 * <p>
 * On Folia the display belongs to the region it stands in, and each player to theirs. Work on the
 * display is therefore handed to the display's region, and work on a player to the player's region.
 * Showing or hiding needs both at once, so it only happens while one region owns the two; otherwise
 * it is left to the next periodic visibility check. On Paper everything still runs inline.
 */
public final class HologramImpl extends Hologram {

    private static final @Nullable NmsHologramBridge TEXT_BRIDGE = loadTextBridge();
    // Volatile: read from the regions of the players looking at the hologram.
    private volatile @Nullable UUID entityUuid;
    private volatile int entityId = -1;

    public HologramImpl(@NotNull final HologramData data) {
        super(data);
    }

    @Override
    public int getEntityId() {
        return entityId;
    }

    @Override
    @SuppressWarnings("removal")
    public @Nullable Display getDisplayEntity() {
        Entity entity = resolveEntity();
        return entity instanceof Display display ? display : null;
    }

    @Override
    protected void create() {
        final Location location = normalizedDisplayLocation();
        if (location.getWorld() == null || !location.isWorldLoaded()) {
            return;
        }

        if (getDisplayEntity() != null) {
            update();
            return;
        }
        if (!OreScheduler.owns(location)) {
            OreScheduler.runAtLocation(OHolograms.get().getPlugin(), location, this::create);
            return;
        }

        removeStaleDisplays(location);
        final Display display = switch (data.getType()) {
            case TEXT -> (Display) location.getWorld().spawnEntity(location, EntityType.TEXT_DISPLAY);
            case ITEM -> (Display) location.getWorld().spawnEntity(location, EntityType.ITEM_DISPLAY);
            case BLOCK -> (Display) location.getWorld().spawnEntity(location, EntityType.BLOCK_DISPLAY);
        };
        entityUuid = display.getUniqueId();
        entityId = display.getEntityId();

        display.setPersistent(false);
        display.addScoreboardTag("oe_hologram");
        display.addScoreboardTag("oe_hologram:" + data.getName().toLowerCase());

        update();
    }

    @Override
    protected void delete() {
        Entity entity = resolveEntity();
        if (entity != null) {
            if (OreScheduler.owns(entity)) {
                entity.remove();
            } else {
                OreScheduler.runForEntity(OHolograms.get().getPlugin(), entity, entity::remove);
            }
        }
        entityUuid = null;
        entityId = -1;
    }

    @Override
    protected void update() {
        final Display display = getDisplayEntity();
        if (display == null) {
            return;
        }
        if (!OreScheduler.owns(display)) {
            OreScheduler.runForEntity(OHolograms.get().getPlugin(), display, this::update);
            return;
        }

        final Location location = normalizedDisplayLocation();
        if (location.getWorld() == null || !location.isWorldLoaded()) {
            return;
        }

        if (!OreScheduler.isFolia()) {
            display.teleport(location);
        }

        if (data instanceof TextHologramData textData && display instanceof TextDisplay textDisplay) {
            textDisplay.text(getShownText(null));

            final Color background = textData.getBackground();
            if (background == null) {
                textDisplay.setDefaultBackground(true);
            } else if (background == Hologram.TRANSPARENT) {
                textDisplay.setDefaultBackground(false);
                textDisplay.setBackgroundColor(Color.fromARGB(0));
            } else {
                textDisplay.setDefaultBackground(false);
                textDisplay.setBackgroundColor(background);
            }

            textDisplay.setShadowed(textData.hasTextShadow());
            textDisplay.setSeeThrough(textData.isSeeThrough());
            textDisplay.setLineWidth(Hologram.LINE_WIDTH);
            textDisplay.setAlignment(textData.getTextAlignment());
        } else if (data instanceof ItemHologramData itemData && display instanceof ItemDisplay itemDisplay) {
            itemDisplay.setItemStack(itemData.getItemStack());
        } else if (data instanceof BlockHologramData blockData && display instanceof BlockDisplay blockDisplay) {
            blockDisplay.setBlock(blockData.getBlock().createBlockData());
        }

        if (data instanceof DisplayHologramData displayData) {
            display.setBillboard(displayData.getBillboard());
            display.setBrightness(displayData.getBrightness());
            display.setShadowRadius(displayData.getShadowRadius());
            display.setShadowStrength(displayData.getShadowStrength());
            display.setInterpolationDuration(displayData.getInterpolationDuration());
            display.setTeleportDuration(0);
            display.setViewRange(displayData.getVisibilityDistance());
            display.setTransformation(new Transformation(
                    displayData.getTranslation(),
                    new Quaternionf(),
                    displayData.getScale(),
                    new Quaternionf()
            ));
        }

        // Last on Folia: a move to another region takes the display away from this thread.
        if (OreScheduler.isFolia() && !display.getLocation().equals(location)) {
            display.teleportAsync(location);
        }
    }

    @Override
    protected boolean show(@NotNull final Player player) {
        if (!OreScheduler.owns(player)) {
            OreScheduler.runForEntity(OHolograms.get().getPlugin(), player, () -> show(player));
            return false;
        }

        Display display = getDisplayEntity();
        if (display == null ? !OreScheduler.owns(normalizedDisplayLocation()) : !OreScheduler.owns(display)) {
            // Another region has the hologram, so this player is too far to see it yet.
            return false;
        }

        if (!new HologramShowEvent(this, player).callEvent()) {
            return false;
        }

        display = getDisplayEntity();
        if (display == null) {
            create();
            display = getDisplayEntity();
        } else {
            update();
        }

        final Entity entity = display;
        if (entity == null) {
            OHolograms.get().getPlugin().getLogger().warning(
                    "[Holograms] Cannot show hologram at " + data.getLocation()
                    + ": world is not loaded or entity creation failed.");
            return false;
        }

        player.showEntity(OHolograms.get().getPlugin(), entity);
        viewers.add(player.getUniqueId());
        refresh(player);
        return true;
    }

    @Override
    protected boolean hide(@NotNull final Player player) {
        if (!OreScheduler.owns(player)) {
            OreScheduler.runForEntity(OHolograms.get().getPlugin(), player, () -> hide(player));
            return false;
        }

        if (!new HologramHideEvent(this, player).callEvent()) {
            return false;
        }

        final Entity entity = resolveEntity();
        if (entity == null) {
            viewers.remove(player.getUniqueId());
            return false;
        }
        if (!OreScheduler.owns(entity)) {
            // Too far to be on the player's screen. If they come back without being allowed to see
            // it, forceUpdateShownStateFor hides the entity then.
            viewers.remove(player.getUniqueId());
            return true;
        }

        player.hideEntity(OHolograms.get().getPlugin(), entity);
        viewers.remove(player.getUniqueId());
        return true;
    }

    @Override
    protected void refresh(@NotNull final Player player) {
        if (!isViewer(player)) {
            return;
        }
        if (!OreScheduler.owns(player)) {
            OreScheduler.runForEntity(OHolograms.get().getPlugin(), player, () -> refresh(player));
            return;
        }

        Display display = getDisplayEntity();
        if (display == null) {
            viewers.remove(player.getUniqueId());
            if (shouldShowTo(player)) {
                show(player);
            }
            return;
        }
        if (!OreScheduler.owns(display)) {
            return;
        }

        if (display instanceof TextDisplay textDisplay) {
            final var baseText = getShownText(null);
            final var playerText = getShownText(player);
            textDisplay.text(baseText);
            if (TEXT_BRIDGE != null && playerText != null && !playerText.equals(baseText)) {
                TEXT_BRIDGE.sendTextDisplayText(player, display.getEntityId(), playerText);
            }
        }

        if (!player.canSee(display)) {
            player.showEntity(OHolograms.get().getPlugin(), display);
        }
    }

    @Override
    public void forceUpdateShownStateFor(@NotNull Player player) {
        if (!OreScheduler.owns(player)) {
            OreScheduler.runForEntity(OHolograms.get().getPlugin(), player, () -> forceUpdateShownStateFor(player));
            return;
        }

        if (isViewer(player) && resolveEntity() == null) {
            viewers.remove(player.getUniqueId());
        }

        super.forceUpdateShownStateFor(player);

        // Displays are visible by default, and hide() cannot reach one that another region owns.
        if (OreScheduler.isFolia() && !isViewer(player)) {
            Entity entity = resolveEntity();
            if (entity != null && OreScheduler.owns(entity) && player.canSee(entity)) {
                player.hideEntity(OHolograms.get().getPlugin(), entity);
            }
        }
    }

    private @Nullable Entity resolveEntity() {
        final UUID uuid = entityUuid;
        if (uuid == null) {
            return null;
        }
        return org.bukkit.Bukkit.getEntity(uuid);
    }

    private @NotNull Location normalizedDisplayLocation() {
        Location location = data.getLocation().clone();
        location.setYaw(0.0f);
        location.setPitch(0.0f);
        return location;
    }

    private void removeStaleDisplays(@NotNull Location location) {
        if (location.getWorld() == null) {
            return;
        }

        Collection<Entity> nearby = location.getWorld().getNearbyEntities(location, 0.2, 0.2, 0.2);
        for (Entity entity : nearby) {
            if (!(entity instanceof Display display)) {
                continue;
            }
            if (entity.getType() != expectedEntityType()) {
                continue;
            }
            entity.remove();
        }
    }

    private @NotNull EntityType expectedEntityType() {
        return switch (data.getType()) {
            case TEXT -> EntityType.TEXT_DISPLAY;
            case ITEM -> EntityType.ITEM_DISPLAY;
            case BLOCK -> EntityType.BLOCK_DISPLAY;
        };
    }

    private static @Nullable NmsHologramBridge loadTextBridge() {
        try {
            return NmsBridgeLoader.loadOrThrow();
        } catch (Throwable t) {
            OHolograms.get().getPlugin().getLogger().warning(
                    "[Holograms] Failed to load NMS text bridge: " + t.getMessage()
                    + " — per-player text placeholders will be disabled.");
            return null;
        }
    }
}




