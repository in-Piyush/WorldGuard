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

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Stream;

/**
 * Copies the configuration and regions of WorldGuard when a server switches to this fork.
 */
public final class DataFolderMigration {

    private static final String MARKER = "config.yml";
    private static final String TEMPORARY_FOLDER = ".migration";

    private DataFolderMigration() {
    }

    /**
     * Copy the old data folder, unless the new one is in use already.
     *
     * <p>The old folder is left alone. Files that exist in the new folder are kept. An interrupted
     * migration starts over the next time.</p>
     *
     * @param oldFolder the folder to copy from
     * @param newFolder the folder to copy to
     * @return true if the data was copied
     * @throws IOException thrown if the data couldn't be copied completely
     */
    public static boolean migrate(Path oldFolder, Path newFolder) throws IOException {
        if (!Files.isDirectory(oldFolder) || Files.exists(newFolder.resolve(MARKER))) {
            return false;
        }

        Path temporary = newFolder.resolve(TEMPORARY_FOLDER);
        delete(temporary);
        Files.createDirectories(temporary);
        copy(oldFolder, temporary);

        List<Path> entries;
        try (Stream<Path> stream = Files.list(temporary)) {
            entries = new ArrayList<>(stream.toList());
        }
        // The config marks the folder as used, so it has to come last
        entries.sort((a, b) -> Boolean.compare(a.endsWith(MARKER), b.endsWith(MARKER)));
        for (Path entry : entries) {
            Path target = newFolder.resolve(entry.getFileName());
            if (!Files.exists(target)) {
                Files.move(entry, target);
            }
        }

        delete(temporary);
        return true;
    }

    private static void copy(Path from, Path to) throws IOException {
        Files.walkFileTree(from, EnumSet.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.copy(file, to.resolve(from.relativize(file)), StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }

        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException e) throws IOException {
                if (e != null) {
                    throw e;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
