package guru.interlis.explorer;

import guru.interlis.explorer.QueryCursor.Kind;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CoordinateType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.transfer.ObjectDescriptor;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferSlot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static guru.interlis.explorer.IqlBinder.anchor;
import static guru.interlis.explorer.IqlModel.shortName;

/** Physical DuckDB rendering of an already bound query. All join caches belong to one lexical scope. */
final class IqlSql {
    record Program(Iql.Compiled compiled, String cursorSql, List<CursorColumn> columns, Source occurrence,
                   List<IqlSyntax.Token> decimalOperands) {
        Program {
            columns = List.copyOf(columns);
            decimalOperands = List.copyOf(decimalOperands);
        }
    }

    // JDBC indices start at one. Zero means that the value is known at compile time.
    record Source(int positionColumn, int pathColumn, String constantPath) {}
    record Geometry(int crsColumn, int errorColumn) {}
    record CursorColumn(IqlBinder.Projection projection, int stateColumn, Source source, Geometry geometry) {}

    /** Keep the literal alongside its SQL representation until a slot or collection index varies by row. */
    private record SqlText(String sql, String constant) {
        static SqlText literal(String text) { return new SqlText(quote(text), text); }
        static SqlText dynamic(String sql) { return new SqlText(sql, null); }

        SqlText child(SqlText slot) {
            return new SqlText(sql + " || '/' || " + slot.sql,
                    constant == null || slot.constant == null ? null : constant + "/" + slot.constant);
        }
    }

    /** Append each row-dependent metadata expression once, after all visible columns. */
    private static final class CursorMetadata {
        private final int visible;
        private final Map<String, Integer> indices = new LinkedHashMap<>();

        CursorMetadata(int visible) { this.visible = visible; }

        int column(String sql) {
            return indices.computeIfAbsent(sql, ignored -> visible + indices.size() + 1);
        }

        Source source(String position, SqlText path) {
            return new Source(column(position), path.constant() == null ? column(path.sql()) : 0, path.constant());
        }

        String sql() {
            return indices.isEmpty() ? "" : ", " + String.join(", ", indices.keySet());
        }
    }

    private sealed interface Binding permits Row, Value, Position, Computed {}

    private record Row(ObjectDescriptor type, String fields, String typeName, String position,
                       SqlText valuePath, String associationId, String identity, String objectTable,
                       boolean inspectable) implements Binding {}

    private record Identity(String typeName, String objectTable, String associationPath) {}

    private record Value(TypeDescriptor type, String raw, String position, SqlText path, IqlSyntax.Token token,
                         IqlModel.Role role, Row owner) implements Binding {}

    private record Position(String sql, String state) implements Binding {
        Position(String sql) { this(sql, "NULL"); }
    }
    private record Computed(Kind kind, String sql) implements Binding {}
    private record CollectionRows(String from, String restriction, Binding element, Position position) {}
    private record RoleKey(String owner, IqlModel.Role role) {}
    private record RoleRows(String from, String restriction, Row target, String endpoint) {}
    private record ExpandedScope(Scope scope, String order, Occurrence occurrence) {}

    private record Scalar(Kind kind, String sql) {}
    private record Occurrence(String position, SqlText path) {}

    private record Guard(Scope scope, String sql) {}
    private static final String LV95 = "EPSG:2056";

    private record SpatialCheck(Scope scope, Value value, IqlSyntax.Path path, Value other,
                                String metricFunction, List<Guard> guards) {}

    private static final class Scope {
        private final Scope parent;
        private final String from;
        private final String restriction;
        private boolean optional;
        private final Map<String, Binding> bindings = new HashMap<>();
        private final List<String> joins = new ArrayList<>();
        private final List<String> pathJoins = new ArrayList<>();
        private final Map<Occurrence, String> projectedScalars = new HashMap<>();
        private final Map<Occurrence, String> projectedGeometries = new HashMap<>();
        private final Map<IqlBinder.Key, Computed> measurements = new HashMap<>();
        private final Map<List<IqlBinder.BoundPath>, String> duplicates = new HashMap<>();
        private final Map<Object, String> numericConstants = new LinkedHashMap<>();
        private final Map<String, IqlSyntax.Token> decimalInputs = new HashMap<>();
        private final Map<Occurrence, String> projectedStates = new HashMap<>();
        private final Map<Occurrence, String> collectionCounts = new HashMap<>();
        private final Map<IqlBinder.Key, Computed> elementAggregates = new HashMap<>();
        private final Map<IqlBinder.Key, String> filteredCounts = new HashMap<>();
        private final Map<RoleKey, String> roleCounts = new HashMap<>();
        private final Map<String, String> endpoints = new HashMap<>();
        private final Map<String, Row> navigations = new HashMap<>();
        private final Map<Occurrence, String> references = new HashMap<>();
        private final Map<String, String> identityObjects = new HashMap<>();
        private final Map<String, String> identityBaskets = new HashMap<>();

        Scope(Scope parent, String from, String restriction, String alias, Binding binding) {
            this.parent = parent;
            this.from = from;
            this.restriction = restriction;
            bindings.put(alias, binding);
        }

        Binding alias(String name) {
            var binding = bindings.get(name);
            return binding != null || parent == null ? binding : parent.alias(name);
        }

        String sourceSql() { return from + String.join("", joins); }

        String layer(boolean includeProjections) {
            String join = parent == null ? "" : optional ? " LEFT JOIN " : " CROSS JOIN ";
            return join + (includeProjections ? sourceSql() : from + String.join("", pathJoins));
        }

        void pathJoin(String join) {
            joins.add(join);
            pathJoins.add(join);
        }
        List<Scope> lineage() {
            var result = new ArrayList<Scope>();
            for (Scope scope = this; scope != null; scope = scope.parent) result.add(scope);
            return result.reversed();
        }
    }

    private final IqlModel model;
    private final IqlBinder.Bound bound;
    private final List<Object> parameters = new ArrayList<>();
    private final List<IqlSyntax.Token> decimalOperands = new ArrayList<>();
    private final List<SpatialCheck> checks = new ArrayList<>();
    private int aliasNumber;

    IqlSql(IqlModel model, IqlBinder.Bound bound) {
        this.model = model;
        this.bound = bound;
    }

