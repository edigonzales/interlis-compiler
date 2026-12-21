package guru.interlis.explorer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import guru.interlis.execution.CancellationToken;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/** Bind one typed relation, even when the catalog is empty. Only fixed column names enter SQL. */
final class IqlCatalogSql {
    private IqlCatalogSql() {}

    static IqlSql.Program compile(IqlCatalog.Table table, int limit, CancellationToken cancellation) {
        var columns = new ArrayList<IqlSql.CursorColumn>();
        var fields = new StringJoiner(", ");
        var schema = new JsonObject();
        schema.addProperty("_row", "BIGINT");
        for (var column : table.columns()) {
            String type = switch (column.kind()) {
                case TEXT -> "VARCHAR";
                case NUMBER -> "BIGINT";
                case BOOLEAN -> "BOOLEAN";
                default -> throw new IllegalArgumentException("Unsupported catalog type");
            };
            schema.addProperty(column.name(), type);
            fields.add("entry." + IqlSql.identifier(column.name()));
            columns.add(new IqlSql.CursorColumn(column.kind(), null, 0, null, null));
        }
        var data = new JsonArray();
        for (var row : table.rows()) {
            cancellation.throwIfCancellationRequested();
            if (data.size() > limit) break;
            var item = new JsonObject();
            item.addProperty("_row", data.size());
            for (int i = 0; i < row.size(); i++) {
                String name = table.columns().get(i).name();
                switch (row.get(i)) {
                    case null -> { }
                    case String s -> item.addProperty(name, s);
                    case Number n -> item.addProperty(name, n);
                    case Boolean b -> item.addProperty(name, b);
                    default -> throw new IllegalArgumentException("Unsupported catalog value");
                }
            }
            data.add(item);
        }
        String sql = "SELECT " + fields + " FROM (SELECT unnest(from_json(?, "
                + IqlSql.quote("[" + schema + "]") + ")) AS entry) ORDER BY entry._row";
        var compiled = new Iql.Compiled(sql, List.of(data.toString()), List.of());
        return new IqlSql.Program(compiled, sql, columns, null, List.of());
    }
}
