package guru.interlis.gui.application;

import guru.interlis.repository.SourceLoadException;
import guru.interlis.source.SourceId;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/** Discovery of an explicitly added file, separate from the contents captured at compile time. */
public record LocalInput(Path path, SourceId source, Optional<Problem> problem) {
    public LocalInput {
        Objects.requireNonNull(path);
        Objects.requireNonNull(source);
        Objects.requireNonNull(problem);
    }

    public record Problem(Path path, SourceLoadException.Reason reason, String message) {
        public Problem {
            Objects.requireNonNull(path);
            Objects.requireNonNull(reason);
            Objects.requireNonNull(message);
        }
    }
}
