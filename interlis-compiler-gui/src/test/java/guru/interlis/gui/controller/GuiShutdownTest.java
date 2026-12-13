package guru.interlis.gui.controller;

import com.sun.net.httpserver.HttpServer;
import guru.interlis.execution.RunContextFactory;
import guru.interlis.gui.application.ConfiguredRepository;
import guru.interlis.gui.application.CompileService;
import guru.interlis.gui.application.SessionOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GuiShutdownTest {
    @TempDir
    Path directory;

    @Test
    void closingDuringDelayedHttpStopsCompileWorkerAndRejectsItsCallback() throws Exception {
        var request = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var publications = new AtomicInteger();
        var ref = new AtomicReference<SessionController>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            request.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            var root = java.nio.file.Files.writeString(directory.resolve("Root.ili"),
                    "INTERLIS 2.4; MODEL Root AT \"x\" VERSION \"1\" = IMPORTS Dependency; END Root.");
            var service = new CompileService();
            var repo = ConfiguredRepository.source("http://127.0.0.1:" + server.getAddress().getPort());
            var defaults = SessionOptions.defaults();
            var options = new SessionOptions(List.of(new ConfiguredRepository(repo, true)), defaults.fetchPolicy(),
                    guru.interlis.repository.RepositoryCacheConfiguration.disabled(), defaults.proxy(),
                    defaults.warnings(), defaults.diagnosticLanguage());
            var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
            var added = new CountDownLatch(1);
            SwingUtilities.invokeAndWait(() -> {
                var session = new SessionController(worker, service::compile, service::inspect, RunContextFactory.defaults(),
                        directory, options, view -> {
                            publications.incrementAndGet();
                            if (view.canCompile()) added.countDown();
                        });
                ref.set(session);
                session.addFiles(List.of(root));
            });
            assertTrue(added.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(ref.get()::compile);
            assertTrue(request.await(5, TimeUnit.SECONDS));
            int before = publications.get();
            SwingUtilities.invokeAndWait(ref.get()::close);
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {});
            assertEquals(before, publications.get(), "closed view received a late result");
        } finally {
            if (ref.get() != null) {
                SwingUtilities.invokeAndWait(ref.get()::close);
            }
            release.countDown();
            server.stop(0);
        }
    }
}
