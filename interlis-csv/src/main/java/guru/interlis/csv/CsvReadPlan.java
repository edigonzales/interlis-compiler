package guru.interlis.csv;

import guru.interlis.model.*;
import guru.interlis.transfer.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable binding for one exact header and transfer snapshot. Safe to share across readers. */
public final class CsvReadPlan {
    private static final Pattern DECIMAL = Pattern.compile("[+-]?[0-9]+(?:\\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?");
    private final TransferPlan transfer;
    private final CsvReadOptions options;
    private final List<String> header;
    final ObjectDescriptor target;
    private final List<Column> columns;
    private final boolean[] retain;
    private final int tid;

    private record Column(int index, SymbolRef symbol, TypeKind kind) {
        TransferValue decode(String text, CsvRecords record) {
            switch (kind) {
                case TEXT, FORMATTED: return new TransferValue.Text(text);
                case NUMERIC:
                    if (DECIMAL.matcher(text).matches()) {
                        try { return new TransferValue.NumberValue(text, new BigDecimal(text)); }
                        catch (NumberFormatException ignored) { /* invalid exponent */ }
                    }
                    break;
                case BOOLEAN:
                    if (text.equals("true") || text.equals("false")) return new TransferValue.BooleanValue(Boolean.parseBoolean(text));
                    break;
                case ENUMERATION:
                    var segments = text.split("\\.", -1);
                    if (Arrays.stream(segments).noneMatch(String::isBlank))
                        return new TransferValue.Enumeration(List.of(segments));
                    break;
                default: throw new AssertionError(kind);
            }
            return new TransferValue.Invalid(text, "Invalid CSV " + kind, record.line(index), record.column(index));
        }
    }

    private static String fold(String text) { return text.toLowerCase(Locale.ROOT); }

    /** Binds CSV names in physical source order. Throws CsvException for ambiguous or unsupported bindings. */
    public CsvReadPlan(TransferPlan transfer, CsvReadOptions options, List<String> header) {
        this.transfer = transfer;
        this.options = options;
        this.header = List.copyOf(header);
        if (header.isEmpty() || header.size() > options.limits().columns()) throw CsvException.config("Invalid column count");
        target = transfer.objects().stream().filter(t -> t.kind() == SymbolKind.CLASS && t.transferable()
                && t.name().declared().toString().equals(options.targetClass())).findFirst()
                .orElseThrow(() -> CsvException.config("Unknown concrete class " + options.targetClass()));
        var attributes = new HashMap<String, AttributeSlot>();
        var order = new HashMap<SymbolRef, Integer>();
        for (var slot : target.slots()) {
            if (slot instanceof AttributeSlot a && !a.attribute().transientAttribute()) {
                if (attributes.put(fold(a.name().declared().last()), a) != null)
                    throw CsvException.config("Ambiguous attribute " + a.name().declared());
                order.put(a.symbol(), order.size());
            }
        }
        var aliases = new HashMap<String,String>();
        options.mapping().forEach((name, value) -> {
            if (aliases.put(fold(name), value) != null) throw CsvException.config("Duplicate mapping " + name);
        });
        var seen = new HashSet<String>();
        var used = new HashSet<SymbolRef>();
        var bound = new ArrayList<Column>();
        retain = new boolean[header.size()];
        int id = -1;
        for (int i = 0; i < header.size(); i++) {
            var name = fold(header.get(i));
            if (name.isBlank() || !seen.add(name)) throw CsvException.config("Blank or duplicate column " + name);
            if (options.tidColumn().map(CsvReadPlan::fold).orElse("").equals(name)) {
                id = i;
                retain[i] = true;
            }
            var alias = aliases.remove(name);
            var field = attributes.get(alias == null ? name : fold(alias));
            if (field == null) {
                if (alias == null && (options.ignoreUnmappedColumns() || i == id)) continue;
                throw CsvException.config("No attribute for column " + name);
            }
            if (!used.add(field.symbol())) throw CsvException.config("Repeated assignment " + name);
            var kind = transfer.type(field.effectiveType()).known().orElseThrow().kind();
            switch (kind) {
                case TEXT, FORMATTED, NUMERIC, BOOLEAN, ENUMERATION -> bound.add(new Column(i, field.symbol(), kind));
                default -> throw CsvException.config("Unsupported " + kind + " for " + name);
            }
            retain[i] = true;
        }
        if (!aliases.isEmpty()) throw CsvException.config("Missing mapped columns " + aliases.keySet());
        if (options.tidColumn().isPresent() && id < 0) throw CsvException.config("Missing TID column");
        if (bound.isEmpty()) throw CsvException.config("No mapped CSV columns");
        tid = id;
        bound.sort(Comparator.comparingInt(col -> order.get(col.symbol())));
        columns = List.copyOf(bound);
    }

    public TransferPlan transferPlan() { return transfer; }
    public CsvReadOptions options() { return options; }
    public List<String> header() { return header; }

    boolean next(CsvRecords rows, guru.interlis.execution.CancellationToken token) {
        return rows.next(retain, token);
    }

    TransferIdentity.TransferId id(CsvRecords rows, long number) {
        if (tid < 0) return new TransferIdentity.TransferId("csv" + number, TransferIdentity.IdOrigin.SYNTHETIC);
        String value = rows.fields.get(tid);
        if (value.isEmpty() || value.equals(options.nullLiteral()))
            throw new CsvException(CsvException.Reason.SYNTAX, "Missing TID", rows.start, rows.column(tid), null);
        return new TransferIdentity.TransferId(value, TransferIdentity.IdOrigin.SOURCE);
    }

    TransferValue.Structured decode(CsvRecords rows) {
        var values = LinkedHashMap.<SymbolRef,TransferValue>newLinkedHashMap(columns.size());
        for (var col : columns) {
            var text = rows.fields.get(col.index());
            if (!text.equals(options.nullLiteral())) values.put(col.symbol(), col.decode(text, rows));
        }
        return new TransferValue.Structured(target.symbol(), values);
    }
}
