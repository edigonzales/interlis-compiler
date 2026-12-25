package guru.interlis.csv;

import guru.interlis.compiler.*;
import guru.interlis.execution.*;
import guru.interlis.source.*;
import guru.interlis.transfer.*;
import guru.interlis.xtf24.Xtf24Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CsvReaderTest {
    private static final CancellationToken TOKEN = CancellationToken.none();
    private static final String MODEL = """
            INTERLIS 2.4;
            MODEL Data AT "https://example.org" VERSION "1" =
              DOMAIN Amount = 0.00 .. 10.00;
              TOPIC Records =
                CLASS Row =
                  name: MANDATORY TEXT*5;
                  amount: Amount;
                  active: BOOLEAN;
                  state: (newEntry,done);
                END Row;
              END Records;
            END Data.
            """;
    private static final CsvReadOptions OPTIONS = CsvReadOptions.builder().targetClass("Data.Records.Row").build();

    private static TransferPlan plan(String text, String model) {
        var source = new SourceText(new SourceId("memory:/data.ili"), new SourceRevision(1), text);
        var request = new CompilationRequest(List.of(new ModelSelector.ByName(model, Optional.empty(), Optional.empty())),
                SourceSet.of(Map.of(source.id(),source)), CompilerOptions.defaults());
        var result = CompilerEngines.create().compile(request, TOKEN);
        var schema = assertInstanceOf(CompilationOutcome.Succeeded.class, result, result::toString).schema();
        return assertInstanceOf(TransferPlanningResult.Ready.class, TransferPlanner.plan(schema)).plan();
    }

    private static InputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private static List<TransferObject> rows(TransferReader reader) {
        try (reader) {
            var rows = new ArrayList<TransferObject>();
            assertInstanceOf(TransferEvent.StartTransfer.class, reader.readNext(TOKEN).orElseThrow());
            var basket = assertInstanceOf(TransferEvent.StartBasket.class, reader.readNext(TOKEN).orElseThrow());
            while (true) {
                var next = reader.readNext(TOKEN).orElseThrow();
                if (next instanceof TransferEvent.EndBasket end) {
                    assertEquals(basket.id(), end.id());
                    break;
                }
                rows.add(assertInstanceOf(TransferEvent.ObjectEvent.class, next).object());
            }
            assertInstanceOf(TransferEvent.EndTransfer.class, reader.readNext(TOKEN).orElseThrow());
            assertTrue(reader.readNext(TOKEN).isEmpty());
            return rows;
        }
    }

    @Test void sameTypedPayloadAsXtf() {
        var plan = plan(MODEL, "Data");
        var xml = """
                <ili:transfer xmlns:ili="http://www.interlis.ch/xtf/2.4/INTERLIS" xmlns="http://www.interlis.ch/xtf/2.4/Data">
                <ili:headersection><ili:models><ili:model>Data</ili:model></ili:models><ili:sender>test</ili:sender></ili:headersection>
                <ili:datasection><Records ili:bid="b"><Row ili:tid="r">
                <name>Évian</name><amount>9.20</amount><active>true</active><state>done</state>
                </Row></Records></ili:datasection></ili:transfer>
                """;
        var csv = new CsvReader(plan, bytes("\ufeffState,Name,amount,active\r\ndone,Évian,9.20,true"), OPTIONS);
        assertEquals(rows(new Xtf24Reader(plan, bytes(xml))).getFirst().data(), rows(csv).getFirst().data());
        var prepared = csv.readPlan().orElseThrow();
        assertThrows(CsvException.class, () -> rows(new CsvReader(prepared, bytes("Name,amount"), Optional.empty())));
        assertEquals(0, rows(new CsvReader(prepared, bytes("State,Name,amount,active"), Optional.empty())).size());
    }

    @ParameterizedTest @ValueSource(strings = {"2.3","2.4"})
    void keepsInvalidValuesAndReportsPhysicalPosition(String version) {
        var transfer = plan(MODEL.replace("2.4", version), "Data");
        var source = new StringReader("name,amount,active\r\"two\nlines\",,false\r\n\"x\",abc,\n,123.40,true") {
            @Override public boolean ready() { return false; }
            @Override public int read(char[] b, int start, int len) throws IOException { return super.read(b,start,1); }
        };
        var result = rows(new CsvReader(transfer, source, OPTIONS, Optional.empty()));
        assertEquals(3, result.size());
        assertEquals(List.of(new TransferValue.Text("two\nlines"), new TransferValue.BooleanValue(false)),
                List.copyOf(result.getFirst().data().values().values()));
        var error = assertInstanceOf(TransferValue.Invalid.class, List.copyOf(result.get(1).data().values().values()).getLast());
        assertEquals(4, error.line());
        assertEquals(5, error.column());
        assertEquals(2, result.get(1).data().values().size());
        assertEquals(new TransferValue.NumberValue("123.40", new BigDecimal("123.40")),
                result.getLast().data().values().values().iterator().next());
    }

    @Test void dialectAndSyntheticOrSourceIdentifiers() {
        var transfer = plan(MODEL, "Data");
        var opts = CsvReadOptions.builder().targetClass(OPTIONS.targetClass()).header(false)
                .columns(List.of("id","value","extra","amount")).tidColumn("id").map("value","name")
                .separator(';').quote('\'').nullLiteral("NULL").charset(StandardCharsets.ISO_8859_1)
                .ignoreUnmappedColumns(true).build();
        var data = "o1;'à;''x';other;NULL".getBytes(StandardCharsets.ISO_8859_1);
        var row = rows(new CsvReader(transfer, new ByteArrayInputStream(data), opts)).getFirst();
        assertEquals("o1", row.identity().tid().orElseThrow().value());
        assertEquals(List.of(new TransferValue.Text("à;'x")), List.copyOf(row.data().values().values()));
    }

    @ParameterizedTest @ValueSource(strings = {"name\n\"open", "name\nx\"y", "name\n\"ok\"oops", "name\nx,y",
            "name,amount\nx", "NAME,name", "unknown", ""})
    void refusesAmbiguousOrBrokenData(String input) {
        assertThrows(CsvException.class, () -> rows(new CsvReader(plan(MODEL,"Data"), bytes(input), OPTIONS)));
    }

    @Test void largeFieldsAndQuotesAcrossBufferBoundaries() {
        var transfer = plan(MODEL, "Data");
        for (int length : List.of(8184, 8185, 8186, 16385)) {
            var name = "ä".repeat(length);
            var result = rows(new CsvReader(transfer, bytes("name\r\n\"" + name + "\"\"x\"\r" + name), OPTIONS));
            assertEquals(2, result.size());
            assertTrue(result.getFirst().data().values().containsValue(new TransferValue.Text(name + "\"x")));
            assertTrue(result.getLast().data().values().containsValue(new TransferValue.Text(name)));
        }
    }

    @Test void limitsAndCancellationCloseInput() {
        var transfer = plan(MODEL, "Data");
        var opts = CsvReadOptions.builder().targetClass(OPTIONS.targetClass()).limits(new CsvReadLimits(4,40,2,2)).build();
        assertEquals(CsvException.Reason.LIMIT, assertThrows(CsvException.class,
                () -> rows(new CsvReader(transfer, bytes("name\n12345"), opts))).reason());
        var input = new StringReader("name\na") {
            boolean closed;
            @Override public void close() { super.close(); closed = true; }
        };
        try (var reader = new CsvReader(transfer,input,OPTIONS,Optional.empty())) {
            assertThrows(OperationCancelledException.class, () -> reader.readNext(
                    CancellationToken.requested(CancellationReason.USER_REQUESTED)));
            assertFalse(input.closed);
            assertInstanceOf(TransferEvent.StartTransfer.class, reader.readNext(TOKEN).orElseThrow());
        }
        assertTrue(input.closed);
        var interrupted = new StringReader("name\na") {
            boolean closed;
            @Override public int read(char[] b, int off, int len) {
                CancellationToken.requested(CancellationReason.USER_REQUESTED).throwIfCancellationRequested();
                throw new AssertionError();
            }
            @Override public void close() { super.close(); closed = true; }
        };
        try (var reader = new CsvReader(transfer, interrupted, OPTIONS, Optional.empty())) {
            assertThrows(OperationCancelledException.class, () -> reader.readNext(TOKEN));
            assertTrue(interrupted.closed);
        }
    }

    // Adapted from iox-ili CsvReaderTest and its MIT/X fixtures at 8e966a08.
    @Test void originalHeaderAndQuotingExamples() throws IOException {
        TransferPlan transfer;
        try (var model = getClass().getResourceAsStream("/iox-ili/model3.ili")) {
            transfer = plan(new String(model.readAllBytes(), StandardCharsets.UTF_8), "model3");
        }
        for (var entry : Map.of("HeaderPresent", "Australia", "HeaderSimilar", "Australia",
                "NewLineCRLF", "Australia", "RecordWithLineReturn", "A,u\"s\ntralia",
                "TextWithSerevalDoubleQuotes", "Aust\"\"ralia", "TextWithDoubleQuotesAndCommaInColumn","Aus,trali\"a").entrySet()) {
            var opts = CsvReadOptions.builder().targetClass("model3.Topic12.Class1");
            if (!entry.getKey().startsWith("Header")) opts.header(false).columns(List.of("id","abbreviation","state"));
            var result = rows(new CsvReader(transfer, getClass().getResourceAsStream("/iox-ili/" + entry.getKey() + ".csv"),opts.build()));
            assertTrue(result.getFirst().data().values().containsValue(new TransferValue.Text(entry.getValue())),entry.getKey());
            if (entry.getKey().equals("NewLineCRLF")) assertEquals(4,result.size());
        }
    }
}
