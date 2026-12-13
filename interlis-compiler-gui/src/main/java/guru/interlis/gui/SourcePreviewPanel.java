package guru.interlis.gui;

import com.formdev.flatlaf.FlatLaf;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.gui.application.CompileService;
import guru.interlis.gui.presentation.DiagnosticPresenter;
import guru.interlis.gui.presentation.SourcePreviewModel;
import guru.interlis.repository.SourceLoadException;
import guru.interlis.source.SourceRange;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.ParseMode;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.syntax.SyntaxSnapshot;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.ParagraphView;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyleContext;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.ViewFactory;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics;
import java.awt.Point;
import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

final class SourcePreviewPanel extends JPanel {
    private static final Font FONT = loadFont();
    private static final Font FALLBACK = new Font(Font.DIALOG, Font.PLAIN, FONT.getSize());
    private final PreviewText text = new PreviewText();
    private final JLabel location = new JLabel();
    private final JScrollPane scroll = new JScrollPane(text);
    private final JButton previous = new JButton("Previous");
    private final JButton next = new JButton("Next");
    private final Box pages = Box.createHorizontalBox();
    private SourcePreviewModel current;
    private Optional<SyntaxSnapshot> syntax = Optional.empty();
    private SwingWorker<Preview, Void> loading;

    private record Preview(SourceText source, Optional<SyntaxSnapshot> syntax) {}

