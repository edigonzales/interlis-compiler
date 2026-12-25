package guru.interlis.repository;

import guru.interlis.compiler.AnalysisBudget;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.LanguageVersion;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.SyntaxServices;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** JVM model search locations shared by hosts that accept directories and repository indexes. */
public final class ModelSourceLocations {
    public static final String PUBLIC_REPOSITORY = "https://models.interlis.ch/";

    private ModelSourceLocations() { }

    /**
     * Interprets a non-null directory or index location without reading it. Relative paths
     * resolve against {@code base}. HTTP(S) and file URLs may name a directory or an XML index.
     *
     * @throws IllegalArgumentException if the location is not supported
     */
    public static RepositorySource parse(String location, Path base) {
        URI uri = location.matches("(?i)(?:https?|file):.*") ? URI.create(location.replace(" ", "%20"))
                : base.resolve(location).toUri();
        if (location.isBlank() || uri.isOpaque() || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawQuery() != null || !"file".equalsIgnoreCase(uri.getScheme()) && uri.getHost() == null) {
            throw new IllegalArgumentException("Enter a model directory, repository URL or XML index.");
        }
        if ("file".equalsIgnoreCase(uri.getScheme())) uri = Path.of(uri).toAbsolutePath().normalize().toUri();
        if (uri.getPath().toLowerCase(Locale.ROOT).endsWith(".xml")) {
            return new RepositorySource(new RepositoryBase(uri.resolve(".")), new SourceLocator(uri.toString()));
        }
        var directory = uri.toString().endsWith("/") ? uri : URI.create(uri + "/");
        return new RepositorySource(new RepositoryBase(directory),
                new SourceLocator(directory.resolve("ilimodels.xml").toString()));
    }

    /**
     * Wraps a non-null loader for one resolution, replacing a missing local {@code ilimodels.xml}
     * with an in-memory index of the immediate directory. Use the wrapper from one caller at a time.
     * The callback receives local paths before they are read. For remote reads, an offline
     * {@code remotePolicy} permits only verified cached content.
     */
    public static SourceLoader withLooseDirectories(SourceLoader delegate, FetchPolicy remotePolicy,
                                                    Consumer<Path> beforeLocalRead) {
        return new LocalDirectories(Objects.requireNonNull(delegate), Objects.requireNonNull(remotePolicy),
                Objects.requireNonNull(beforeLocalRead));
    }

    private static final class LocalDirectories implements SourceLoader {
        private final SourceLoader delegate;
        private final FetchPolicy remotePolicy;
        private final Consumer<Path> beforeLocalRead;
        private final Map<SourceLocator, LoadedSource> indexes = new HashMap<>();
        private final Map<SourceLocator, LoadedSource> files = new HashMap<>();
        private final AnalysisBudget budget = AnalysisBudget.defaults();
        private long scanRemaining = budget.maxSemanticWorkUnits();
        private long sourceUnits;

        private LocalDirectories(SourceLoader delegate, FetchPolicy remotePolicy, Consumer<Path> beforeLocalRead) {
            this.delegate = delegate;
            this.remotePolicy = remotePolicy;
            this.beforeLocalRead = beforeLocalRead;
        }

        @Override
        public LoadedSource load(SourceLocator locator, FetchPolicy limits, CancellationToken token) {
            return load(locator, limits, RepositoryCacheRequest.metadata(), token);
        }

        @Override
        public LoadedSource load(SourceLocator locator, FetchPolicy limits,
                                 RepositoryCacheRequest request, CancellationToken token) {
            token.throwIfCancellationRequested();
            if (!locator.location().startsWith("file:")) {
                return remotePolicy.offline() ? delegate.loadCached(locator, remotePolicy, token)
                        : delegate.load(locator, limits, request, token);
            }
            var path = Path.of(URI.create(locator.location()));
            beforeLocalRead.accept(path);
            if (path.getFileName() != null && path.getFileName().toString().equals("ilimodels.xml")
                    && Files.notExists(path) && Files.isDirectory(path.getParent())) {
                return indexes.computeIfAbsent(locator, key -> index(key, path.getParent(), limits, token));
            }
            var cached = files.get(locator);
            return cached == null ? delegate.load(locator, limits, request, token) : cached;
        }

        @Override
        public LoadedSource loadCached(SourceLocator locator, FetchPolicy limits, RepositoryCacheRequest request,
                                       CancellationToken token) {
            return delegate.loadCached(locator, limits, request, token);
        }

        private LoadedSource index(SourceLocator locator, Path directory, FetchPolicy limits, CancellationToken token) {
            var candidates = new ArrayList<Path>();
            try (var entries = Files.list(directory)) {
                for (var it = entries.iterator(); it.hasNext();) {
                    token.throwIfCancellationRequested();
                    if (--scanRemaining < 0) throw tooLarge();
                    var file = it.next();
                    if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ili")
                            && Files.isRegularFile(file)) candidates.add(file);
                }
            } catch (IOException | UncheckedIOException failure) {
                throw new SourceLoadException(SourceLoadException.Reason.IO_FAILURE, "Cannot scan local model directory", failure);
            }
            var parser = SyntaxServices.create();
            var xml = new StringBuilder("<RepositoryIndex>");
            var parseOptions = ParseOptions.defaults(ParseMode.STRICT);
            for (var file : candidates.stream().sorted().toList()) {
                token.throwIfCancellationRequested();
                var sourceLocator = new SourceLocator(file.toUri().toString());
                var source = files.computeIfAbsent(sourceLocator, key -> {
                    beforeLocalRead.accept(file);
                    var loaded = delegate.load(key, limits, token);
                    sourceUnits += loaded.text().length();
                    if (loaded.text().length() > budget.maxSourceUtf16Length()
                            || sourceUnits > budget.maxTotalSourceUtf16Length()) throw tooLarge();
                    return loaded;
                });
                var syntax = parser.parse(new SourceText(source.sourceId(), new SourceRevision(0), source.text()),
                        parseOptions, token);
                for (var model : syntax.root().models()) {
                    if (model.name().isBlank() || model.modelVersion().isBlank()) continue;
                    xml.append("<ModelMetadata><Name>").append(xmlText(model.name()))
                            .append("</Name><SchemaLanguage>")
                            .append(model.languageVersion() == LanguageVersion.ILI23 ? "ili2_3" : "ili2_4")
                            .append("</SchemaLanguage><File>")
                            .append(xmlText(directory.toUri().relativize(file.toUri()).toASCIIString()))
                            .append("</File><Version>").append(xmlText(model.modelVersion()))
                            .append("</Version></ModelMetadata>");
                    if (xml.length() > limits.maxBytes()) throw tooLarge();
                }
            }
            var text = xml.append("</RepositoryIndex>").toString();
            var bytes = text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > limits.maxBytes()) throw tooLarge();
            return new LoadedSource(new SourceId(locator.location()), text, ContentDigest.sha256(bytes).value(), "http-no-store");
        }

        private static SourceLoadException tooLarge() {
            return new SourceLoadException(SourceLoadException.Reason.TOO_LARGE,
                    "Local model directory exceeds the source budget", null);
        }

        private static String xmlText(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
