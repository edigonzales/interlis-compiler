package guru.interlis.validator.cli;

import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.DatasetIndex;
import guru.interlis.validation.ValidationOptions;
import guru.interlis.validation.host.ConfigurationResolver;
import guru.interlis.validation.host.EffectiveValidationConfiguration;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

record ValidatorOptions(List<Path> primary, Configuration configuration, List<String> repositories,
                        List<String> models, List<String> validationModels, List<Path> plugins, List<String> parameters,
                        Set<String> flags, Storage storage, Optional<Path> tempDir,
                        int maxDiagnostics, Optional<Path> log, Optional<Path> xtfLog) {
    record Configuration(Optional<String> source, List<Path> catalogs, List<String> activateFor, Optional<String> scopeParameter,
                         Map<String,List<String>> overrides) {
        EffectiveValidationConfiguration resolve(Path cwd, CancellationToken token) throws IOException {
            var index = new DatasetIndex(catalogs.stream().map(cwd::resolve).toList(), token);
            return new ConfigurationResolver(cwd, index).resolve(source, overrides, token);
        }
    }

    ValidatorOptions configured(EffectiveValidationConfiguration config, List<String> checks) {
        return new ValidatorOptions(primary, configuration, repositories, config.values("models"), checks,
                plugins, parameters, flags, storage, tempDir, maxDiagnostics, log, xtfLog);
    }

    enum Storage { MEMORY, MVSTORE, FILE_POOL }

    private static final Set<String> FLAGS = Set.of("--explain-config", "--help", "--version", "--offline", "--online-refdata", "--offline-models",
            "--verbose", "--partial", "--strict-charset", "--json");
    private static final Set<String> VALUES = Set.of("--refmapping", "--ref-model", "--data-repository", "--validation-for",
            "--repository", "--model", "--validation-model", "--plugin", "--parameter", "--refdata", "--storage",
            "--config", "--scope", "--scope-parameter", "--language", "--temp-dir", "--max-diagnostics", "--log", "--xtflog");
    private static final Set<String> REPEATABLE = Set.of("--refmapping", "--ref-model", "--data-repository", "--validation-for",
            "--repository", "--model", "--validation-model", "--plugin", "--parameter", "--refdata");

    static ValidatorOptions parse(List<String> args) {
        var flags = new LinkedHashSet<String>();
        var values = new LinkedHashSet<String>();
        var repositories = new ArrayList<String>();
        var models = new ArrayList<String>();
        var validationModels = new LinkedHashSet<String>();
        var plugins = new ArrayList<Path>();
        var parameters = new ArrayList<String>();
        var primary = new ArrayList<Path>();
        var overrides = new LinkedHashMap<String,List<String>>();
        var catalogs = new ArrayList<Path>();
        var activateFor = new LinkedHashSet<String>();
        Optional<String> config = Optional.empty(), scopeParameter = Optional.empty();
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
                    case "--validation-model" -> validationModels.add(value);
                    case "--plugin" -> plugins.add(Path.of(value));
                    case "--parameter" -> parameters.add(value);
                    case "--config" -> config = Optional.of(value);
                    case "--scope-parameter" -> scopeParameter = Optional.of(value);
                    case "--data-repository" -> catalogs.add(Path.of(value));
                    case "--validation-for" -> activateFor.add(value);
                    case "--scope", "--language", "--refmapping", "--refdata", "--ref-model" -> {
                        String key = arg.equals("--ref-model") ? "refModels" : arg.substring(2);
                        overrides.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value);
                    }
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
        } else if (primary.isEmpty() && !flags.contains("--explain-config")) {
            throw new IllegalArgumentException("Expected at least one primary XTF file");
        }
        if (tempDir.isPresent() && storage == Storage.MEMORY) {
            throw new IllegalArgumentException("--temp-dir requires --storage mvstore or --storage file-pool");
        }
        if (flags.contains("--explain-config") && (log.isPresent() || xtfLog.isPresent()))
            throw new IllegalArgumentException("--explain-config cannot write validation logs");
        if (!models.isEmpty()) overrides.put("models", models);
        if (!validationModels.isEmpty()) overrides.put("additionalModels", List.copyOf(validationModels));
        String scopeKey = "IliVRuntime_V1_0.Scope=";
        for (var parameter : parameters) {
            if (parameter.startsWith(scopeKey))
                overrides.putIfAbsent("scope", List.of(parameter.substring(scopeKey.length())));
        }
        overrides.replaceAll((key, list) -> List.copyOf(list));
        var configuration = new Configuration(config, List.copyOf(catalogs), List.copyOf(activateFor), scopeParameter,
                Collections.unmodifiableMap(overrides));
        return new ValidatorOptions(List.copyOf(primary), configuration, List.copyOf(repositories),
                List.copyOf(models), List.copyOf(validationModels), List.copyOf(plugins), List.copyOf(parameters),
                Set.copyOf(flags), storage, tempDir, maxDiagnostics, log, xtfLog);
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
                       [--validation-model NAME] [--plugin FILE] [--parameter MODEL.NAME=VALUE]
                       [--offline | --online-refdata] [--partial] [--strict-charset] [--storage memory|mvstore|file-pool] [--temp-dir DIRECTORY]
                       [--log FILE] [--xtflog FILE] [--max-diagnostics N] [--json] [--verbose] [--] FILE [FILE ...]
                       interlis-validator --help
                       interlis-validator --version [--json]

                --config SOURCE      Load one local INI entry point, including baseConfig and config references.
                --online-refdata     Allow HTTP refresh for selected CSV reference sources.
                --offline-models     Only resolve models locally or from cache.
                --explain-config     Show effective settings and origins without running validation.
                --data-repository DIR  Resolve ilidata: identifiers from a local ilidata.xml (repeatable).
                --refmapping SOURCE  Select reference files using IliVRefData_V1_0 (repeatable).
                --ref-model NAME     Compile an extra reference model (repeatable).
                --scope TEXT         Select mappings and bind IliVRuntime_V1_0.Scope if declared.
                --scope-parameter NAME  Also bind scope to a typed model parameter.
                --language CODE      Select localized constraint messages (default de).
                --validation-for MODEL  Limit conditional checks to this primary model (repeatable).
                --validation-model NAME  Apply an additional model's VIEW TOPICs (repeatable).
                --parameter NAME=V   Bind a qualified numeric, text or Boolean model parameter (repeatable).
                --plugin FILE        Load a trusted local function provider JAR (repeatable).
                --strict-charset     Check the character repertoire (errors in 2.3, information in 2.4).
                --log FILE           Write a full UTF-8 validation log.
                --xtflog FILE        Write a full IliVErrors log in XTF 2.3.
                --max-diagnostics N  Limit console and JSON examples only (default 200).
                """;
    }
}
