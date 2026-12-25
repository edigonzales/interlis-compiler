package guru.interlis.validation.host;

import guru.interlis.execution.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResourceResolverTest {
    private static final CancellationToken TOKEN = CancellationToken.none();
    private static final Duration TTL = Duration.ofHours(12);
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
    @TempDir Path cache;

    @Test void concurrentRefreshAndOfflineExpiry() throws Exception {
        var resolver = new ResourceResolver(cache, NOW);
        var count = new AtomicInteger();
        var start = new CyclicBarrier(2);
        Callable<Path> task = () -> {
            start.await(5, TimeUnit.SECONDS);
            return resolver.refresh("a", "data", TTL, true, null, TOKEN, file -> {
                count.incrementAndGet();
                Files.writeString(file, "fresh");
            }).orElseThrow();
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(task);
            var two = pool.submit(task);
            assertEquals(one.get(), two.get());
            assertEquals(1, count.get());
            var boundary = new ResourceResolver(cache, Clock.offset(NOW, TTL));
            assertEquals(one.get(), boundary.refresh("a", "data", TTL, false, null, TOKEN, f -> fail()).orElseThrow());
            var expired = new ResourceResolver(cache, Clock.offset(NOW, TTL.plusMillis(1)));
            assertTrue(expired.refresh("a", "data", TTL, false, null, TOKEN, f -> fail()).isEmpty());
            assertThrows(IOException.class, () -> expired.refresh("a", "data", TTL, true, null, TOKEN, file -> {
                Files.writeString(file, "broken");
                throw new IOException("bad format");
            }));
            assertEquals("fresh", Files.readString(one.get()));
            assertThrows(OperationCancelledException.class, () -> expired.refresh("a", "data", TTL, true, null,
                    CancellationToken.requested(CancellationReason.USER_REQUESTED), f -> fail()));
        }
    }

    @Test void onlyPublishVerifiedHttpData() throws Exception {
        var resolver = new ResourceResolver(cache, NOW);
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            var uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/data");
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var response = pool.submit(() -> {
                    try (var socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                        while (!reader.readLine().isEmpty()) { }
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\ncsv".getBytes());
                    }
                    return true;
                });
                var resource = resolver.resolve(uri, "csv", TTL, true, 3, TOKEN,
                        file -> assertEquals("csv", Files.readString(file))).orElseThrow();
                assertTrue(response.get());
                assertEquals(resource, resolver.resolve(uri, "csv", TTL, false, 3, TOKEN, f -> fail()).orElseThrow());
                assertTrue(resolver.resolve(uri, "other", TTL, false, 3, TOKEN, f -> fail()).isEmpty());
            }
        }
    }
}
