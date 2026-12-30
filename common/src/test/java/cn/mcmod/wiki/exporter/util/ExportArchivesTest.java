package cn.mcmod.wiki.exporter.util;

import cn.mcmod.wiki.exporter.TestFiles;
import com.google.common.collect.ImmutableSet;
import com.google.common.io.ByteStreams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportArchivesTest {
    @Test
    void createsRootedArchiveAndDeletesStagingDirectory(@TempDir Path temporary) throws Exception {
        Path staging = temporary.resolve(".create-20260710.staging");
        Files.createDirectories(staging.resolve("registries"));
        TestFiles.writeString(staging.resolve("manifest.json"), "{\"status\":\"failed\"}", StandardCharsets.UTF_8);
        TestFiles.writeString(staging.resolve("registries/items.json"), "{}", StandardCharsets.UTF_8);
        Path asset = Files.createDirectories(staging.resolve("assets/minecraft")).resolve(".mcmods-write-123.tmp");
        TestFiles.writeString(asset, "a valid resource path with a temporary-looking name");
        Path archive = temporary.resolve("create-20260710.zip");

        String manifest = "{\"status\":\"complete\"}";
        try (ExportArchives.PreparedArchive prepared = ExportArchives.prepare(staging, archive, manifest, () -> false)) {
            assertFalse(Files.exists(archive), "verification must finish before the candidate is public");
            prepared.publish();
        }
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            try (InputStream input = zip.getInputStream(zip.getEntry("manifest.json"))) {
                assertEquals(manifest, new String(ByteStreams.toByteArray(input), StandardCharsets.UTF_8));
            }
            assertNotNull(zip.getEntry("registries/items.json"));
            assertNotNull(zip.getEntry("assets/minecraft/.mcmods-write-123.tmp"));
            assertEquals(3, zip.size());
        }
        ExportArchives.deleteTree(staging);
        assertFalse(Files.exists(staging));
    }

    @Test
    void rejectsRetainedUnfinishedWriteWithoutRemovingStaging(@TempDir Path temporary) throws Exception {
        ExportArchives.Destination destination = ExportArchives.reserve(temporary, "failed-write");
        Path assets = Files.createDirectories(destination.staging().resolve("assets/minecraft"));
        Path complete = TestFiles.writeString(assets.resolve("complete.json"), "{}");
        Path unfinished = TestFiles.writeString(assets.resolve(".mcmods-write~123.tmp"), "{");

        assertThrows(IOException.class, () -> {
            try (ExportArchives.PreparedArchive prepared = ExportArchives.prepare(destination.staging(), destination.archive(), "{}", () -> false)) {
                prepared.publish();
            }
        });

        assertTrue(Files.notExists(destination.archive()));
        assertEquals("{}", TestFiles.readString(complete));
        assertEquals("{", TestFiles.readString(unfinished));
        try (Stream<Path> entries = Files.list(temporary)) {
            assertEquals(1, entries.count(), "only staging should remain");
        }
    }

    @Test
    void preservesExistingArchiveWhenDestinationIsCreatedAfterPreparation(@TempDir Path temporary) throws Exception {
        ExportArchives.Destination destination = ExportArchives.reserve(temporary, "sample");
        TestFiles.writeString(destination.staging().resolve("fixture.json"), "{}");

        try (ExportArchives.PreparedArchive prepared = ExportArchives.prepare(destination.staging(), destination.archive(), "{}", () -> false)) {
            TestFiles.writeString(destination.archive(), "existing archive bytes");
            assertThrows(FileAlreadyExistsException.class, prepared::publish);
        }

        assertEquals("existing archive bytes", TestFiles.readString(destination.archive()));
        assertTrue(Files.isRegularFile(destination.staging().resolve("fixture.json")));
        try (Stream<Path> entries = Files.list(temporary)) {
            assertEquals(2, entries.count(), "the rejected candidate must be removed");
        }
    }

    @Test
    void concurrentJobsReserveDifferentStagingAndArchivePaths(@TempDir Path temporary) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<ExportArchives.Destination> first = workers.submit(() -> {
                start.await();
                return ExportArchives.reserve(temporary, "same-millisecond");
            });
            Future<ExportArchives.Destination> second = workers.submit(() -> {
                start.await();
                return ExportArchives.reserve(temporary, "same-millisecond");
            });
            start.countDown();

            ExportArchives.Destination a = first.get(5, TimeUnit.SECONDS);
            ExportArchives.Destination b = second.get(5, TimeUnit.SECONDS);
            assertNotEquals(a.staging(), b.staging());
            assertNotEquals(a.archive(), b.archive());
            assertTrue(Files.isDirectory(a.staging()) && Files.isDirectory(b.staging()));
            assertTrue(Files.notExists(a.archive()) && Files.notExists(b.archive()));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void cancellationDuringPayloadCopyDiscardsOnlyPrivateArchive(@TempDir Path temporary) throws Exception {
        ExportArchives.Destination destination = ExportArchives.reserve(temporary, "cancelled");
        Path data = Files.write(destination.staging().resolve("fixture.dat"), new byte[1024 * 1024]);
        AtomicInteger polls = new AtomicInteger();

        assertThrows(CancellationException.class, () -> ExportArchives.prepare(
            destination.staging(), destination.archive(), "{}", () -> polls.incrementAndGet() == 8
        ));
        assertFalse(Files.exists(destination.archive()));
        assertEquals(1024 * 1024, Files.size(data));
        try (Stream<Path> entries = Files.list(temporary)) {
            assertEquals(1, entries.count(), "only staging should remain");
        }
    }

    @Test
    void namesOneOrSeveralModNamespaces() {
        assertEquals("create", ExportArchives.modSetName(ImmutableSet.of("create")));
        assertEquals("create+mekanism", ExportArchives.modSetName(ImmutableSet.of("mekanism", "create")));
        assertEquals("unsafe_name", ExportArchives.modSetName(ImmutableSet.of("unsafe/name")));
        assertEquals("all-mods", ExportArchives.modSetName(ImmutableSet.of()));
    }
}
