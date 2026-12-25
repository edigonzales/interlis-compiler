package guru.interlis.validation.host;

import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.DatasetIndex;
import guru.interlis.validation.host.EffectiveValidationConfiguration.Assignment;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Resolves an optional entry point without loading any implementation, model, or transfer. */
public final class ConfigurationResolver {
    private static final String DATA = "interlis.validator.datasource.";
    private static final String MODEL = "interlis.validator.model.";
    private static final Set<String> LISTS = Set.of("additionalModels", "refdata", "refmapping", "refModels");
    private static final Set<String> CLI = Set.of("models", "additionalModels", "scope", "language",
            "refdata", "refmapping", "refModels");
    private final Path cwd;
    private final DatasetIndex index;

    public ConfigurationResolver(Path cwd, DatasetIndex index) {
        this.cwd = cwd.toAbsolutePath().normalize();
        this.index = Objects.requireNonNull(index);
    }

    /** CLI lists are individual values, paths relative to cwd. Fails on invalid or unsupported settings. */
    public EffectiveValidationConfiguration resolve(Optional<String> source, Map<String,List<String>> overrides,
                                                    CancellationToken token) throws IOException {
        var run = new Resolution(token);
        run.apply(new Assignment("language", "de", "default", 0));
        if (source.isPresent()) run.visit(LocalSources.relativeTo(cwd, source.get()));
        for (var entry : overrides.entrySet()) {
            var key = entry.getKey();
            if (!CLI.contains(key)) throw new IllegalArgumentException("Unknown override " + key);
            if (key.equals("models") && !entry.getValue().isEmpty()) run.reset(key);
            for (var value : entry.getValue()) {
                run.apply(new Assignment(key, path(key) ? LocalSources.relativeTo(cwd, value) : value, "CLI", 0));
            }
        }
        return new EffectiveValidationConfiguration(run.settings, run.history, run.visited, index);
    }

    private static boolean path(String key) {
        return Set.of("baseConfig", "config", "refdata", "refmapping").contains(key);
    }

    private static boolean list(String key) {
        return key.startsWith("model.") || LISTS.contains(key) || key.equals("models");
    }

    private final class Resolution {
        final CancellationToken token;
        final Map<String,List<Assignment>> settings = new LinkedHashMap<>();
        final Map<String,Set<String>> seen = new HashMap<>();
        final List<Assignment> history = new ArrayList<>();
        final Set<Path> visited = new LinkedHashSet<>(), active = new LinkedHashSet<>();
        long bytes;
        Resolution(CancellationToken token) { this.token = token; }

        void visit(String source) throws IOException {
            token.throwIfCancellationRequested();
            var file = LocalSources.resolve(index, source, DatasetIndex.Format.INI).getFirst();
            if (active.contains(file)) throw new IllegalArgumentException("Configuration cycle " + active + " -> " + file);
            if (!visited.add(file)) return;
            long size = Files.size(file);
            if (active.size() >= 32 || visited.size() > 256 || size > 1_048_576 || (bytes += size) > 8_388_608)
                throw new IOException("Configuration size or nesting limit at " + file);
            active.add(file);
            var assignments = parse(file, token);
            for (var key : List.of("baseConfig", "config")) {
                for (var item : assignments.reversed()) {
                    if (!item.key().equals(key)) continue;
                    history.add(item);
                    if (item.value().equals("NULL")) throw item.error("Expected configuration source");
                    try {
                        visit(item.value());
                    } catch (IllegalArgumentException invalid) {
                        throw item.error(invalid.getMessage());
                    }
                }
            }
            if (assignments.stream().anyMatch(a -> a.key().equals("models"))) reset("models");
            for (var item : assignments)
                if (!item.key().equals("baseConfig") && !item.key().equals("config")) apply(item);
            active.remove(file);
        }

        void reset(String key) {
            seen.remove(key);
            settings.remove(key);
        }

        void apply(Assignment item) {
            history.add(item);
            String key = item.key(), value = item.value();
            if (value.equals("NULL") && item.line() > 0) {
                reset(key);
                if (key.equals("language")) apply(new Assignment(key, "de", "default", 0));
                return;
            }
            if (value.isBlank()) throw item.error("Empty value");
            if (key.equals("language") && !value.matches("[a-z]{2,3}")) throw item.error("Expected language code");
            if (key.equals("scope") && value.codePointCount(0, value.length()) > 250) throw item.error("Scope exceeds 250 characters");
            if (key.equals("allObjectsAccessible") && !value.equals("true")
                    || key.equals("validation") && !value.equals("on"))
                throw item.error("Unsupported value " + value);
            if (list(key)) {
                if (!path(key) && !value.matches("[A-Za-z][A-Za-z0-9_]*")) throw item.error("Invalid model name");
                var values = settings.computeIfAbsent(key, ignored -> new ArrayList<>());
                if (seen.computeIfAbsent(key, ignored -> new HashSet<>()).add(value)) values.add(item);
            } else settings.put(key, List.of(item));
        }
    }

