package guru.interlis.cli;

import guru.interlis.diagnostics.DiagnosticLanguage;
import guru.interlis.repository.RepositorySearchStep;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

import static guru.interlis.cli.ConsoleDiagnosticRenderer.delimitedLocation;
import static guru.interlis.cli.ConsoleDiagnosticRenderer.renderProgress;
import static guru.interlis.cli.ConsoleDiagnosticRenderer.safeLogValue;

/** Pure presentation of current repository observations; never performs IO or model selection. */
public final class RepositoryResolutionRenderer {
    String renderLocalSearch(Path directory, DiagnosticLanguage language, boolean ansiEnabled) {
        return renderProgress(language == DiagnosticLanguage.DE ? "scanne" : "scan",
                delimitedLocation(directory.toString()), ansiEnabled);
    }

    String renderSkippedInvalidEncoding(Path source, DiagnosticLanguage language, boolean ansiEnabled) {
        String path = delimitedLocation(source.toString());
        boolean german = language == DiagnosticLanguage.DE;
        return renderProgress(german ? "übergehe" : "skipping",
                path + (german ? " (ungültiges UTF-8)" : " (invalid UTF-8)"), ansiEnabled);
    }

    /** Renders lookup and selection progress. The existing diagnostic owner reports search warnings. */
    public Optional<String> render(RepositorySearchStep step, DiagnosticLanguage language,
                                   boolean ansiEnabled) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(language, "language");
        if (step.warning()) return Optional.empty();
        boolean german = language == DiagnosticLanguage.DE;
        String model = delimitedLocation(step.modelName());
        if (step.kind() == RepositorySearchStep.Kind.LOOKUP) {
            return Optional.of(renderProgress(german ? "suche" : "lookup",
                    model + " in " + delimitedLocation(step.repository().toString()), ansiEnabled));
        }

        String selected = german ? "gewählt" : "selected";
        String detail = step.detail();
        // RepositorySearch stores the version followed by a space and the URI, whose spaces are encoded.
        int separator = detail.lastIndexOf(' ');
        if (separator < 0 || separator == detail.length() - 1) {
            return Optional.of(renderProgress(selected, model, ansiEnabled));
        }
        String version = safeLogValue(detail.substring(0, separator));
        String source = delimitedLocation(RepositorySearchStep.safeUri(detail.substring(separator + 1)));
        return Optional.of(renderProgress(selected,
                model + " (" + version + ")" + (german ? " aus " : " from ") + source, ansiEnabled));
    }
}
