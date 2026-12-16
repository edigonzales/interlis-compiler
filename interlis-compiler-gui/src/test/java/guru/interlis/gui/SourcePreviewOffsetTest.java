package guru.interlis.gui;

import org.junit.jupiter.api.Test;

import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.DefaultEditorKit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SourcePreviewOffsetTest {
    @Test
    void tokenPositionUsesUtf16DocumentOffsetsWithBothLineEndings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var preview = new JTextPane();
            preview.setText("!! ä 🦊\nMissingModel");
            for (String ending : new String[]{"\n", "\r\n"}) {
                preview.getDocument().putProperty(DefaultEditorKit.EndOfLineStringProperty, ending);
                assertEquals("!! ä 🦊" + ending + "MissingModel", preview.getText());
                assertEquals(8, GuiCompileProbe.documentOffset(preview, "MissingModel"));
            }
        });
    }
}
