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

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.RegionResultSet;
import com.sk89q.worldguard.protection.managers.RegionDifference;
import com.sk89q.worldguard.protection.managers.RemovalStrategy;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.util.RegionCollectionConsumer;
import com.sk89q.worldguard.util.concurrent.EvenMoreExecutors;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.annotation.Nullable;

/**
 * Maintains a hash table for each chunk containing a list of regions that
 * are contained within that chunk, allowing for fast spatial lookup.
 */
public class ChunkHashTable implements ConcurrentRegionIndex {

    /**
     * Chunks with more regions than this are left to the query cache, which
     * doesn't have to check every region again.
     */
    private static final int MAX_SHARED_REGIONS = 16;

    private final String name;
    private ListeningExecutorService executor = createExecutor();
    // Only changed while holding the lock, but read without it
    private volatile ConcurrentMap<Long, ChunkState> states = new ConcurrentHashMap<>();
    private final RegionIndex index;
    private final Object lock = new Object();

    /**
     * Create a new instance.
     *
     * @param index the index
     * @param name
     */
    public ChunkHashTable(RegionIndex index, String name) {
        checkNotNull(index);
        this.index = index;
        this.name = name;
    }

    /**
     * Create an executor.
     *
     * @return an executor service
     */
    private ListeningExecutorService createExecutor() {
        return MoreExecutors.listeningDecorator(EvenMoreExecutors.newBoundedCachedThreadPool(0, 4, Integer.MAX_VALUE,
                "ShyamGuard Region Chunk Table - " + name));
    }

    /**
     * Get a state object at the given position.
     *
     * @param position the position
     * @param create true to create an entry if one does not exist
     * @return a chunk state object, or {@code null} (only if {@code create} is false)
     */
    @Nullable
    private ChunkState get(BlockVector2 position, boolean create) {
        long key = toKey(position.x(), position.z());
        ChunkState state = states.get(key);
        if (state == null && create) {
            synchronized (lock) {
                state = states.get(key);
                if (state == null) {
                    state = new ChunkState(position);
                    states.put(key, state);
                    executor.submit(new EnumerateRegions(position));
                }
            }
        }
        return state;
    }

    private static long toKey(int x, int z) {
        // Long.hashCode() XORs both halves, so neighboring chunks would all collide if they weren't mixed.
        // Multiplying by an odd number keeps the keys unique.
        return ((long) x << 32 | z & 0xFFFFFFFFL) * 0x9E3779B97F4A7C15L;
    }

    /**
     * Get a state at the given position or create a new entry if one does
     * not exist.
     *
     * @param position the position
     * @return a state
     */
    private ChunkState getOrCreate(BlockVector2 position) {
        return get(position, true);
    }

    /**
     * Clear the current hash table and rebuild it in the background.
     */
    private void rebuild() {
        synchronized (lock) {
            ListeningExecutorService previousExecutor = executor;
            ConcurrentMap<Long, ChunkState> newStates = new ConcurrentHashMap<>();

            previousExecutor.shutdownNow();
            executor = createExecutor();

            List<BlockVector2> positions = new ArrayList<>();
            for (ChunkState state : states.values()) {
                BlockVector2 position = state.getPosition();
                positions.add(position);
                newStates.put(toKey(position.x(), position.z()), new ChunkState(position));
            }
            states = newStates;

            if (!positions.isEmpty()) {
                executor.submit(new EnumerateRegions(positions));
            }
        }
    }

    /**
     * Waits until all currently executing background tasks complete.
     *
     * @param timeout the maximum time to wait
     * @param unit the time unit of the timeout argument
     * @return {@code true} if this executor terminated and
     *         {@code false} if the timeout elapsed before termination
     * @throws InterruptedException on interruption
     */
    public boolean awaitCompletion(long timeout, TimeUnit unit) throws InterruptedException {
        ListeningExecutorService previousExecutor;
        synchronized (lock) {
            previousExecutor = executor;
            executor = createExecutor();
        }
        previousExecutor.shutdown();
        return previousExecutor.awaitTermination(timeout, unit);
    }

    @Override
    public void bias(BlockVector2 chunkPosition) {
        checkNotNull(chunkPosition);
        getOrCreate(chunkPosition);
    }

    @Override
    public void biasAll(Collection<BlockVector2> chunkPositions) {
        synchronized (lock) {
            for (BlockVector2 position : chunkPositions) {
                bias(position);
            }
        }
    }

    @Override
    public void forget(BlockVector2 chunkPosition) {
        checkNotNull(chunkPosition);
        synchronized (lock) {
            states.remove(toKey(chunkPosition.x(), chunkPosition.z()));
        }
    }

    @Override
    public void forgetAll() {
        synchronized (lock) {
            executor.shutdownNow();
            states = new ConcurrentHashMap<>();
            executor = createExecutor();
        }
    }

    @Override
    public void add(ProtectedRegion region) {
        index.add(region);
        rebuild();
    }

    @Override
    public void addAll(Collection<ProtectedRegion> regions) {
        index.addAll(regions);
        rebuild();
    }

    @Override
    public Set<ProtectedRegion> remove(String id, RemovalStrategy strategy) {
        Set<ProtectedRegion> removed = index.remove(id, strategy);
        rebuild();
        return removed;
    }

    @Override
    public boolean contains(String id) {
        return index.contains(id);
    }

    @Nullable
    @Override
    public ProtectedRegion get(String id) {
        return index.get(id);
    }

