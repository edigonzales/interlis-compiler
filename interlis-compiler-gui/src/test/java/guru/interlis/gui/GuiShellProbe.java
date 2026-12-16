package guru.interlis.gui;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.Robot;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.UIManager;

public final class GuiShellProbe {
    public static void main(String[] args) throws Exception {
        GuiMain.main(new String[0]);
        var frame = new AtomicReference<MainFrame>();
        var capture = new AtomicReference<BufferedImage>();
        try {
            EventQueue.invokeAndWait(() -> {
                var window = Arrays.stream(Window.getWindows()).filter(MainFrame.class::isInstance)
                        .map(MainFrame.class::cast).filter(Window::isShowing).findFirst().orElseThrow();
                frame.set(window);
                require(UIManager.getLookAndFeel().getClass().getName().equals("com.formdev.flatlaf.FlatLightLaf"), "FlatLaf");
                require(window.getName().equals("compiler-window"), "window identity");
                require(window.getIconImage() != null && window.getIconImage().getWidth(window) == 256,
                        "compiler window icon");
                require(components(window.getContentPane()).noneMatch(JTabbedPane.class::isInstance), "single view");
                var table = GuiCompileProbe.component(window, "problems", javax.swing.JTable.class);
                var expected = new String[]{"Severity", "Code", "Message", "File", "Line", "Column"};
                require(table.getColumnCount() == expected.length, "message columns");
                for (int i = 0; i < expected.length; i++) {
                    require(expected[i].equals(table.getColumnName(i)), "column name " + i);
                }
                require(!table.getShowVerticalLines() && !table.getShowHorizontalLines(), "gridless");
                require(!GuiCompileProbe.component(window, "compile", javax.swing.JButton.class).isEnabled(), "no input");
                require(GuiCompileProbe.component(window, "session-status", JLabel.class).getText().contains("drop"), "empty state");
                require(window.getSize().equals(new java.awt.Dimension(1000, 690)), "default dimensions");
                window.setSize(640, 470);
                window.validate();
                require(window.getSize().equals(window.getMinimumSize()), "minimum-size layout");
                window.toFront();

            });
            var robot = new Robot();
            robot.waitForIdle();
            EventQueue.invokeAndWait(() -> {
                var pane = frame.get().getRootPane();
                var screenshot = new BufferedImage(pane.getWidth(), pane.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = screenshot.createGraphics();
                try {
                    pane.printAll(graphics);
                } finally {
                    graphics.dispose();
                }
                capture.set(screenshot);
            });
            require(ImageIO.write(capture.get(), "png", new File(args[0])), "PNG writer");
        } finally {
            EventQueue.invokeAndWait(() -> {
                if (frame.get() != null) {
                    frame.get().dispatchEvent(new WindowEvent(frame.get(), WindowEvent.WINDOW_CLOSING));
                    require(!frame.get().isDisplayable(), "window close");
                }
            });
        }
        System.out.println("GUI_SHELL_PASS singleView=true columns=6 resize=640x470 close=disposed java.home="
                + System.getProperty("java.home"));
    }

    private static Stream<Component> components(Container parent) {
        return Arrays.stream(parent.getComponents()).flatMap(component -> component instanceof Container container
                ? Stream.concat(Stream.of(component), components(container)) : Stream.of(component));
    }

    private static void require(boolean condition, String check) {
        if (!condition) {
            throw new AssertionError(check);
        }
    }
}
