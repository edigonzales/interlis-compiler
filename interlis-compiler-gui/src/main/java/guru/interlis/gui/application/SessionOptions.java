package guru.interlis.gui.application;

import guru.interlis.compiler.WarningPolicy;
import guru.interlis.diagnostics.DiagnosticLanguage;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.RepositoryCacheConfiguration;
import guru.interlis.repository.RepositoryConfig;
import guru.interlis.repository.RepositoryProxyConfiguration;
import guru.interlis.repository.internal.LocalModelDiscovery;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Ordered repository preferences. Only an empty list requests the standard search. */
public record SessionOptions(List<ConfiguredRepository> repositories, FetchPolicy fetchPolicy,
                             RepositoryCacheConfiguration cache, RepositoryProxyConfiguration proxy,
                             WarningPolicy warnings, DiagnosticLanguage diagnosticLanguage) {
    public SessionOptions {
        repositories = List.copyOf(repositories);
        if (repositories.stream().map(row -> row.source().base()).distinct().count() != repositories.size()) {
            throw new IllegalArgumentException("Repository bases must be unique");
        }
        Objects.requireNonNull(fetchPolicy);
        Objects.requireNonNull(cache);
        Objects.requireNonNull(proxy);
        Objects.requireNonNull(warnings);
        Objects.requireNonNull(diagnosticLanguage);
    }

    public static SessionOptions defaults() {
        return new SessionOptions(List.of(), FetchPolicy.defaults(),
                RepositoryCacheConfiguration.defaults(Path.of(System.getProperty("user.home"))),
                new RepositoryProxyConfiguration.SystemDefault(), WarningPolicy.ALLOW_WARNINGS, DiagnosticLanguage.EN);
    }

    RepositoryConfig resolutionConfig() {
        var sources = repositories.isEmpty() ? List.of(ConfiguredRepository.source(LocalModelDiscovery.DEFAULT_REPOSITORY))
                : repositories.stream().filter(ConfiguredRepository::enabled).map(ConfiguredRepository::source).toList();
        return new RepositoryConfig(sources, fetchPolicy);
    }

    /** Presentation changes do not invalidate a completed compiler run. */
    public boolean sameCompileOptions(SessionOptions other) {
        return resolutionConfig().equals(other.resolutionConfig()) && repositories.isEmpty() == other.repositories.isEmpty()
                && cache.equals(other.cache) && proxy.equals(other.proxy) && warnings == other.warnings;
    }

    public SessionOptions withWarnings(WarningPolicy policy) {
        return new SessionOptions(repositories, fetchPolicy, cache, proxy, policy, diagnosticLanguage);
    }
}
