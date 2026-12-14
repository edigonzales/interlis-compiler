package guru.interlis.explorer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import guru.interlis.explorer.ExplorerQueries.GeometryCell;
import guru.interlis.explorer.ExplorerQueries.Occurrence;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.transfer.TransferValue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * Single-consumer, forward-only IQL result. Columns are zero-based. Call next before
 * reading a row. Values are detached from JDBC. Close even after cancellation or early exit.
 * DuckDB may materialize the result during execution. Use QueryOptions to bound it.
 */
public final class QueryCursor implements AutoCloseable {
    public enum Kind { TEXT, NUMBER, BOOLEAN, ENUMERATION, DATE, GEOMETRY, OBJECT, VALUE }
    public enum State { VALUE, NULL, MISSING, UNDEFINED, UNKNOWN, INVALID, UNRESOLVED, INCOMPATIBLE, PROJECTION_ERROR }

    /** Label in SELECT order and optional attribute type, including the unit of a numeric aggregate. */
    public record Column(String label, Kind kind, Optional<TypeDescriptor> modelType) {}

    private final StoreCodec codec;
    private final DuckDbStore store;
    private final QueryOptions options;
    private final Map<Long, JsonObject> originals = new HashMap<>();
    private Connection lookup;
    private PreparedStatement fields;
    private final Connection connection;
    private final PreparedStatement statement;
    private final ResultSet rows;
    private final CancellationToken cancellation;
    private final List<Column> columns;
    private final int[] geometries;
    private final int occurrence;
    private final int states;
    private int count;
    private boolean current;
    private boolean finished;
    private boolean truncated;
    private boolean closed;

    private QueryCursor(DuckDbStore store, StoreCodec codec, Connection connection, PreparedStatement statement, ResultSet rows,
                        IqlSql.Program program, QueryOptions options, CancellationToken cancellation) throws SQLException {
        this.store = store;
        this.codec = codec;
        this.connection = connection;
        this.statement = statement;
        this.rows = rows;
        this.cancellation = cancellation;
        this.options = options;
        var metadata = rows.getMetaData();
        var result = new ArrayList<Column>();
        for (var projection : program.columns()) {
            var type = projection.type();
            var kind = type.role() == null ? type.kind()
                    : type.role().multiple() ? Kind.NUMBER : Kind.TEXT;
            result.add(new Column(metadata.getColumnLabel(result.size() + 1), kind,
                    Optional.ofNullable(type.value())));
        }
        columns = List.copyOf(result);
        geometries = new int[columns.size()];
        int index = columns.size() + 1;
        for (int column : program.compiled().geometryColumns()) {
            geometries[column] = index;
            index += Iql.GEOMETRY_METADATA_COLUMNS;
        }
        occurrence = program.compiled().occurrenceColumns() ? index : 0;
        states = index + (occurrence == 0 ? 0 : Iql.OCCURRENCE_METADATA_COLUMNS);
    }

