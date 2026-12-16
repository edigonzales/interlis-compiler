package guru.interlis.gui;

import guru.interlis.model.VersionManifest;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static guru.interlis.gui.GuiCompileProbe.await;
import static guru.interlis.gui.GuiCompileProbe.component;
import static guru.interlis.gui.GuiCompileProbe.documentOffset;
import static guru.interlis.gui.GuiCompileProbe.drop;
import static guru.interlis.gui.GuiCompileProbe.require;

/** In-process test driver reached through the jpackage native launcher. */
public final class GuiPackagedProbe {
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
        Path workspace = Path.of(System.getProperty("interlis.smoke.directory")).toRealPath();
        Path expectedHome = Path.of(System.getProperty("interlis.smoke.home")).toRealPath();
        Path javaHome = Path.of(System.getProperty("java.home")).toRealPath();
        require(expectedHome.equals(javaHome), "embedded java.home: " + javaHome);
        require(System.getenv("JAVA_HOME") == null && System.getenv("CLASSPATH") == null, "isolated launcher environment");
        String architecture = System.getProperty("os.name").startsWith("Mac") ? "aarch64" : "amd64";
        require(architecture.equals(System.getProperty("os.arch")), "runtime architecture " + architecture);
        Path repository = Files.createDirectory(workspace.resolve("Local Repository"));
        Files.writeString(repository.resolve("ilimodels.xml"), """
                <TRANSFER>
                  <ModelMetadata><Name>PackageRoot</Name><SchemaLanguage>ili2_4</SchemaLanguage>
                    <File>PackageRoot.ili</File><Version>opaque-1</Version></ModelMetadata>
                  <ModelMetadata><Name>SharedModel</Name><SchemaLanguage>ili2_4</SchemaLanguage>
                    <File>SharedModel.ili</File><Version>1</Version></ModelMetadata>
                </TRANSFER>
                """);
        Files.writeString(repository.resolve("PackageRoot.ili"),
                "INTERLIS 2.4; MODEL PackageRoot AT \"x\" VERSION \"opaque-1\" = IMPORTS SharedModel; END PackageRoot.");
        Files.writeString(repository.resolve("SharedModel.ili"),
                "INTERLIS 2.4; MODEL SharedModel AT \"x\" VERSION \"1\" = DOMAIN TextValue = TEXT*20; END SharedModel.");
        Path invalid = Files.writeString(workspace.resolve("Invalid Local.ili"),
                "!! ä 🦊\r\nINTERLIS 2.4; MODEL InvalidLocal AT \"x\" VERSION \"1\" = TOPIC T = CLASS C = value : MissingModel; END C; END T; END InvalidLocal.");
        var aboutText = new AtomicReference<String>();
        GuiMain.main(new String[0]);
        MainFrame frame = waitFor(() -> Arrays.stream(Window.getWindows()).filter(MainFrame.class::isInstance)
                .map(MainFrame.class::cast).filter(MainFrame::isShowing).findFirst().orElse(null));
        try {
            SwingUtilities.invokeLater(() -> frame.getJMenuBar().getMenu(1).getItem(0).doClick());
            var about = waitForDialog(frame, "About");
            SwingUtilities.invokeAndWait(() -> {
                require(frame.getIconImage() != null && frame.getIconImage().getWidth(frame) == 256,
                        "application icon from the embedded runtime");
                var text = (JTextArea) about.getMessage();
                require(!text.isEditable() && text.getText().contains("Version " + VersionManifest.current().toolVersion()),
                        "compiler version in About");
                aboutText.set(text.getText());
                about.setValue(JOptionPane.OK_OPTION);
            });
            SwingUtilities.invokeAndWait(() -> drop(frame, invalid));
            await(frame, "session-status", "Ready");
            SwingUtilities.invokeAndWait(() -> press(frame, "compile"));
            await(frame, "session-status", "failed");
            SwingUtilities.invokeAndWait(() -> {
                var table = component(frame, "problems", JTable.class);
                require(table.getRowCount() > 0, "real compiler problems");
                table.setRowSelectionInterval(0, 0);
                var source = component(frame, "source-preview", JTextPane.class);
                require(!source.isEditable() && source.getText().contains("MissingModel"), "diagnostic source preview");
                requireMarkVisible(source, "MissingModel");
                require(source.getFont().getFamily().equals("JetBrains Mono") && source.getFont().getSize() == 14,
                        "JetBrains Mono 14");
                require(GuiMain.class.getResource("JetBrainsMono-Regular.ttf").getProtocol().equals("jrt"),
                        "font in the linked application");
                capture(frame, workspace.resolve("check.png"));
                var files = component(frame, "local-files", JList.class);
                files.setSelectedIndex(0);
                files.getActionMap().get("remove-files").actionPerformed(null);
            });
            await(frame, "session-status", "Add or drop");
            SwingUtilities.invokeLater(() -> frame.getJMenuBar().getMenu(0).getItem(4).doClick());
            var dialog = waitForDialog(frame, "Compiler settings");
            Path root = Files.move(repository.resolve("PackageRoot.ili"), workspace.resolve("PackageRoot.ili"));
            SwingUtilities.invokeAndWait(() -> {
                component(dialog, "settings-repositories", JTextArea.class).setText(repository.toString());
                dialog.setValue(JOptionPane.OK_OPTION);
            });
            SwingUtilities.invokeAndWait(() -> drop(frame, root));
            await(frame, "session-status", "Inputs changed");
            await(frame, "source-location", "PackageRoot.ili");
            SwingUtilities.invokeAndWait(() -> {
                require(component(frame, "source-preview", JTextPane.class).getText().contains("IMPORTS SharedModel"),
                        "local preview");
                press(frame, "compile");
            });
            await(frame, "session-status", "succeeded");
            SwingUtilities.invokeAndWait(() -> {
                require(component(frame, "problems", JTable.class).getRowCount() == 0, "resolved import");
                require(component(frame, "source-preview", JTextPane.class).getText().contains("IMPORTS SharedModel"),
                        "new run source");
                capture(frame, workspace.resolve("success.png"));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING)));
        }
        require(!frame.isDisplayable(), "normal window close");
        Files.writeString(workspace.resolve("about.txt"), aboutText.get());
    }

    private static void requireMarkVisible(JTextPane source, String token) {
        var mark = Arrays.stream(source.getHighlighter().getHighlights())
                .filter(span -> span.getEndOffset() > span.getStartOffset()).findFirst().orElseThrow();
        int offset = documentOffset(source, token);
        int end = offset + token.length();
        require(mark.getStartOffset() == offset && mark.getEndOffset() == end,
                "Expected " + token + " at [" + offset + ", " + end + "), saw ["
                        + mark.getStartOffset() + ", " + mark.getEndOffset() + ")");
        try {
            var first = source.modelToView2D(mark.getStartOffset()).getBounds();
            var last = source.modelToView2D(mark.getEndOffset()).getBounds();
            require(source.getVisibleRect().contains(first.union(last)), "complete source mark in viewport");
        } catch (BadLocationException failure) {
            throw new AssertionError("Could not locate source mark", failure);
        }
    }

    private static void press(MainFrame frame, String name) {
        var button = component(frame, name, JButton.class);
        require(button.isEnabled(), name + " enabled");
        button.doClick();
    }

    private static JOptionPane waitForDialog(MainFrame frame, String title) throws Exception {
        return waitFor(() -> Arrays.stream(frame.getOwnedWindows())
                .filter(JDialog.class::isInstance).map(JDialog.class::cast)
                .filter(window -> window.isShowing() && window.getTitle().equals(title))
                .map(GuiPackagedProbe::optionPane).findFirst().orElse(null));
    }

    private static JOptionPane optionPane(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JOptionPane pane) return pane;
            if (child instanceof Container nested) {
                var pane = optionPane(nested);
                if (pane != null) return pane;
            }
        }
        return null;
    }

    private static <T> T waitFor(Supplier<T> supplier) throws Exception {
        long deadline = System.nanoTime() + 8_000_000_000L;
        var result = new AtomicReference<T>();
        do {
            SwingUtilities.invokeAndWait(() -> result.set(supplier.get()));
            if (result.get() != null) return result.get();
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for packaged window state");
    }

    private static void capture(MainFrame frame, Path target) {
        var pane = frame.getRootPane();
        var image = new BufferedImage(pane.getWidth(), pane.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            pane.printAll(graphics);
            require(ImageIO.write(image, "png", target.toFile()), "PNG writer");
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        } finally {
            graphics.dispose();
        }
    }
}
