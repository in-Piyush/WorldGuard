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

package com.sk89q.worldguard.blacklist.logger;

import com.google.common.util.concurrent.ThreadFactoryBuilder;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Writes log entries one after another on a thread of its own, so events don't wait for the disk
 * or a database.
 *
 * <p>The thread ends when there's nothing to write for a while and starts again when there is.</p>
 */
final class LogQueue {

    private static final int MAX_ENTRIES = 10000;
    private static final int CLOSE_TIMEOUT_SECONDS = 10;

    private final ThreadPoolExecutor executor;
    private final AtomicLong dropped = new AtomicLong();
    private final Logger logger;

    LogQueue(String name, Logger logger) {
        this.logger = logger;
        executor = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(MAX_ENTRIES),
                new ThreadFactoryBuilder().setNameFormat(name).setDaemon(true).build());
        executor.allowCoreThreadTimeOut(true);
    }

    /**
     * Write an entry later. It's dropped if writing has fallen far behind, as the server would
     * otherwise run out of memory or have to wait.
     */
    void add(Runnable entry) {
        try {
            executor.execute(entry);
        } catch (RejectedExecutionException e) {
            if (dropped.getAndIncrement() == 0) {
                logger.log(Level.WARNING, "Blacklist events happen faster than they can be logged. Some will be missing from the log.");
            }
        }
    }

    /**
     * Wait for the entries so far to be written, then release what was used for it.
     *
     * @param release closes files or connections, which are opened again if more entries are added
     */
    void close(Runnable release) {
        try {
            Future<?> future = executor.submit(release);
            future.get(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (RejectedExecutionException | TimeoutException e) {
            logger.log(Level.WARNING, "Gave up waiting for blacklist events to be logged. About " + executor.getQueue().size()
                    + " may be missing from the log.");
        } catch (ExecutionException e) {
            logger.log(Level.WARNING, "Failed to close the blacklist log", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
