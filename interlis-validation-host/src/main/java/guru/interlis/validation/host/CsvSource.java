package guru.interlis.validation.host;

import guru.interlis.csv.*;
import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.DatasetIndex;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferValue;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static guru.interlis.validation.host.EffectiveValidationConfiguration.Assignment;

/** Configured CSV source. A topic triggers implicit selection after primary input has been read. */
public record CsvSource(String name, String source, Optional<String> topic, CsvReadOptions options, Duration ttl) {
    private static final String DATE = "${today:dd-MM-yyyy}";
    public CsvSource {
        if (!options.targetClass().matches("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z][A-Za-z0-9_]*){2}"))
            throw new IllegalArgumentException("Expected Model.Topic.Class");
        if (ttl.isNegative() || ttl.toMillis() <= 0) throw new IllegalArgumentException("Expected positive cacheTTL");
    }

    public String model() { return options.targetClass().split("[.]")[0]; }

    static Map<String,CsvSource> parse(EffectiveValidationConfiguration config) {
        var result = new LinkedHashMap<String,CsvSource>();
        var groups = new LinkedHashMap<String,Map<String,Assignment>>();
        config.settings().forEach((key, values) -> {
            if (!key.startsWith("datasource.")) return;
            var parts = key.split("[.]", 3);
            groups.computeIfAbsent(parts[1], ignored -> new LinkedHashMap<>()).put(parts[2], values.getFirst());
        });
        groups.forEach((id, fields) -> {
            var origin = fields.values().iterator().next();
            try {
                for (String key : List.of("format", "class", "source"))
                    if (!fields.containsKey(key)) throw origin.error("Missing " + key);
                var target = fields.get("class").value();
                var builder = CsvReadOptions.builder().targetClass(target);
                var ttl = Duration.ofHours(12);
                for (var entry : fields.entrySet()) {
                    var item = entry.getValue();
                    var value = item.value();
                    origin = item;
                    switch (entry.getKey()) {
                        case "format" -> { if (!value.equals("csv")) throw item.error("Expected csv"); }
                        case "encoding" -> builder.charset(Charset.forName(value));
                        case "delimiter" -> builder.separator(single(value));
                        case "quote" -> builder.quote(single(value));
                        case "ignoreUnmappedColumns" -> builder.ignoreUnmappedColumns(flag(value));
                        case "header" -> builder.header(flag(value));
                        case "columns" -> builder.columns(List.of(value.split(",", -1)));
                        case "tidColumn" -> builder.tidColumn(value);
                        case "nullLiteral" -> builder.nullLiteral(value);
                        case "cacheTTL" -> ttl = Duration.parse(value);
                        case "topic" -> {
                            if (!value.matches("[A-Za-z][A-Za-z0-9_]*[.][A-Za-z][A-Za-z0-9_]*"))
                                throw item.error("Expected Model.Topic");
                        }
                        case "source", "class" -> { }
                        default -> builder.map(entry.getKey().substring(4), value);
                    }
                }
                origin = fields.get("source");
                String source = origin.value();
                if (remote(source)) {
                    var uri = URI.create(source.replace(DATE, "01-01-2000"));
                    if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null)
                        throw origin.error("Invalid CSV URL");
                } else {
                    if (source.startsWith("datasource:")) throw origin.error("Recursive source");
                    source = LocalSources.relativeTo(Path.of(origin.source()).getParent(), source);
                }
                result.put(id, new CsvSource(id, source, Optional.ofNullable(fields.get("topic")).map(Assignment::value),
                        builder.build(), ttl));
            } catch (RuntimeException error) {
                throw origin.error(error.getMessage());
            }
        });
        return Collections.unmodifiableMap(result);
    }

    private static boolean remote(String source) {
        return source.startsWith("https://") || source.startsWith("http://");
    }
    private static boolean flag(String value) {
        if (!Set.of("true", "false").contains(value)) throw new IllegalArgumentException("Expected true or false");
        return Boolean.parseBoolean(value);
    }
    private static char single(String value) {
        if (value.length() != 1) throw new IllegalArgumentException("Expected one character");
        return value.charAt(0);
    }

    /** Resolves a single local or cached CSV file. Offline misses do not create an empty basket. */
    public Optional<ResourceResolver.Resource> resolve(DatasetIndex index, TransferPlan plan, Path cache,
                                                       Clock clock, boolean online, CancellationToken token) throws IOException {
        var resolver = new ResourceResolver(cache, clock);
        if (!remote(source)) {
            var path = source.startsWith("ilidata:") ? index.resolveSingleFile(source.substring(8), "text/csv")
                    : Path.of(source).toRealPath();
            if (!Files.isRegularFile(path)) throw new IOException("Expected one CSV file for " + name);
            return Optional.of(new ResourceResolver.Resource(path.toUri(), path));
        }
        var date = LocalDate.now(clock.withZone(ZoneId.of("Europe/Zurich")));
        var uri = URI.create(source.replace(DATE, date.format(DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT))));
        return resolver.resolve(uri, source + "\n" + options, ttl, online, 256L << 20, token, file -> {
            try (var csv = new CsvReader(plan, Files.newInputStream(file), options)) {
                for (var e = csv.readNext(token); e.isPresent(); e = csv.readNext(token)) {
                    if (e.get() instanceof TransferEvent.ObjectEvent row &&
                            row.object().data().values().values().stream().anyMatch(TransferValue.Malformed.class::isInstance))
                        throw new IOException("Undecodable CSV reference in " + name);
                }
            }
        });
    }
}
