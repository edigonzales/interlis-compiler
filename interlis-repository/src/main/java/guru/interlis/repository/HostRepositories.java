package guru.interlis.repository;

import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Explicit JVM composition; create one access per invocation, with no global cache or run state. */
public final class HostRepositories {
    private HostRepositories() { }
    /**
     * Owns the HTTP clients for one host invocation. All accessors return non-null values.
     * Close after the last use of the loader and all services created by this access.
     */
    public static final class Access implements AutoCloseable {
        private final HttpSourceLoader http;
        private final SourceLoader loader;
        private final ContentStore contentStore;
        private final Consumer<RepositoryCacheObservation> observations;

        private Access(Path workingDirectory, HttpSourceLoader http, ContentStore contentStore,
                       Consumer<RepositoryCacheObservation> observations) {
            this.http = http;
            this.loader = new RoutingSourceLoader(new FileSourceLoader(workingDirectory), http);
            this.contentStore = contentStore;
            this.observations = observations;
        }

        /** Routes local and HTTP sources for this invocation. */
        public SourceLoader loader() { return loader; }

        /** Returns the shared content store used for resolution locks. */
        public ContentStore contentStore() { return contentStore; }

        /** Returns the cache observer supplied by the host. */
        public Consumer<RepositoryCacheObservation> observations() { return observations; }

        /** Creates a service using this access's loader and content store. */
        public RepositoryClosureService closureService() {
            return closureService(loader);
        }

        /**
         * Uses a non-null decorator that delegates HTTP requests to this access's loader.
         * The access retains ownership of HTTP cache publication and supplies the lock store.
         */
        public RepositoryClosureService closureService(SourceLoader decoratedLoader) {
            return new RepositoryClosureService(decoratedLoader, contentStore, observations, http.persistsWith(contentStore));
        }

        /** Initiates HTTP client shutdown without waiting for termination. Repeated calls are harmless. */
        @Override public void close() {
            http.shutdownClients();
        }
    }

    /** Detailed invocation-local observations contain display-only sanitized source addresses. */
    public static Access createObserved(Path workingDirectory, RepositoryCacheConfiguration configuration,
                                        Consumer<RepositoryCacheObservation> observer) {
        return createObserved(workingDirectory,configuration,observer,new RepositoryProxyConfiguration.SystemDefault());
    }
    /** Captures the proxy selector once; no global network settings are changed. */
    public static Access createObserved(Path workingDirectory, RepositoryCacheConfiguration configuration,
                                        Consumer<RepositoryCacheObservation> observer, RepositoryProxyConfiguration proxy) {
        return createObserved(workingDirectory, configuration, observer, proxy, java.time.Clock.systemUTC());
    }
    /**
     * Uses an explicit non-null wall clock for persistent download ages. Clock reads
     * do not renew entries; construction still performs no IO. All existing host
     * isolation and observer-failure conditions apply.
     */
    public static Access createObserved(Path workingDirectory, RepositoryCacheConfiguration configuration,
            Consumer<RepositoryCacheObservation> observer, RepositoryProxyConfiguration proxy, java.time.Clock clock) {
        Objects.requireNonNull(workingDirectory); Objects.requireNonNull(configuration); Objects.requireNonNull(proxy); Objects.requireNonNull(clock);
        Objects.requireNonNull(observer, "observer");
        var warned = new AtomicBoolean();
        Runnable unavailable = () -> {
            if (warned.compareAndSet(false, true)) {
                RepositoryCacheObservation.global(RepositoryCacheEvent.WRITE_UNAVAILABLE).publishTo(observer);
            }
        };
        var persistent = configuration.directory().map(p -> new DirectoryContentStore(p, 16_777_216, unavailable));
        ContentStore store = persistent.<ContentStore>map(value -> value).orElseGet(InMemoryContentStore::new);
        var metadata = configuration.directory().map(p -> new DirectoryMetadataStore(p, unavailable)).orElse(null);
        var http = new HttpSourceLoader(persistent.orElse(null), metadata, observer, proxy, clock);
        return new Access(workingDirectory, http, store, observer);
    }
}
