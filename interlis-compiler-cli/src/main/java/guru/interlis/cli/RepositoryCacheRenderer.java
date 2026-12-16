package guru.interlis.cli;

import guru.interlis.diagnostics.DiagnosticLanguage;
import guru.interlis.repository.RepositoryCacheEvent;
import guru.interlis.repository.RepositoryCacheObservation;

import java.util.Objects;
import java.util.Optional;

/** Pure host presentation of repository downloads and persistent model reads. */
public final class RepositoryCacheRenderer {
    /** Renders actual downloads and model cache files. Cache write warnings have their own diagnostic. */
    public Optional<String> render(RepositoryCacheObservation observation, DiagnosticLanguage language, boolean ansiEnabled) {
        return render(observation, language, ansiEnabled, false);
    }

    Optional<String> render(RepositoryCacheObservation observation, DiagnosticLanguage language,
                            boolean ansiEnabled, boolean replay) {
        Objects.requireNonNull(observation, "observation");
        Objects.requireNonNull(language, "language");
        boolean german = language == DiagnosticLanguage.DE;
        if (observation.event() == RepositoryCacheEvent.DOWNLOAD) {
            String source = observation.safeSource().map(ConsoleDiagnosticRenderer::delimitedLocation).orElse("<?>");
            return Optional.of(ConsoleDiagnosticRenderer.renderProgress(german ? "Download" : "download",
                    source, ansiEnabled));
        }
        if (observation.modelCacheFile().isEmpty()
                || (observation.event() != RepositoryCacheEvent.FRESH_HIT
                    && observation.event() != RepositoryCacheEvent.OFFLINE_HIT)) return Optional.empty();
        String path = ConsoleDiagnosticRenderer.delimitedLocation(observation.modelCacheFile().orElseThrow().toString());
        String line = ConsoleDiagnosticRenderer.renderProgress(german ? "aus Cache" : "cache hit", path, ansiEnabled);
        if (replay && observation.safeSource().isPresent()) {
            line += System.lineSeparator() + "      " + ConsoleDiagnosticRenderer.progressFields(
                    german ? "Quelle:" : "source:",
                    ConsoleDiagnosticRenderer.delimitedLocation(observation.safeSource().orElseThrow()));
        }
        return Optional.of(line);
    }
}
