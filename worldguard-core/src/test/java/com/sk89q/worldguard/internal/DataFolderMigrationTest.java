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

package com.sk89q.worldguard.internal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DataFolderMigrationTest {

    @TempDir
    private Path plugins;
    private Path oldFolder;
    private Path newFolder;

    @BeforeEach
    public void setUp() throws IOException {
        oldFolder = plugins.resolve("WorldGuard");
        newFolder = plugins.resolve("ShyamGuard");
        write(oldFolder.resolve("config.yml"), "old");
        write(oldFolder.resolve("worlds/world/regions.yml"), "old regions");
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    public void testCopiesEverythingOnce() throws IOException {
        assertTrue(DataFolderMigration.migrate(oldFolder, newFolder));
        assertEquals("old", Files.readString(newFolder.resolve("config.yml")));
        assertEquals("old regions", Files.readString(newFolder.resolve("worlds/world/regions.yml")));
        assertEquals("old regions", Files.readString(oldFolder.resolve("worlds/world/regions.yml")));
        assertFalse(Files.exists(newFolder.resolve(".migration")));

        write(newFolder.resolve("worlds/world/regions.yml"), "new regions");
        assertFalse(DataFolderMigration.migrate(oldFolder, newFolder));
        assertEquals("new regions", Files.readString(newFolder.resolve("worlds/world/regions.yml")));
    }

    @Test
    public void testInterruptedMigrationStartsOver() throws IOException {
        write(newFolder.resolve(".migration/worlds/world/regions.yml"), "old re");
        assertTrue(DataFolderMigration.migrate(oldFolder, newFolder));
        assertEquals("old regions", Files.readString(newFolder.resolve("worlds/world/regions.yml")));
    }

    @Test
    public void testKeepsExistingFiles() throws IOException {
        write(newFolder.resolve("blacklist.txt"), "new");
        write(oldFolder.resolve("blacklist.txt"), "old");
        assertTrue(DataFolderMigration.migrate(oldFolder, newFolder));
        assertEquals("new", Files.readString(newFolder.resolve("blacklist.txt")));
        assertEquals("old", Files.readString(newFolder.resolve("config.yml")));
    }

    @Test
    public void testNothingToMigrate() throws IOException {
        assertFalse(DataFolderMigration.migrate(plugins.resolve("missing"), newFolder));
        assertFalse(Files.exists(newFolder));
    }
}