    Program compile(int previewLimit) {
        var query = bound.query();
        var source = bound.source();
        boolean association = source.kind() == SymbolKind.ASSOCIATION;
        String table = alias();
        var row = association ? associationRow(source, table) : objectRow(source, table);
        var rootAlias = bound.alias();
        long limit = Math.min(query.limit(), previewLimit + 1L);
        String root = (association ? "association " : "object ") + table;
        String types = table + ".type_name IN " + typeNames(query.only() ? List.of(source) : model.descendants(source));
        // Only one row per source in transfer order. Keep the final ORDER BY after the joins
        // and include the extra row used to detect truncation at the host limit.
        if (limit < Integer.MAX_VALUE && source.kind() == SymbolKind.CLASS && query.filter() == null
                && query.expansions().isEmpty() && bound.order().isEmpty() && !bound.aggregate() && !query.distinct()) {
            root = "(SELECT * FROM " + root + " WHERE " + types + " ORDER BY " + row.position()
                    + " LIMIT " + limit + ") " + table;
            types = "TRUE";
        }
        var scope = new Scope(null, root, types, rootAlias.text(), row);
        var occurrence = association ? null : new Occurrence(row.position(), row.valuePath());
        var expansionOrder = new ArrayList<String>();
        for (var expansion : query.expansions()) {
            var expanded = expand(scope, expansion);
            scope = expanded.scope();
            var child = expanded.occurrence();
            if (expansion.optional() && occurrence != null && child != null) {
                // Keep the owner inspectable when no element was found.
                occurrence = new Occurrence("coalesce(" + child.position() + ", " + occurrence.position() + ")",
                        SqlText.dynamic("CASE WHEN " + child.position() + " IS NULL THEN " + occurrence.path().sql()
                                + " ELSE " + child.path().sql() + " END"));
            } else occurrence = child;
            expansionOrder.add(expanded.order());
        }
        boolean grouped = !query.group().isEmpty();
        boolean aggregate = bound.aggregate();
        boolean navigable = bound.navigable() && occurrence != null;
        var cursor = new CursorMetadata(bound.columns().size());
        var rowSource = navigable ? cursor.source(occurrence.position(), occurrence.path()) : null;
        var cursorColumns = new ArrayList<CursorColumn>();
        var states = new ArrayList<String>();
        var columns = new ArrayList<String>();
        var projected = new ArrayList<String>();
        var geometryColumns = new ArrayList<Integer>();
        var previewMetadata = new ArrayList<String>();
        for (var column : bound.columns()) {
            var selection = column.selection();
            var expression = selection.expression();
            var token = anchor(expression);
            Binding binding = resolve(scope, expression);
            String label = selection.alias() == null ? token.text() : selection.alias().text();
            Geometry geometry = null;
            String projection;
            if (selection.aggregate() != null) {
                projection = project(scope, binding);
                if (selection.alias() == null) label = selection.aggregate().name().toLowerCase(Locale.ROOT);
            } else if (grouped) {
                projection = scalar(scope, binding, token).sql();
            } else if (column.geometry()) {
                String geo = geometryTable(scope, value(binding, token));
                geometryColumns.add(columns.size());
                previewMetadata.add(geo + ".source_position");
                previewMetadata.add(geo + ".value_path");
                previewMetadata.add(geo + ".crs");
                previewMetadata.add(geo + ".projection_error");
                geometry = new Geometry(cursor.column(geo + ".crs"), cursor.column(geo + ".projection_error"));
                projection = geo + ".geom";
            } else {
                projection = project(scope, binding);
            }
            String state = selection.aggregate() != null ? "NULL" : state(scope, binding);
            int stateColumn = 0;
            if (!state.equals("NULL")) {
                states.add(state);
                stateColumn = cursor.column(state);
            }
            var origin = aggregate || query.distinct() ? null : cursorSource(cursor, scope, binding);
            cursorColumns.add(new CursorColumn(column, stateColumn, origin, geometry));
            columns.add(projection + " AS " + identifier(label));
            projected.add(projection);
        }
        int firstFilterCheck = checks.size();
        String filter = query.filter() == null ? null : predicate(scope, query.filter());
        String where = filter == null ? "" : " AND (" + filter + ")";
        int lastFilterCheck = checks.size();
        var ordering = new ArrayList<String>();
        for (var order : bound.order()) {
            String sort;
            if (order.projection() >= 0) {
                int index = order.projection();
                var selected = bound.columns().get(index);
                var operation = selected.selection().aggregate();
                boolean exact = selected.type().kind() == Kind.NUMBER && (operation == null
                        || operation == IqlSyntax.Aggregate.MIN || operation == IqlSyntax.Aggregate.MAX);
                sort = exact ? IqlNumbers.key(projected.get(index)) : Integer.toString(index + 1);
            } else {
                var expression = order.expression();
                sort = ordered(scalar(scope, resolve(scope, expression), anchor(expression)));
            }
            ordering.add(sort + (order.descending() ? " DESC NULLS LAST" : " ASC NULLS LAST"));
        }
        if (!aggregate && !query.distinct()) {
            ordering.add(association ? row.associationId() : row.position());
            ordering.addAll(expansionOrder);
        }
        var groupExpressions = new ArrayList<String>();
        for (var key : bound.groups()) {
            var field = resolve(scope, key);
            var value = scalar(scope, field, anchor(key));
            groupExpressions.add(value.sql());
            ordering.add(ordered(value) + " ASC NULLS LAST");
            String state = state(scope, field);
            if (!state.equals("NULL")) {
                groupExpressions.add(state);
                ordering.add(state + " ASC NULLS LAST");
            }
        }
        String having = bound.having() == null ? "" : " HAVING " + predicate(scope, bound.having());
        // A calculation on a grouped column may add a bound constant. It has
        // one value for the entire query and never divides a group.
        if (!groupExpressions.isEmpty()) groupExpressions.addAll(scope.numericConstants.values());
        // Only rows surviving WHERE contribute to the projection, groups and ordering.
        // Checks inside WHERE already have their own boolean guards.
        if (filter != null) {
            var guard = new Guard(scope, filter);
            for (int i = 0; i < checks.size(); i++) {
                if (i < firstFilterCheck || i >= lastFilterCheck) checks.get(i).guards().add(guard);
            }
        }
        var lineage = scope.lineage();
        String from = lineage.stream().map(layer -> layer.layer(true)).collect(Collectors.joining());
        String restriction = lineage.stream().map(layer -> layer.restriction).collect(Collectors.joining(" AND "));
        // Plain DISTINCT is bound as grouping by value and state. After aggregation, keep
        // the same identity for callers of Compiled.sql() that do not select hidden states.
        String distinct = "";
        if (query.distinct() && aggregate) {
            var keys = new ArrayList<>(projected);
            keys.addAll(states);
            distinct = "DISTINCT ON (" + String.join(", ", keys) + ") ";
        }
        String select = "SELECT " + distinct + String.join(", ", columns);
        String group = groupExpressions.isEmpty() ? "" : " GROUP BY " + String.join(", ", groupExpressions);
        String queryBody = " FROM " + from
                + " WHERE " + restriction + where + group + having
                + (ordering.isEmpty() ? "" : " ORDER BY " + String.join(", ", ordering))
                + " LIMIT " + limit;
        if (navigable) {
            previewMetadata.add(occurrence.position());
            previewMetadata.add(occurrence.path().sql());
        }
        String metadata = previewMetadata.isEmpty() ? "" : ", " + String.join(", ", previewMetadata);
        var args = new ArrayList<Object>();
        select = jdbc(select, args);
        queryBody = jdbc(queryBody, args);
        var compiled = new Iql.Compiled(select + queryBody, args, preflightChecks(),
                select + metadata + queryBody, geometryColumns, navigable);
        return new Program(compiled, select + cursor.sql() + queryBody, cursorColumns, rowSource, decimalOperands);
    }

    private Source cursorSource(CursorMetadata cursor, Scope scope, Binding binding) {
        if (!(binding instanceof Value field)) return null;
        if (field.role() == null) return cursor.source(field.position(), field.path());
        if (field.role().multiple()) return null;
        String end = endpoint(scope, field);
        return cursor.source(end + ".source_position", SqlText.dynamic(end + ".reference_path"));
    }

    private Binding resolve(Scope scope, IqlSyntax.Expression expression) {
        return switch (expression) {
            case IqlSyntax.Path path -> resolve(scope, path);
            case IqlSyntax.Function function -> function(scope, function);
            case IqlSyntax.Measurement measurement -> measurement(scope, measurement);
            case IqlSyntax.Arithmetic a -> new Computed(Kind.NUMBER, IqlNumbers.canonical(arithmetic(scope, a,
                    IqlSyntax.containsAggregate(a))));
            case IqlSyntax.AggregateCall call -> aggregate(scope, call);
            default -> throw new IllegalArgumentException("Expected a bound expression");
        };
    }

