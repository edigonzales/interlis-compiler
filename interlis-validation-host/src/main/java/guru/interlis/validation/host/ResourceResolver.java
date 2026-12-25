package guru.interlis.validation.host;

import guru.interlis.execution.CancellationToken;
import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.*;
import java.time.*;
import java.util.*;

/** Local files and process-shared, atomically refreshed HTTP resources. */
public final class ResourceResolver {
    private final Path cache;
    private final Clock clock;
    public ResourceResolver(Path cache, Clock clock) {
        this.cache = cache.toAbsolutePath();
        this.clock = Objects.requireNonNull(clock);
    }

    /** Persistent local file. Each stream belongs to its caller. */
    public record Resource(URI source, Path localPath) {
        public InputStream openStream() throws IOException { return Files.newInputStream(localPath); }
    }

    /** Verify or transform a private candidate before publication. Throw to preserve the old file. */
    @FunctionalInterface public interface Preparation {
        void prepare(Path candidate) throws IOException;
    }

    /** Pass local files through. Remote files use the stable key (including format and configuration).
     * Empty means that no fresh offline copy exists. Byte limit applies to the download.
     */
    public Optional<Resource> resolve(URI source, String key, Duration ttl, boolean online, long maxBytes,
                                      CancellationToken token, Preparation check) throws IOException {
        token.throwIfCancellationRequested();
        if ("file".equals(source.getScheme())) return Optional.of(new Resource(source, Path.of(source).toRealPath()));
        if (!"http".equals(source.getScheme()) && !"https".equals(source.getScheme()))
            throw new IllegalArgumentException("Unsupported resource URI");
        return refresh(key, "data", ttl, online, null, token, candidate -> {
            download(source, candidate, maxBytes, token);
            check.prepare(candidate);
        }).map(path -> new Resource(source, path));
    }

    /** Refresh a derived file, using local source mtime when supplied and TTL otherwise. */
    public Optional<Path> refresh(String key, String filename, Duration ttl, boolean online, FileTime localStamp,
                                  CancellationToken token, Preparation prepare) throws IOException {
        if (!filename.matches("[A-Za-z0-9][A-Za-z0-9._-]*") || filename.equals("refresh.lock")
                || ttl.isNegative()) throw new IllegalArgumentException("Invalid cache options");
        var dir = cache.resolve(hash(key));
        var target = dir.resolve(filename);
        token.throwIfCancellationRequested();
        if (fresh(target, ttl, localStamp)) return Optional.of(target);
        if (!online) return Optional.empty();
        Files.createDirectories(dir);
        try (var channel = FileChannel.open(dir.resolve("refresh.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = acquire(channel, token)) {
            if (fresh(target, ttl, localStamp)) return Optional.of(target);
            var temp = Files.createTempFile(dir, "refresh-", ".tmp");
            try {
                prepare.prepare(temp);
                token.throwIfCancellationRequested();
                Files.setLastModifiedTime(temp, localStamp == null ? FileTime.fromMillis(clock.millis()) : localStamp);
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return Optional.of(target);
            } finally { Files.deleteIfExists(temp); }
        }
    }

    private boolean fresh(Path target, Duration ttl, FileTime stamp) throws IOException {
        if (!Files.isRegularFile(target)) return false;
        long last = Files.getLastModifiedTime(target).toMillis();
        if (stamp != null) return last >= stamp.toMillis();
        long age = clock.millis() - last;
        return age >= 0 && age <= ttl.toMillis();
    }

    private static FileLock acquire(FileChannel channel, CancellationToken token) throws IOException {
        for (;;) {
            token.throwIfCancellationRequested();
            try {
                var lock = channel.tryLock();
                if (lock != null) return lock;
            } catch (OverlappingFileLockException busy) { /* another thread in this JVM */ }
            try { Thread.sleep(50); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Interrupted cache lock");
            }
        }
    }

    private static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    /** Bounded HTTP download into an existing private staging file. */
    public static void download(URI source, Path temp, long maxBytes, CancellationToken token) throws IOException {
        token.throwIfCancellationRequested();
        var connection = (HttpURLConnection) source.toURL().openConnection();
        connection.setConnectTimeout(30_000);
        connection.setReadTimeout(120_000);
        connection.setUseCaches(false);
        try {
            if (connection.getResponseCode() != 200)
                throw new IOException("HTTP " + connection.getResponseCode() + " for " + source.getHost());
            long expected = connection.getContentLengthLong();
            if (expected > maxBytes) throw new IOException("Download too large");
            try (var input = connection.getInputStream(); var output = Files.newOutputStream(temp)) {
                var buffer = new byte[65536];
                long count = 0;
                for (int n; (n = input.read(buffer)) != -1;) {
                    token.throwIfCancellationRequested();
                    count += n;
                    if (count > maxBytes) throw new IOException("Download too large");
                    output.write(buffer, 0, n);
                }
                if (count == 0 || expected >= 0 && count != expected) throw new IOException("Incomplete download");
            }
        } finally { connection.disconnect(); }
    }
}
