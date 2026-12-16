package guru.interlis.gui;

import com.formdev.flatlaf.FlatLaf;
import guru.interlis.gui.application.CompileResult;
import guru.interlis.gui.application.CompileService;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import static guru.interlis.gui.GuiCompileProbe.await;
import static guru.interlis.gui.GuiCompileProbe.component;
import static guru.interlis.gui.GuiCompileProbe.documentOffset;
import static guru.interlis.gui.GuiCompileProbe.drop;
import static guru.interlis.gui.GuiCompileProbe.require;

public final class GuiDiagnosticsProbe {
    public static void main(String[] args) {
        try {
            run();
        } catch (Exception | AssertionError failure) {
            failure.printStackTrace();
            // A remaining Swing window can otherwise keep the failed probe alive until timeout.
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        Path cwd = Path.of("").toAbsolutePath();
        Path dir = Files.createTempDirectory(cwd, "diagnostic-fixtures-");
        String originalSource = "!! Gebäude und Büros in Zürich, Sektor 𝐀\r\nINTERLIS 2.4;\r\nMODEL Registry AT \"https://example.invalid\" VERSION \"1\" =\r\n"
                + "  TOPIC Office = END Office;\r\n"
                + "  TOPIC Records =\r\n    CLASS Office = END Office;\r\n  END Records;\r\nEND Registry.\r\n";
        Path conflict = Files.writeString(dir.resolve("Registry.ili"), originalSource);
        Path other = Files.writeString(dir.resolve("Addresses.ili"),
                "INTERLIS 2.4; MODEL Addresses AT \"https://example.invalid\" VERSION \"1\" = "
                + "TOPIC T = CLASS C = value: Missing; END C; END T; END Addresses.");
        var copied = new AtomicReference<String>();
        var frame = new AtomicReference<MainFrame>();
        var service = new CompileService();
        var lastResult = new AtomicReference<CompileResult>();
        SwingUtilities.invokeAndWait(() -> {
            require(MainFrame.setupTheme(guru.interlis.gui.infrastructure.GuiSettings.Theme.LIGHT), "look and feel");
            var window = new MainFrame(dir, (request, token) -> {
                var compiled = service.compile(request, token);
                lastResult.set(compiled);
                return compiled;
            }, service::inspect, copied::set);
            window.setVisible(true);
            frame.set(window);
        });

        MainFrame window = frame.get();
        try {
            captureSizes(window, "empty");
            SwingUtilities.invokeAndWait(() -> drop(window, conflict));
            await(window, "session-status", "Ready");
            await(window, "source-location", "Registry.ili");
            captureSizes(window, "preview");
            SwingUtilities.invokeAndWait(() -> drop(window, other));
            await(window, "session-status", "Ready");
            SwingUtilities.invokeAndWait(() -> component(window, "compile", JButton.class).doClick());
            await(window, "session-status", "failed");
            Files.writeString(conflict, "modified after compilation");
            SwingUtilities.invokeAndWait(() -> {
                var table = component(window, "problems", JTable.class);
                require(table.getRowCount() >= 2, "two distinct diagnostic sources");
                require(table.getSelectedRow() == 0, "first error selected");
                require(table.getValueAt(0, 4) instanceof Integer && table.getValueAt(0, 5) instanceof Integer,
                        "numeric line and column");
                table.getRowSorter().toggleSortOrder(3);
                require(table.getValueAt(0, 3).toString().contains("Addresses.ili"), "ascending source sort");
                table.getRowSorter().toggleSortOrder(3);
                require(table.getValueAt(0, 3).toString().contains("Registry.ili"), "descending source sort");
                int row = findCode(table, "ILI-SEM-0010");
                require(table.convertRowIndexToModel(row) != row, "selection uses a moved row");
                require(table.getValueAt(row, 3).toString().contains("Registry.ili"), "conflict row source");
                table.setRowSelectionInterval(row, row);
                var preview = component(window, "source-preview", JTextPane.class);
                require(!preview.isEditable() && preview.getText().contains("Gebäude und Büros in Zürich, Sektor 𝐀"),
                        "read-only original text, including supplementary characters");
                var result = lastResult.get();
                var diagnostic = result.diagnostics().stream().filter(item -> item.code().value().equals("ILI-SEM-0010"))
                        .findFirst().orElseThrow();
                var range = diagnostic.primaryRange().orElseThrow();
                var original = result.sources().get(range.source()).source().text();
                var span = highlight(preview);
                int start = original.substring(0, range.startOffset()).replace("\r\n", "\n").length();
                int end = original.substring(0, range.endOffset()).replace("\r\n", "\n").length();
                require(span.getStartOffset() == start && span.getEndOffset() == end,
                        "Expected primary range after sorting [" + start + ", " + end + "), saw ["
                                + span.getStartOffset() + ", " + span.getEndOffset() + ")");
                requirePaintedRange(preview, start);
                var related = component(window, "related-location", JButton.class);
                require(related.isVisible(), "related location offered");
                related.doClick();
                int expected = documentOffset(preview, "Office");
                int actual = highlight(preview).getStartOffset();
                require(actual == expected, "Expected related location at " + expected + ", saw " + actual);
                requirePaintedRange(preview, actual);
                related.doClick();
                require(highlight(preview).getStartOffset() == start, "return to primary range");
                table.getActionMap().get("copy-message").actionPerformed(null);
                require(copied.get().contains("local type name 'Office'"), "English copied message");
                component(window, "local-files", JList.class).setSelectedIndex(0);
                require(table.getSelectedRow() == -1, "file preview clears the selected message");
                table.setRowSelectionInterval(row, row);
                require(highlight(preview).getStartOffset() == start, "diagnostic supersedes pending file read");
            });
            captureSizes(window, "diagnostics");
            SwingUtilities.invokeAndWait(() -> component(window, "related-location", JButton.class).doClick());
            captureSizes(window, "related");
            SwingUtilities.invokeAndWait(() -> component(window, "related-location", JButton.class).doClick());
            var options = lastResult.get().request().options();
            var german = new guru.interlis.gui.application.SessionOptions(options.repositories(), options.fetchPolicy(),
                    options.cache(), options.proxy(), options.warnings(), guru.interlis.diagnostics.DiagnosticLanguage.DE);
            SwingUtilities.invokeAndWait(() -> {
                window.applySettings(guru.interlis.gui.infrastructure.GuiSettings.Theme.DARK, german);
                var table = component(window, "problems", JTable.class);
                table.getActionMap().get("copy-message").actionPerformed(null);
                require(copied.get().contains("Der lokale Typname 'Office'") && copied.get().contains("Hint:")
                        && copied.get().contains("Kollidierende Deklaration"), "German copied details and shared hint");
            });
            SwingUtilities.invokeAndWait(() -> {
                var preview = component(window, "source-preview", JTextPane.class);
                require(FlatLaf.isLafDark(), "dark theme");
                requirePaintedRange(preview, highlight(preview).getStartOffset());
            });
            captureSizes(window, "dark");
            SwingUtilities.invokeAndWait(() -> window.applySettings(guru.interlis.gui.infrastructure.GuiSettings.Theme.LIGHT, options));

            Files.writeString(conflict, originalSource.replace("CLASS Office = END Office;",
                    "CLASS Building =\r\n      Street : TEXT*80;\r\n    END Building;"));
            Files.writeString(other, "INTERLIS 2.4; MODEL Addresses AT \"https://example.invalid\" VERSION \"1\" = END Addresses.");
            SwingUtilities.invokeAndWait(() -> component(window, "compile", JButton.class).doClick());
            await(window, "session-status", "succeeded");
            SwingUtilities.invokeAndWait(() -> {
                require(component(window, "problems", JTable.class).getRowCount() == 0, "new successful result clears old rows");
                var preview = component(window, "source-preview", JTextPane.class);
                require(preview.getText().contains("CLASS Building") && !preview.getText().contains("CLASS Office") && !preview.getText().contains("Missing")
                        && preview.getText().contains("MODEL"), "latest checked source shown");
                require(preview.getHighlighter().getHighlights().length == 0, "no stale highlights");
                copied.set(null);
                component(window, "problems", JTable.class).getActionMap().get("copy-message").actionPerformed(null);
                require(copied.get() == null, "no stale clipboard data");
            });
            captureSizes(window, "success");
        } finally {
            SwingUtilities.invokeAndWait(() -> window.dispatchEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSING)));
        }
        System.out.println("GUI_DIAGNOSTICS_PASS sortedTwoSources=true numericPositions=true exactRelatedRange=true "
                + "localizedCopy=true readOnly=true paintedRangeLightDark=true nextRunCleared=true");
    }

    private static void captureSizes(MainFrame window, String state) throws Exception {
        for (int width : new int[]{640, 1000}) {
            SwingUtilities.invokeAndWait(() -> {
                window.setSize(width, width == 640 ? 470 : 690);
                window.validate();
            });
            var image = new AtomicReference<BufferedImage>();
            SwingUtilities.invokeAndWait(() -> {
                var pane = window.getRootPane();
                var preview = component(window, "source-preview", JTextPane.class);
                var table = component(window, "problems", JTable.class);
                require(table.getColumnModel().getTotalColumnWidth() <= table.getWidth(), "all columns accessible");
                if (!state.equals("empty")) {
                    var doc = preview.getStyledDocument();
                    require(doc.getLength() > 0, "loaded source before screenshot");
                    var font = doc.getFont(doc.getCharacterElement(0).getAttributes());
                    require(font.getFamily().equals("JetBrains Mono") && font.getSize() == 14 && font.isPlain(),
                            "styled text uses the bundled font, got " + font + " for " + preview.getFont());
                    try {
                        int first = documentOffset(preview, "INTERLIS");
                        double left = preview.modelToView2D(first).getX();
                        double middle = preview.modelToView2D(first + 1).getX();
                        double right = preview.modelToView2D(first + 2).getX();
                        require(Math.abs((middle - left) - (right - middle)) <= 1, "monospaced source after " + state
                                + " (" + left + ", " + middle + ", " + right + ") " + preview.getFontMetrics(font));
                        var lines = doc.getDefaultRootElement();
                        for (int line = 0; line < lines.getElementCount(); line++) {
                            var element = lines.getElement(line);
                            require(preview.modelToView2D(element.getStartOffset()).getY() ==
                                    preview.modelToView2D(element.getEndOffset() - 1).getY(), "no wrapped lines");
                        }
                        if (state.equals("diagnostics") || state.equals("dark") || state.equals("related")) {
                            var mark = highlight(preview);
                            require(preview.getVisibleRect().contains(preview.modelToView2D(mark.getStartOffset())),
                                    "visible diagnostic at " + width);
                            require(table.getSelectedRow() >= 0, "diagnostic selection");
                        }
                    } catch (BadLocationException impossible) {
                        throw new AssertionError(impossible);
                    }
                }
                var capture = new BufferedImage(pane.getWidth(), pane.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = capture.createGraphics();
                try {
                    pane.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                image.set(capture);
            });
            require(ImageIO.write(image.get(), "png", Path.of(state + "-" + width + ".png").toFile()), "PNG writer");
        }
    }

    private static int findCode(JTable table, String code) {
        for (int row = 0; row < table.getRowCount(); row++) {
            if (table.getValueAt(row, 1).equals(code)) {
                return row;
            }
        }
        throw new AssertionError("Missing real compiler diagnostic " + code);
    }

    private static void requirePaintedRange(JTextPane preview, int offset) {
        var painter = (DefaultHighlighter.DefaultHighlightPainter) highlight(preview).getPainter();
        var mark = painter.getColor();
        require(mark != null && !mark.equals(preview.getBackground()), "visible range colour");
        var image = new BufferedImage(preview.getWidth(), preview.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            preview.paint(graphics);
            var start = preview.modelToView2D(offset).getBounds();
            var next = preview.modelToView2D(offset + 1).getBounds();
            for (int x = start.x; x < next.x; x++) {
                for (int y = start.y; y < start.y + start.height; y++) {
                    if (image.getRGB(x, y) == mark.getRGB()) {
                        return;
                    }
                }
            }
            throw new AssertionError("Range colour was not painted at offset " + offset);
        } catch (BadLocationException failure) {
            throw new AssertionError("Cannot locate range at offset " + offset, failure);
        } finally {
            graphics.dispose();
        }
    }

    private static javax.swing.text.Highlighter.Highlight highlight(JTextPane preview) {
        return Arrays.stream(preview.getHighlighter().getHighlights())
                .filter(span -> span.getEndOffset() > span.getStartOffset()).findFirst().orElseThrow();
    }
}