    private Binding function(Scope scope, IqlSyntax.Function function) {
        var operation = function.elementAggregate();
        if (operation != null) {
            return scope.elementAggregates.computeIfAbsent(IqlBinder.key(function, bound.paths()),
                    ignored -> elementAggregate(scope, function.path(), operation));
        }
        if (function.name().is("ENUM_ROOT")) {
            var input = scalar(scope, resolve(scope, function.path()), function.path().last());
            return new Computed(Kind.TEXT, "split_part(" + input.sql() + ", '.', 1)");
        }
        if (function.name().is("STATE")) {
            var field = resolve(scope, function.path());
            String status = state(scope, field);
            // Cursor.state gives an explicit transfer error precedence over a failed WKB projection.
            if (field instanceof Value v && (v.type() instanceof GeometryType || v.type() instanceof CoordinateType)) {
                status += ", CASE WHEN " + geometryTable(scope, v) + ".projection_error IS NOT NULL THEN 'PROJECTION_ERROR' END";
            }
            return new Computed(Kind.TEXT, "coalesce(" + status + ", 'VALUE')");
        }
        if (function.name().is("ELEMENT_COUNT")) {
            var path = function.path();
            var field = value(resolve(scope, path), path.last());
            if (function.filter() != null) {
                String count = scope.filteredCounts.computeIfAbsent(IqlBinder.key(function, bound.paths()), ignored -> {
                    var source = filteredSource(scope, field, function.filter());
                    String table = alias();
                    scope.joins.add(" LEFT JOIN LATERAL (SELECT count(*) AS n FROM " + source + ") " + table + " ON TRUE");
                    return table + ".n";
                });
                return countValue(scope, field, count);
            }
            if (field.role() != null) return new Computed(Kind.NUMBER, roleCount(scope, field));
            String counts = projectionTable(scope, field, scope.collectionCounts,
                    "(SELECT source_position, collection_path AS value_path, count(*) AS n"
                            + " FROM collection_element GROUP BY source_position, collection_path)");
            return countValue(scope, field, "coalesce(" + counts + ".n, 0)");
        }
        var row = identity(scope, function.path());
        if (function.name().is("CLASSNAME")) return new Computed(Kind.TEXT, row.typeName());
        String object = row.objectTable();
        if (function.name().is("BID")) {
            var objectTable = object;
            String basket = scope.identityBaskets.computeIfAbsent(objectTable, source -> {
                String table = alias();
                scope.joins.add(" LEFT JOIN basket " + table + " ON " + table + ".position = " + source + ".basket_position");
                return table;
            });
            return new Computed(Kind.TEXT, basket + ".bid");
        }
        String id = object + (function.name().is("TID") ? ".tid" : ".oid");
        if (row.associationPath() != null) {
            id = "(CASE WHEN " + row.associationPath() + " = '' AND " + object + ".type_name = " + row.typeName()
                    + " THEN " + id + " END)";
        }
        return new Computed(Kind.TEXT, id);
    }

    private Identity identity(Scope scope, IqlSyntax.Path path) {
        var binding = resolve(scope, path);
        if (binding instanceof Value field) {
            var roots = field.role() == null ? ((ReferenceType) field.type()).targetRoots()
                    : field.role().target().role().targetRoots();
            if (model.commonTarget(roots).isEmpty()) {
                // ANYCLASS and unrelated roots have identity even without common attributes.
                String link = field.role() == null ? reference(scope, field) : endpoint(scope, field);
                String table = scope.identityObjects.computeIfAbsent(link, ignored -> {
                    String target = alias();
                    String allowed = roots.isEmpty() ? "" : " AND " + target + ".type_name IN " + typeNames(model.allowedTargets(roots));
                    scope.pathJoin(" LEFT JOIN object " + target + " ON " + target + ".position = " + link + ".target_position" + allowed);
                    return target;
                });
                return new Identity(table + ".type_name", table, null);
            }
            binding = traverse(scope, field);
        }
        var row = (Row) binding;
        String table = row.objectTable();
        if (table == null) {
            table = scope.identityObjects.computeIfAbsent(row.position(), position -> {
                String object = alias();
                scope.pathJoin(" LEFT JOIN object " + object + " ON " + object + ".position = " + position);
                return object;
            });
        }
        return new Identity(row.typeName(), table, row.type().kind() == SymbolKind.ASSOCIATION ? row.valuePath().sql() : null);
    }

    private Computed countValue(Scope scope, Value field, String count) {
        if (field.role() != null) return new Computed(Kind.NUMBER, count);
        // Empty and missing collections count as zero. An explicit undefined or malformed value has no count.
        String state = projectionTable(scope, field, scope.projectedStates, "value_state");
        return new Computed(Kind.NUMBER, "CASE WHEN " + state + ".state IS NULL THEN " + count + " END");
    }

    private Binding resolve(Scope scope, IqlSyntax.Path path) {
        var pathBinding = bound.paths().get(path);
        Binding binding = scope.alias(pathBinding.root());
        int index = path.segments().size() - pathBinding.steps().size();
        for (var member : pathBinding.steps()) {
            Row row = binding instanceof Row object ? object : traverse(scope, (Value) binding);
            binding = member(row, path.segments().get(index++), member);
        }
        return binding;
    }

    private Value member(Row row, IqlSyntax.Token member, IqlModel.Member field) {
        if (field instanceof IqlModel.Role role) {
            return new Value(null, null, row.position(), null, member, role, row);
        }
        var attribute = (IqlModel.Attribute) field;
        var slot = attribute.slot();
        var qualified = effectiveSlot(row.type(), row.typeName(), slot,
                actual -> model.attribute(actual, member.text()).orElse(null));
        return new Value(attribute.type(), extract(row.fields(), "'$.\"' || " + qualified.sql() + " || '\"'"),
                row.position(), row.valuePath().child(qualified), member, null, row);
    }

    private SqlText effectiveSlot(ObjectDescriptor owner, String typeName, TransferSlot declared,
                                  Function<ObjectDescriptor, TransferSlot> lookup) {
        var base = SqlText.literal(declared.name().declared().toString());
        var alternatives = new ArrayList<String>();
        for (var actual : model.descendants(owner)) {
            var effective = lookup.apply(actual);
            if (effective != null && !effective.name().declared().equals(declared.name().declared())) {
                alternatives.add(" WHEN " + quote(name(actual)) + " THEN " + quote(effective.name().declared().toString()));
            }
        }
        return alternatives.isEmpty() ? base
                : SqlText.dynamic("(CASE " + typeName + String.join("", alternatives) + " ELSE " + base.sql() + " END)");
    }

    private Row traverse(Scope scope, Value value) {
        if (value.role() != null) {
            return roleTarget(scope, value);
        }
        return switch (value.type()) {
            case StructureValueType structure -> new Row(requiredTarget(structure, value), extract(value.raw(), "'$[2]'"),
                    structureName(value), value.position(), value.path(), null, "NULL", null, inspectable(value));
            case ReferenceType reference -> referenceTarget(scope, value, reference);
            case CollectionType ignored -> throw value.token().error("Use EXISTS or EXPAND to navigate a LIST or BAG");
            default -> throw value.token().error("This value has no nested members");
        };
    }

    private ObjectDescriptor requiredTarget(TypeDescriptor type, Value value) {
        return model.target(type).orElseThrow(() -> value.token().error("No common model type is known for this path"));
    }

    private String reference(Scope scope, Value value) {
        return scope.references.computeIfAbsent(new Occurrence(value.position(), value.path()), ignored -> {
            String reference = alias();
            scope.pathJoin(" LEFT JOIN reference " + reference + " ON " + projectionKey(reference, value));
            return reference;
        });
    }

