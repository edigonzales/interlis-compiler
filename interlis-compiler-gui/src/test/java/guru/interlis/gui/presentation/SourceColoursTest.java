package guru.interlis.gui.presentation;

import guru.interlis.execution.CancellationToken;
import guru.interlis.gui.presentation.SourcePreviewModel.Ink;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.SyntaxServices;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SourceColoursTest {
    @Test
    void compilerTokensAndCommentsShareTheDiagnosticCoordinatesEvenDuringRecovery() {
        checkRecoveredSource("2.3");
        checkRecoveredSource("2.4");
    }

    private static void checkRecoveredSource(String edition) {
        var source = source("!! 🦊\r\nINTERLIS " + edition + ";\r\n/** doc\r\n MODEL */\nMODEL Roads AT \"x\" VERSION \"1\" =\n"
                + "/* long\r\n comment */ DOMAIN Label = TEXT*42;\nEND Roads");
        var syntax = SyntaxServices.create().parse(source, ParseOptions.defaults(ParseMode.EDITOR), CancellationToken.none());
        assertFalse(syntax.diagnostics().isEmpty(), "missing final dot");
        int start = source.text().indexOf("42");
        var preview = SourcePreviewModel.from(source, Optional.of(syntax), Optional.of(source.range(start, start + 2))).orElseThrow();
        var mark = preview.highlight().orElseThrow();
        assertEquals("42", preview.displayText().substring(mark.start(), mark.end()));
        assertTrue(preview.spans().contains(new SourcePreviewModel.Span(mark.start(), mark.end(), Ink.NUMBER)));
        assertColour(preview, "!! 🦊", Ink.COMMENT);
        assertColour(preview, "/** doc\n MODEL */", Ink.COMMENT);
        assertColour(preview, "/* long\n comment */", Ink.COMMENT);
        assertColour(preview, "MODEL", Ink.KEYWORD);
        assertColour(preview, "\"x\"", Ink.STRING);
        assertFalse(preview.spans().stream().anyMatch(span -> preview.displayText().substring(span.start(), span.end()).equals("Roads")));
        var changed = SourcePreviewModel.from(source("changed"), Optional.of(syntax), Optional.empty()).orElseThrow();
        assertTrue(changed.spans().isEmpty(), "distinct workspaces may share revision numbers");
        assertEquals("changed", changed.displayText());
    }

    @Test
    void endOfFileRemainsVisibleWhenALongLastLineStartsJustInsideThePageBoundary() {
        var source = source("!\n" + "a".repeat(19_000));
        var end = source.range(source.length(), source.length());
        var page = SourcePreviewModel.from(source, Optional.of(end)).orElseThrow();
        assertEquals(source.length(), page.endOffset());
        assertEquals(page.displayText().length(), page.highlight().orElseThrow().start());
        assertEquals(page.displayText().length(), page.highlight().orElseThrow().end());
        var previous = page.adjacent(Optional.empty(), false);
        assertTrue(previous.highlight().isEmpty());
        assertEquals(end, previous.adjacent(Optional.empty(), true).highlight().orElseThrow().original());
    }

    @Test
    void pagesCoverMultilineCommentAndDoNotSplitCrLfOrSurrogatePairs() {
        var source = source("/*" + "a".repeat(17_997) + "🦊" + "a".repeat(11_998) + "\r\n" + "b".repeat(20_000)
                + "*/\nINTERLIS 2.4; MODEL M AT \"x\" VERSION \"1\" = END M.");
        var syntax = Optional.of(SyntaxServices.create().parse(source, ParseOptions.defaults(ParseMode.EDITOR), CancellationToken.none()));
        var page = SourcePreviewModel.from(source, syntax, Optional.empty()).orElseThrow();
        assertTrue(page.originalText().endsWith("🦊"));
        for (int i = 0; i < 10 && page.endOffset() < source.length(); i++) {
            var next = page.adjacent(syntax, true);
            assertTrue(next.startOffset() <= page.endOffset() && next.endOffset() > page.endOffset());
            assertFalse(next.originalText().endsWith("\r"));
            assertTrue(next.spans().stream().anyMatch(span -> span.start() == 0 && span.ink() == Ink.COMMENT));
            page = next;
        }
        assertEquals(source.length(), page.endOffset());
        assertColour(page, "MODEL", Ink.KEYWORD);
        while (page.startOffset() > 0) {
            var previous = page.adjacent(syntax, false);
            assertTrue(previous.startOffset() < page.startOffset() && previous.endOffset() >= page.startOffset());
            page = previous;
        }
        assertEquals(0, page.startOffset());
    }

    private static SourceText source(String text) {
        return new SourceText(new SourceId("memory:/roads.ili"), new SourceRevision(1), text);
    }

    private static void assertColour(SourcePreviewModel page, String text, Ink ink) {
        assertTrue(page.spans().stream().anyMatch(span -> span.ink() == ink
                && page.displayText().substring(span.start(), span.end()).equals(text)), text);
    }
}
