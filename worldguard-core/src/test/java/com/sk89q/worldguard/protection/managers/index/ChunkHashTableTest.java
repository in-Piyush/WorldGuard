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
import com.sk89q.worldguard.protection.managers.RemovalStrategy;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class ChunkHashTableTest {

    private static final int MIN_Y = 0;
    private static final int MAX_Y = 255;
    private static final int QUERY_Y = 64;

    /**
     * Creates the backing index used in production, with {@code applyContaining}
     * failing the test so every query is guaranteed to be answered from the
     * chunk cache rather than silently falling back to the backing index.
     * {@code applyIntersecting} must keep working, as the chunk cache is
     * populated through it.
     */
    private static RegionIndex createBackingIndex() {
        return new PriorityRTreeIndex() {
            @Override
            public void applyContaining(BlockVector3 position, Predicate<ProtectedRegion> consumer) {
                fail("Query at " + position + " was not answered from the chunk cache");
            }
        };
    }
    private static ProtectedRegion polygon(String id, int... xz) {
        List<BlockVector2> points = new ArrayList<>();
        for (int i = 0; i < xz.length; i += 2) {
            points.add(BlockVector2.at(xz[i], xz[i + 1]));
        }
        return new ProtectedPolygonalRegion(id, points, MIN_Y, MAX_Y);
    }

    private static ProtectedRegion rectangle(String id, int minX, int minZ, int maxX, int maxZ) {
        return polygon(id, minX, minZ, maxX, minZ, maxX, maxZ, minX, maxZ);
    }

    private static ProtectedRegion cuboid(String id, int minX, int minZ, int maxX, int maxZ) {
        return new ProtectedCuboidRegion(id, BlockVector3.at(minX, MIN_Y, minZ), BlockVector3.at(maxX, MAX_Y, maxZ));
    }

    /**
     * Creates a table holding the given regions with the chunk cache loaded
     * for every chunk overlapping the given block range.
     */
    private static ChunkHashTable createTable(List<ProtectedRegion> regions,
                                              int minX, int minZ, int maxX, int maxZ) throws InterruptedException {
        ChunkHashTable table = new ChunkHashTable(createBackingIndex(), "test");
        table.addAll(regions);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                table.bias(BlockVector2.at(cx, cz));
            }
        }
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS), "Chunk enumeration did not finish in time");
        return table;
    }

    private static Set<String> applicable(ChunkHashTable table, int x, int y, int z) {
        Set<String> ids = new HashSet<>();
        table.applyContaining(BlockVector3.at(x, y, z), region -> ids.add(region.getId()));
        return ids;
    }

    private static Set<String> expected(List<ProtectedRegion> regions, int x, int y, int z) {
        Set<String> ids = new HashSet<>();
        BlockVector3 position = BlockVector3.at(x, y, z);
        for (ProtectedRegion region : regions) {
            if (region.contains(position)) {
                ids.add(region.getId());
            }
        }
        return ids;
    }

    private static void assertMatchesContains(ChunkHashTable table, List<ProtectedRegion> regions, int x, int z) {
        assertEquals(expected(regions, x, QUERY_Y, z), applicable(table, x, QUERY_Y, z),
                "Applicable regions at (" + x + ", " + QUERY_Y + ", " + z + ")");
    }

    @Test
    public void testPolygonMaxZEdgeOnChunkFirstRow() throws Exception {
        // Max Z edge at z = 16, the first row of chunk z = 1
        ProtectedRegion region = rectangle("poly", 0, 5, 10, 16);
        ChunkHashTable table = createTable(List.of(region), 0, 0, 15, 31);

        assertEquals(Set.of("poly"), applicable(table, 5, QUERY_Y, 16));
        assertEquals(Set.of("poly"), applicable(table, 5, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 5, QUERY_Y, 17));
    }

    @Test
    public void testPolygonMaxXEdgeOnChunkFirstRow() throws Exception {
        // Max X edge at x = 16, the first row of chunk x = 1
        ProtectedRegion region = rectangle("poly", 5, 0, 16, 10);
        ChunkHashTable table = createTable(List.of(region), 0, 0, 31, 15);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 5));
        assertEquals(Set.of("poly"), applicable(table, 15, QUERY_Y, 5));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 5));
    }

    @Test
    public void testPolygonMaxCornerOnChunkFirstBlock() throws Exception {
        // Both max edges on the first row of chunk (1, 1), meeting at its first block
        ProtectedRegion region = rectangle("poly", 5, 5, 16, 16);
        ChunkHashTable table = createTable(List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 10));
        assertEquals(Set.of("poly"), applicable(table, 10, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 17));
    }

    @Test
    public void testPolygonMaxEdgeOnChunkFirstRowNegativeCoordinates() throws Exception {
        // z = -848 is the first row of chunk z = -53
        ProtectedRegion region = rectangle("poly", -450, -861, -440, -848);
        ChunkHashTable table = createTable(List.of(region), -450, -861, -440, -840);

        assertEquals(Set.of("poly"), applicable(table, -445, 92, -848));
        assertEquals(Set.of("poly"), applicable(table, -445, 92, -849));
        assertEquals(Set.of(), applicable(table, -445, 92, -847));
    }

    @Test
    public void testPolygonEndingOnChunkLastRowDoesNotLeakIntoNextChunk() throws Exception {
        // Max edges at 15, the last row of chunk 0; the widened lookup of chunk 1 picks it up as a candidate
        ProtectedRegion region = rectangle("poly", 5, 5, 15, 15);
        ChunkHashTable table = createTable(List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("poly"), applicable(table, 15, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 15));
        assertEquals(Set.of(), applicable(table, 15, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 16));
    }

    @Test
    public void testCuboidMaxEdgeOnChunkFirstRow() throws Exception {
        ProtectedRegion region = cuboid("cuboid", 5, 5, 16, 16);
        ChunkHashTable table = createTable(List.of(region), 0, 0, 31, 31);

        assertEquals(Set.of("cuboid"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of("cuboid"), applicable(table, 5, QUERY_Y, 5));
        assertEquals(Set.of(), applicable(table, 17, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 4, QUERY_Y, 5));
    }

    @Test
    public void testRegionsMinEdgeOnChunkFirstRow() throws Exception {
        ProtectedRegion poly = rectangle("poly", 16, 16, 20, 20);
        ProtectedRegion cuboid = cuboid("cuboid", 32, 32, 36, 36);
        ChunkHashTable table = createTable(List.of(poly, cuboid), 0, 0, 47, 47);

        assertEquals(Set.of("poly"), applicable(table, 16, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 15, QUERY_Y, 16));
        assertEquals(Set.of(), applicable(table, 16, QUERY_Y, 15));
        assertEquals(Set.of("cuboid"), applicable(table, 32, QUERY_Y, 32));
        assertEquals(Set.of(), applicable(table, 31, QUERY_Y, 32));
        assertEquals(Set.of(), applicable(table, 32, QUERY_Y, 31));
    }

    @Test
    public void testApplicableRegionsMatchContainsAroundChunkBoundaries() throws Exception {
        List<ProtectedRegion> regions = Arrays.asList(
                // Edges on the first and last rows of chunks
                rectangle("first-row", -16, -16, 16, 16),
                rectangle("last-row", -17, -17, 15, 15),
                rectangle("first-row-neg", -48, -48, -32, -32),
                rectangle("small", 3, 20, 32, 25),
                // Diagonal edges and vertices on chunk boundaries
                polygon("triangle", 0, 0, 32, 0, 0, 32),
                polygon("diamond", -16, 0, 0, -16, 16, 0, 0, 16),
                polygon("concave", -40, 0, -16, 0, -16, 16, -24, 8, -32, 16, -40, 16),
                cuboid("cuboid", -16, 16, 0, 32),
                cuboid("cuboid-neg", -33, -33, -17, -17)
        );
        int min = -56;
        int max = 55;
        ChunkHashTable table = createTable(regions, min, min, max, max);

        for (int x = min; x <= max; x++) {
            for (int z = min; z <= max; z++) {
                assertMatchesContains(table, regions, x, z);
            }
        }
    }

    @Test
    public void testForgetAndChangeKeepChunksApart() throws Exception {
        // Coordinates whose signs and halves are easy to mix up in a packed key
        ProtectedRegion negativeX = cuboid("negative-x", -16, 0, -1, 15);
        ProtectedRegion negativeZ = cuboid("negative-z", 0, -16, 15, -1);
        ChunkHashTable table = createTable(List.of(negativeX, negativeZ), -16, -16, 15, 15);
        assertEquals(Set.of("negative-x"), applicable(table, -1, QUERY_Y, 0));
        assertEquals(Set.of("negative-z"), applicable(table, 0, QUERY_Y, -1));

        table.forget(BlockVector2.at(-1, -1));
        assertEquals(Set.of("negative-x"), applicable(table, -1, QUERY_Y, 0));

        table.remove("negative-x", RemovalStrategy.UNSET_PARENT_IN_CHILDREN);
        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
        assertEquals(Set.of(), applicable(table, -1, QUERY_Y, 0));
        assertEquals(Set.of("negative-z"), applicable(table, 0, QUERY_Y, -1));
    }

    @Test
    public void testQueriesWhileChunksLoadAndRegionsChange() throws Exception {
        ChunkHashTable table = new ChunkHashTable(new PriorityRTreeIndex(), "test");
        table.add(cuboid("always", 0, 0, 63, 63));

        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger misses = new AtomicInteger();
        List<Thread> readers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Thread reader = new Thread(() -> {
                for (int n = 0; !done.get(); n++) {
                    if (!applicable(table, n & 63, QUERY_Y, n >> 6 & 63).contains("always")) {
                        misses.incrementAndGet();
                    }
                }
            });
            readers.add(reader);
            reader.start();
        }
        for (int i = 0; i < 300; i++) {
            BlockVector2 chunk = BlockVector2.at(i & 3, i >> 2 & 3);
            table.forget(chunk);
            table.bias(chunk);
            table.add(cuboid("extra-" + i % 10, 0, 0, i & 63, 63));
        }
        done.set(true);
        for (Thread reader : readers) {
            reader.join();
        }
        assertEquals(0, misses.get());

        assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
        assertTrue(applicable(table, 0, QUERY_Y, 0).contains("extra-9"));
    }

    @Test
    public void testChunkIsEnumeratedByTheFirstQuery() {
        List<ProtectedRegion> regions = List.of(cuboid("a", 0, 0, 20, 20), rectangle("b", 10, 10, 40, 40));
        ChunkHashTable table = new ChunkHashTable(createBackingIndex(), "test");
        table.addAll(regions);
        table.bias(BlockVector2.at(0, 0));
        table.bias(BlockVector2.at(1, 1));

        // The backing index fails the test if it's asked
        for (int i = 0; i < 32; i++) {
            assertMatchesContains(table, regions, i, i);
        }

        // Without waiting for a background thread, used chunks and new ones know about the change
        ProtectedRegion added = cuboid("c", 5, 5, 60, 60);
        table.add(added);
        table.bias(BlockVector2.at(2, 2));
        List<ProtectedRegion> changed = List.of(regions.get(0), regions.get(1), added);
        for (int i = 0; i < 48; i++) {
            assertMatchesContains(table, changed, i, i);
        }
    }

    @Test
    public void testManyRegionsAreEnumeratedInTheBackground() throws Exception {
        List<ProtectedRegion> regions = new ArrayList<>();
        for (int i = 0; i < 1500; i++) {
            regions.add(cuboid("r" + i, i % 40 * 8, i / 40 * 8, i % 40 * 8 + 9, i / 40 * 8 + 9));
        }
        AtomicInteger indexQueries = new AtomicInteger();
        ChunkHashTable table = new ChunkHashTable(new PriorityRTreeIndex() {
            @Override
            public void applyContaining(BlockVector3 position, Predicate<ProtectedRegion> consumer) {
                indexQueries.incrementAndGet();
                super.applyContaining(position, consumer);
            }
        }, "test");
        table.addAll(regions);
        List<BlockVector2> chunks = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            chunks.add(BlockVector2.at(i & 7, i >> 3));
        }
        table.biasAll(chunks);

        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 128; i += 3) {
                for (int j = 0; j < 128; j += 5) {
                    assertMatchesContains(table, regions, i, j);
                }
            }
            assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
            if (round == 0) {
                indexQueries.set(0);
            } else if (round == 1) {
                assertEquals(0, indexQueries.get(), "Queries after the chunks were enumerated");
                regions.add(cuboid("late", 0, 0, 127, 127));
                table.add(regions.get(regions.size() - 1));
                assertTrue(table.awaitCompletion(30, TimeUnit.SECONDS));
            }
        }
        assertEquals(0, indexQueries.get(), "Queries after used chunks were enumerated again");
    }
}