    private Row referenceTarget(Scope scope, Value value, ReferenceType type) {
        var reference = reference(scope, value);
        return scope.navigations.computeIfAbsent(reference, ignored -> joinTarget(scope, requiredTarget(type, value),
                model.allowedTargets(type.targetRoots()), reference + ".target_position"));
    }

    private Row roleTarget(Scope scope, Value value) {
        String end = endpoint(scope, value);
        var roots = value.role().target().role().targetRoots();
        return scope.navigations.computeIfAbsent(end, ignored -> joinTarget(scope,
                model.commonTarget(roots).orElseThrow(), model.allowedTargets(roots), end + ".target_position"));
    }

    // Resolve a single link end once, keeping the supplied key independent of navigability.
    private String endpoint(Scope scope, Value value) {
        String key = value.owner().position() + ":" + value.owner().associationId() + ":" + value.token().text();
        return scope.endpoints.computeIfAbsent(key, ignored -> {
            String end = alias();
            scope.pathJoin(" LEFT JOIN LATERAL (SELECT count(*) AS n, bool_or(e.invalid) AS invalid,"
                    + " CASE WHEN count(*) = 1 THEN min(e.target_position) END AS target_position,"
                    + " CASE WHEN count(*) = 1 THEN min(COALESCE(e.supplied_key,t.tid,t.oid,t.position::VARCHAR)) END AS identity_key,"
                    + " min(t.type_name) AS actual_type, min(a.source_position) AS source_position,"
                    + " CASE WHEN count(*) = 1 THEN min(e.reference_path) END AS reference_path"
                    + " FROM (" + roles(value) + ") e JOIN association a ON a.id = e.association_id"
                    + " LEFT JOIN object t ON e.target_position = t.position) " + end + " ON TRUE");
            return end;
        });
    }

    private Row joinTarget(Scope scope, ObjectDescriptor type, List<ObjectDescriptor> allowed, String position) {
        String joined = alias();
        scope.pathJoin(" LEFT JOIN object " + joined + " ON " + joined + ".position = " + position
                + " AND " + joined + ".type_name IN " + typeNames(allowed));
        return targetRow(scope, type, joined);
    }

    private Row targetRow(Scope scope, ObjectDescriptor type, String joined) {
        Row object = objectRow(type, joined);
        if (type.kind() != SymbolKind.ASSOCIATION) return object;
        String association = alias();
        scope.pathJoin(" LEFT JOIN association " + association + " ON " + association + ".source_position = " + object.position()
                + " AND " + association + ".value_path = '' AND " + association + ".type_name = " + object.typeName());
        return new Row(type, object.fields(), object.typeName(), object.position(), SqlText.literal(""), association + ".id",
                object.identity(), joined, false);
    }

    private String roles(Value value) {
        var role = value.role();
        Row owner = value.owner();
        String end = alias();
        String endpoint = "SELECT " + end + ".target_position, " + end + ".order_position, " + end
                + ".supplied_key, " + end + ".invalid, " + end + ".association_id, "
                + end + ".reference_path";
        if (role.source() == null) {
            return endpoint + " FROM association_role " + end
                    + " WHERE " + end + ".association_id = " + owner.associationId() + " AND " + end + ".slot = "
                    + roleSlot(role.association(), owner.typeName(), role.target());
        }
        String record = alias();
        String source = alias();
        return endpoint + " FROM association " + record
                + " JOIN association_role " + source + " ON " + source + ".association_id = " + record + ".id"
                + " JOIN association_role " + end + " ON " + end + ".association_id = " + record + ".id"
                + " WHERE " + source + ".target_position = " + owner.position()
                + " AND " + record + ".type_name IN " + typeNames(model.descendants(role.association()))
                + " AND " + source + ".slot = " + roleSlot(role.association(), record + ".type_name", role.source())
                + " AND " + end + ".slot = " + roleSlot(role.association(), record + ".type_name", role.target());
    }

    private String roleSlot(ObjectDescriptor type, String actual, RoleSlot slot) {
        return effectiveSlot(type, actual, slot, association -> model.roleSlots(association).stream()
                .filter(member -> shortName(member).equals(shortName(slot))).findFirst().orElse(null)).sql();
    }

    private String roleCount(Scope scope, Value value) {
        var key = new RoleKey(value.owner().position(), value.role());
        return scope.roleCounts.computeIfAbsent(key, ignored -> {
            var rows = roleRows(value);
            String count = alias();
            scope.joins.add(" LEFT JOIN LATERAL (SELECT count(*) AS n FROM " + rows.from()
                    + " WHERE " + rows.restriction() + ") " + count + " ON TRUE");
            return count + ".n";
        });
    }

    private String project(Scope scope, Binding binding) {
        if (binding instanceof Row row) return row.identity();
        if (binding instanceof Position position) return position.sql();
        if (binding instanceof Computed computed) return computed.sql();
        var value = (Value) binding;
        if (value.role() != null) {
            if (value.role().multiple()) return roleCount(scope, value);
            return endpoint(scope, value) + ".identity_key";
        }
        return switch (value.type()) {
            case ReferenceType ignored -> reference(scope, value) + ".target_key";
            case GeometryType ignored -> geometrySummary(scope, value);
            case CoordinateType ignored -> geometrySummary(scope, value);
            case StructureValueType ignored -> structureName(value);
            case CollectionType ignored -> "CASE WHEN " + tag(value.raw()) + " = 'repeated' THEN "
                    + text(value.raw(), "$[1]") + " || ' (' || json_array_length(" + value.raw() + ", '$[2]') || ')' END";
            default -> projection(scope, value);
        };
    }

    private Computed aggregate(Scope scope, IqlSyntax.AggregateCall call) {
        if (call.argument() == null) return new Computed(Kind.NUMBER, "count(*)");
        var token = anchor(call.argument());
        var scalar = scalar(scope, resolve(scope, call.argument()), token);
        if (call.operation() == IqlSyntax.Aggregate.COUNT) {
            var input = scalar.sql();
            return new Computed(Kind.NUMBER, "count(" + (call.distinct() ? "DISTINCT " : "") + input + ")");
        }
        return aggregate(call.operation(), scalar, token);
    }

    // Aggregate in a separate scope so that repeated links contribute once per
    // occurrence without multiplying the outer rows or sibling aggregates.
    private Computed elementAggregate(Scope parent, IqlSyntax.Path path, IqlSyntax.Aggregate op) {
        var resolved = bound.paths().get(path);
        Scope scope = parent;
        Binding binding = scope.alias(resolved.root());
        int start = path.segments().size() - resolved.steps().size();
        for (int i = 0; i < resolved.steps().size(); i++) {
            var token = path.segments().get(start + i);
            var row = binding instanceof Row object ? object : traverse(scope, (Value) binding);
            Value field = member(row, token, resolved.steps().get(i));
            binding = field;
            if (i == resolved.expansionIndex()) {
                scope = field.role() == null ? collectionScope(parent, field, token) : roleScope(parent, field, token);
                binding = scope.alias(token.text());
            }
        }
        var result = aggregate(op, scalar(scope, binding, path.last()), path.last());
        String table = alias();
        parent.joins.add(" LEFT JOIN LATERAL (SELECT " + result.sql() + " AS result FROM "
                + scope.sourceSql() + " WHERE " + scope.restriction + ") " + table + " ON TRUE");
        String value = table + ".result";
        if (op == IqlSyntax.Aggregate.SUM || op == IqlSyntax.Aggregate.AVG) value = IqlNumbers.canonical(value);
        return new Computed(result.kind(), value);
    }

