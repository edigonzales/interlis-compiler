package guru.interlis.cli;

import guru.interlis.diagnostics.*;
import guru.interlis.repository.RepositorySearchStep;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRange;
import guru.interlis.source.SourceText;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** Pure presentation from canonical data and explicitly supplied source revisions; never loads files. */
public final class ConsoleDiagnosticRenderer {
    /** English convenience overload, independent of the process locale. */
    public String render(Diagnostic diagnostic, Map<SourceId, SourceText> sources) {
        return render(diagnostic, sources, DiagnosticLanguage.EN);
    }

    /**
     * Renders primary/related locations and safe text. Sources remain owned by the
     * caller. Only matching revisions produce 1-based UTF-16 line/column positions;
     * missing/stale source text produces explicit revision/offset information.
     */
    public String render(Diagnostic diagnostic, Map<SourceId, SourceText> sources,
                         DiagnosticLanguage language) {
        return render(diagnostic, sources, language, false);
    }

    /** Explicit pure style projection; legacy overloads remain plain. */
    public String render(Diagnostic diagnostic, Map<SourceId, SourceText> sources,
                         DiagnosticLanguage language, boolean ansiEnabled) {
        return render(diagnostic, sources, language, RenderOptions.defaults(ansiEnabled));
    }

    /** Renders safe diagnostic text. Context options add a bounded frame, related locations and hints. */
    public String render(Diagnostic diagnostic, Map<SourceId, SourceText> sources,
                         DiagnosticLanguage language, RenderOptions options) {
        return render(diagnostic, sources, language, options, null);
    }

    String render(Diagnostic diagnostic, Map<SourceId, SourceText> sources,
                  DiagnosticLanguage language, RenderOptions options, Path workingDirectory) {
        Objects.requireNonNull(options, "options");
        boolean ansiEnabled = options.ansiEnabled();
        var styler = new AnsiStyler();
        Objects.requireNonNull(diagnostic, "diagnostic"); Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(language, "language");
        var formatter = new DiagnosticMessageFormatter();
        var message = formatter.format(diagnostic, language);
        var out = new StringBuilder();
        out.append(severityPrefix(diagnostic.severity(), ansiEnabled));
        diagnostic.primaryRange().ifPresent(range -> out.append(styler.style(AnsiStyler.Role.LOCATION, location(range, sources, workingDirectory), ansiEnabled)).append(": "));
        out.append(message.text());
        if (!options.verbose()) return out.toString();
        new DiagnosticSnippetRenderer().renderPrimary(diagnostic, sources, options, styler)
                .ifPresent(frame -> out.append('\n').append(frame));
        for (var related : diagnostic.relatedLocations()) {
            out.append('\n').append("  ").append(language == DiagnosticLanguage.DE ? "Verwandte Stelle: " : "Related location: ")
                    .append(styler.style(AnsiStyler.Role.LOCATION, location(related.range(), sources, workingDirectory), ansiEnabled)).append(": ")
                    .append(formatter.formatRelated(related, language));
        }
        message.hint().ifPresent(hint -> out.append('\n').append("  ")
                .append(styler.style(AnsiStyler.Role.HINT, language == DiagnosticLanguage.DE ? "Hinweis: " : "Hint: ", ansiEnabled)).append(hint));
        return out.toString();
    }

    static String renderLog(Severity severity, String message, boolean ansiEnabled) {
        return severityPrefix(severity, ansiEnabled) + DiagnosticMessageFormatter.safeText(message);
    }

    static String renderProgress(String action, String detail, boolean ansiEnabled) {
        return renderLog(Severity.INFO, progressFields(action, detail), ansiEnabled);
    }

    static String progressFields(String action, String detail) {
        return "%-9s %s".formatted(action, detail);
    }

    private static String severityPrefix(Severity severity, boolean ansiEnabled) {
        String label = switch (severity) {
            case ERROR -> "Error:";
            case WARNING -> "Warning:";
            case INFO -> "Info:";
            case HINT -> "Hint:";
        };
        return new AnsiStyler().style(AnsiStyler.Role.valueOf(severity.name()), label, ansiEnabled) + " ";
    }

    static String delimitedLocation(String value) {
        return "<" + safeLogValue(value) + ">";
    }

    static String safeLogValue(String value) {
        return DiagnosticMessageFormatter.safeText(value).replace("<", "\\u003c").replace(">", "\\u003e");
    }

    private static String sourceLocation(String id, Path workingDirectory) {
        if (id.regionMatches(true, 0, "file:", 0, 5)) {
            try {
                Path file = Path.of(URI.create(id)).normalize();
                if (workingDirectory != null) {
                    Path base = workingDirectory.toAbsolutePath().normalize();
                    if (file.startsWith(base) && !file.equals(base)) file = base.relativize(file);
                }
                return safeLogValue(file.toString());
            } catch (IllegalArgumentException invalid) {
                return delimitedLocation(id);
            }
        }
        if (id.regionMatches(true, 0, "http:", 0, 5) || id.regionMatches(true, 0, "https:", 0, 6)) {
            return delimitedLocation(RepositorySearchStep.safeUri(id));
        }
        return delimitedLocation(id);
    }

    private static String location(SourceRange range, Map<SourceId, SourceText> sources, Path workingDirectory) {
        String id = sourceLocation(range.source().value(), workingDirectory);
        var source = sources.get(range.source());
        if (source != null && source.id().equals(range.source()) && source.revision().equals(range.revision())
                && range.startOffset() <= source.length() && range.endOffset() <= source.length()) {
            var position = source.lineMap().positionAt(range.startOffset());
            return id + ":" + (position.line() + 1) + ":" + (position.character() + 1);
        }
        return id + "@" + range.revision().value() + " (UTF-16 "
                + range.startOffset() + ".." + range.endOffset() + ")";
    }

}
