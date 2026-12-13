package guru.interlis.gui;

import guru.interlis.diagnostics.DiagnosticMessageFormatter;
import guru.interlis.gui.application.CompileResult;
import guru.interlis.gui.application.LocalInput;
import guru.interlis.gui.controller.SessionController;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

final class CheckInputsPanel extends JPanel {
    private final DefaultListModel<LocalInput> files = new DefaultListModel<>();
    private final JList<LocalInput> list = new JList<>(files);
    private final SourcePreviewPanel preview = new SourcePreviewPanel();
    private final ProblemsPanel messages;
    private final AbstractAction remove;
    private final JSplitPane horizontal;
    private final JSplitPane vertical;
    private CompileResult displayed;
    private boolean changing;

    CheckInputsPanel(SessionController session, Consumer<String> clipboard) {
        super(new BorderLayout());
        messages = new ProblemsPanel(preview, list::clearSelection, clipboard);
        var inputs = new JPanel(new BorderLayout(0, 8));
        inputs.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        inputs.setMinimumSize(new Dimension(135, 100));
        var title = new JLabel("Files");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.setLabelFor(list);
        inputs.add(title, BorderLayout.NORTH);
        list.setName("local-files");
        list.setFixedCellHeight(26);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object item, int index,
                                                                      boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, "", index, selected, focus);
                putClientProperty("html.disable", true);
                var file = (LocalInput) item;
                var problem = file.problem().map(p -> " — " + p.message()).orElse("");
                setText(DiagnosticMessageFormatter.safeText(file.path().getFileName() + problem));
                setToolTipText(DiagnosticMessageFormatter.safeText(file.path() + problem));
                return this;
            }
        });
        remove = new AbstractAction("Remove") {
            @Override public void actionPerformed(ActionEvent event) {
                session.removeFiles(list.getSelectedValuesList().stream().map(LocalInput::path).toList());
            }
        };
        var menu = new JPopupMenu();
        menu.add(remove);
        list.setComponentPopupMenu(menu);
        for (int code : List.of(KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE)) {
            list.getInputMap().put(KeyStroke.getKeyStroke(code, 0), "remove-files");
        }
        list.getActionMap().put("remove-files", remove);
        list.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                if (!event.isPopupTrigger() && !SwingUtilities.isRightMouseButton(event)) return;
                int row = list.locationToIndex(event.getPoint());
                if (row >= 0 && !list.isSelectedIndex(row)) list.setSelectedIndex(row);
            }
        });
        list.addListSelectionListener(event -> {
            if (changing || event.getValueIsAdjusting()) return;
            remove.setEnabled(!list.isSelectionEmpty() && session.view().job() == SessionController.Job.IDLE);
            if (list.isSelectionEmpty()) return;
            messages.clearSelection();
            int lead = list.getLeadSelectionIndex();
            preview.open(files.get(list.isSelectedIndex(lead) ? lead : list.getSelectedIndex()).path());
        });
        var scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        inputs.add(scroll, BorderLayout.CENTER);
        vertical = split("messages-source", JSplitPane.VERTICAL_SPLIT, messages, preview, 225, .35);
        horizontal = split("files-messages", JSplitPane.HORIZONTAL_SPLIT, inputs, vertical, 220, .24);
        add(horizontal, BorderLayout.CENTER);
        refreshTheme();
    }

    private static JSplitPane split(String name, int direction, JComponent first, JComponent second,
                                    int position, double weight) {
        var pane = new JSplitPane(direction, first, second);
        pane.setName(name);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setDividerLocation(position);
        pane.setResizeWeight(weight);
        return pane;
    }

    void refreshTheme() {
        var colour = UIManager.getColor("Separator.foreground");
        if (horizontal.getUI() instanceof BasicSplitPaneUI ui) {
            ui.getDivider().setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, colour));
        }
        if (vertical.getUI() instanceof BasicSplitPaneUI ui) {
            ui.getDivider().setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, colour));
        }
        preview.refreshTheme();
    }

    void render(SessionController.View view) {
        boolean changed = !java.util.Collections.list(files.elements()).equals(view.files());
        var latest = view.outdated() ? null : view.last().orElse(null);
        boolean newRun = displayed != latest;
        displayed = latest;
        if (changed) {
            changing = true;
            try {
                files.clear();
                files.addAll(view.files());
            } finally {
                changing = false;
            }
        }
        messages.render(latest, view.options().diagnosticLanguage());
        if ((changed || newRun) && (latest == null || latest.diagnostics().isEmpty())) {
            if (files.isEmpty()) {
                messages.clearSelection();
                preview.clear("Source");
            } else {
                int index = changed ? files.size() - 1 : Math.max(0, list.getSelectedIndex());
                var file = files.get(index);
                changing = true;
                try {
                    list.setSelectedIndex(index);
                    list.ensureIndexIsVisible(index);
                } finally {
                    changing = false;
                }
                var captured = latest == null ? null : latest.sources().get(file.source());
                if (captured != null) {
                    preview.showSource(captured.source(), latest.syntax(captured.source().id()), Optional.empty());
                } else {
                    preview.open(file.path());
                }
            }
        }
        remove.setEnabled(!list.isSelectionEmpty() && view.job() == SessionController.Job.IDLE);
    }

    void close() {
        preview.stopLoading();
    }
}