    SourcePreviewPanel() {
        super(new BorderLayout(0, 8));
        setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        setMinimumSize(new Dimension(200, 100));
        location.setName("source-location");
        location.setFont(location.getFont().deriveFont(Font.BOLD));
        location.putClientProperty("html.disable", true);
        var header = new JPanel(new BorderLayout(8, 0));
        header.add(location, BorderLayout.CENTER);
        previous.setName("previous-excerpt");
        next.setName("next-excerpt");
        previous.addActionListener(event -> display(current.adjacent(syntax, false)));
        next.addActionListener(event -> display(current.adjacent(syntax, true)));
        pages.add(previous);
        pages.add(Box.createHorizontalStrut(6));
        pages.add(next);
        header.add(pages, BorderLayout.EAST);
        text.setEditorKit(new StyledEditorKit() {
            @Override public ViewFactory getViewFactory() {
                var standard = super.getViewFactory();
                return element -> AbstractDocument.ParagraphElementName.equals(element.getName())
                        ? new ParagraphView(element) {
                            @Override public int getFlowSpan(int index) { return Integer.MAX_VALUE; }
                        } : standard.create(element);
            }
        });
        text.setName("source-preview");
        text.setEditable(false);
        text.setFont(FONT);
        text.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setRowHeaderView(new LineNumbers());
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                if (current != null) current.highlight().ifPresent(SourcePreviewPanel.this::scrollToMark);
            }
        });
        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        clear("Source");
    }

    private static Font loadFont() {
        try (var input = SourcePreviewPanel.class.getResourceAsStream("JetBrainsMono-Regular.ttf")) {
            if (input == null) throw new IOException("Missing bundled JetBrains Mono");
            return Font.createFont(Font.TRUETYPE_FONT, input).deriveFont(14f);
        } catch (IOException | FontFormatException invalid) {
            throw new IllegalStateException("Cannot load the bundled source font", invalid);
        }
    }

    void open(Path path) {
        clear("Reading file…");
        loading = new SwingWorker<>() {
            @Override protected Preview doInBackground() {
                CancellationToken token = this::isCancelled;
                var source = CompileService.readSource(path, path.getParent(), token);
                try {
                    var parsed = SyntaxServices.create().parse(source, ParseOptions.defaults(ParseMode.EDITOR), token);
                    return new Preview(source, Optional.of(parsed));
                } catch (OperationCancelledException stopped) {
                    token.throwIfCancellationRequested();
                    return new Preview(source, Optional.empty());
                }
            }

            @Override protected void done() {
                if (this != loading || isCancelled()) return;
                loading = null;
                try {
                    var preview = get();
                    showSource(preview.source(), preview.syntax(), Optional.empty());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException failure) {
                    String reason = failure.getCause() instanceof SourceLoadException problem
                            ? problem.getMessage() : "Source preview failed";
                    clear(path.getFileName() + " — " + reason);
                }
            }
        };
        loading.execute();
    }

    void stopLoading() {
        if (loading != null) {
            loading.cancel(true);
            loading = null;
        }
    }

    void showSource(SourceText source, Optional<SyntaxSnapshot> parsed, Optional<SourceRange> range) {
        stopLoading();
        syntax = parsed;
        SourcePreviewModel.from(source, parsed, range).ifPresentOrElse(this::display, () -> clear("Source unavailable"));
    }

    void clear(String title) {
        stopLoading();
        current = null;
        syntax = Optional.empty();
        location.setText(title);
        location.setToolTipText(null);
        pages.setVisible(false);
        text.marker = -1;
        text.setStyledDocument(new DefaultStyledDocument(sourceStyle()));
        scroll.getRowHeader().getView().revalidate();
    }

    void refreshTheme() {
        if (current != null) display(current);
    }

    private void display(SourcePreviewModel model) {
        current = model;
        var id = model.source().id();
        String label = DiagnosticPresenter.shortSource(id);
        if (model.highlight().isPresent()) {
            var mark = model.highlight().orElseThrow();
            var position = model.source().lineMap().positionAt(mark.original().startOffset());
            label += "   " + DiagnosticPresenter.displayPosition(position);
            if (mark.clipped()) label += " (partial range)";
        }
        location.setText(label);
        location.setToolTipText(DiagnosticPresenter.displaySource(id));
        pages.setVisible(model.clipped());
        previous.setEnabled(model.startOffset() > 0);
        next.setEnabled(model.endOffset() < model.source().length());
        text.marker = -1;
        text.getHighlighter().removeAllHighlights();
        text.setStyledDocument(document(model, FlatLaf.isLafDark()));
        text.setCaretPosition(0);
        scroll.getViewport().setViewPosition(new Point());
        scroll.getRowHeader().getView().revalidate();
        scroll.getRowHeader().repaint();
        model.highlight().ifPresent(mark -> {
            try {
                if (mark.start() == mark.end()) {
                    text.marker = mark.start();
                } else {
                    var colour = new Color(FlatLaf.isLafDark() ? 0x584524 : 0xffe4a3);
                    text.getHighlighter().addHighlight(mark.start(), mark.end(),
                            new DefaultHighlighter.DefaultHighlightPainter(colour));
                }
                text.setCaretPosition(mark.start());
                SwingUtilities.invokeLater(() -> {
                    if (current == model) scrollToMark(mark);
                });
            } catch (BadLocationException failure) {
                throw new IllegalStateException("Invalid preview coordinates", failure);
            }
        });
    }

    private static StyleContext sourceStyle() {
        // Resolve against the bundled face for every document, including the empty one between reads.
        return new StyleContext() {
            @Override public Font getFont(AttributeSet attributes) {
                return FALLBACK.getFamily().equals(StyleConstants.getFontFamily(attributes)) ? FALLBACK : FONT;
            }
        };
    }

    private static DefaultStyledDocument document(SourcePreviewModel model, boolean dark) {
        var context = sourceStyle();
        var document = new DefaultStyledDocument(context);
        var inks = new EnumMap<SourcePreviewModel.Ink, AttributeSet>(SourcePreviewModel.Ink.class);
        for (var ink : SourcePreviewModel.Ink.values()) {
            int rgb = switch (ink) {
                case KEYWORD -> dark ? 0x91caff : 0x164a83;
                case STRING -> dark ? 0x98d6b3 : 0x176344;
                case NUMBER -> dark ? 0xeeb76b : 0x92560b;
                case COMMENT -> dark ? 0xa1b0c1 : 0x607186;
            };
            inks.put(ink, context.addAttribute(context.getEmptySet(), StyleConstants.Foreground, new Color(rgb)));
        }
        try {
            document.insertString(0, model.displayText(), null);
            for (var span : model.spans()) {
                document.setCharacterAttributes(span.start(), span.end() - span.start(), inks.get(span.ink()), false);
            }
            // Only unsupported code points need a platform glyph. Keep the original UTF-16 offsets.
            var fallback = context.addAttribute(context.getEmptySet(), StyleConstants.FontFamily, FALLBACK.getFamily());
            String value = model.displayText();
            for (int offset = 0; offset < value.length();) {
                int codePoint = value.codePointAt(offset);
                int size = Character.charCount(codePoint);
                if (codePoint >= 128 && !FONT.canDisplay(codePoint)) {
                    document.setCharacterAttributes(offset, size, fallback, false);
                }
                offset += size;
            }
        } catch (BadLocationException impossible) {
            throw new IllegalStateException(impossible);
        }
        return document;
    }

    private void scrollToMark(SourcePreviewModel.Highlight mark) {
        try {
            var first = text.modelToView2D(mark.start());
            if (first == null) return;
            var target = first.getBounds();
            var last = text.modelToView2D(mark.end());
            if (last != null && last.getY() == first.getY()) target.add(last.getBounds());
            int width = scroll.getViewport().getWidth();
            int context = Math.min(32, Math.max(0, (width - target.width) / 2));
            target.grow(context, target.height * 2);
            target.width = Math.min(target.width, width);
            target.height = Math.min(target.height, scroll.getViewport().getHeight());
            text.scrollRectToVisible(target);
        } catch (BadLocationException failure) {
            throw new IllegalStateException("Invalid preview coordinates", failure);
        }
    }

    private static final class PreviewText extends JTextPane {
        private int marker = -1;

        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() != null && getUI().getPreferredSize(this).width <= getParent().getWidth();
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (marker < 0) return;
            try {
                var shape = modelToView2D(marker);
                if (shape == null) return;
                var area = shape.getBounds();
                graphics.setColor(UIManager.getColor("Component.focusColor"));
                graphics.fillRect(area.x, area.y, 2, area.height);
            } catch (BadLocationException failure) {
                throw new IllegalStateException("Invalid preview marker", failure);
            }
        }
    }

    /** Follow actual paragraph positions, including tabs and fallback glyphs. */
    private final class LineNumbers extends JComponent {
        LineNumbers() {
            setName("source-line-numbers");
            setFont(FONT);
        }

        @Override public Dimension getPreferredSize() {
            if (current == null) return new Dimension();
            int width = getFontMetrics(FONT).stringWidth(Integer.toString(current.source().lineMap().lineCount()));
            return new Dimension(width + 18, text.getPreferredSize().height);
        }

        @Override protected void paintComponent(Graphics g) {
            if (current == null) return;
            var clip = g.getClipBounds();
            g.setColor(UIManager.getColor("Label.disabledForeground"));
            var lines = text.getDocument().getDefaultRootElement();
            var metrics = g.getFontMetrics();
            int first = lines.getElementIndex(text.viewToModel2D(new Point(0, clip.y)));
            try {
                for (int i = first; i < lines.getElementCount(); i++) {
                    var rect = text.modelToView2D(lines.getElement(i).getStartOffset());
                    if (rect == null || rect.getY() > clip.getMaxY()) break;
                    var number = Integer.toString(current.firstLine() + i);
                    g.drawString(number, getWidth() - metrics.stringWidth(number) - 8,
                            (int) rect.getY() + metrics.getAscent());
                }
            } catch (BadLocationException failure) {
                throw new IllegalStateException("Invalid source line", failure);
            }
        }
    }
}
