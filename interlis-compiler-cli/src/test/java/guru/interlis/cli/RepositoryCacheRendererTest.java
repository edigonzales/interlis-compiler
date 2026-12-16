package guru.interlis.cli;

import guru.interlis.diagnostics.*;
import guru.interlis.repository.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RepositoryCacheRendererTest {
    final RepositoryCacheRenderer renderer=new RepositoryCacheRenderer();
    @Test void onlyDownloadsAreShownInEitherLanguage() {
        for (var event : RepositoryCacheEvent.values()) {
            var observation = new RepositoryCacheObservation(event, Optional.of("https://example.org/model.ili"));
            for (var language : DiagnosticLanguage.values()) {
                var rendered = renderer.render(observation, language, false);
                if (event == RepositoryCacheEvent.DOWNLOAD) {
                    String action = language == DiagnosticLanguage.DE ? "Download" : "download";
                    assertEquals(Optional.of("Info: " + action + "  <https://example.org/model.ili>"), rendered);
                } else {
                    assertTrue(rendered.isEmpty(), event.name());
                }
            }
        }
    }

    @Test void downloadAddressesRemainSafeWithColor() {
        var observation = new RepositoryCacheObservation(RepositoryCacheEvent.DOWNLOAD,
                Optional.of("https://user:password@example.org/😀\u202e.ili?token=secret#fragment"));
        String text = renderer.render(observation, DiagnosticLanguage.EN, true).orElseThrow();
        assertEquals("\u001b[36mInfo:\u001b[0m download  <https://example.org/😀\\u202e.ili>", text);
    }
}
