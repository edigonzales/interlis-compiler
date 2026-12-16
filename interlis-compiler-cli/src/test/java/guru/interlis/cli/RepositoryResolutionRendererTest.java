package guru.interlis.cli;

import guru.interlis.diagnostics.*;
import guru.interlis.repository.*;
import java.net.URI;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RepositoryResolutionRendererTest {
    @Test void currentProgressUsesCommonLocalizedSafeAndColoredPresentation() {
        var renderer = new RepositoryResolutionRenderer();
        for (var kind : List.of(RepositorySearchStep.Kind.LOOKUP, RepositorySearchStep.Kind.SELECTED)) {
            var observation = new RepositorySearchStep("Model\n\u001b",
                    URI.create("https://user:password@example.org/?secret=value#fragment"), kind,
                    "version > 1\n\u001b https://user:password@example.org/model%E2%80%AE.ili?secret=value#fragment");
            for (var language : DiagnosticLanguage.values()) {
                String text = renderer.render(observation, language, false).orElseThrow();
                assertTrue(text.startsWith("Info: "), text);
                boolean lookup = kind == RepositorySearchStep.Kind.LOOKUP;
                assertTrue(text.contains(lookup
                        ? (language == DiagnosticLanguage.DE ? "suche     " : "lookup    ")
                        : (language == DiagnosticLanguage.DE ? "gewählt   " : "selected  ")), text);
                if (!lookup) {
                    String from = language == DiagnosticLanguage.DE ? " aus " : " from ";
                    assertTrue(text.contains("(version \\u003e 1\\u000a\\u001b)" + from
                            + "<https://example.org/model\\u202e.ili>"), text);
                }
                assertFalse(text.contains("[ILI-"), text);
                assertTrue(text.contains("Model\\u000a\\u001b"), text);
                for (String secret : List.of("password", "user", "secret", "value", "fragment")) assertFalse(text.contains(secret), text);
                assertEquals(1, text.lines().count(), text);
                assertTrue(renderer.render(observation, language, true).orElseThrow().startsWith("\u001b[36mInfo:\u001b[0m"));
            }
        }
        for (var kind : RepositorySearchStep.Kind.values()) if (kind != RepositorySearchStep.Kind.LOOKUP && kind != RepositorySearchStep.Kind.SELECTED)
            assertTrue(renderer.render(new RepositorySearchStep("Model", URI.create("https://example.org/"), kind, ""),
                    DiagnosticLanguage.EN, false).isEmpty());
    }
}
