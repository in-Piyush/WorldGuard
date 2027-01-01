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

package com.sk89q.worldguard.bukkit.util;

import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import javax.annotation.Nullable;

/**
 * Runs work on the thread that owns the thing being worked on.
 *
 * <p>On Paper and Spigot there is one server thread and every caller is already on it, so tasks
 * run immediately. On Folia each region ticks on its own thread and touching an entity that
 * belongs to another region is an error, so tasks run immediately only when the current thread
 * owns the entity and are handed to the right scheduler otherwise.</p>
 */
public final class Schedulers {

    private Schedulers() {
    }

    private static boolean isFolia() {
        return WorldGuardPlugin.inst().isFolia();
    }

    /**
     * Returns whether the current thread may touch the given entity.
     *
     * @param entity the entity
     * @return true if it is safe to read and modify the entity now
     */
    public static boolean isOwned(Entity entity) {
        return !isFolia() || Bukkit.isOwnedByCurrentRegion(entity);
    }

    /**
     * Returns whether the current thread may touch the given chunk.
     *
     * @param world the world
     * @param chunkX the chunk X coordinate
     * @param chunkZ the chunk Z coordinate
     * @return true if it is safe to read and modify the chunk now
     */
    public static boolean isOwned(World world, int chunkX, int chunkZ) {
        return !isFolia() || Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    /**
     * Run a task on the thread that owns an entity. Runs immediately if that is this thread.
     *
     * @param entity the entity
     * @param task the task
     */
    public static void run(Entity entity, Runnable task) {
        run(entity, task, null);
    }

    /**
     * Run a task on the thread that owns an entity. Runs immediately if that is this thread.
     *
     * @param entity the entity
     * @param task the task
     * @param retired called instead of the task if the entity is removed before the task can run
     */
    public static void run(Entity entity, Runnable task, @Nullable Runnable retired) {
        if (isOwned(entity)) {
            task.run();
        } else if (entity.getScheduler().run(WorldGuardPlugin.inst(), ignored -> task.run(), retired) == null
                && retired != null) {
            retired.run();
        }
    }

    /**
     * Run a task on the thread that owns an entity after a delay.
     *
     * @param entity the entity
     * @param task the task
     * @param delayTicks the delay in ticks, at least one
     */
    public static void runLater(Entity entity, Runnable task, long delayTicks) {
        if (isFolia()) {
            entity.getScheduler().runDelayed(WorldGuardPlugin.inst(), ignored -> task.run(), null, delayTicks);
        } else {
            Bukkit.getScheduler().runTaskLater(WorldGuardPlugin.inst(), task, delayTicks);
        }
    }

    /**
     * Run a task once the player is alive again, checking every tick. Does nothing if the player leaves first.
     *
     * <p>Only for Folia, which has no respawn event.</p>
     *
     * @param player the player
     * @param task the task
     */
    public static void runWhenAlive(Player player, Runnable task) {
        player.getScheduler().runAtFixedRate(WorldGuardPlugin.inst(), scheduled -> {
            if (!player.isDead()) {
                scheduled.cancel();
                task.run();
            }
        }, null, 1, 1);
    }

    /**
     * Run a task that touches state shared by the whole server, such as world weather.
     *
     * @param task the task
     */
    public static void runGlobal(Runnable task) {
        if (!isFolia() || Bukkit.isGlobalTickThread()) {
            task.run();
        } else {
            Bukkit.getGlobalRegionScheduler().execute(WorldGuardPlugin.inst(), task);
        }
    }

    /**
     * Repeat a task that touches no entity, chunk or block.
     *
     * @param task the task
     * @param periodTicks the delay before the first run and between runs, in ticks
     */
    public static void repeatGlobal(Runnable task, long periodTicks) {
        if (isFolia()) {
            Bukkit.getGlobalRegionScheduler().runAtFixedRate(WorldGuardPlugin.inst(), ignored -> task.run(),
                    periodTicks, periodTicks);
        } else {
            Bukkit.getScheduler().scheduleSyncRepeatingTask(WorldGuardPlugin.inst(), task, periodTicks, periodTicks);
        }
    }
}
