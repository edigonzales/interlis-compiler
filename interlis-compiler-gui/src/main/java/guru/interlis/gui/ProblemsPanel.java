package guru.interlis.gui;

import guru.interlis.diagnostics.DiagnosticLanguage;
import guru.interlis.diagnostics.Severity;
import guru.interlis.gui.application.CompileResult;
import guru.interlis.gui.presentation.DiagnosticPresenter;
import guru.interlis.source.SourceRange;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

final class ProblemsPanel extends JPanel {
    private final ProblemsTableModel model = new ProblemsTableModel();
    private final JTable table = new JTable(model) {
        @Override public boolean getScrollableTracksViewportWidth() {
            return getParent() != null && getMinimumSize().width <= getParent().getWidth();
        }
    };
    private final JTextArea message = new JTextArea(2, 1);
    private final JButton related = new JButton();
    private final JPanel description = new JPanel(new BorderLayout(8, 0));
    private final SourcePreviewPanel preview;
    private final Runnable onSelection;
    private DiagnosticPresenter presenter;
    private CompileResult result;
    private DiagnosticLanguage language;
    private DiagnosticPresenter.Details selected;
    private boolean visiting;
    private boolean updating;

    ProblemsPanel(SourcePreviewPanel preview, Runnable onSelection, Consumer<String> clipboard) {
        super(new BorderLayout(0, 8));
        this.preview = preview;
        this.onSelection = onSelection;
        setMinimumSize(new Dimension(220, 160));
        setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        var title = new JLabel("Messages");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.setLabelFor(table);
        add(title, BorderLayout.NORTH);
        table.setName("problems");
        table.setRowHeight(28);
        table.setShowGrid(false);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.getTableHeader().setReorderingAllowed(false);
        var renderer = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                                       boolean focus, int row, int col) {
                super.getTableCellRendererComponent(table, "", selected, focus, row, col);
                putClientProperty("html.disable", true);
                String label = value == null ? "" : value.toString();
                if (value instanceof Severity) label = label.charAt(0) + label.substring(1).toLowerCase(java.util.Locale.ROOT);
                setText(label);
                setHorizontalAlignment(col >= 4 ? SwingConstants.RIGHT : SwingConstants.LEFT);
                setToolTipText(col == 3 ? model.sourceDetailAt(table.convertRowIndexToModel(row)) : null);
                return this;
            }
        };
        int[] widths = {78, 116, 290, 112, 51, 71};
        int[] minimum = {63, 97, 110, 64, 39, 59};
        for (int i = 0; i < widths.length; i++) {
            var column = table.getColumnModel().getColumn(i);
            column.setCellRenderer(renderer);
            column.setPreferredWidth(widths[i]);
            column.setMinWidth(minimum[i]);
        }
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!updating && !event.getValueIsAdjusting()) selectMessage();
        });
        var scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);
        message.setName("diagnostic-message");
        message.setEditable(false);
        message.setLineWrap(true);
        message.setWrapStyleWord(true);
        message.setFont(title.getFont().deriveFont(Font.PLAIN));
        message.setOpaque(false);
        message.setBorder(BorderFactory.createEmptyBorder());
        var full = new JScrollPane(message);
        full.setBorder(BorderFactory.createEmptyBorder());
        full.setOpaque(false);
        full.getViewport().setOpaque(false);
        description.add(full, BorderLayout.CENTER);
        related.setName("related-location");
        related.putClientProperty("JButton.buttonType", "borderless");
        related.addActionListener(event -> navigate());
        description.add(related, BorderLayout.EAST);
        description.setVisible(false);
        add(description, BorderLayout.SOUTH);
        var copy = new AbstractAction("Copy message") {
            @Override public void actionPerformed(ActionEvent e) {
                if (selected != null) clipboard.accept(selected.report());
            }
        };
        var menu = new JPopupMenu();
        menu.add(copy);
        table.setComponentPopupMenu(menu);
        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if ((e.isPopupTrigger() || javax.swing.SwingUtilities.isRightMouseButton(e)) && row >= 0) {
                    table.setRowSelectionInterval(row, row);
                }
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_C,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "copy-message");
        table.getActionMap().put("copy-message", copy);
    }

    void clearSelection() {
        table.clearSelection();
    }

    void render(CompileResult latest, DiagnosticLanguage requested) {
        if (result == latest && language == requested) return;
        boolean newRun = result != latest;
        var previous = selected;
        result = latest;
        language = requested;
        presenter = result == null ? null : new DiagnosticPresenter(result, language);
        var rows = presenter == null ? List.<DiagnosticPresenter.Row>of() : presenter.rows();
        updating = true;
        try {
            model.show(rows);
            int target = -1;
            if (newRun && !rows.isEmpty()) {
                target = 0;
                for (int i = 0; i < table.getRowCount(); i++) {
                    if (table.getValueAt(i, 0) == Severity.ERROR) {
                        target = i;
                        break;
                    }
                }
            } else if (previous != null && !newRun) {
                target = table.convertRowIndexToView(model.rowOf(previous.diagnostic().id()));
            }
            if (target >= 0) {
                table.setRowSelectionInterval(target, target);
                table.scrollRectToVisible(table.getCellRect(target, 0, true));
                if (newRun) table.requestFocusInWindow();
            }
        } finally {
            updating = false;
        }
        selectMessage();
    }

    private void selectMessage() {
        int index = table.getSelectedRow();
        selected = index < 0 ? null : presenter.details(model.idAt(table.convertRowIndexToModel(index))).orElseThrow();
        description.setVisible(selected != null);
        if (selected == null) {
            message.setText("");
            return;
        }
        onSelection.run();
        primary();
    }

    private void primary() {
        visiting = false;
        related.setText(selected.related().size() > 1 ? "Related locations…" : "Related location");
        related.setVisible(!selected.related().isEmpty());
        message.setText(selected.message().text() + selected.message().hint().map(hint -> "\nHint: " + hint).orElse(""));
        message.setCaretPosition(0);
        showLocation(selected.diagnostic().primaryRange());
    }

    private void navigate() {
        if (visiting) {
            primary();
        } else if (selected.related().size() == 1) {
            visit(selected.related().getFirst());
        } else {
            var choices = new JPopupMenu();
            for (var item : selected.related()) {
                var option = new JMenuItem();
                option.putClientProperty("html.disable", true);
                option.setText(item.toString());
                option.addActionListener(event -> visit(item));
                choices.add(option);
            }
            choices.show(related, 0, related.getHeight());
        }
    }

    private void visit(DiagnosticPresenter.Related item) {
        visiting = true;
        related.setText("Back to message");
        message.setText(item.message());
        message.setCaretPosition(0);
        showLocation(Optional.of(item.range()));
    }

    private void showLocation(Optional<SourceRange> range) {
        range.flatMap(presenter::source).ifPresentOrElse(
                source -> preview.showSource(source, result.syntax(source.id()), range),
                () -> preview.clear(range.isEmpty() ? "No source location" : "Source unavailable"));
    }
}