    @Override
    public void apply(Predicate<ProtectedRegion> consumer) {
        index.apply(consumer);
    }

    @Override
    public void applyContaining(BlockVector3 position, Predicate<ProtectedRegion> consumer) {
        checkNotNull(position);
        checkNotNull(consumer);

        ChunkState state = states.get(toKey(position.x() >> 4, position.z() >> 4));
        ChunkRegions regions = state != null ? state.getRegions() : null;

        if (regions != null) {
            for (ProtectedRegion region : regions.regions) {
                if (region.contains(position)) {
                    consumer.test(region);
                }
            }
        } else {
            index.applyContaining(position, consumer);
        }
    }

    @Nullable
    @Override
    public ApplicableRegionSet getSharedResult(BlockVector3 position) {
        ChunkState state = states.get(toKey(position.x() >> 4, position.z() >> 4));
        ChunkRegions regions = state != null ? state.getRegions() : null;
        return regions != null ? regions.getSharedResult(position) : null;
    }

    @Override
    public void applyIntersecting(ProtectedRegion region, Predicate<ProtectedRegion> consumer) {
        index.applyIntersecting(region, consumer);
    }

    @Override
    public int size() {
        return index.size();
    }

    @Override
    public RegionDifference getAndClearDifference() {
        return index.getAndClearDifference();
    }

    @Override
    public void setDirty(RegionDifference difference) {
        index.setDirty(difference);
    }

    @Override
    public Collection<ProtectedRegion> values() {
        return index.values();
    }

    @Override
    public boolean isDirty() {
        return index.isDirty();
    }

    @Override
    public void setDirty(boolean dirty) {
        index.setDirty(dirty);
    }

    /**
     * A task to enumerate the regions for a list of provided chunks.
     */
    private class EnumerateRegions implements Runnable {
        private final List<BlockVector2> positions;

        private EnumerateRegions(BlockVector2 position) {
            this(Arrays.asList(checkNotNull(position)));
        }

        private EnumerateRegions(List<BlockVector2> positions) {
            checkNotNull(positions);
            checkArgument(!positions.isEmpty(), "List of positions can't be empty");
            this.positions = positions;
        }

        @Override
        public void run() {
            for (BlockVector2 position : positions) {
                ChunkState state = get(position, false);

                if (state != null) {
                    List<ProtectedRegion> regions = new ArrayList<>();
                    ProtectedRegion chunkRegion = new ProtectedCuboidRegion(
                            "_",
                            position.multiply(16).subtract(1, 1).toBlockVector3(Integer.MIN_VALUE),
                            position.add(1, 1).multiply(16).toBlockVector3(Integer.MAX_VALUE));
                    index.applyIntersecting(chunkRegion, new RegionCollectionConsumer(regions, false));
                    Collections.sort(regions);

                    state.setRegions(new ChunkRegions(regions, index.get(ProtectedRegion.GLOBAL_REGION)));

                    if (Thread.currentThread().isInterrupted()) {
                        return;
                    }
                }
            }
        }
    }

    /**
     * Stores a cache of region data for a chunk.
     */
    private class ChunkState {
        private final BlockVector2 position;
        @Nullable
        private volatile ChunkRegions regions;

        private ChunkState(BlockVector2 position) {
            this.position = position;
        }

        public BlockVector2 getPosition() {
            return position;
        }

        @Nullable
        public ChunkRegions getRegions() {
            return regions;
        }

        public void setRegions(ChunkRegions regions) {
            this.regions = regions;
        }
    }

    /**
     * The regions in a chunk. Any change to the index replaces this object.
     */
    private static class ChunkRegions {
        private final ProtectedRegion[] regions;
        @Nullable
        private final ProtectedRegion globalRegion;
        // Results with only the region at the same index, and the empty result at the end. They are
        // immutable, so it doesn't matter if several threads create the same one.
        private final RegionResultSet[] results;

        private ChunkRegions(List<ProtectedRegion> regions, @Nullable ProtectedRegion globalRegion) {
            this.regions = regions.toArray(new ProtectedRegion[0]);
            this.globalRegion = globalRegion;
            this.results = new RegionResultSet[this.regions.length + 1];
        }

        @Nullable
        private RegionResultSet getSharedResult(BlockVector3 position) {
            int length = regions.length;
            if (length > MAX_SHARED_REGIONS) {
                return null;
            }

            int found = length;
            for (int i = 0; i < length; i++) {
                if (regions[i].contains(position)) {
                    if (found != length || regions[i].getParent() != null) {
                        return null;
                    }
                    found = i;
                }
            }

            RegionResultSet result = results[found];
            if (result == null) {
                List<ProtectedRegion> applicable = found == length ? ImmutableList.of() : ImmutableList.of(regions[found]);
                results[found] = result = new RegionResultSet(applicable, globalRegion, true);
            }
            return result;
        }
    }

    /**
     * A factory for instances of {@code ChunkHashCache}.
     */
    public static class Factory implements Function<String, ChunkHashTable> {
        private final Function<String, ? extends ConcurrentRegionIndex> supplier;

        public Factory(Function<String, ? extends ConcurrentRegionIndex> supplier) {
            checkNotNull(supplier);
            this.supplier = supplier;
        }

        @Override
        public ChunkHashTable apply(String name) {
            return new ChunkHashTable(supplier.apply(name), name);
        }
    }

}
