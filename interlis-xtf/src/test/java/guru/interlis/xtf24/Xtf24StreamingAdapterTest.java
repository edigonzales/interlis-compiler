package guru.interlis.xtf24;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferValue;
import guru.interlis.xtf.XtfHeaderProbe;
import guru.interlis.xtf.XtfXmlParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class Xtf24StreamingAdapterTest {
    private static final Path ROOT = Path.of(System.getProperty("testdata.dir"), "reference", "iox", "ili24");

    @Test void customCursorRetainsEveryEventOfTheReferenceTransfers() throws Exception {
        var token = CancellationToken.none();
        var limits = Xtf24Limits.defaults();
        var plan = Xtf24TestSchemas.plan(Files.readString(ROOT.resolve("Reference24.ili")), "Reference24");
        XtfXmlParser adapter = Xtf24Input.jdkParser(limits);
        for (String fixture : List.of("simple.xtf", "structures-and-link.xtf", "invalid-data.xtf", "geometry.xtf")) {
            var path = ROOT.resolve(fixture);
            try (var stream = Files.newInputStream(path)) {
                var header = XtfHeaderProbe.inspect(stream, 4096, token, adapter);
                assertEquals(List.of("Reference24"), List.copyOf(header.models().keySet()));
            }
            try (var left = Files.newInputStream(path); var right = Files.newInputStream(path);
                 var jdk = new Xtf24Reader(plan, left);
                 var portable = new Xtf24Reader(plan, right, Optional.empty(), limits, Xtf24ReadProfile.DMAV_1_1, adapter)) {
                while (true) {
                    var expected = jdk.readNext(token);
                    assertEquals(expected, portable.readNext(token), fixture);
                    if (expected.isEmpty()) break;
                    if (fixture.equals("simple.xtf") && expected.get() instanceof TransferEvent.ObjectEvent event
                            && event.object().identity().tid().orElseThrow().value().equals("i1")) {
                        assertEquals(List.of(new TransferValue.Text("yes"),
                                new TransferValue.NumberValue("3", java.math.BigDecimal.valueOf(3))),
                                List.copyOf(event.object().data().values().values()));
                    }
                }
            }
        }
    }
}
