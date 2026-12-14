package guru.interlis.explorer;

import guru.interlis.transfer.TransferPlan;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Read-only, model-bound queries for one Native Store transfer plan. */
public final class Iql {
    private static final int MAX_QUERY_LENGTH = 32_768;
    static final int GEOMETRY_METADATA_COLUMNS = 4;
    static final int OCCURRENCE_METADATA_COLUMNS = 2;

    private Iql() {}

    /**
     * DuckDB statement with its ordered, immutable JDBC parameters and preflight checks.
     * The preview statement adds a source position, value path, CRS and possible projection
     * diagnostic after the visible columns for each zero-based index in {@code geometryColumns}.
     * With {@code occurrenceColumns}, a source position and value path follow those columns.
     * The same JDBC parameters apply to both statements.
     */
    public record Compiled(String sql, List<Object> parameters, List<Check> checks,
                           String previewSql, List<Integer> geometryColumns, boolean occurrenceColumns) {
        public Compiled {
            parameters = List.copyOf(parameters);
            checks = List.copyOf(checks);
            geometryColumns = List.copyOf(geometryColumns);
        }

        /** Creates a preview statement with geometry metadata and no row occurrence. */
        public Compiled(String sql, List<Object> parameters, List<Check> checks,
                        String previewSql, List<Integer> geometryColumns) {
            this(sql, parameters, checks, previewSql, geometryColumns, false);
        }

        /** Creates a statement without additional preview columns. */
        public Compiled(String sql, List<Object> parameters, List<Check> checks) {
            this(sql, parameters, checks, sql, List.of());
        }
    }

    /** A scalar SQL check with immutable JDBC parameters. Its single text result is null on success. */
    public record Check(String sql, List<Object> parameters, int start, int end) {
        public Check {
            parameters = List.copyOf(parameters);
        }

        public Check(String sql, int start, int end) {
            this(sql, List.of(), start, end);
        }
    }

    /** Suggested text, description and replacement range in UTF-16 editor offsets. */
    public record Completion(String text, String description, int start, int end) {}

    /** Typed parameter for an enumeration. The dotted path omits the leading hash. */
    public record EnumValue(String path) {
        public EnumValue { Objects.requireNonNull(path); }
    }

    /** Stable machine-readable diagnostic categories. */
    public enum Code { SYNTAX, BINDING, PARAMETER, PRECISION, SPATIAL, LIMIT }

    /** Query diagnostic with a half-open UTF-16 source range. */
    public static final class QueryException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        private final Code code;
        private final int start;
        private final int end;

        public QueryException(String message, int start, int end) {
            this(Code.SYNTAX, message, start, end);
        }

        public QueryException(Code code, String message, int start, int end) {
            super(message);
            this.code = Objects.requireNonNull(code);
            this.start = start;
            this.end = end;
        }

        public Code code() { return code; }
        public int start() { return start; }
        public int end() { return end; }
    }

    /** Compiles the supplied text for this plan. The JDBC result is capped one row past the preview limit. */
    public static Compiled compile(TransferPlan plan, String text, int previewLimit) {
        return compile(plan, text, previewLimit, Map.of());
    }

    /** Binds named literal parameters without textual substitution. Keys omit the colon. */
    public static Compiled compile(TransferPlan plan, String text, int previewLimit, Map<String, ?> parameters) {
        return prepare(plan, text, previewLimit, parameters).compiled();
    }

    static IqlSql.Program prepare(TransferPlan plan, String text, int previewLimit, Map<String, ?> parameters) {
        Objects.requireNonNull(plan);
        Objects.requireNonNull(text);
        if (previewLimit < 1) throw new IllegalArgumentException("Preview limit must be positive");
        if (text.length() > MAX_QUERY_LENGTH) throw new QueryException(Code.LIMIT, "Query text is too long", MAX_QUERY_LENGTH, text.length());
        var syntax = IqlSyntax.parse(text, parameters);
        var model = new IqlModel(plan);
        try {
            var bound = new IqlBinder(model).bind(syntax);
            return new IqlSql(model, bound).compile(previewLimit);
        } catch (QueryException problem) {
            if (problem.code() != Code.SYNTAX) throw problem;
            throw new QueryException(Code.BINDING, problem.getMessage(), problem.start(), problem.end());
        }
    }

    /** Computes immutable model-aware suggestions for an incomplete query without executing it. */
    public static List<Completion> complete(TransferPlan plan, String text, int caret) {
        Objects.requireNonNull(plan);
        Objects.requireNonNull(text);
        if (caret < 0 || caret > text.length()) throw new IllegalArgumentException("Caret is outside query text");
        if (text.length() > MAX_QUERY_LENGTH) return List.of();
        return new IqlCompletion(new IqlModel(plan), text, caret).suggestions();
    }
}
