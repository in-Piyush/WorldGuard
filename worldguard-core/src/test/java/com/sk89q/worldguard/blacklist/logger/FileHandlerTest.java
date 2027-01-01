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

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.TestPlayer;
import com.sk89q.worldguard.blacklist.event.BlacklistEvent;
import com.sk89q.worldguard.blacklist.event.ItemUseBlacklistEvent;
import com.sk89q.worldguard.blacklist.target.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FileHandlerTest {

    private static final Logger LOGGER = Logger.getLogger(FileHandlerTest.class.getCanonicalName());

    @TempDir
    private Path folder;

    private static BlacklistEvent event(String player, int x) {
        Target target = new Target() {
            @Override
            public String getTypeId() {
                return "minecraft:stone";
            }

            @Override
            @Deprecated
            public String getFriendlyName() {
                return "stone";
            }
        };
        return new ItemUseBlacklistEvent(new TestPlayer(player), BlockVector3.at(x, 0, 0), target);
    }

    @Test
    public void testEventsFromSeveralThreadsAreAllWritten() throws Exception {
        // Fewer open files than players, so they are also closed and opened again
        FileHandler handler = new FileHandler(folder + "/%u.log", 2, "world", LOGGER);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String player = "player" + i;
            Thread thread = new Thread(() -> {
                for (int x = 0; x < 250; x++) {
                    handler.logEvent(event(player, x), "comment");
                }
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        handler.close();

        for (int i = 0; i < 4; i++) {
            List<String> lines = Files.readAllLines(folder.resolve("player" + i + ".log"));
            assertEquals(250, lines.size());
            for (int x = 0; x < 250; x++) {
                assertTrue(lines.get(x).endsWith("@" + x + ",0,0 (comment)"), lines.get(x));
            }
        }
    }

    @Test
    public void testCanBeUsedAfterClosing() throws Exception {
        FileHandler handler = new FileHandler(folder + "/log.txt", "world", LOGGER);
        handler.logEvent(event("a", 1), null);
        handler.close();
        handler.logEvent(event("b", 2), null);
        handler.close();
        assertEquals(2, Files.readAllLines(folder.resolve("log.txt")).size());
    }

    @Test
    public void testSlowLogDoesNotBlock() throws Exception {
        LogQueue queue = new LogQueue("test", LOGGER);
        CountDownLatch release = new CountDownLatch(1);
        Set<Thread> writers = new HashSet<>();
        queue.add(() -> {
            writers.add(Thread.currentThread());
            try {
                release.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        // More than fit in the queue, none of which may wait
        for (int i = 0; i < 20000; i++) {
            queue.add(() -> writers.add(Thread.currentThread()));
        }
        release.countDown();
        while (!tryClose(queue)) {
            Thread.onSpinWait();
        }
        assertEquals(1, writers.size());
        assertTrue(!writers.contains(Thread.currentThread()));
    }

    private static boolean tryClose(LogQueue queue) {
        boolean[] closed = {false};
        queue.close(() -> closed[0] = true);
        return closed[0];
    }
}
