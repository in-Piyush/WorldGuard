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

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import org.bukkit.Location;
import org.bukkit.World;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Adapts locations like {@link BukkitAdapter}, but reuses the adapted worlds.
 *
 * <p>Protection checks adapt a location for every block, and each time
 * BukkitAdapter would create a new world with several references in it.</p>
 */
public final class Locations {

    // Replaced on every change. There are only a few worlds, so a search is faster than a map.
    private static volatile AdaptedWorld[] worlds = new AdaptedWorld[0];

    private Locations() {
    }

    /**
     * Create a WorldEdit location from a Bukkit location.
     *
     * @param location the Bukkit location
     * @return a WorldEdit location
     */
    public static com.sk89q.worldedit.util.Location adapt(Location location) {
        return new com.sk89q.worldedit.util.Location(adapt(location.getWorld()),
                BukkitAdapter.asVector(location), location.getYaw(), location.getPitch());
    }

    /**
     * Get a WorldEdit world for a Bukkit world.
     *
     * @param world the Bukkit world
     * @return a WorldEdit world
     */
    public static com.sk89q.worldedit.world.World adapt(World world) {
        for (AdaptedWorld entry : worlds) {
            if (entry.world.refersTo(world)) {
                return entry.adapted;
            }
        }
        return add(world);
    }

    private static synchronized com.sk89q.worldedit.world.World add(World world) {
        com.sk89q.worldedit.world.World adapted = BukkitAdapter.adapt(world);
        List<AdaptedWorld> newWorlds = new ArrayList<>();
        for (AdaptedWorld entry : worlds) {
            // Drop worlds that were unloaded
            if (!entry.world.refersTo(null) && !entry.world.refersTo(world)) {
                newWorlds.add(entry);
            }
        }
        newWorlds.add(new AdaptedWorld(new WeakReference<>(world), adapted));
        worlds = newWorlds.toArray(new AdaptedWorld[0]);
        return adapted;
    }

    private record AdaptedWorld(WeakReference<World> world, com.sk89q.worldedit.world.World adapted) {
    }

}
