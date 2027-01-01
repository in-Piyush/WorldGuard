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

package com.sk89q.worldguard.protection.managers.index;

import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.domains.Association;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.association.Associables;
import com.sk89q.worldguard.protection.association.RegionAssociable;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.SimpleFlagRegistry;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.RemovalStrategy;
import com.sk89q.worldguard.protection.managers.storage.MemoryRegionDatabase;
import com.sk89q.worldguard.protection.regions.GlobalProtectedRegion;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionQuery.QueryOption;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SharedResultTest {

    private static final int SIZE = 64;
    private static final StateFlag[] FLAGS = {Flags.BUILD, Flags.PVP, Flags.PASSTHROUGH, Flags.TNT};
    private static final RegionAssociable[] SUBJECTS = {
            Associables.constant(Association.NON_MEMBER), Associables.constant(Association.MEMBER), Associables.constant(Association.OWNER)};

    private ChunkHashTable table;

    private RegionManager createManager() {
        return new RegionManager(new MemoryRegionDatabase(), name -> table = new ChunkHashTable(new PriorityRTreeIndex(), name), new SimpleFlagRegistry());
    }

    private void loadChunks(RegionManager manager) throws InterruptedException {
        for (int x = 0; x < SIZE >> 4; x++) {
            for (int z = 0; z < SIZE >> 4; z++) {
                manager.loadChunk(BlockVector2.at(x, z));
            }
        }
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
    }

    private static ProtectedRegion cuboid(String id, int x, int z, int size) {
        return new ProtectedCuboidRegion(id, BlockVector3.at(x, 0, z), BlockVector3.at(x + size, 10, z + size));
    }

    private static StateFlag.State randomState(Random random) {
        return switch (random.nextInt(3)) {
            case 0 -> StateFlag.State.ALLOW;
            case 1 -> StateFlag.State.DENY;
            default -> null;
        };
    }

    private static void randomize(ProtectedRegion region, Random random) {
        for (StateFlag flag : FLAGS) {
            region.setFlag(flag, randomState(random));
        }
        if (random.nextBoolean()) {
            region.getMembers().addPlayer(UUID.randomUUID());
        }
    }

    @Test
    public void testSameAsQuery() throws Exception {
        Random random = new Random(7);
        int shared = 0;
        for (int round = 0; round < 60; round++) {
            RegionManager manager = createManager();
            List<ProtectedRegion> regions = new ArrayList<>();
            for (int i = 0; i < random.nextInt(25); i++) {
                ProtectedRegion region = cuboid("r" + i, random.nextInt(SIZE), random.nextInt(SIZE), random.nextInt(20));
                region.setPriority(random.nextInt(3));
                randomize(region, random);
                if (i > 0 && random.nextInt(5) == 0) {
                    region.setParent(regions.get(random.nextInt(i)));
                }
                regions.add(region);
            }
            if (random.nextBoolean()) {
                ProtectedRegion global = new GlobalProtectedRegion(ProtectedRegion.GLOBAL_REGION);
                randomize(global, random);
                regions.add(global);
            }
            manager.setRegions(regions);
            loadChunks(manager);

            for (int x = 0; x < SIZE; x++) {
                for (int z = 0; z < SIZE; z++) {
                    BlockVector3 position = BlockVector3.at(x, 5, z);
                    ApplicableRegionSet actual = manager.getSharedResult(position);
                    if (actual == null) {
                        continue;
                    }
                    shared++;
                    for (QueryOption option : QueryOption.values()) {
                        ApplicableRegionSet expected = manager.getApplicableRegions(position, option);
                        assertEquals(new HashSet<>(expected.getRegions()), new HashSet<>(actual.getRegions()));
                        for (RegionAssociable subject : SUBJECTS) {
                            for (StateFlag flag : FLAGS) {
                                assertEquals(expected.queryState(subject, flag), actual.queryState(subject, flag), flag.getName());
                            }
                        }
                    }
                }
            }
        }
        assertTrue(shared > 10000, "Only " + shared + " positions were compared");
    }

    @Test
    public void testFollowsChanges() throws Exception {
        RegionManager manager = createManager();
        ProtectedRegion region = cuboid("region", 0, 0, 5);
        manager.addRegion(region);
        loadChunks(manager);
        BlockVector3 inside = BlockVector3.at(1, 5, 1);
        BlockVector3 outside = BlockVector3.at(8, 5, 8);
        RegionAssociable subject = SUBJECTS[0];

        ApplicableRegionSet result = manager.getSharedResult(inside);
        assertNotNull(result);
        assertSame(result, manager.getSharedResult(BlockVector3.at(2, 5, 2)));
        assertEquals(1, result.size());
        assertEquals(0, manager.getSharedResult(outside).size());

        // Flags are read when they are queried
        region.setFlag(Flags.PVP, StateFlag.State.DENY);
        assertEquals(StateFlag.State.DENY, manager.getSharedResult(inside).queryState(subject, Flags.PVP));

        // A new global region is used everywhere
        ProtectedRegion global = new GlobalProtectedRegion(ProtectedRegion.GLOBAL_REGION);
        global.setFlag(Flags.PVP, StateFlag.State.DENY);
        manager.addRegion(global);
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
        assertEquals(StateFlag.State.DENY, manager.getSharedResult(outside).queryState(subject, Flags.PVP));

        // A parent has to be combined
        ProtectedRegion parent = cuboid("parent", 40, 40, 5);
        region.setParent(parent);
        assertNull(manager.getSharedResult(inside));
        region.clearParent();

        manager.removeRegion("region", RemovalStrategy.UNSET_PARENT_IN_CHILDREN);
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
        assertEquals(0, manager.getSharedResult(inside).size());
    }

}
