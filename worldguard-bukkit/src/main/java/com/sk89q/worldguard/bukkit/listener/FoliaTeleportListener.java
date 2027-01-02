/*
 * WorldGuard, a suite of tools for Minecraft
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldGuard team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldguard.bukkit.listener;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.bukkit.util.Entities;
import com.sk89q.worldguard.bukkit.util.PaperInterop;
import com.sk89q.worldguard.bukkit.util.Schedulers;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import com.sk89q.worldguard.session.MoveType;
import com.sk89q.worldguard.session.Session;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

/**
 * Keeps teleport and respawn related flags working on Folia.
 *
 * <p>Folia moves players between regions without firing {@code PlayerTeleportEvent}, and respawns
 * them without firing {@code PlayerRespawnEvent}. There is nothing to cancel, so this notices that
 * a player has jumped since the last position their session knows about, and sends them back if the
 * regions involved would have refused the teleport.</p>
 */
public class FoliaTeleportListener extends AbstractListener {

    /** How often to look for players that were teleported but have not moved since, in ticks. */
    private static final long CHECK_INTERVAL = 10;

    /**
     * Every block a player walks or flies through updates their session, so a gap wider than this
     * means something else moved them. It is not zero because other plugins can cancel a move after
     * the session has accepted it.
     */
    private static final double MAX_GAP_SQUARED = 3 * 3;

    private final NamespacedKey returnLocationKey;
    private final Set<UUID> respawning = ConcurrentHashMap.newKeySet();
    private final Set<UUID> passengers = ConcurrentHashMap.newKeySet();

    public FoliaTeleportListener(WorldGuardPlugin plugin) {
        super(plugin);
        returnLocationKey = new NamespacedKey(plugin, "return-location");
    }

