package guru.interlis.gui.application;

import com.sun.net.httpserver.HttpServer;
import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.RunContextFactory;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.RepositoryCacheConfiguration;
import guru.interlis.repository.SourceLoadException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RepositoryImportTest {
    @TempDir Path directory;

    @Test
    void configuredRepositoriesReplaceNeighbourSearchAndUseOnlyVerifiedCacheOffline() throws Exception {
        Path root = Files.writeString(directory.resolve("Root.ili"),
                "INTERLIS 2.4; MODEL Root AT \"x\" VERSION \"1\" = IMPORTS Remote; END Root.");
        Files.writeString(directory.resolve("Remote.ili"),
                "INTERLIS 2.4; MODEL Remote AT \"x\" VERSION \"1\" = DOMAIN Bad = Missing; END Remote.");
        var hits = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            String body = exchange.getRequestURI().getPath().endsWith("ilimodels.xml")
                    ? "<TRANSFER><ModelMetadata><Name>Remote</Name><SchemaLanguage>ili2_4</SchemaLanguage>"
                        + "<File>Remote.ili</File><Version>1</Version></ModelMetadata></TRANSFER>"
                    : "INTERLIS 2.4; MODEL Remote AT \"x\" VERSION \"1\" = END Remote.";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            var repository = new ConfiguredRepository(ConfiguredRepository.source(base), true);
            for (boolean offline : List.of(false, true)) {
                var result = compile(root, repository, offline, "warm");
                assertInstanceOf(CompilationOutcome.Succeeded.class,
                        assertInstanceOf(CompileResult.Compiled.class, result.outcome()).result());
                var id = new guru.interlis.source.SourceId(base + "Remote.ili");
                assertEquals(CompileResult.Origin.REPOSITORY, result.sources().get(id).origin());
                assertEquals(result.sources().get(id).source().text(), result.syntax(id).orElseThrow().source().text());
                assertEquals(2, hits.get());
            }
            var rejected = assertInstanceOf(CompileResult.RepositoryRejected.class, compile(root, repository, true, "cold").outcome());
            assertEquals(SourceLoadException.Reason.OFFLINE, rejected.rejection().problems().getFirst().loadReason().orElseThrow());
            assertEquals(2, hits.get());
        } finally {
            server.stop(0);
        }
    }

    private CompileResult compile(Path root, ConfiguredRepository repository, boolean offline, String cache) {
        var defaults = SessionOptions.defaults();
        var policy = defaults.fetchPolicy();
        var options = new SessionOptions(List.of(repository), new FetchPolicy(offline, policy.maxBytes(),
                policy.connectTimeout(), policy.readTimeout(), policy.requestTimeout()),
                RepositoryCacheConfiguration.at(directory.resolve(cache)), defaults.proxy(), defaults.warnings(), defaults.diagnosticLanguage());
        return new CompileService().compile(new CompileRequest(RunContextFactory.defaults().createRoot(), 1,
                List.of(root), options, directory), CancellationToken.none());
    }
}
