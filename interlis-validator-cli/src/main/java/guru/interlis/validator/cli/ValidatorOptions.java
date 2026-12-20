package guru.interlis.validator.cli;

import guru.interlis.validation.ValidationOptions;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

record ValidatorOptions(List<Path> primary, List<Path> reference, List<String> repositories,
                        List<String> models, Set<String> flags, Storage storage, Optional<Path> tempDir,
                        int maxDiagnostics, Optional<Path> log, Optional<Path> xtfLog) {
    enum Storage { MEMORY, MVSTORE, FILE_POOL }

    private static final Set<String> FLAGS = Set.of("--help", "--version", "--offline", "--verbose", "--partial", "--strict-charset", "--json");
    private static final Set<String> VALUES = Set.of("--repository", "--model", "--refdata", "--storage",
            "--temp-dir", "--max-diagnostics", "--log", "--xtflog");
    private static final Set<String> REPEATABLE = Set.of("--repository", "--model", "--refdata");

    static ValidatorOptions parse(List<String> args) {
        var flags = new LinkedHashSet<String>();
        var values = new LinkedHashSet<String>();
        var repositories = new ArrayList<String>();
        var models = new ArrayList<String>();
        var primary = new ArrayList<Path>();
        var reference = new ArrayList<Path>();
        Storage storage = Storage.MEMORY;
        Optional<Path> tempDir = Optional.empty();
        Optional<Path> log = Optional.empty();
        Optional<Path> xtfLog = Optional.empty();
        int maxDiagnostics = ValidationOptions.defaults().maxDiagnosticExamples();
        boolean positional = false;
        for (int i = 0; i < args.size(); i++) {
            var arg = args.get(i);
            if (!positional && arg.equals("--")) {
                positional = true;
            } else if (!positional && FLAGS.contains(arg)) {
                if (!flags.add(arg)) throw new IllegalArgumentException("Duplicate option " + arg);
            } else if (!positional && VALUES.contains(arg)) {
                if (!REPEATABLE.contains(arg) && !values.add(arg)) {
                    throw new IllegalArgumentException("Duplicate option " + arg);
                }
                if (++i == args.size() || args.get(i).isBlank() || args.get(i).startsWith("-")) {
                    throw new IllegalArgumentException("Missing value for " + arg);
                }
                var value = args.get(i);
                switch (arg) {
                    case "--repository" -> repositories.add(value);
                    case "--model" -> models.add(value);
                    case "--refdata" -> reference.add(Path.of(value));
                    case "--log" -> log = Optional.of(Path.of(value));
                    case "--xtflog" -> xtfLog = Optional.of(Path.of(value));
                    case "--temp-dir" -> tempDir = Optional.of(Path.of(value));
                    case "--storage" -> storage = switch (value) {
                        case "memory" -> Storage.MEMORY;
                        case "mvstore" -> Storage.MVSTORE;
                        case "file-pool" -> Storage.FILE_POOL;
                        default -> throw new IllegalArgumentException("Expected memory, mvstore or file-pool for --storage");
                    };
                    case "--max-diagnostics" -> maxDiagnostics = diagnosticLimit(value);
                    default -> throw new IllegalStateException("Unexpected option " + arg);
                }
            } else if (!positional && arg.startsWith("-")) {
                throw new IllegalArgumentException("Unknown option " + arg);
            } else {
                if (arg.isBlank()) throw new IllegalArgumentException("Expected a nonempty file path");
                primary.add(Path.of(arg));
            }
        }
        if (flags.contains("--help")) {
            if (args.size() != 1) throw new IllegalArgumentException("Use --help on its own");
        } else if (flags.contains("--version")) {
            if (args.size() != (flags.contains("--json") ? 2 : 1)) {
                throw new IllegalArgumentException("Use --version with only the optional --json");
            }
        } else if (primary.isEmpty()) {
            throw new IllegalArgumentException("Expected at least one primary XTF file");
        }
        if (tempDir.isPresent() && storage == Storage.MEMORY) {
            throw new IllegalArgumentException("--temp-dir requires --storage mvstore or --storage file-pool");
        }
        return new ValidatorOptions(List.copyOf(primary), List.copyOf(reference), List.copyOf(repositories),
                List.copyOf(models), Set.copyOf(flags), storage, tempDir, maxDiagnostics, log, xtfLog);
    }

    private static int diagnosticLimit(String value) {
        try {
            int limit = Integer.parseInt(value);
            if (limit > 0) return limit;
        } catch (NumberFormatException invalid) {
            // Report the same option error for invalid syntax and overflow.
        }
        throw new IllegalArgumentException("--max-diagnostics requires a positive integer");
    }

    boolean has(String option) {
        return flags.contains(option);
    }

    static String usage() {
        return """
                Usage: interlis-validator [--repository LOCATION] [--model NAME] [--refdata FILE]
                       [--offline] [--partial] [--strict-charset] [--storage memory|mvstore|file-pool] [--temp-dir DIRECTORY]
                       [--log FILE] [--xtflog FILE] [--max-diagnostics N] [--json] [--verbose] [--] FILE [FILE ...]
                       interlis-validator --help
                       interlis-validator --version [--json]

                --strict-charset     Check the character repertoire (errors in 2.3, information in 2.4).
                --log FILE           Write a full UTF-8 validation log.
                --xtflog FILE        Write a full IliVErrors log in XTF 2.3.
                --max-diagnostics N  Limit console and JSON examples only (default 200).
                """;
    }
}