    static QueryCursor open(DuckDbStore store, StoreCodec codec, String text, QueryOptions options,
                            CancellationToken cancellation) throws SQLException {
        cancellation.throwIfCancellationRequested();
        var program = Iql.prepare(store.queryPlan(), text, options.maxRows(), options.parameters());
        var compiled = program.compiled();
        var connection = store.duplicateForQuery();
        try {
            for (var check : compiled.checks()) {
                if (!store.spatialAvailable()) {
                    throw new Iql.QueryException(Iql.Code.SPATIAL, "DuckDB Spatial is unavailable. "
                            + store.spatialDiagnostic().orElse("Reopen the dataset to retry loading the extension."),
                            check.start(), check.end());
                }
                try (var checkStatement = connection.prepareStatement(check.sql());
                     var result = execute(checkStatement, check.parameters(), options, cancellation)) {
                    String problem = result.next() ? result.getString(1) : null;
                    if (problem != null) {
                        throw new Iql.QueryException(Iql.Code.SPATIAL, problem, check.start(), check.end());
                    }
                }
            }
            var statement = connection.prepareStatement(program.cursorSql());
            try {
                var rows = execute(statement, compiled.parameters(), options, cancellation);
                return new QueryCursor(store, codec, connection, statement, rows, program, options, cancellation);
            } catch (SQLException | RuntimeException | Error failure) {
                try { statement.close(); } catch (SQLException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        } catch (SQLException | RuntimeException | Error failure) {
            try { connection.close(); } catch (SQLException cleanup) { failure.addSuppressed(cleanup); }
            cancellation.throwIfCancellationRequested();
            if (failure instanceof SQLException sql && sql.getMessage() != null
                    && (sql.getMessage().contains("IQL decimal precision") || sql.getMessage().contains("DECIMAL(38,18)")
                    || sql.getMessage().contains("Overflow in HUGEINT"))) {
                var operand = program.columns().stream().map(IqlBinder.Projection::selection)
                        .filter(s -> s.aggregate() == IqlSyntax.Aggregate.SUM || s.aggregate() == IqlSyntax.Aggregate.AVG)
                        .filter(s -> !sql.getMessage().contains("IQL decimal precision exceeded at ")
                                || sql.getMessage().endsWith("at " + IqlBinder.anchor(s.expression()).start()))
                        .findFirst();
                if (operand.isPresent()) {
                    var token = IqlBinder.anchor(operand.get().expression());
                    var problem = new Iql.QueryException(Iql.Code.PRECISION,
                            "SUM and AVG require operands and a total representable as DECIMAL(38,18)",
                            token.start(), token.end());
                    problem.initCause(failure);
                    throw problem;
                }
            }
            throw failure;
        }
    }

    private static ResultSet execute(PreparedStatement statement, List<Object> parameters, QueryOptions options,
                                     CancellationToken cancellation) throws SQLException {
        statement.setQueryTimeout(options.timeoutSeconds());
        for (int index = 0; index < parameters.size(); index++) statement.setObject(index + 1, parameters.get(index));
        cancellation.throwIfCancellationRequested();
        var running = new AtomicBoolean(true);
        // DuckDB ignores cancellation just before acquiring its execution lock. Retry until execution ends.
        var watcher = Thread.startVirtualThread(() -> {
            while (running.get()) {
                if (cancellation.isCancellationRequested()) {
                    try { statement.cancel(); } catch (SQLException closed) { return; }
                }
                LockSupport.parkNanos(10_000_000);
            }
        });
        try {
            var result = statement.executeQuery();
            cancellation.throwIfCancellationRequested();
            return result;
        } finally {
            running.set(false);
            LockSupport.unpark(watcher);
        }
    }

    /** Immutable list, available before the first row and after closing. */
    public List<Column> columns() { return columns; }

    /** True once next has detected an extra row beyond the configured host limit. */
    public boolean truncated() { return truncated; }

    public boolean next() throws SQLException {
        if (closed) throw new IllegalStateException("Cursor closed");
        if (finished) return false;
        current = false;
        originals.clear();
        cancellation.throwIfCancellationRequested();
        boolean more = rows.next();
        if (!more || count == options.maxRows()) {
            truncated = more;
            finished = true;
            return false;
        }
        count++;
        current = true;
        return true;
    }

    private void requireRow() {
        if (!current) throw new IllegalStateException("No current row");
        cancellation.throwIfCancellationRequested();
    }

    /** The inspector destination for an unambiguous result row, absent for groups and DISTINCT. */
    public Optional<Occurrence> occurrence() throws SQLException {
        requireRow();
        return occurrence == 0 ? Optional.empty() : ExplorerQueries.readOccurrence(rows, occurrence);
    }

    /**
     * Original attribute or explicit role end, including lexemes, for a concrete projection.
     * Loads each requested source object once per current row on a separate read-only connection.
     */
    public Optional<TransferValue> sourceValue(int column) throws SQLException {
        var source = occurrence(column);
        if (source.isEmpty()) return Optional.empty();
        var at = source.get();
        var object = originals.get(at.sourcePosition());
        if (object == null) {
            if (lookup == null) lookup = store.duplicateForQuery();
            if (fields == null) fields = lookup.prepareStatement("SELECT fields FROM object WHERE position = ?");
            try (var result = execute(fields, List.of(at.sourcePosition()), options, cancellation)) {
                if (!result.next()) throw new SQLException("Missing source object " + at.sourcePosition());
                object = JsonParser.parseString(result.getString(1)).getAsJsonObject();
                originals.put(at.sourcePosition(), object);
            }
        }
        return Optional.of(codec.valueAt(object, at.valuePath()));
    }

    /** Actual object and nested path of a projected field, including navigated targets. */
    public Optional<Occurrence> occurrence(int column) throws SQLException {
        requireRow();
        java.util.Objects.checkIndex(column, columns.size());
        int index = states + columns.size() + 2 * column;
        String path = rows.getString(index + 1);
        if (path == null) return Optional.empty();
        String state = rows.getString(states + column);
        if ("MISSING".equals(state) || "UNKNOWN".equals(state)) return Optional.empty();
        return ExplorerQueries.readOccurrence(rows, index);
    }

    public Optional<GeometryCell> geometry(int column) throws SQLException {
        requireRow();
        int first = geometries[column];
        return first == 0 ? Optional.empty() : Optional.ofNullable(ExplorerQueries.readGeometry(rows, column + 1, first));
    }

    /** A state can carry a value, for example an unresolved reference key or an invalid lexeme. */
    public State state(int column) throws SQLException {
        requireRow();
        String value = rows.getString(states + java.util.Objects.checkIndex(column, columns.size()));
        if (value != null) return State.valueOf(value);
        if (geometry(column).flatMap(GeometryCell::projectionError).isPresent()) return State.PROJECTION_ERROR;
        return rows.getObject(column + 1) == null ? State.NULL : State.VALUE;
    }

    /**
     * Returns a String, BigDecimal, Boolean, LocalDate, owned WKB byte array or TransferValue.
     * SQL null has no projected value. Inspect state and sourceValue for its cause and original data.
     */
    public Object getObject(int column) throws SQLException {
        requireRow();
        var kind = columns.get(column).kind();
        if (geometries[column] != 0) {
            var blob = rows.getBlob(column + 1);
            return blob == null ? null : blob.getBytes(1, Math.toIntExact(blob.length()));
        }
        if (kind == Kind.VALUE || kind == Kind.GEOMETRY) {
            var source = sourceValue(column);
            if (source.isPresent()) return source.get();
        }
        var text = rows.getString(column + 1);
        if (text == null) return null;
        return switch (kind) {
            case NUMBER -> new BigDecimal(text);
            case DATE -> LocalDate.parse(text);
            case BOOLEAN -> rows.getBoolean(column + 1);
            default -> text;
        };
    }

    /** Full unabridged JDBC text, or null. Complex values have a summary here and are complete in sourceValue. */
    public String getString(int column) throws SQLException {
        requireRow();
        return rows.getString(java.util.Objects.checkIndex(column, columns.size()) + 1);
    }

    /** Exact number or null. */
    public BigDecimal getDecimal(int column) throws SQLException { return (BigDecimal) getObject(column); }
    /** Boolean or null. */
    public Boolean getBoolean(int column) throws SQLException { return (Boolean) getObject(column); }
    /** Calendar date or null. */
    public LocalDate getDate(int column) throws SQLException { return (LocalDate) getObject(column); }

    @Override public void close() throws SQLException {
        if (closed) return;
        closed = true;
        current = false;
        originals.clear();
        var source = lookup;
        var query = fields;
        try (connection; statement; rows; source; query) {
            // Close the optional lookup and the main result, retaining suppressed failures.
        }
    }
}
