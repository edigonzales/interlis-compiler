package guru.interlis.csv;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Immutable single-class dialect. Mapping keys and TID column are CSV names.
 * Headerless sources supply the ordered column names in columns. Empty values
 * denote absence by default. Values are never trimmed.
 */
public record CsvReadOptions(String targetClass, boolean header, char separator, char quote, Charset charset,
                             boolean ignoreUnmappedColumns, List<String> columns, Map<String,String> mapping,
                             Optional<String> tidColumn, String nullLiteral, CsvReadLimits limits) {
    public CsvReadOptions {
        Objects.requireNonNull(charset);
        Objects.requireNonNull(nullLiteral);
        Objects.requireNonNull(limits);
        Objects.requireNonNull(tidColumn);
        columns = List.copyOf(columns);
        mapping = Collections.unmodifiableMap(new TreeMap<>(Map.copyOf(mapping)));
        if (targetClass.isBlank() || header != columns.isEmpty() || separator == quote
                || "\r\n".indexOf(separator) >= 0 || "\r\n".indexOf(quote) >= 0)
            throw new IllegalArgumentException("Invalid CSV class, header or delimiter options");
    }
    public static Builder builder() { return new Builder(); }

    /** Mutable per-caller builder. UTF-8, comma, double quotes and a header by default. */
    public static final class Builder {
        private String target, tid, absent = "";
        private boolean header = true, ignore;
        private char separator = ',', quote = '"';
        private Charset charset = StandardCharsets.UTF_8;
        private CsvReadLimits limits = CsvReadLimits.defaults();
        private List<String> columns = List.of();
        private final Map<String,String> mapping = new LinkedHashMap<>();
        private Builder() {}
        public Builder targetClass(String value) { target = value; return this; }
        public Builder header(boolean value) { header = value; return this; }
        public Builder separator(char value) { separator = value; return this; }
        public Builder quote(char value) { quote = value; return this; }
        public Builder charset(Charset value) { charset = value; return this; }
        public Builder ignoreUnmappedColumns(boolean value) { ignore = value; return this; }
        public Builder columns(List<String> value) { columns = List.copyOf(value); return this; }
        public Builder map(String column, String attribute) {
            if (mapping.putIfAbsent(column, attribute) != null) throw CsvException.config("Repeated column " + column);
            return this;
        }
        public Builder tidColumn(String value) { tid = value; return this; }
        public Builder nullLiteral(String value) { absent = value; return this; }
        public Builder limits(CsvReadLimits value) { limits = value; return this; }
        public CsvReadOptions build() {
            return new CsvReadOptions(Objects.requireNonNull(target), header, separator, quote, charset,
                    ignore, columns, mapping, Optional.ofNullable(tid), absent, limits);
        }
    }
}