    private static List<Assignment> parse(Path file, CancellationToken token) throws IOException {
        var result = new ArrayList<Assignment>();
        var seen = new HashSet<String>();
        String section = "";
        int number = 0;
        for (String raw : Files.readAllLines(file)) {
            token.throwIfCancellationRequested();
            number++;
            String line = raw.strip();
            if (number == 1 && line.startsWith("\ufeff")) line = line.substring(1).strip();
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#") || line.startsWith("!!")) continue;
            var origin = file + ":" + number + " ";
            if (line.length() > 65536) throw new IllegalArgumentException(origin + "Line exceeds 65536 characters");
            if (line.startsWith("[") && line.endsWith("]")) {
                section = unquote(line.substring(1, line.length()-1).strip(), origin);
                if (!validSection(section)) throw new IllegalArgumentException(origin + "Unknown section " + section);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 1) throw new IllegalArgumentException(origin + "Expected key=value");
            var rawKey = line.substring(0, eq).strip();
            String key = key(section, rawKey);
            if (key == null) throw new IllegalArgumentException(origin + "Unsupported [" + section + "] " + rawKey);
            int opening = line.indexOf('{', eq + 1);
            if (key.startsWith("message.") && opening >= 0 && line.indexOf('}', opening) >= 0)
                throw new IllegalArgumentException(origin + rawKey + " does not support attribute placeholders");
            if (!seen.add(key)) throw new IllegalArgumentException(origin + "Repeated " + rawKey);
            var value = unquote(line.substring(eq+1).strip(), origin + rawKey + " ");
            var items = list(key) || path(key) ? value.split(";", -1) : new String[]{value};
            if (items.length > 1 && Arrays.stream(items).anyMatch(part -> part.strip().equals("NULL")))
                throw new IllegalArgumentException(origin + rawKey + " requires NULL on its own");
            for (var part : items) {
                String item = items.length == 1 ? part : part.strip();
                if (item.isBlank()) throw new IllegalArgumentException(origin + "Empty " + rawKey);
                if (path(key) && !item.equals("NULL")) {
                    try { item = LocalSources.relativeTo(file.getParent(), item); }
                    catch (IllegalArgumentException invalid) {
                        throw new IllegalArgumentException(origin + rawKey + " " + invalid.getMessage());
                    }
                }
                result.add(new Assignment(key, item, file.toString(), number));
            }
        }
        return result;
    }

    private static String unquote(String value, String origin) {
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() > 1)
            return value.substring(1, value.length()-1).replace("\\\"", "\"");
        if (value.indexOf('"') >= 0) throw new IllegalArgumentException(origin + "Invalid quoting");
        return value;
    }

    private static boolean validSection(String section) {
        return Set.of("CONFIGURATION", "PARAMETER", "ch.ehi.ilivalidator", "interlis.validator").contains(section)
                || section.length() <= 1024 && section.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*){2,}");
    }

    private static String key(String section, String name) {
        return switch (section) {
            case "CONFIGURATION" -> switch (name) {
                case "baseConfig" -> name;
                case "org.interlis2.validator.config" -> "config";
                case "ch.interlis.referenceData" -> "refdata";
                default -> null;
            };
            case "ch.ehi.ilivalidator" -> Set.of("config", "models", "refmapping", "allObjectsAccessible").contains(name) ? name : null;
            case "PARAMETER" -> Set.of("additionalModels", "validation").contains(name) ? name : null;
            case "interlis.validator" -> Set.of("language", "scope", "refModels", "refdata", "refmapping").contains(name) ? name : null;
            default -> {
                if (section.startsWith(DATA)) {
                    var id = section.substring(DATA.length());
                    if (id.matches("[A-Za-z][A-Za-z0-9_]*") && (Set.of("format", "source", "class", "topic",
                            "encoding", "header", "delimiter", "quote", "ignoreUnmappedColumns", "tidColumn",
                            "nullLiteral", "columns", "cacheTTL").contains(name) || name.matches("map[.].+")))
                        yield "datasource." + id + "." + name;
                    yield null;
                }
                if (section.startsWith(MODEL) && name.equals("additionalModels")
                        && section.substring(MODEL.length()).matches("[A-Za-z][A-Za-z0-9_]*"))
                    yield "model." + section.substring(MODEL.length());
                if (validSection(section) && name.matches("message(_[a-z]{2,3})?"))
                    yield "message." + section + "." + name;
                yield null;
            }
        };
    }
}
