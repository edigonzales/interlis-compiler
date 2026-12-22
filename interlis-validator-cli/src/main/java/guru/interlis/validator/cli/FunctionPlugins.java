package guru.interlis.validator.cli;

import guru.interlis.model.CompiledSchema;
import guru.interlis.validation.FunctionRegistry;
import guru.interlis.validation.RuntimeBindings;
import guru.interlis.validation.ValidationFunctionProvider;
import guru.interlis.validation.functions.MathFunctions;
import guru.interlis.validation.functions.TextFunctions;
import guru.interlis.validation.functions.ElementsFunctions;
import guru.interlis.validation.functions.ObjectPoolFunctions;

import java.io.IOException;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Consumer;

final class FunctionPlugins {
    private FunctionPlugins() { }

    static RuntimeBindings load(CompiledSchema schema, List<Path> jars, Path cwd, Consumer<Path> protect)
            throws IOException {
        var registry = new FunctionRegistry(schema);
        new MathFunctions().register(registry);
        new TextFunctions().register(registry);
        new ElementsFunctions().register(registry);
        new ObjectPoolFunctions().register(registry);
        for (var jar : jars) {
            var path = cwd.resolve(jar).normalize().toAbsolutePath();
            try {
                load(path, registry, protect);
            } catch (RuntimeException | ServiceConfigurationError | LinkageError failure) {
                throw new IOException("Cannot load plugin " + path + ": " + failure.getMessage(), failure);
            }
        }
        return registry.bindings();
    }

    private static void load(Path jar, FunctionRegistry registry, Consumer<Path> protect) throws IOException {
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
            throw new IOException("Expected a modular plugin JAR: " + jar);
        }
        protect.accept(jar);
        var root = ModuleFinder.of(jar);
        var module = root.findAll().iterator().next().descriptor();
        var service = ValidationFunctionProvider.class;
        if (module.isAutomatic() || module.provides().stream().noneMatch(p -> p.service().equals(service.getName()))) {
            throw new IOException("Missing provides " + service.getName() + " in " + jar);
        }
        var parent = ModuleLayer.boot();
        var libs = jar.resolveSibling("lib");
        var dependencies = Files.isDirectory(libs) ? ModuleFinder.of(libs) : ModuleFinder.of();
        var configuration = parent.configuration().resolve(root, dependencies, Set.of(module.name()));
        configuration.modules().forEach(m -> m.reference().location().ifPresent(uri -> protect.accept(Path.of(uri))));
        var layer = parent.defineModulesWithOneLoader(configuration, service.getClassLoader());
        var plugin = layer.findModule(module.name()).orElseThrow();
        var providers = ServiceLoader.load(layer, service).stream()
                .filter(provider -> provider.type().getModule() == plugin)
                .toList();
        if (providers.isEmpty()) throw new IOException("No function provider found in " + jar);
        for (var provider : providers) provider.get().register(registry);
    }
}