    private Computed aggregate(IqlSyntax.Aggregate operation, Scalar scalar, IqlSyntax.Token token) {
        var input = scalar.sql();
        if (operation == IqlSyntax.Aggregate.MIN || operation == IqlSyntax.Aggregate.MAX) {
            String name = operation.name().toLowerCase(Locale.ROOT);
            if (scalar.kind() == Kind.DATE) return new Computed(Kind.DATE, name + "(" + input + ")");
            return new Computed(Kind.NUMBER, "arg_" + name + "(" + input + ", " + ordered(scalar) + ")");
        }
        String decimal = decimal(input, token);
        String sum = "sum(" + decimal + ")";
        return new Computed(Kind.NUMBER, operation == IqlSyntax.Aggregate.SUM ? sum
                : "iql_mean(" + sum + ", count(" + input + "))");
    }

    private String arithmetic(Scope scope, IqlSyntax.Expression expression, boolean aggregate) {
        if (expression instanceof IqlSyntax.Arithmetic a) {
            var left = arithmetic(scope, a.left(), aggregate);
            if (a.operator().is("ABS")) return "abs(" + left + ")";
            if (a.operator().is("ROUND")) {
                return "CAST(round(" + left + ", " + a.scale() + ") AS DECIMAL(38,18))";
            }
            return "(" + left + " " + a.operator().text() + " " + arithmetic(scope, a.right(), aggregate) + ")";
        }
        var token = anchor(expression);
        String input;
        if (expression instanceof IqlSyntax.Literal literal) {
            var value = bound.literals().get(literal).value();
            // Repeated group expressions must refer to the very same parameter.
            if (!aggregate && !bound.groups().isEmpty()) {
                input = scope.numericConstants.computeIfAbsent(value, number -> {
                    String table = alias();
                    scope.joins.add(" CROSS JOIN (SELECT " + parameter(number) + "::VARCHAR AS n) " + table);
                    return table + ".n";
                });
            } else input = parameter(value);
        } else {
            input = scalar(scope, resolve(scope, expression), token).sql();
        }
        return decimal(input, scope.decimalInputs.computeIfAbsent(input, ignored -> token));
    }

    // Reject unrepresentable operands before DuckDB can round them.
    private String decimal(String input, IqlSyntax.Token token) {
        decimalOperands.add(token);
        return "CASE WHEN length(split_part((" + input + ")::VARCHAR, '.', 2)) > 18 OR ("
                + input + " IS NOT NULL AND TRY_CAST(" + input + " AS DECIMAL(38,18)) IS NULL) THEN "
                + "error('IQL decimal precision exceeded at " + token.start() + "') ELSE CAST(" + input + " AS DECIMAL(38,18)) END";
    }

    private String projection(Scope scope, Value value) {
        if (kind(value.type()) == null) return kindSummary(value.raw(), "Value");
        return scalar(scope, value).sql();
    }

    private String geometrySummary(Scope scope, Value field) {
        return "CASE WHEN coalesce((" + state(scope, field) + "), 'VALUE') IN ('VALUE', 'INVALID') THEN 'Geometry' END";
    }

    private static String structureName(Value value) {
        return "CASE WHEN " + tag(value.raw()) + " = 'structure' THEN " + text(value.raw(), "$[1]") + " END";
    }

    private String geometryTable(Scope scope, Value field) {
        return projectionTable(scope, field, scope.projectedGeometries, "geometry");
    }

    private String predicate(Scope scope, IqlSyntax.Expression expression) {
        return predicate(scope, expression, false);
    }

    private String predicate(Scope scope, IqlSyntax.Expression expression, boolean distinguishUnknown) {
        return switch (expression) {
            case IqlSyntax.Junction junction -> junction(scope, junction, distinguishUnknown);
            case IqlSyntax.Not not -> "(NOT " + predicate(scope, not.operand(), true) + ")";
            case IqlSyntax.Duplicate duplicate -> duplicate(scope, duplicate);
            case IqlSyntax.ClassTest test -> identity(scope, test.object()).typeName()
                    + (test.negated() ? " NOT IN " : " IN ") + typeNames(bound.classes().get(test));
            case IqlSyntax.Test test -> test(scope, test);
            case IqlSyntax.Comparison comparison -> compare(scope, comparison);
            case IqlSyntax.In in -> in(scope, in);
            case IqlSyntax.Branch branch -> membership(scope, branch.value(), branch.negated(),
                    bound.branches().get(branch.node()).stream().map(this::parameter).toList());
            case IqlSyntax.Between between -> between(scope, between);
            case IqlSyntax.TextSearch search -> textSearch(scope, search);
            case IqlSyntax.Exists exists -> exists(scope, exists);
            case IqlSyntax.Intersects intersects -> intersects(scope, intersects, distinguishUnknown);
            case IqlSyntax.SpatialRelation relation -> spatialRelation(scope, relation);
            case IqlSyntax.Arithmetic ignored -> throw new IllegalStateException("Unbound arithmetic expression");
            case IqlSyntax.Measurement ignored -> throw new IllegalStateException("Unbound measurement");
            case IqlSyntax.WithinDistance distance -> withinDistance(scope, distance, distinguishUnknown);
            case IqlSyntax.Function ignored -> throw new IllegalStateException("Unbound predicate");
            case IqlSyntax.AggregateCall ignored -> throw new IllegalStateException("Unbound aggregate");
            case IqlSyntax.Path path -> scalar(scope, value(resolve(scope, path), path.last())).sql();
            case IqlSyntax.Literal literal -> parameter(literal.value());
        };
    }

    // Compute multiplicity on the FROM source before any expansion, other filters
    // or limits. Join once by occurrence, keeping both sides of every duplicate.
    private String duplicate(Scope scope, IqlSyntax.Duplicate duplicate) {
        var keys = duplicate.fields().stream().map(bound.paths()::get).toList();
        return scope.duplicates.computeIfAbsent(keys, ignored -> {
            boolean association = bound.source().kind() == SymbolKind.ASSOCIATION;
            String table = alias();
            Row row = association ? associationRow(bound.source(), table) : objectRow(bound.source(), table);
            String from = (association ? "association " : "object ") + table;
            var types = bound.query().only() ? List.of(bound.source()) : model.descendants(bound.source());
            String root = bound.alias().text();
            var scan = new Scope(null, from, row.typeName() + " IN " + typeNames(types), root, row);
            var fields = duplicate.fields().stream()
                    .map(path -> scalar(scan, resolve(scan, path), path.last()).sql()).toList();
            var complete = fields.stream().map(field -> field + " IS NOT NULL").collect(Collectors.joining(" AND "));
            String id = association ? row.associationId() : row.position();
            var owner = (Row) scope.alias(root);
            String result = alias();
            scope.joins.add(" LEFT JOIN (SELECT " + id + " AS occurrence, CASE WHEN " + complete
                    + " THEN count(*) OVER (PARTITION BY " + String.join(", ", fields) + ") > 1 END AS repeated"
                    + " FROM " + scan.sourceSql() + " WHERE " + scan.restriction + ") " + result
                    + " ON " + result + ".occurrence = " + (association ? owner.associationId() : owner.position()));
            return result + ".repeated";
        });
    }

    private String junction(Scope scope, IqlSyntax.Junction junction, boolean distinguishUnknown) {
        var terms = new ArrayList<IqlSyntax.Expression>();
        flatten(junction, junction.operator(), terms);
        var rendered = new ArrayList<String>();
        var guards = new ArrayList<Guard>();
        int first = checks.size();
        for (var term : terms) {
            int before = checks.size();
            String sql = predicate(scope, term, distinguishUnknown);
            rendered.add(sql);
            if (before == checks.size()) {
                String condition = junction.operator().equals("OR") ? " IS NOT TRUE"
                        : distinguishUnknown ? " IS NOT FALSE" : " IS TRUE";
                guards.add(new Guard(scope, "(" + sql + ")" + condition));
            }
        }
        for (int i = first; i < checks.size(); i++) checks.get(i).guards().addAll(guards);
        return "(" + String.join(" " + junction.operator() + " ", rendered) + ")";
    }

