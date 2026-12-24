package guru.interlis.xtf;

import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.transfer.TransferReader.XtfEncoding;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class XtfHeaderProbeTest {
    private static final CancellationToken RUN = CancellationToken.none();
    private static final String XTF23 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <i:TRANSFER xmlns:i="http://www.interlis.ch/INTERLIS2.3">
              <i:HEADERSECTION VERSION="2.3" SENDER="test">
                <i:MODELS>
                  <i:MODEL NAME="Second" VERSION="2" URI="https://example.invalid"/>
                  <i:MODEL NAME="First" VERSION="1" URI="https://example.invalid"/>
                </i:MODELS>
            """;

    @Test
    void readsXtf23VersionsInWireOrderWithoutConsumingDataOrClosingInput() throws Exception {
        var stream = new ByteArrayInputStream(XTF23.getBytes(StandardCharsets.UTF_8)) {
            @Override public void close() { fail("Probe closed caller-owned input"); }
        };
        var header = XtfHeaderProbe.inspect(stream, 512, RUN);
        assertEquals(XtfEncoding.XTF23, header.encoding());
        assertEquals(List.of("Second", "First"), List.copyOf(header.models().keySet()));
        assertEquals(List.of(Optional.of("2"), Optional.of("1")), List.copyOf(header.models().values()));
        assertThrows(UnsupportedOperationException.class, () -> header.models().clear());
    }

    @Test
    void readsXtf24NamesWithoutInventingVersions() throws Exception {
        var header = XtfHeaderProbe.inspect(input("""
                <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS">
                  <i:headersection><i:models><i:model>%sExample </i:model></i:models>
                """.formatted(" ".repeat(5000))), 512, RUN);
        assertEquals(XtfEncoding.XTF24, header.encoding());
        assertEquals(List.of("Example"), List.copyOf(header.models().keySet()));
        assertEquals(Optional.empty(), header.models().get("Example"));
    }

    @Test
    void rejectsUnsupportedRootsAndInvalidLegacyDeclarations() {
        for (var xml : List.of(XTF23.replace("INTERLIS2.3", "INTERLIS2.5"),
                XTF23.replace("VERSION=\"2.3\"", "VERSION=\"2.4\""),
                XTF23.replace(" VERSION=\"2\"", ""),
                XTF23.replace("NAME=\"First\"", "NAME=\"Second\""),
                XTF23.replace("<i:TRANSFER", "<!DOCTYPE TRANSFER>\n<i:TRANSFER"))) {
            assertThrows(XtfHeaderProbe.InvalidHeader.class, () -> XtfHeaderProbe.inspect(input(xml), 512, RUN));
        }
    }

    @Test
    void enforcesNameLimitAndPropagatesCancellation() {
        assertThrows(IOException.class, () -> XtfHeaderProbe.inspect(input(XTF23), 5, RUN));
        var failure = assertThrows(OperationCancelledException.class, () -> XtfHeaderProbe.inspect(input(XTF23), 512,
                CancellationToken.requested(CancellationReason.USER_REQUESTED)));
        assertEquals(CancellationReason.USER_REQUESTED, failure.reason());
    }

    private static ByteArrayInputStream input(String xml) {
        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    }
}
