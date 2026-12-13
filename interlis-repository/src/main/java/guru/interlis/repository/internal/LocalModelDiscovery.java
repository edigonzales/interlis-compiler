package guru.interlis.repository.internal;

import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.repository.ContentDigest;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.FileSourceLoader;
import guru.interlis.repository.LoadedSource;
import guru.interlis.repository.RepositoryResolveOptions;
import guru.interlis.repository.SourceLoadException;
import guru.interlis.repository.SourceLocator;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.workspace.resolution.ModelHeader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Discovers loose model files beside the explicitly supplied sources. */
public final class LocalModelDiscovery {
    public static final String DEFAULT_REPOSITORY = "https://models.interlis.ch/";

    private final FileSourceLoader loader;

    public LocalModelDiscovery(Path workingDirectory) {
        loader = new FileSourceLoader(workingDirectory);
    }

    /**
     * Scans only the immediate input directories, in input order. Returns immutable headers in
     * path order and adds their byte digests to sourcePins. Callbacks run synchronously, including
     * the host check for every decoded candidate, even if no model is ultimately selected.
     * Cancellation and load failures propagate. Only optional, unpinned invalid UTF-8 is skipped.
     */
    public List<ModelHeader> scan(Set<SourceId> inputs, RepositoryResolveOptions options,
                           Map<SourceId, ContentDigest> sourcePins, long remainingEntries,
                           Consumer<Path> checkCandidate,
                           Consumer<Path> directorySearch, Consumer<Path> skippedInvalidEncoding,
                           CancellationToken token) {
        var directories = new LinkedHashSet<Path>();
        inputs.forEach(id -> directories.add(Path.of(URI.create(id.value())).getParent()));
        var paths = new LinkedHashSet<Path>();
        for (Path directory : directories) {
            token.throwIfCancellationRequested();
            directorySearch.accept(directory);
            try (var entries = Files.list(directory)) {
                for (var iterator = entries.iterator(); iterator.hasNext();) {
                    token.throwIfCancellationRequested();
                    if (--remainingEntries < 0) throw new OperationCancelledException(CancellationReason.RESOURCE_LIMIT);
                    Path path = iterator.next();
                    var id = new SourceId(path.toUri().toString());
                    if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ili")
                            && !inputs.contains(id) && Files.isRegularFile(path)) paths.add(path);
                }
            } catch (IOException | UncheckedIOException failure) {
                throw new SourceLoadException(SourceLoadException.Reason.IO_FAILURE,
                        "source directory could not be read", failure, new SourceId(directory.toUri().toString()));
            }
        }

        var lock = options.lock();
        var frozenSources = lock.stream().flatMap(frozen -> frozen.models().values().stream())
                .flatMap(java.util.Collection::stream).map(pin -> pin.source()).collect(java.util.stream.Collectors.toSet());
        var pinnedSources = new LinkedHashSet<>(options.sourcePins().keySet());
        options.modelPins().values().forEach(pin -> pinnedSources.add(pin.source()));
        var headers = new ArrayList<ModelHeader>();
        for (Path path : paths.stream().sorted().toList()) {
            token.throwIfCancellationRequested();
            var id = new SourceId(path.toUri().toString());
            if (lock.isPresent() && !frozenSources.contains(id)) continue;
            LoadedSource source;
            try {
                source = loader.load(new SourceLocator(id.value()), FetchPolicy.defaults(), token);
            } catch (SourceLoadException failure) {
                if (failure.reason() != SourceLoadException.Reason.INVALID_ENCODING
                        || lock.isPresent() || pinnedSources.contains(id)) {
                    throw failure;
                }
                skippedInvalidEncoding.accept(path);
                continue;
            }
            checkCandidate.accept(path);
            var declarations = SyntaxServices.scanModels(source.text(), token);
            if (!declarations.isEmpty()) {
                sourcePins.putIfAbsent(id, new ContentDigest("sha256", source.byteSha256()));
                for (var declaration : declarations) {
                    headers.add(new ModelHeader(id, new SourceRevision(1), declaration.name(), declaration.version(),
                            declaration.language(), declaration.offset(), List.of()));
                }
            }
        }
        return List.copyOf(headers);
    }
}
