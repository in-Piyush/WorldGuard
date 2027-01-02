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

package com.sk89q.worldguard.session;

import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.formatting.text.TextComponent;
import com.sk89q.worldedit.util.formatting.text.format.TextColor;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.config.ConfigurationManager;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.StateFlag.State;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import com.sk89q.worldguard.session.handler.Handler;
import com.sk89q.worldguard.util.Locations;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Keeps session information on a player.
 */
public class Session {

    /**
     * Whether a type of handler does anything when it's ticked.
     */
    private static final ClassValue<Boolean> TICKS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("tick", LocalPlayer.class, ApplicableRegionSet.class).getDeclaringClass() != Handler.class;
            } catch (ReflectiveOperationException | LinkageError e) {
                return true;
            }
        }
    };
    private static final long ACCESS_PRECISION = TimeUnit.SECONDS.toNanos(1);

    private final SessionManager manager;
    private volatile boolean disableBypass;
    private final HashMap<Class<?>, Handler> handlers = Maps.newLinkedHashMap();
    // The values of the map above, which are iterated for every move, hit and tick
    private volatile Handler[] allHandlers = new Handler[0];
    private volatile Handler[] tickingHandlers = new Handler[0];
    private volatile long lastAccess = System.nanoTime();
    @Nullable
    private volatile CachedBypass cachedBypass;
    private volatile Location lastValid;
    private volatile Set<ProtectedRegion> lastRegionSet;
    private final AtomicBoolean needRefresh = new AtomicBoolean(false);
    private boolean initialized;
    private volatile boolean ready;

    /**
     * Create a new session.
     *
     * @param manager The session manager
     */
    public Session(SessionManager manager) {
        checkNotNull(manager, "manager");
        this.manager = manager;
    }

    /**
     * Register a new handler.
     *
     * @param handler A new handler
     */
    public void register(Handler handler) {
        handlers.put(handler.getClass(), handler);
        Handler[] all = handlers.values().toArray(new Handler[0]);
        allHandlers = all;
        tickingHandlers = Arrays.stream(all).filter(h -> TICKS.get(h.getClass())).toArray(Handler[]::new);
    }

    /**
     * Get the session manager.
     *
     * @return The session manager
     */
    public SessionManager getManager() {
        return manager;
    }

    /**
     * Get a handler by class, if has been registered.
     *
     * @param type The type of handler
     * @param <T> The type of handler
     * @return A handler instance, otherwise null
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public <T extends Handler> T getHandler(Class<T> type) {
        return (T) handlers.get(type);
    }

    /**
     * Get the last location the player was allowed to be at.
     *
     * @return the location, or null if the session is not initialized
     */
    @Nullable
    public Location getLastValidLocation() {
        return lastValid;
    }

    /**
     * Initialize the session.
     *
     * @param player The player
     */
    public void initialize(LocalPlayer player) {
        RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
        Location location = player.getLocation();
        ApplicableRegionSet set = query.getApplicableRegions(location);

        lastValid = location;
        lastRegionSet = set.getRegions();
        ConfigurationManager cfg = WorldGuard.getInstance().getPlatform().getGlobalStateManager();
        disableBypass = cfg.disableDefaultBypass;
        if (cfg.announceBypassStatus && player.hasPermission("worldguard.region.toggle-bypass")) {
            player.printInfo(TextComponent.of(
                    "You are " + (disableBypass ? "not " : "") + "bypassing region protection. " +
                    "You can toggle this with /rg bypass", TextColor.DARK_PURPLE));
        }


        for (Handler handler : allHandlers) {
            handler.initialize(player, location, set);
        }
    }

    void ensureInitialized(LocalPlayer player, BiConsumer<Session, LocalPlayer> initializer) {
        if (!ready) {
            initializeOnce(player, initializer);
        }
    }

    private synchronized void initializeOnce(LocalPlayer player, BiConsumer<Session, LocalPlayer> initializer) {
        // Handlers can look up the session while it's being initialized, which must not start over
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            initializer.accept(this, player);
        } finally {
            // Other threads have to wait until now, as the handlers were not complete
            ready = true;
        }
    }

    /**
     * Uninitialize the session.
     *
     * @param player The player
     */
    public void uninitialize(LocalPlayer player) {
        RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
        Location location = player.getLocation();
        ApplicableRegionSet set = query.getApplicableRegions(location);

        for (Handler handler : allHandlers) {
            handler.uninitialize(player, location, set);
        }

        lastValid = null;
        lastRegionSet = null;
    }

    /**
     * Tick the session.
     *
     * @param player The player
     */
    public void tick(LocalPlayer player) {
        RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
        Location location = player.getLocation();
        ApplicableRegionSet set = query.getApplicableRegions(location);

        for (Handler handler : tickingHandlers) {
            handler.tick(player, set);
        }
    }

    /**
     * Restore handler-managed state and then re-initialize the session.
     *
     * @param player The player
     */
    public void resetState(LocalPlayer player) {
        uninitialize(player);
        initialize(player);
        needRefresh.set(true);
    }

    /**
     * Test whether the session has invincibility enabled.
     *
     * @return Whether invincibility is enabled
     */
    public boolean isInvincible(LocalPlayer player) {
        boolean invincible = false;

        for (Handler handler : allHandlers) {
            State state = handler.getInvincibility(player);
            if (state != null) {
                switch (state) {
                    case DENY: return false;
                    case ALLOW: invincible = true;
                }
            }
        }

        return invincible;
    }

    /**
     * Test movement to the given location.
     *
     * @param player The player
     * @param to The new location
     * @param moveType The type of move
     * @return The overridden location, if the location is being overridden
     * @see #testMoveTo(LocalPlayer, Location, MoveType, boolean) For an explanation
     */
    @Nullable
    public Location testMoveTo(LocalPlayer player, Location to, MoveType moveType) {
        return testMoveTo(player, to, moveType, false);
    }

    /**
     * Test movement to the given location.
     *
     * <p>If a non-null {@link Location} is returned, the player should be
     * at that location instead of where the player has tried to move to.</p>
     *
     * <p>If the {@code moveType} is cancellable
     * ({@link MoveType#isCancellable()}, then the last valid location will
     * be set to the given one.</p>
     *
     * @param player The player
     * @param to The new location
     * @param moveType The type of move
     * @param forced Whether to force a check
     * @return The overridden location, if the location is being overridden
     */
    @Nullable
    public Location testMoveTo(LocalPlayer player, Location to, MoveType moveType, boolean forced) {
        if (lastValid == null) {
            // If lastValid is null, the session has not yet been initialized. This shouldn't happen, but theoretically
            // can due to Bukkit event orderings.
            return null;
        }

        if (!forced && needRefresh.get() && needRefresh.getAndSet(false)) {
            forced = true;
        }

        if (forced || Locations.isDifferentBlock(lastValid, to)) {
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            ApplicableRegionSet toSet = query.getApplicableRegions(to);

            for (Handler handler : allHandlers) {
                if (!handler.testMoveTo(player, lastValid, to, toSet, moveType) && moveType.isCancellable()) {
                    return lastValid;
                }
            }

            Set<ProtectedRegion> lastRegions = lastRegionSet;
            Set<ProtectedRegion> toRegions = toSet.getRegions();
            Set<ProtectedRegion> entered;
            Set<ProtectedRegion> exited;
            if (toRegions == lastRegions || toRegions.equals(lastRegions)) {
                // Most moves stay in the same regions, and most handlers check whether these are empty
                entered = ImmutableSet.of();
                exited = ImmutableSet.of();
            } else {
                entered = Sets.difference(toRegions, lastRegions);
                exited = Sets.difference(lastRegions, toRegions);
            }

            for (Handler handler : allHandlers) {
                if (!handler.onCrossBoundary(player, lastValid, to, toSet, entered, exited, moveType) && moveType.isCancellable()) {
                    return lastValid;
                }
            }

            lastValid = to;
            lastRegionSet = toRegions;
        }

        return null;
    }

    /**
     * Mark the session as used, unless it has not been used for too long.
     *
     * @param lifetime the time in nanoseconds after which an unused session expires
     * @return false if the session has expired
     */
    boolean access(long lifetime) {
        long now = System.nanoTime();
        long unused = now - lastAccess;
        if (unused > lifetime) {
            return false;
        }
        if (unused > ACCESS_PRECISION) {
            lastAccess = now;
        }
        return true;
    }

    boolean isExpired(long lifetime) {
        return System.nanoTime() - lastAccess > lifetime;
    }

    @Nullable
    CachedBypass getCachedBypass() {
        return cachedBypass;
    }

    void setCachedBypass(CachedBypass cachedBypass) {
        this.cachedBypass = cachedBypass;
    }

    /**
     * @return true if the owner of this session should not bypass protection, even if they have bypass permissions
     */
    public boolean hasBypassDisabled() {
        return disableBypass;
    }

    /**
     * Toggle bypass disabling for this session.
     * @param disabled true to disable region bypass
     */
    public void setBypassDisabled(boolean disabled) {
        disableBypass = disabled;
    }

    /**
     * Whether the player can bypass protection in the world they were last tested in.
     */
    record CachedBypass(String worldName, boolean value, long testedAt) {
    }
}
