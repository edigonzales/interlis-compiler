package guru.interlis.gui.application;

import guru.interlis.repository.RepositoryBase;
import guru.interlis.repository.RepositorySource;
import guru.interlis.repository.SourceLocator;

import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/** A local directory or credential-free HTTP(S) base. List order determines search priority. */
public record ConfiguredRepository(RepositorySource source, boolean enabled) {
    public ConfiguredRepository {
        Objects.requireNonNull(source);
    }

    /** Normalises an absolute folder or HTTP(S) base to its model index. */
    public static RepositorySource source(String location) {
        String value = location.strip();
        var lower = value.toLowerCase(Locale.ROOT);
        URI base;
        if (lower.startsWith("http:") || lower.startsWith("https:") || lower.startsWith("file:")) {
            base = URI.create(value).normalize();
        } else {
            Path path = Path.of(value);
            if (!path.isAbsolute()) throw new IllegalArgumentException("Expected absolute path");
            base = path.normalize().toUri();
        }
        if (base.isOpaque() || base.getRawUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || base.getPath() == null) {
            throw new IllegalArgumentException("Invalid repository base");
        }
        if (base.getScheme().equalsIgnoreCase("file")) {
            if (!Path.of(base).isAbsolute()) throw new IllegalArgumentException("Expected absolute path");
        } else if (base.getHost() == null) {
            throw new IllegalArgumentException("Missing repository host");
        }
        if (!base.getPath().endsWith("/")) base = URI.create(base + "/");
        return new RepositorySource(new RepositoryBase(base), new SourceLocator(base.resolve("ilimodels.xml").toString()));
    }
}
