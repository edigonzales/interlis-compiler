package guru.interlis.repository;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.repository.header.XtfHeaderProbe;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferProtocolException;
import guru.interlis.transfer.TransferValue;
import guru.interlis.xtf23.Xtf23Exception;
import guru.interlis.xtf23.Xtf23Reader;

import java.io.IOException;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** DatasetIdx16 catalogue snapshot. No repository discovery or network access. */
public final class DatasetIndex {
    /** Expected representation of a dataset. */
    public enum Format { INI, XTF }

    private record Part(String format, List<String> paths) { }
    private record Entry(URI base, String id, String version, String previous,
                         List<Part> parts) { }
    private final Map<String, List<Entry>> entries = new LinkedHashMap<>();
    private final List<Path> sources;

    /**
     * Reads each distinct local ilidata.xml in search order. The immutable transfer plan
     * is prepared lazily per bundled model version and shared across indexes. File content,
     * readers and dataset selections are local to this snapshot. An empty list needs no plan.
     * @throws IOException for missing files, I/O errors and resource limits
     * @throws IllegalArgumentException for malformed transfers or unsupported model versions
     */
    public DatasetIndex(List<Path> directories, CancellationToken token) throws IOException {
        this(directories, Map.of(), token);
    }

    /**
     * Also reads cached catalogues keyed by their original HTTPS ilidata.xml URI.
     * Cache files are never used as bases for dataset addresses. No network I/O.
     */
    public DatasetIndex(List<Path> directories, Map<URI, Path> cached, CancellationToken token) throws IOException {
        var paths = new LinkedHashSet<Path>();
        for (var dir : directories) {
            token.throwIfCancellationRequested();
            var base = dir.toRealPath();
            var path = confined(base, "ilidata.xml");
            if (paths.add(path)) parse(path, base.toUri(), token);
        }
        for (var catalog : cached.entrySet()) {
            token.throwIfCancellationRequested();
            var uri = catalog.getKey();
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || !uri.getPath().endsWith("/ilidata.xml"))
                throw new IllegalArgumentException("Expected an HTTPS catalogue URI");
            var path = catalog.getValue().toRealPath();
            if (!paths.add(path)) throw new IllegalArgumentException("Repeated catalogue file " + path);
            parse(path, uri.resolve("."), token);
        }
        sources = List.copyOf(paths);
    }

    /** Selected metadata and confined local file or HTTPS address, before host retrieval. */
    public record Resource(String id, String version, URI uri) {
        private Path local() {
            if (!"file".equals(uri.getScheme())) throw new IllegalArgumentException("Requires HTTPS retrieval: " + uri);
            return Path.of(uri);
        }
    }

    /** Canonical catalogue paths in search order. */
    public List<Path> sources() { return sources; }

    /** Resolves a dataset or published basket ID to the unique current representation, in file order. */
    public List<Path> resolve(String id, Format format) throws IOException {
        return resources(id, format).stream().map(Resource::local).toList();
    }

    /** Resolves the current representation without fetching remote files. */
    public List<Resource> resources(String id, Format format) throws IOException {
        var types = switch (format) {
            case INI -> Set.of("text/plain", "application/x-ini");
            case XTF -> Set.of("application/interlis+xml", "application/xml", "text/xml");
        };
        return resolve(id, types, format.name(), format == Format.INI);
    }

    /** Resolves one local file for a media type without parameters, ignoring case. */
    public Path resolveSingleFile(String id, String mediaType) throws IOException {
        return resource(id, mediaType).local();
    }

    /** Selects one file for a media type, retaining the dataset identity. */
    public Resource resource(String id, String mediaType) throws IOException {
        return resolve(id, Set.of(mediaType.toLowerCase(Locale.ROOT)), mediaType, true).getFirst();
    }

    private List<Resource> resolve(String id, Set<String> types, String format, boolean single) throws IOException {
        var candidates = entries.get(id);
        if (candidates == null) throw new IllegalArgumentException("Unknown dataset ilidata:" + id);
        var versions = new HashMap<String, Entry>();
        var previous = new HashSet<String>();
        for (var entry : candidates) {
            if (!entry.id.equals(candidates.getFirst().id) || versions.put(entry.version, entry) != null)
                throw ambiguous(id);
            if (!entry.previous.isEmpty()) previous.add(entry.previous);
        }
        var current = candidates.stream().filter(e -> !previous.contains(e.version)).toList();
        if (current.size() != 1) throw ambiguous(id);
        var latest = current.getFirst();
        for (var e = latest; e != null; e = e.previous.isEmpty() ? null : versions.get(e.previous)) {
            versions.remove(e.version);
            if (e.version.equals(e.previous) && !e.version.isEmpty()) throw ambiguous(id);
        }
        if (!versions.isEmpty()) throw ambiguous(id);
        var parts = latest.parts.stream().filter(p -> types.contains(p.format)).toList();
        if (parts.size() != 1 || parts.getFirst().paths.isEmpty()
                || single && parts.getFirst().paths.size() != 1)
            throw new IllegalArgumentException("Expected one " + format + " representation for ilidata:" + id);
        var files = new ArrayList<Resource>();
        for (var path : parts.getFirst().paths) {
            URI uri;
            if ("file".equals(latest.base.getScheme())) {
                uri = confined(Path.of(latest.base), path).toUri();
            } else {
                var relative = relative(path);
                if (relative.getRawPath().matches("(?i).*%(2e|2f|5c|25).*"))
                    throw new IllegalArgumentException("Encoded path separator or traversal: " + path);
                uri = latest.base.resolve(relative).normalize();
                if (!uri.toString().startsWith(latest.base.toString()))
                    throw new IllegalArgumentException("Path outside dataset repository: " + path);
            }
            files.add(new Resource(latest.id, latest.version, uri));
        }
        return List.copyOf(files);
    }

    private static IllegalArgumentException ambiguous(String id) {
        return new IllegalArgumentException("Ambiguous dataset or version chain for ilidata:" + id);
    }

    private static URI relative(String value) {
        var uri = URI.create(value.replace(" ", "%20"));
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPath().startsWith("/") || uri.getPath().contains("\\"))
            throw new IllegalArgumentException("Expected a local repository path: " + value);
        return uri;
    }

    private static Path confined(Path base, String value) throws IOException {
        var path = base.resolve(relative(value).getPath()).normalize();
        if (!path.startsWith(base) || !path.toRealPath().startsWith(base))
            throw new IllegalArgumentException("Path outside dataset repository: " + value);
        if (!Files.isRegularFile(path)) throw new IOException("Not a regular file: " + path);
        return path.toRealPath();
    }

    private void parse(Path path, URI base, CancellationToken token) throws IOException {
        try (var channel = Files.newByteChannel(path)) {
            if (channel.size() > 32L * 1024 * 1024) throw new IOException("Catalogue exceeds 32 MiB: " + path);
            var input = Channels.newInputStream(channel);
            var header = XtfHeaderProbe.inspect(input, token);
            if (!header.xtf23() || header.models().size() != 1 || !header.models().containsKey("DatasetIdx16"))
                throw new IllegalArgumentException("Expected a DatasetIdx16 XTF 2.3 catalogue");
            var fields = DatasetIndexPlan.forVersion(header.models().get("DatasetIdx16").orElseThrow(), token);
            channel.position(0);
            try (var reader = new Xtf23Reader(fields.transfer(), input)) {
                boolean basket = false;
                for (var event = reader.readNext(token); event.isPresent(); event = reader.readNext(token)) {
                    switch (event.orElseThrow()) {
                        case TransferEvent.StartBasket start -> basket |= start.topic().equals(fields.topic());
                        case TransferEvent.ObjectEvent object -> {
                            if (object.object().type().equals(fields.dataset()))
                                add(base, object.object().data(), fields, token);
                        }
                        default -> { }
                    }
                }
                if (!basket) throw new IllegalArgumentException("Missing DatasetIdx16.DataIndex");
            }
        } catch (Xtf23Exception invalid) {
            switch (invalid.reason()) {
                case IO, LIMIT_EXCEEDED, CONFIGURATION -> throw new IOException(path + ": " + invalid.getMessage(), invalid);
                default -> throw new IllegalArgumentException(path + ": " + invalid.getMessage(), invalid);
            }
        } catch (XtfHeaderProbe.InvalidHeader | TransferProtocolException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException(path + ": " + invalid.getMessage(), invalid);
        }
    }

    private void add(URI base, TransferValue.Structured data, DatasetIndexPlan fields, CancellationToken token) {
        var id = text(data, fields.id());
        var version = text(data, fields.version());
        if (id.isEmpty() || version.isEmpty()) throw new IllegalArgumentException("Missing DatasetMetadata.id or version");
        var baskets = new LinkedHashSet<String>();
        for (var basket : collection(data, fields.baskets())) {
            token.throwIfCancellationRequested();
            var published = text((TransferValue.Structured) basket, fields.id());
            if (!published.isEmpty() && !published.equals(id)) baskets.add(published);
        }
        var parts = new ArrayList<Part>();
        for (var value : collection(data, fields.files())) {
            token.throwIfCancellationRequested();
            var part = (TransferValue.Structured) value;
            var format = text(part, fields.format());
            int separator = format.indexOf(';');
            if (separator >= 0) format = format.substring(0, separator).strip();
            var files = new ArrayList<String>();
            for (var file : collection(part, fields.file())) {
                token.throwIfCancellationRequested();
                var location = text((TransferValue.Structured) file, fields.path());
                if (location.isEmpty()) throw new IllegalArgumentException("Missing File.path for " + id);
                files.add(location);
            }
            parts.add(new Part(format.toLowerCase(Locale.ROOT), List.copyOf(files)));
        }
        var entry = new Entry(base, id, version, text(data, fields.previous()), List.copyOf(parts));
        entries.computeIfAbsent(id, ignored -> new ArrayList<>()).add(entry);
        for (var basket : baskets) entries.computeIfAbsent(basket, ignored -> new ArrayList<>()).add(entry);
    }

    private static List<TransferValue> collection(TransferValue.Structured data, SymbolRef slot) {
        var value = data.values().get(slot);
        return value == null ? List.of() : ((TransferValue.Repeated) value).values();
    }

    private static String text(TransferValue.Structured data, SymbolRef slot) {
        var value = data.values().get(slot);
        if (value == null) return "";
        if (value instanceof TransferValue.Text text) return text.value().strip();
        throw new IllegalArgumentException("Invalid DatasetIdx16 text field");
    }
}