    private static void flatten(IqlSyntax.Expression expression, String operator, List<IqlSyntax.Expression> terms) {
        if (expression instanceof IqlSyntax.Junction j && j.operator().equals(operator)) {
            flatten(j.left(), operator, terms);
            flatten(j.right(), operator, terms);
        } else {
            terms.add(expression);
        }
    }

    private String state(Scope scope, Binding binding) {
        if (binding instanceof Position pos) return pos.state();
        if (!(binding instanceof Value value)) return "NULL";
        String owner = value.owner() == null ? " WHEN " + value.position() + " IS NULL THEN 'UNKNOWN'" : " WHEN " + ownerKey(value.owner()) + " IS NULL THEN 'UNKNOWN'";
        if (value.role() != null) {
            if (value.role().multiple()) {
                return "CASE" + owner + " WHEN NOT EXISTS (" + roles(value) + ") THEN 'MISSING' END";
            }
            var allowed = typeNames(model.allowedTargets(value.role().target().role().targetRoots()));
            String end = endpoint(scope, value);
            return "CASE" + owner + " WHEN " + end + ".n = 0 THEN 'MISSING'"
                    + " WHEN " + end + ".n > 1 OR " + end + ".invalid THEN 'INVALID'"
                    + " WHEN " + end + ".target_position IS NULL THEN 'UNRESOLVED'"
                    + " WHEN " + end + ".actual_type NOT IN " + allowed + " THEN 'INCOMPATIBLE' END";
        }
        String table;
        String checks = "";
        if (value.type() instanceof ReferenceType type) {
            table = reference(scope, value);
            checks = " WHEN " + table + ".target_position IS NULL THEN 'UNRESOLVED'";
            if (!type.targetRoots().isEmpty()) {
                var allowed = typeNames(model.allowedTargets(type.targetRoots()));
                checks += " WHEN NOT EXISTS (SELECT 1 FROM object target WHERE target.position = "
                        + table + ".target_position AND target.type_name IN " + allowed + ") THEN 'INCOMPATIBLE'";
            }
        } else if (value.type() instanceof GeometryType || value.type() instanceof CoordinateType) {
            table = geometryTable(scope, value);
        } else if (kind(value.type()) != null) {
            table = scalarTable(scope, value);
            if (kind(value.type()) == Kind.DATE) {
                checks = " WHEN " + table + ".text_value IS NOT NULL AND " + table + ".date_value IS NULL THEN 'INVALID'";
            }
        } else {
            // Containers and opaque values have no typed projection.
            String raw = value.raw();
            return "CASE" + owner + " WHEN " + raw + " IS NULL THEN 'MISSING' WHEN " + tag(raw)
                    + " = 'undefined' THEN 'UNDEFINED' WHEN " + tag(raw)
                    + " IN ('invalid','invalidReference','invalidGeometry') THEN 'INVALID' END";
        }
        String exception = projectionTable(scope, value, scope.projectedStates, "value_state") + ".state";
        return "CASE" + owner + " WHEN " + exception + " IS NOT NULL THEN " + exception
                + " WHEN " + table + ".source_position IS NULL THEN 'MISSING'" + checks + " END";
    }

    private static String ownerKey(Row row) {
        if (row.objectTable() != null) return row.position();
        return row.associationId() != null ? row.associationId() : row.typeName();
    }

    private String test(Scope scope, IqlSyntax.Test test) {
        var binding = resolve(scope, test.path());
        String state = state(scope, binding);
        String result = "COALESCE((" + state + ") = " + quote(test.state().name()) + ", FALSE)";
        if (test.negated()) result = "NOT (" + result + ")";
        if (binding instanceof Value field) {
            String owner = field.owner() == null ? field.position() : ownerKey(field.owner());
            return "(CASE WHEN " + owner + " IS NOT NULL THEN " + result + " END)";
        }
        if (binding instanceof Position position && !"NULL".equals(position.state())) {
            return "(CASE WHEN (" + state + ") IS DISTINCT FROM 'UNKNOWN' THEN " + result + " END)";
        }
        return "(" + result + ")";
    }

    private String compare(Scope scope, IqlSyntax.Comparison comparison) {
        return "(" + operand(scope, comparison.left()) + " " + comparison.operator().text() + " "
                + operand(scope, comparison.right()) + ")";
    }

    private String operand(Scope scope, IqlSyntax.Expression expression) {
        if (expression instanceof IqlSyntax.Literal literal) return literal(literal);
        var scalar = scalar(scope, resolve(scope, expression), anchor(expression));
        if (expression instanceof IqlSyntax.AggregateCall call &&
                (call.operation() == IqlSyntax.Aggregate.SUM || call.operation() == IqlSyntax.Aggregate.AVG)) {
            // The fixed-scale result must use the same canonical key as a decimal literal.
            return IqlNumbers.key(IqlNumbers.canonical(scalar.sql()));
        }
        return ordered(scalar);
    }

    private String in(Scope scope, IqlSyntax.In in) {
        return membership(scope, in.value(), in.negated(), in.options().stream().map(this::literal).toList());
    }

    private String membership(Scope scope, IqlSyntax.Expression value, boolean negated, List<String> options) {
        return "(" + operand(scope, value) + (negated ? " NOT IN (" : " IN (") + String.join(", ", options) + "))";
    }

    private String between(Scope scope, IqlSyntax.Between between) {
        return "(" + operand(scope, between.value()) + (between.negated() ? " NOT BETWEEN " : " BETWEEN ")
                + literal(between.lower()) + " AND " + literal(between.upper()) + ")";
    }

    private static String ordered(Scalar scalar) {
        return scalar.kind() == Kind.NUMBER ? IqlNumbers.key(scalar.sql()) : scalar.sql();
    }

    private String textSearch(Scope scope, IqlSyntax.TextSearch search) {
        var field = value(resolve(scope, search.path()), search.path().last());
        String fn = search.prefix() ? "starts_with" : "contains";
        return fn + "(" + scalar(scope, field).sql() + ", " + parameter(search.text().value()) + ")";
    }

    private String literal(IqlSyntax.Literal literal) {
        var value = bound.literals().get(literal);
        String sql = parameter(value.value());
        return switch (value.kind()) {
            case NUMBER -> IqlNumbers.key(sql);
            case DATE -> "CAST(" + sql + " AS DATE)";
            default -> sql;
        };
    }

    private static Kind kind(TypeDescriptor type) {
        return switch (IqlBinder.kindOf(type)) {
            case VALUE, GEOMETRY, OBJECT -> null;
            default -> IqlBinder.kindOf(type);
        };
    }

    private Scalar scalar(Scope scope, Binding binding, IqlSyntax.Token token) {
        if (binding instanceof Position position) return new Scalar(Kind.NUMBER, position.sql());
        if (binding instanceof Computed computed) return new Scalar(computed.kind(), computed.sql());
        return scalar(scope, value(binding, token));
    }

    private String scalarTable(Scope scope, Value value) {
        return projectionTable(scope, value, scope.projectedScalars, "scalar");
    }

    private String projectionTable(Scope scope, Value value, Map<Occurrence, String> tables, String name) {
        var occurrence = new Occurrence(value.position(), value.path());
        return tables.computeIfAbsent(occurrence, ignored -> {
            String table = alias();
            scope.joins.add(" LEFT JOIN " + name + " " + table + " ON " + projectionKey(table, value));
            return table;
        });
    }