    @Override
    public void registerEvents() {
        super.registerEvents();

        if (getConfig().usePlayerMove) {
            Schedulers.repeatGlobal(() -> {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    Schedulers.run(player, () -> {
                        Location override = testUnseenTeleport(player, player.getLocation());
                        if (override != null) {
                            PaperInterop.teleportAsync(player, override);
                        }
                    });
                }
            }, CHECK_INTERVAL);
        }
    }

    /**
     * Test a teleport this plugin is about to perform, as there is no event that would do so.
     *
     * @param player the player
     * @param to the destination
     * @return false if the player's current or target regions forbid it
     */
    public static boolean testTeleport(LocalPlayer player, com.sk89q.worldedit.util.Location to) {
        return !getConfig().usePlayerTeleports
                || !getWorldConfig(player).useRegions
                || WorldGuard.getInstance().getPlatform().getSessionManager().get(player)
                        .testMoveTo(player, to, MoveType.TELEPORT) == null;
    }

    /**
     * Process a teleport that happened since the player's session was last updated, if there was one.
     *
     * @param player the player
     * @param current where the player is now
     * @return where the player has to go back to, or null if they can stay
     */
    @Nullable
    private Location testUnseenTeleport(Player player, Location current) {
        UUID id = player.getUniqueId();
        // Passengers that are not steering do not send movement. They are tested when they get off.
        if (respawning.contains(id) || player.isDead() || player.isInsideVehicle() || Entities.isNPC(player)) {
            return null;
        }

        LocalPlayer localPlayer = getPlugin().getSharedPlayer(player);
        Session session = WorldGuard.getInstance().getPlatform().getSessionManager().getIfPresent(localPlayer);
        com.sk89q.worldedit.util.Location lastValid = session == null ? null : session.getLastValidLocation();
        if (lastValid == null) {
            return null;
        }

        com.sk89q.worldedit.util.Location to = BukkitAdapter.adapt(current);
        boolean wasPassenger = passengers.remove(id);
        if (lastValid.getExtent().equals(to.getExtent())
                && lastValid.toVector().distanceSq(to.toVector()) <= MAX_GAP_SQUARED) {
            return null;
        }

        if (!getConfig().usePlayerTeleports || !getWorldConfig(current.getWorld()).useRegions) {
            return null;
        }

        com.sk89q.worldedit.util.Location override = session.testMoveTo(localPlayer, to,
                wasPassenger ? MoveType.MOVE : MoveType.TELEPORT);
        return override == null ? null : BukkitAdapter.adapt(override);
    }

    // Runs before PlayerMoveListener, which would otherwise treat the whole teleport as walking
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!getConfig().usePlayerMove) return;

        Location override = testUnseenTeleport(event.getPlayer(), event.getFrom());
        if (override != null) {
            event.setTo(override);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player player) {
            passengers.add(player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPearlHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof EnderPearl pearl) || !(pearl.getShooter() instanceof Player player)) {
            return;
        }
        if (Entities.isNPC(player) || !getConfig().usePlayerTeleports
                || !getWorldConfig(player.getWorld()).useRegions) {
            return;
        }

        LocalPlayer localPlayer = getPlugin().getSharedPlayer(player);
        if (WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(localPlayer, localPlayer.getWorld())) {
            return;
        }

        RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
        ApplicableRegionSet from = query.getApplicableRegions(localPlayer.getLocation());
        ApplicableRegionSet to = query.getApplicableRegions(BukkitAdapter.adapt(pearl.getLocation()));
        String message;
        if (!from.testState(localPlayer, Flags.ENDERPEARL)) {
            message = from.queryValue(localPlayer, Flags.EXIT_DENY_MESSAGE);
        } else if (!to.testState(localPlayer, Flags.ENDERPEARL)) {
            message = to.queryValue(localPlayer, Flags.ENTRY_DENY_MESSAGE);
        } else {
            return;
        }

        if (message != null && !message.isEmpty()) {
            player.sendMessage(message);
        }
        event.setCancelled(true);
        pearl.remove();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (Entities.isNPC(player)) return;

        LocalPlayer localPlayer = getPlugin().getSharedPlayer(player);
        com.sk89q.worldedit.util.Location spawn = !getWorldConfig(player.getWorld()).useRegions ? null
                : WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                        .queryValue(localPlayer.getLocation(), localPlayer, Flags.SPAWN_LOC);

        respawning.add(player.getUniqueId());
        Schedulers.runWhenAlive(player, () -> {
            if (spawn == null) {
                finishRespawn(player);
            } else {
                PaperInterop.teleportAsync(player, BukkitAdapter.adapt(spawn))
                        .whenComplete((success, error) -> finishRespawn(player));
            }
        });
    }

    private void finishRespawn(Player player) {
        if (getConfig().usePlayerMove) {
            LocalPlayer localPlayer = getPlugin().getSharedPlayer(player);
            WorldGuard.getInstance().getPlatform().getSessionManager().get(localPlayer)
                    .testMoveTo(localPlayer, localPlayer.getLocation(), MoveType.RESPAWN, true);
        }
        respawning.remove(player.getUniqueId());
    }

    /**
     * Put a leaving player at the given location when they next join.
     *
     * <p>A player that is leaving can't be teleported on Folia, as they would be added back to the
     * world after they have gone. The location is saved with the player so it survives a restart.</p>
     *
     * @param player the player
     * @param location the location
     */
    void returnOnJoin(Player player, Location location) {
        player.getPersistentDataContainer().set(returnLocationKey, PersistentDataType.STRING,
                location.getX() + ";" + location.getY() + ";" + location.getZ() + ";"
                        + location.getYaw() + ";" + location.getPitch() + ";" + location.getWorld().getName());
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PersistentDataContainer data = player.getPersistentDataContainer();
        String saved = data.get(returnLocationKey, PersistentDataType.STRING);
        if (saved == null) return;
        data.remove(returnLocationKey);

        String[] parts = saved.split(";", 6);
        World world = Bukkit.getWorld(parts[5]);
        if (world == null) return;
        Location location = new Location(world, Double.parseDouble(parts[0]), Double.parseDouble(parts[1]),
                Double.parseDouble(parts[2]), Float.parseFloat(parts[3]), Float.parseFloat(parts[4]));

        // The player is not fully in the world until this event is over
        Schedulers.runLater(player, () -> PaperInterop.teleportAsync(player, location).thenAccept(success -> {
            if (success) {
                WorldGuard.getInstance().getPlatform().getSessionManager().resetState(getPlugin().getSharedPlayer(player));
            }
        }), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        respawning.remove(id);
        passengers.remove(id);
    }
}
