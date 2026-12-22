package io.github.villagernations.forge.persistence;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.CRC32C;
import java.util.zip.CheckedOutputStream;

/** Single writer on the server thread. Never truncate a published generation in place. */
final class RegistryFile {
    @FunctionalInterface
    interface Encoder {
        void write(DataOutputStream output) throws IOException;
    }

    @FunctionalInterface
    interface Move {
        void replace(Path from, Path to) throws IOException;
    }

    private final Move move;
    private Long expected;
    private Path bound;

    RegistryFile() {
        this((from, to) -> Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    RegistryFile(Move move) {
        this.move = move;
    }

    static Path backup(Path file) {
        return file.resolveSibling(file.getFileName() + "_old");
    }

    static boolean absent(Path file) {
        return Files.notExists(file, LinkOption.NOFOLLOW_LINKS)
            && Files.notExists(backup(file), LinkOption.NOFOLLOW_LINKS);
    }

    private static long checksum(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing registry file");
        var crc = new CRC32C();
        try (var in = Files.newInputStream(file)) {
            var bytes = new byte[65536];
            for (int n; (n = in.read(bytes)) != -1;) crc.update(bytes, 0, n);
        }
        return crc.getValue();
    }

    void loaded(Path file) throws IOException {
        if (bound != null) return;
        expected = checksum(file);
        bound = file.toAbsolutePath().normalize();
    }

    void publish(Path file, Encoder encoder) throws IOException {
        Path target = file.toAbsolutePath().normalize();
        if (bound != null && !bound.equals(target)) throw new IOException("Registry path changed");
        if (expected == null && !absent(target)) throw new IOException("Unverified registry generation");
        Path next = Files.createTempFile(target.getParent(), "villagernations-", ".tmp");
        try {
            var crc = new CRC32C();
            try (var stream = new FileOutputStream(next.toFile());
                 var out = new DataOutputStream(new CheckedOutputStream(new BufferedOutputStream(stream, 65536), crc))) {
                encoder.write(out);
                out.flush();
                stream.getChannel().force(true);
            }
            if (checksum(next) != crc.getValue()) throw new IOException("Registry write verification failed");
            if (expected != null) {
                Path previous = Files.createTempFile(target.getParent(), "villagernations-backup-", ".tmp");
                try {
                    Files.copy(target, previous, StandardCopyOption.REPLACE_EXISTING);
                    if (checksum(previous) != expected) throw new IOException("Registry changed outside server");
                    try (var channel = FileChannel.open(previous, StandardOpenOption.WRITE)) {
                        channel.force(true);
                    }
                    move.replace(previous, backup(target));
                } finally {
                    Files.deleteIfExists(previous);
                }
            }
            move.replace(next, target);
            expected = crc.getValue();
            bound = target;
        } finally {
            Files.deleteIfExists(next);
        }
    }
}