    private Scalar scalar(Scope scope, Value value) {
        Kind kind = kind(value.type());
        if (kind == null) throw value.token().error("Expected a scalar attribute");
        String table = scalarTable(scope, value);
        String sql = switch (kind) {
            case NUMBER -> table + ".number_plain";
            case BOOLEAN -> table + ".boolean_value";
            case DATE -> table + ".date_value";
            case ENUMERATION, TEXT -> table + ".text_value";
            default -> throw value.token().error("Expected a scalar attribute");
        };
        return new Scalar(kind, sql);
    }

    private String exists(Scope parent, IqlSyntax.Exists exists) {
        var value = value(resolve(parent, exists.path()), exists.path().last());
        return "EXISTS (SELECT 1 FROM " + filteredSource(parent, value, exists.filter()) + ")";
    }

    private String filteredSource(Scope parent, Value value, IqlSyntax.ElementFilter filter) {
        var name = filter == null ? value.token() : filter.alias();
        Scope scope = value.role() == null ? collectionScope(parent, value, name) : roleScope(parent, value, name);
        String condition = filter == null ? "" : " AND (" + predicate(scope, filter.condition()) + ")";
        return scope.sourceSql() + " WHERE " + scope.restriction + condition;
    }

    private ExpandedScope expand(Scope parent, IqlSyntax.Expansion expansion) {
        var field = value(resolve(parent, expansion.path()), expansion.path().last());
        var name = expansion.alias();
        var positionName = expansion.position();
        if (field.role() != null && field.role().multiple()) {
            var rows = roleRows(field);
            if (expansion.optional()) {
                // Resolve and type-check inside the lateral relation. An unmatched link
                // must not remove the owner or produce extra placeholder rows.
                String table = alias();
                String end = rows.endpoint();
                String from = "LATERAL (SELECT " + rows.target().objectTable() + ".*, "
                        + end + ".order_position, " + end + ".invalid, " + end + ".association_id FROM "
                        + rows.from() + " WHERE " + rows.restriction() + ") " + table + " ON TRUE";
                rows = new RoleRows(from, "TRUE", objectRow(rows.target().type(), table), table);
            }
            var target = rows.target();
            var scope = new Scope(parent, rows.from(), rows.restriction(), name.text(), target);
            scope.optional = expansion.optional();
            var occurrence = target.inspectable() ? new Occurrence(target.position(), target.valuePath()) : null;
            String position = rows.endpoint() + ".order_position";
            if (positionName != null) {
                scope.bindings.put(positionName.text(), new Position(position, "CASE WHEN " + target.position()
                        + " IS NULL THEN 'UNKNOWN' WHEN " + rows.endpoint() + ".invalid THEN 'INVALID' WHEN " + position + " IS NULL THEN 'MISSING' END"));
            }
            String order = (field.role().target().role().ordered() ? IqlNumbers.key(position) + " NULLS LAST, " : "")
                    + target.position() + ", " + rows.endpoint() + ".association_id";
            return new ExpandedScope(scope, order, occurrence);
        }
        var rows = collectionRows(field, (CollectionType) field.type(), name);
        var scope = expansion.optional()
                ? new Scope(parent, rows.from() + " ON " + rows.restriction(), "TRUE", name.text(), rows.element())
                : new Scope(parent, rows.from(), rows.restriction(), name.text(), rows.element());
        scope.optional = expansion.optional();
        if (positionName != null) {
            var index = rows.position();
            if (expansion.optional()) index = new Position(index.sql(),
                    "CASE WHEN " + index.sql() + " IS NULL THEN 'UNKNOWN' END");
            scope.bindings.put(positionName.text(), index);
        }
        var path = switch (rows.element()) {
            case Row row -> row.valuePath();
            case Value element -> element.path();
            default -> throw new IllegalStateException("Expected a collection element");
        };
        String position = rows.element() instanceof Row row ? row.position() : ((Value) rows.element()).position();
        var occurrence = inspectable(field) ? new Occurrence(position, path) : null;
        return new ExpandedScope(scope, rows.position().sql(), occurrence);
    }

    private static boolean inspectable(Value value) {
        return value.owner() != null && value.owner().inspectable();
    }

    private Scope collectionScope(Scope parent, Value value, IqlSyntax.Token name) {
        var rows = collectionRows(value, (CollectionType) value.type(), name);
        return new Scope(parent, rows.from(), rows.restriction(), name.text(), rows.element());
    }

    private CollectionRows collectionRows(Value value, CollectionType type, IqlSyntax.Token name) {
        String item = alias();
        String from = "collection_element " + item;
        String restriction = item + ".source_position = " + value.position()
                + " AND " + item + ".collection_path = " + value.path().sql();
        String index = item + ".element_index";
        var position = new Position("(" + index + " + 1)");
        String raw = extract(value.raw(), "'$[2][' || " + index + " || ']'");
        var element = new Value(model.type(type.elementType()), raw, item + ".source_position",
                SqlText.dynamic(item + ".collection_path || '/' || " + index), name, null, null);
        if (element.type() instanceof StructureValueType structure) {
            String typeName = item + ".type_name";
            var row = new Row(requiredTarget(structure, element), extract(element.raw(), "'$[2]'"),
                    typeName, element.position(), element.path(), null, typeName, null, inspectable(value));
            return new CollectionRows(from, restriction, row, position);
        }
        return new CollectionRows(from, restriction, element, position);
    }

    private Scope roleScope(Scope parent, Value value, IqlSyntax.Token name) {
        var rows = roleRows(value);
        return new Scope(parent, rows.from(), rows.restriction(), name.text(), rows.target());
    }

    private RoleRows roleRows(Value value) {
        var roots = value.role().target().role().targetRoots();
        var type = model.commonTarget(roots).orElseThrow(() -> value.token().error("No common target class for this role"));
        String role = alias();
        String target = alias();
        String from = "LATERAL (" + roles(value) + ") " + role + " JOIN object " + target
                + " ON " + target + ".position = " + role + ".target_position";
        var row = objectRow(type, target);
        return new RoleRows(from, target + ".type_name IN " + typeNames(model.allowedTargets(roots)), row, role);
    }

    private Computed measurement(Scope scope, IqlSyntax.Measurement measurement) {
        var path = measurement.path();
        var field = value(resolve(scope, path), path.last());
        String function = measurement.name().text().toUpperCase(Locale.ROOT);
        checks.add(new SpatialCheck(scope, field, path, null, function, new ArrayList<>()));
        return scope.measurements.computeIfAbsent(IqlBinder.key(measurement, bound.paths()), ignored -> {
            decimalOperands.add(measurement.name());
            String geom = geometryTable(scope, field) + ".geom";
            String arguments = geom;
            if (measurement.point() != null) {
                // One constant point also gives GROUP BY and ORDER BY a stable expression.
                String point = alias();
                scope.joins.add(" CROSS JOIN (SELECT ST_Point(" + parameter(measurement.point().x()) + ", "
                        + parameter(measurement.point().y()) + ") AS origin) " + point);
                arguments += ", " + point + ".origin";
            }
            String result = "ST_" + function + "(" + arguments + ")";
            if (measurement.point() != null) result = "CASE WHEN NOT ST_IsEmpty(" + geom + ") THEN " + result + " END";
            return new Computed(Kind.NUMBER, IqlNumbers.measurement(result));
        });
    }

