package guru.interlis.gui.infrastructure;

import guru.interlis.gui.application.SessionOptions;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** User preferences only. No sources, diagnostics, workspaces or compiler results are retained. */
public record GuiSettings(Theme theme, SessionOptions session,
                          Optional<Bounds> window, Map<String, Integer> dividers, Optional<Path> lastDirectory) {
    public enum Theme {
        LIGHT, DARK;

        @Override
        public String toString() {
            return this == LIGHT ? "Light" : "Dark";
        }
    }

    public record Bounds(int x, int y, int width, int height) {
        public Bounds {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Invalid saved window size");
            }
        }
    }

    public GuiSettings {
        Objects.requireNonNull(theme);
        Objects.requireNonNull(session);
        Objects.requireNonNull(window);
        dividers = Map.copyOf(dividers);
        lastDirectory = lastDirectory.map(path -> path.toAbsolutePath().normalize());
    }

    public static GuiSettings defaults() {
        return new GuiSettings(Theme.LIGHT, SessionOptions.defaults(), Optional.empty(), Map.of(), Optional.empty());
    }
}
