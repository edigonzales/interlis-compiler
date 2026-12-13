package guru.interlis.gui;

import guru.interlis.gui.presentation.DiagnosticPresenter;
import guru.interlis.source.SourceId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SafeTextRenderingTest {
    @Test
    void sourceDisplayRemovesCredentialsQueriesAndFragments() {
        var id = new SourceId("https://user:password@example.test/model.ili?token=secret#private");
        assertEquals("https://example.test/model.ili", DiagnosticPresenter.displaySource(id));
        assertEquals("model.ili", DiagnosticPresenter.shortSource(id));
        assertEquals("shared models.ili", DiagnosticPresenter.shortSource(new SourceId("file:///a/shared%20models.ili")));
    }
}
