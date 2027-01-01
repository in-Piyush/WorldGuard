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

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.ApplicableRegionSet;

import java.util.concurrent.ConcurrentMap;

import javax.annotation.Nullable;

/**
 * An implementation of a region index that supports concurrent access.
 *
 * <p>The mechanics of concurrent access should be similar to that of
 * {@link ConcurrentMap}. Spatial queries can lag behind changes on the data
 * for brief periods of time.</p>
 */
public interface ConcurrentRegionIndex extends RegionIndex {

    /**
     * Get a prepared result for a position that is in no region, or in exactly
     * one region without a parent. Such a result is the same for all positions
     * and query options, so it can be shared.
     *
     * @param position the position
     * @return the result, or null if the regions have to be queried
     */
    @Nullable
    default ApplicableRegionSet getSharedResult(BlockVector3 position) {
        return null;
    }

}
