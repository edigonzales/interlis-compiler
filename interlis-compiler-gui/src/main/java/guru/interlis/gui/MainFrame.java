package guru.interlis.gui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;

import guru.interlis.compiler.CompilationOutcome;
import guru.interlis.diagnostics.Severity;
import guru.interlis.execution.RunContextFactory;
import guru.interlis.gui.application.CompileResult;
import guru.interlis.gui.application.CompileService;
import guru.interlis.gui.application.SessionOptions;
import guru.interlis.gui.controller.SessionController;
import guru.interlis.gui.infrastructure.GuiSettings;
import guru.interlis.gui.infrastructure.GuiSettingsStore;
import guru.interlis.model.VersionManifest;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class MainFrame extends JFrame {
    private final JLabel status = new JLabel();
    private final Optional<WindowPreferences> preferences;
    private GuiSettings.Theme theme;
    private Optional<Path> lastDirectory;
    private boolean initialized;
    private String warning;
    private final SessionController session;
    private final CheckInputsPanel check;
    private final Action add;
    private final Action compile;
    private final Action cancel;
    private final JButton run = new JButton();
    private final Action settings;

    MainFrame(Path directory, CompileService backend) {
        this(directory, backend::compile, backend::inspect);
    }

    MainFrame(Path directory, SessionController.CompileWork backend, SessionController.InputDiscovery discovery) {
        this(directory, backend, discovery, text -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(text), null));
    }

    MainFrame(Path directory, SessionController.CompileWork backend, SessionController.InputDiscovery discovery,
              Consumer<String> clipboard) {
        this(directory, backend, discovery, clipboard, GuiSettings.defaults(), Optional.empty(), "");
    }

    MainFrame(Path directory, SessionController.CompileWork backend, SessionController.InputDiscovery discovery,
              Consumer<String> clipboard, GuiSettings saved, Optional<GuiSettingsStore> store, String warning) {
        super("INTERLIS Compiler");
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("The compiler window must be created on the event dispatch thread");
        }
        theme = saved.theme();
        lastDirectory = saved.lastDirectory();
        this.warning = warning;
        preferences = store.map(value -> new WindowPreferences(value, this::showSettingsWarning));
        session = new SessionController(Executors.newSingleThreadExecutor(Thread.ofPlatform().name("interlis-session").factory()),
                backend, discovery, RunContextFactory.defaults(), directory, saved.session(), this::render);
        setName("compiler-window");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(640, 470));
        setSize(1000, 690);
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent event) {
                check.close();
                session.close();
                persistPreferences();
                preferences.ifPresent(WindowPreferences::close);
            }
        });

        add = action("Add files…", event -> chooseFiles());
        compile = action("Compile", event -> session.compile());
        cancel = action("Cancel", event -> session.cancel());
        settings = action("Settings…", event -> editSettings());
        setJMenuBar(menuBar());

        var toolbar = javax.swing.Box.createHorizontalBox();
        toolbar.add(button(add, "add-files"));
        toolbar.add(javax.swing.Box.createHorizontalStrut(8));
        run.setName("compile");
        toolbar.add(run);
        toolbar.add(javax.swing.Box.createHorizontalGlue());
        check = new CheckInputsPanel(session, clipboard);
        status.setName("session-status");
        status.putClientProperty("html.disable", true);
        var panel = new JPanel(new BorderLayout(0, 14));
        panel.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));
        panel.add(toolbar, BorderLayout.NORTH);
        panel.add(check, BorderLayout.CENTER);
        panel.add(status, BorderLayout.SOUTH);
        setContentPane(panel);
        setTransferHandler(new FileDrop());
        render(session.view());
        WindowPreferences.restore(this, saved);
        initialized = true;
    }

    private void render(SessionController.View view) {
        boolean idle = view.job() == SessionController.Job.IDLE;
        add.setEnabled(idle);
        compile.setEnabled(view.canCompile());
        cancel.setEnabled(view.job() == SessionController.Job.COMPILING);
        settings.setEnabled(idle);
        run.setAction(idle || view.job() == SessionController.Job.ADDING ? compile : cancel);
        check.render(view);
        updateStatus(view);
        if (initialized && idle) persistPreferences();
    }

    private void updateStatus(SessionController.View view) {
        String summary = switch (view.job()) {
            case ADDING -> "Reading files…";
            case COMPILING -> "Compiling…";
            case CANCELLING -> "Cancelling…";
            case IDLE -> {
                if (!view.notice().isEmpty()) yield view.notice();
                if (view.files().isEmpty()) yield "Add or drop INTERLIS files to get started.";
                if (view.outdated()) yield "Inputs changed. Compile again to update the messages.";
                yield view.last().map(MainFrame::runSummary).orElse("Ready to compile.");
            }
        };
        String value = warning.isEmpty() ? summary : warning + "  " + summary;
        status.setText(value);
        status.setToolTipText(value);
    }

    private static String runSummary(CompileResult result) {
        String outcome = switch (result.outcome()) {
            case CompileResult.Compiled(var compiled) -> switch (compiled) {
                case CompilationOutcome.Succeeded ignored -> "Compilation succeeded.";
                case CompilationOutcome.Rejected(var analysis, var rejection) -> rejection.reasons().equals(
                        java.util.Set.of(guru.interlis.compiler.RejectionReason.SOURCE_ERRORS)) ? "Compilation failed."
                        : "Compilation failed (" + String.join(", ", rejection.reasons().stream()
                                .map(reason -> display(reason.name())).toList()) + ").";
                case CompilationOutcome.Cancelled(var analysis, var reason) -> "Cancelled (" + display(reason.name()) + ").";
                case CompilationOutcome.Failed(var id, var diagnostic) -> "Internal failure " + id.value();
            };
            case CompileResult.InputFailed(var problems) -> "Cannot read " + String.join(", ", problems.stream()
                    .map(problem -> problem.path().getFileName() + " — " + problem.message()).toList());
            case CompileResult.RepositoryRejected rejected -> "Import resolution failed ("
                    + display(rejected.rejection().problems().getFirst().reason().name()) + ").";
            case CompileResult.ResolutionStale ignored -> "Model sources changed. Compile again.";
            case CompileResult.Cancelled(var reason) -> "Cancelled (" + display(reason.name()) + ").";
            case CompileResult.Failed ignored -> "Internal failure.";
        };
        if (!(result.outcome() instanceof CompileResult.Compiled) && result.diagnostics().isEmpty()) return outcome;
        long errors = result.diagnostics().stream().filter(d -> d.severity() == Severity.ERROR).count();
        long warnings = result.diagnostics().stream().filter(d -> d.severity() == Severity.WARNING).count();
        return outcome + " " + errors + (errors == 1 ? " error, " : " errors, ")
                + warnings + (warnings == 1 ? " warning." : " warnings.");
    }

    private static String display(String name) {
        return name.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private void chooseFiles() {
        var chooser = new JFileChooser();
        lastDirectory.ifPresent(path -> chooser.setCurrentDirectory(path.toFile()));
        chooser.setFileFilter(new FileNameExtensionFilter("INTERLIS models (*.ili)", "ili"));
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            lastDirectory = Optional.ofNullable(chooser.getCurrentDirectory()).map(File::toPath);
            addFiles(Arrays.stream(chooser.getSelectedFiles()).map(File::toPath).toList());
        }
    }

    void addFiles(List<Path> paths) {
        session.addFiles(paths);
    }

    private JMenuBar menuBar() {
        var menus = new JMenuBar();
        var file = new JMenu("File");
        int shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        file.add(add).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, shortcut));
        file.add(compile).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, shortcut));
        file.add(cancel).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
        file.addSeparator();
        var preferences = file.add(settings);
        preferences.setName("compiler-settings");
        preferences.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, shortcut));
        file.add(action("Close", event -> dispose())).setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, shortcut));
        menus.add(file);
        var help = new JMenu("Help");
        help.add(action("About INTERLIS Compiler", event -> showAbout()));
        menus.add(help);
        return menus;
    }

    private void showAbout() {
        var text = new JTextArea("INTERLIS Compiler\nVersion " + VersionManifest.current().toolVersion());
        try (var resource = MainFrame.class.getResourceAsStream("build-revision.txt")) {
            if (resource != null) {
                String revision = new String(resource.readNBytes(65), StandardCharsets.US_ASCII);
                if (revision.matches("[0-9a-f]{40}|[0-9a-f]{64}")) text.append("\nGit SHA " + revision);
            }
        } catch (IOException unavailable) {
            // As in the CLI, a build without revision metadata still identifies the tool version.
        }
        text.setEditable(false);
        text.setOpaque(false);
        text.setBorder(null);
        text.setFont(UIManager.getFont("Label.font"));
        text.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, text, "About", JOptionPane.INFORMATION_MESSAGE);
    }

    private void editSettings() {
        SettingsDialog.edit(this, theme, session.view().options())
                .ifPresent(choice -> applySettings(choice.theme(), choice.options()));
    }

    void applySettings(GuiSettings.Theme chosenTheme, SessionOptions chosenOptions) {
        if (session.view().job() != SessionController.Job.IDLE) {
            return;
        }
        if (theme != chosenTheme) {
            if (!setupTheme(chosenTheme)) {
                showSettingsWarning("The selected theme could not be installed.");
                return;
            }
            theme = chosenTheme;
            FlatLaf.updateUI();
            check.refreshTheme();
        }
        session.updateOptions(chosenOptions);
        persistPreferences();
    }

    static boolean setupTheme(GuiSettings.Theme theme) {
        boolean installed = theme == GuiSettings.Theme.DARK ? FlatDarkLaf.setup() : FlatLightLaf.setup();
        javax.swing.UIManager.put("SplitPaneDivider.style", "plain");
        return installed;
    }

    private void persistPreferences() {
        var view = session.view();
        preferences.ifPresent(saver -> saver.save(new GuiSettings(theme, view.options(),
                WindowPreferences.bounds(this), WindowPreferences.dividers(this), lastDirectory)));
    }

    private void showSettingsWarning(String warning) {
        this.warning = warning;
        updateStatus(session.view());
    }

    private static JButton button(Action action, String name) {
        var button = new JButton(action);
        button.setName(name);
        return button;
    }

    private static Action action(String name, Consumer<ActionEvent> perform) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent event) {
                perform.accept(event);
            }
        };
    }

    private final class FileDrop extends TransferHandler {
        @Override
        public boolean canImport(TransferSupport support) {
            return add.isEnabled() && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            try {
                var files = (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                addFiles(files.stream().map(File.class::cast).map(File::toPath).toList());
                return true;
            } catch (IOException | UnsupportedFlavorException | ClassCastException failure) {
                return false;
            }
        }
    }
}
