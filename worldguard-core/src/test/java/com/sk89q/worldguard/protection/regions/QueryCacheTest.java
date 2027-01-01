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

package com.sk89q.worldguard.protection.regions;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.world.NullWorld;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.registry.SimpleFlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.index.PriorityRTreeIndex;
import com.sk89q.worldguard.protection.managers.storage.MemoryRegionDatabase;
import com.sk89q.worldguard.protection.regions.RegionQuery.QueryOption;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

public class QueryCacheTest {

    private static final int[][] ORDERS = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};

    private RegionManager manager;

    @BeforeEach
    public void setUp() throws Exception {
        manager = new RegionManager(new MemoryRegionDatabase(), new PriorityRTreeIndex.Factory(), new SimpleFlagRegistry());

        // x = 0: nothing, x = 10: one region, x = 20: a child outside its parent, x = 30: three regions
        ProtectedRegion parent = cuboid("parent", 100, 0);
        ProtectedRegion child = cuboid("child", 20, 0);
        child.setParent(parent);
        ProtectedRegion nested = cuboid("nested", 30, 0);
        nested.setParent(cuboid("outer", 30, 0));
        for (ProtectedRegion region : List.of(cuboid("single", 10, 0), parent, child, nested,
                nested.getParent(), cuboid("important", 30, 5))) {
            manager.addRegion(region);
        }
    }

    private static ProtectedRegion cuboid(String id, int x, int priority) {
        ProtectedRegion region = new ProtectedCuboidRegion(id, BlockVector3.at(x, 0, 0), BlockVector3.at(x + 5, 10, 5));
        region.setPriority(priority);
        return region;
    }

    private static List<String> ids(ApplicableRegionSet set) {
        List<String> ids = new ArrayList<>();
        set.forEach(region -> ids.add(region.getId()));
        return ids;
    }

    @Test
    public void testResultDoesNotDependOnQueryOrder() {
        for (int x : new int[] {0, 10, 20, 30}) {
            Location location = new Location(NullWorld.getInstance(), x, 1, 1);
            for (int[] order : ORDERS) {
                QueryCache cache = new QueryCache();
                for (int ordinal : order) {
                    QueryOption option = QueryOption.values()[ordinal];
                    List<String> expected = ids(manager.getApplicableRegions(location.toVector().toBlockPoint(), option));
                    List<String> actual = ids(cache.queryContains(manager, location, option));
                    if (option == QueryOption.NONE) { // has no defined order
                        Collections.sort(expected);
                        Collections.sort(actual);
                    }
                    assertEquals(expected, actual, option + " at " + x);
                }
            }
        }
    }

    @Test
    public void testParentsAreOnlyAddedWhenAskedFor() {
        QueryCache cache = new QueryCache();
        Location location = new Location(NullWorld.getInstance(), 20, 1, 1);
        assertEquals(List.of("child", "parent"), ids(cache.queryContains(manager, location, QueryOption.COMPUTE_PARENTS)));
        assertEquals(List.of("child"), ids(cache.queryContains(manager, location, QueryOption.NONE)));
        assertEquals(List.of("child"), ids(cache.queryContains(manager, location, QueryOption.SORT)));
    }

    @Test
    public void testResultIsKeptUntilInvalidated() {
        QueryCache cache = new QueryCache();
        Location location = new Location(NullWorld.getInstance(), 0, 1, 1);
        ApplicableRegionSet first = cache.queryContains(manager, location, QueryOption.COMPUTE_PARENTS);
        assertSame(first, cache.queryContains(manager, location, QueryOption.COMPUTE_PARENTS));

        manager.addRegion(cuboid("new", 0, 0));
        cache.invalidateAll();
        ApplicableRegionSet second = cache.queryContains(manager, location, QueryOption.COMPUTE_PARENTS);
        assertNotSame(first, second);
        assertEquals(List.of("new"), ids(second));
    }
}
