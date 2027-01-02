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

import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.session.handler.EntryFlag;
import com.sk89q.worldguard.session.handler.ExitFlag;
import com.sk89q.worldguard.session.handler.FarewellFlag;
import com.sk89q.worldguard.session.handler.FeedFlag;
import com.sk89q.worldguard.session.handler.GameModeFlag;
import com.sk89q.worldguard.session.handler.GodMode;
import com.sk89q.worldguard.session.handler.GreetingFlag;
import com.sk89q.worldguard.session.handler.Handler;
import com.sk89q.worldguard.session.handler.HealFlag;
import com.sk89q.worldguard.session.handler.InvincibilityFlag;
import com.sk89q.worldguard.session.handler.NotifyEntryFlag;
import com.sk89q.worldguard.session.handler.NotifyExitFlag;
import com.sk89q.worldguard.session.handler.TimeLockFlag;
import com.sk89q.worldguard.session.handler.WaterBreathing;
import com.sk89q.worldguard.session.handler.WeatherLockFlag;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.logging.Level;

import static com.google.common.base.Preconditions.checkNotNull;

public abstract class AbstractSessionManager implements SessionManager {

    public static final int RUN_DELAY = 20;
    public static final long SESSION_LIFETIME = 10;

    private static final BiPredicate<World, LocalPlayer> BYPASS_PERMISSION_TEST = (world, player) -> player.hasPermission("worldguard.region.bypass." + world.getName());

    private static final long BYPASS_LIFETIME_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long SESSION_LIFETIME_NANOS = TimeUnit.MINUTES.toNanos(SESSION_LIFETIME);
    private static final long CLEANUP_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanup = new AtomicLong(System.nanoTime());

    private volatile boolean hasCustom = false;
    private final List<Handler.Factory<? extends Handler>> handlers = new CopyOnWriteArrayList<>();

    private static final List<Handler.Factory<? extends Handler>> defaultHandlers = new CopyOnWriteArrayList<>();

    static {
        Handler.Factory<?>[] factories = {
                HealFlag.FACTORY,
                FeedFlag.FACTORY,
                NotifyEntryFlag.FACTORY,
                NotifyExitFlag.FACTORY,
                EntryFlag.FACTORY,
                ExitFlag.FACTORY,
                FarewellFlag.FACTORY,
                GreetingFlag.FACTORY,
                GameModeFlag.FACTORY,
                InvincibilityFlag.FACTORY,
                TimeLockFlag.FACTORY,
                WeatherLockFlag.FACTORY,
                GodMode.FACTORY,
                WaterBreathing.FACTORY
        };
        defaultHandlers.addAll(Arrays.asList(factories));
    }

    protected AbstractSessionManager() {
        handlers.addAll(defaultHandlers);
    }

    @Override
    public boolean customHandlersRegistered() {
        return hasCustom;
    }

    @Override
    public synchronized boolean registerHandler(Handler.Factory<? extends Handler> factory, @Nullable Handler.Factory<? extends Handler> after) {
        if (factory == null) return false;
        WorldGuard.logger.log(Level.INFO, "Registering session handler "
                + factory.getClass().getEnclosingClass().getName());
        hasCustom = true;
        if (after == null) {
            handlers.add(factory);
        } else {
            int index = handlers.indexOf(after);
            if (index == -1) return false;

            handlers.add(index + 1, factory); // shifts "after" right one, and everything after "after" right one
        }
        return true;
    }

    @Override
    public boolean unregisterHandler(Handler.Factory<? extends Handler> factory) {
        if (defaultHandlers.contains(factory)) {
            WorldGuard.logger.log(Level.WARNING, "Someone is unregistering a default ShyamGuard handler: "
                    + factory.getClass().getEnclosingClass().getName() + ". This may cause parts of ShyamGuard to stop functioning");
        } else {
            WorldGuard.logger.log(Level.INFO, "Unregistering session handler "
                    + factory.getClass().getEnclosingClass().getName());
        }
        return handlers.remove(factory);
    }

    @Override
    public boolean hasBypass(LocalPlayer player, World world) {
        Session sess = getIfPresent(player);
        if (sess == null || sess.hasBypassDisabled()) {
            return false;
        }

        if (WorldGuard.getInstance().getPlatform().getGlobalStateManager().disablePermissionCache) {
            return BYPASS_PERMISSION_TEST.test(world, player);
        }

        String worldName = world.getName();
        long now = System.nanoTime();
        Session.CachedBypass bypass = sess.getCachedBypass();
        if (bypass == null || now - bypass.testedAt() >= BYPASS_LIFETIME_NANOS || !bypass.worldName().equals(worldName)) {
            bypass = new Session.CachedBypass(worldName, BYPASS_PERMISSION_TEST.test(world, player), now);
            sess.setCachedBypass(bypass);
        }

        return bypass.value();
    }

    @Override
    public void resetState(LocalPlayer player) {
        checkNotNull(player, "player");
        @Nullable Session session = getIfPresentInternal(player);
        if (session != null) {
            session.resetState(player);
        }
    }

    @Override
    @Nullable
    public Session getIfPresent(LocalPlayer player) {
        return getIfPresentInternal(player);
    }

    @Nullable
    private Session findSession(UUID id) {
        Session session = sessions.get(id);
        if (session != null && !session.access(SESSION_LIFETIME_NANOS)) {
            sessions.remove(id, session);
            return null;
        }
        return session;
    }

    private void removeExpiredSessions() {
        long now = System.nanoTime();
        long last = lastCleanup.get();
        if (now - last > CLEANUP_INTERVAL_NANOS && lastCleanup.compareAndSet(last, now)) {
            sessions.values().removeIf(session -> session.isExpired(SESSION_LIFETIME_NANOS));
        }
    }

    private Session getIfPresentInternal(LocalPlayer player) {
        @Nullable Session session = findSession(player.getUniqueId());
        if (session != null) {
            session.ensureInitialized(player, this::initializeSession);
            return session;
        }
        return null;
    }

    @Override
    public Session get(LocalPlayer player) {
        UUID id = player.getUniqueId();
        Session session = findSession(id);
        if (session == null) {
            removeExpiredSessions();
            session = sessions.computeIfAbsent(id, key -> new Session(this));
        }
        session.ensureInitialized(player, this::initializeSession);
        return session;
    }

    @Override
    public Session createSession(LocalPlayer player) {
        return get(player);
    }

    private void initializeSession(Session session, LocalPlayer player) {
        for (Handler.Factory<? extends Handler> factory : handlers) {
            session.register(factory.create(session));
        }
        session.initialize(player);
    }
}