    private String spatialRelation(Scope scope, IqlSyntax.SpatialRelation relation) {
        var left = value(resolve(scope, relation.path()), relation.path().last());
        var right = value(resolve(scope, relation.other()), relation.other().last());
        checks.add(new SpatialCheck(scope, left, relation.path(), right, null, new ArrayList<>()));
        return "ST_" + relation.operation() + "(" + geometryTable(scope, left) + ".geom, "
                + geometryTable(scope, right) + ".geom)";
    }

    private String intersects(Scope scope, IqlSyntax.Intersects predicate, boolean distinguishUnknown) {
        var value = value(resolve(scope, predicate.path()), predicate.path().last());
        var box = predicate.box().stream().map(this::parameter).toList();
        String condition = "ST_" + predicate.operation() + "(geom, ST_MakeEnvelope(" + String.join(", ", box) + "))";
        return spatialMatch(scope, value, predicate.path(), condition, null, distinguishUnknown);
    }

    private String withinDistance(Scope scope, IqlSyntax.WithinDistance predicate, boolean distinguishUnknown) {
        var value = value(resolve(scope, predicate.path()), predicate.path().last());
        String point = "ST_Point(" + parameter(predicate.x()) + ", " + parameter(predicate.y()) + ")";
        String condition = "ST_DWithin(geom, " + point + ", " + parameter(predicate.radius()) + ")";
        return spatialMatch(scope, value, predicate.path(), condition, LV95, distinguishUnknown);
    }

    private String spatialMatch(Scope scope, Value value, IqlSyntax.Path path, String condition,
                                String requiredCrs, boolean distinguishUnknown) {
        checks.add(new SpatialCheck(scope, value, path, null, requiredCrs == null ? null : "WITHIN_DISTANCE", new ArrayList<>()));
        String match = alias();
        String crsFilter = requiredCrs == null ? "" : "crs = " + quote(requiredCrs) + " AND ";
        // Keep the indexed column and its constant search arguments visible to DuckDB's optimizer.
        String matches = "EXISTS (SELECT 1 FROM (SELECT source_position, value_path FROM geometry"
                + " WHERE " + crsFilter + condition + ") " + match
                + " WHERE " + projectionKey(match, value) + ")";
        if (!distinguishUnknown) return matches;
        String present = alias();
        return "(CASE WHEN EXISTS (SELECT 1 FROM geometry " + present + " WHERE " + projectionKey(present, value)
                + ") THEN " + matches + " END)";
    }

    private List<Iql.Check> preflightChecks() {
        // Repeated expressions in SELECT, GROUP BY and ORDER BY can cover the same
        // occurrences. Preserve the first source range for each distinct check.
        record Request(String sql, List<Object> parameters) {}
        var unique = new LinkedHashMap<Request, Iql.Check>();
        for (var check : checks) {
            var statement = spatialCheck(check);
            unique.putIfAbsent(new Request(statement.sql(), statement.parameters()), statement);
        }
        return List.copyOf(unique.values());
    }

    private Iql.Check spatialCheck(SpatialCheck check) {
        Value value = check.value();
        var lineage = check.scope().lineage();
        var guardedScopes = check.guards().stream().map(Guard::scope).collect(Collectors.toSet());
        String scope = lineage.stream().map(layer -> layer.layer(guardedScopes.contains(layer)))
                .collect(Collectors.joining());
        String where = lineage.stream().map(layer -> layer.restriction).collect(Collectors.joining(" AND "));
        var checkParameters = new ArrayList<Object>();
        var guards = new StringBuilder();
        for (var guard : check.guards()) {
            guards.append(" AND (").append(guard.sql()).append(')');
        }
        boolean pair = check.other() != null;
        String failure = "g.projection_error IS NOT NULL" + (pair ? " OR h.projection_error IS NOT NULL" : "");
        String unknown = "g.crs IS NULL" + (pair ? " OR h.crs IS NULL" : "");
        String requirement = "";
        if (pair) {
            scope += " JOIN geometry h ON " + projectionKey("h", check.other());
            requirement = " WHEN count(*) FILTER (WHERE g.crs <> h.crs) > 0"
                    + " THEN 'Spatial comparison requires matching coordinate reference systems'";
        } else if (check.metricFunction() != null) {
            requirement = " WHEN count(*) FILTER (WHERE g.crs <> " + quote(LV95) + ") > 0"
                    + " THEN " + quote(check.metricFunction() + " requires LV95 (" + LV95 + ") on this path");
        }
        String sql = "SELECT CASE WHEN count(*) FILTER (WHERE " + failure + ") > 0"
                + " THEN 'A geometry on this path has no native projection'"
                + " WHEN count(*) FILTER (WHERE " + unknown + ") > 0 THEN 'The coordinate reference system is unknown on this path'"
                + " WHEN count(DISTINCT g.crs) > 1 THEN 'This path has more than one coordinate reference system'"
                + requirement + " END"
                + " FROM " + scope + " JOIN geometry g ON " + projectionKey("g", value) + " WHERE " + where + guards;
        return new Iql.Check(jdbc(sql, checkParameters), checkParameters, check.path().first().start(), check.path().last().end());
    }

    private static Row objectRow(ObjectDescriptor type, String alias) {
        return new Row(type, alias + ".fields", alias + ".type_name", alias + ".position", SqlText.literal(""), null,
                "COALESCE(" + alias + ".tid, " + alias + ".oid, CAST(" + alias + ".position AS VARCHAR))",
                alias, type.kind() == SymbolKind.CLASS);
    }

    private static Row associationRow(ObjectDescriptor type, String alias) {
        return new Row(type, alias + ".fields", alias + ".type_name", alias + ".source_position",
                SqlText.dynamic(alias + ".value_path"), alias + ".id", "CAST(" + alias + ".id AS VARCHAR)", null, false);
    }

    private static Value value(Binding binding, IqlSyntax.Token token) {
        if (!(binding instanceof Value value)) throw token.error("Expected an attribute or role path");
        return value;
    }

    private static String name(ObjectDescriptor type) { return type.name().declared().toString(); }
    private static String typeNames(List<ObjectDescriptor> types) {
        if (types.isEmpty()) return "(NULL)";
        return types.stream().map(type -> quote(name(type))).collect(Collectors.joining(", ", "(", ")"));
    }

    private static String kindSummary(String raw, String summary) {
        return "CASE WHEN " + tag(raw) + " <> 'undefined' THEN " + quote(summary) + " END";
    }

    private static String tag(String raw) { return text(raw, "$[0]"); }

    private static String projectionKey(String table, Value value) {
        return table + ".source_position = " + value.position() + " AND " + table + ".value_path = " + value.path().sql();
    }
    private static String text(String raw, String path) { return "json_extract_string(" + raw + ", " + quote(path) + ")"; }
    private static String extract(String raw, String path) { return "json_extract(" + raw + ", " + path + ")"; }
    private static String quote(String value) { return "'" + value.replace("'", "''") + "'"; }
    private static String identifier(String value) { return "\"" + value.replace("\"", "\"\"") + "\""; }

    // A filter written in SELECT or WHERE can become a lateral join in FROM. Resolve
    // parameter positions in final SQL order, separately for each spatial preflight.
    private static final java.util.regex.Pattern PLACEHOLDER = java.util.regex.Pattern.compile("\\x00(\\d+)\\x00");

    private String parameter(Object value) {
        parameters.add(value);
        return "\0" + (parameters.size() - 1) + "\0";
    }

    private String jdbc(String sql, List<Object> arguments) {
        return PLACEHOLDER.matcher(sql).replaceAll(match -> {
            arguments.add(parameters.get(Integer.parseInt(match.group(1))));
            return "?";
        });
    }

    private String alias() { return "iq" + ++aliasNumber; }
}
