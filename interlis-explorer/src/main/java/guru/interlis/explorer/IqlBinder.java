package guru.interlis.explorer;

import guru.interlis.explorer.QueryCursor.Kind;
import guru.interlis.model.*;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.ObjectDescriptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static guru.interlis.explorer.IqlModel.shortName;
import static guru.interlis.explorer.IqlSyntax.*;

/** Resolves lexical scopes against one transfer plan. None of these records contains physical SQL names. */
final class IqlBinder {
    enum Metric { METRES, SQUARE_METRES }

    record Type(Kind kind, TypeDescriptor value, ObjectDescriptor row, IqlModel.Role role, Metric metric) {
        static Type object(ObjectDescriptor type) { return new Type(Kind.OBJECT, null, type, null, null); }
        static Type computed(Kind kind) { return new Type(kind, null, null, null, null); }
        static Type attribute(TypeDescriptor type) { return new Type(kindOf(type), type, null, null, null); }
        boolean scalar() { return kind != Kind.GEOMETRY && kind != Kind.OBJECT && kind != Kind.VALUE; }
    }

    record BoundPath(String root, List<IqlModel.Member> steps, Type type) {
        BoundPath { steps = List.copyOf(steps); }
    }

    record LiteralValue(Kind kind, Object value) {}
    record Key(String function, BoundPath path, List<?> arguments) {}
    record Ordering(Expression expression, int projection, boolean descending) {}
    record Projection(Selection selection, Type type, boolean geometry) {}
    record Bound(Query query, ObjectDescriptor source, Token alias, List<Projection> columns,
                 Map<Path, BoundPath> paths, Map<Literal, LiteralValue> literals,
                 List<Expression> groups, Expression having, List<Ordering> order, boolean aggregate, boolean navigable) {
        Bound {
            columns = List.copyOf(columns);
            paths = Map.copyOf(paths);
            literals = Map.copyOf(literals);
            groups = List.copyOf(groups);
            order = List.copyOf(order);
        }
    }

    private record Scope(Map<String, Type> aliases, String implicit) {
        Scope with(Token alias, Type type, boolean makeImplicit) {
            var copy = new HashMap<>(aliases);
            copy.put(alias.text(), type);
            return new Scope(copy, makeImplicit ? alias.text() : implicit);
        }
    }

    private final Map<Literal, LiteralValue> literals = new HashMap<>();
    private final IqlModel model;
    private final Map<Path, BoundPath> paths = new HashMap<>();

    IqlBinder(IqlModel model) { this.model = model; }

    Bound bind(Query query) {
        var matches = model.matchingSources(query.source().name());
        if (matches.isEmpty()) throw query.source().first().error("Unknown class or association " + query.source().name());
        if (matches.size() != 1) {
            var names = matches.stream().map(t -> t.name().declared().toString()).sorted().collect(Collectors.joining(", "));
            throw query.source().first().error("Ambiguous class or association " + query.source().name() + ": " + names);
        }
        var source = matches.getFirst();
        var root = query.alias() == null ? query.source().last() : query.alias();
        var scope = new Scope(Map.of(root.text(), Type.object(source)), root.text());
        boolean navigable = source.kind() == SymbolKind.CLASS;
        Token previous = null;
        for (var expansion : query.expansions()) {
            if (previous != null && !expansion.path().first().text().equals(previous.text())) {
                throw expansion.path().first().error("A following EXPAND must start at " + previous.text());
            }
            var field = path(scope, expansion.path());
            var element = element(field, expansion.path().last(), false);
            var name = expansion.alias();
            if (scope.aliases().containsKey(name.text())) throw name.error("Duplicate EXPAND alias");
            scope = scope.with(name, element, false);
            if (field.role() != null) navigable = element.row().kind() == SymbolKind.CLASS;
            if (expansion.position() != null) {
                var pos = expansion.position();
                boolean ordered = field.role() == null
                        ? ((CollectionType) field.value()).collectionKind() == CollectionKind.LIST
                        : field.role().target().role().ordered();
                if (!ordered) throw pos.error("AT requires a LIST or ORDERED role");
                if (scope.aliases().containsKey(pos.text())) throw pos.error("Duplicate AT alias");
                scope = scope.with(pos, Type.computed(Kind.NUMBER), false);
            }
            previous = name;
        }
        boolean star = query.selections().isEmpty();
        boolean grouped = !query.group().isEmpty();
        var selections = star ? star(source, query.source().last(), root) : query.selections();
        boolean aggregate = grouped || selections.stream().anyMatch(s -> s.aggregate() != null);
        if (grouped && star) throw root.error("GROUP BY requires explicit SELECT columns");
        if (aggregate && !grouped && !query.order().isEmpty()) {
            throw anchor(query.order().getFirst().expression()).error("ORDER BY is unavailable for a single aggregate row");
        }
        var columns = new ArrayList<Projection>();
        for (var selection : selections) {
            var token = anchor(selection.expression());
            var type = expression(scope, selection.expression());
            boolean geometry = selection.geometry() || !star && type.kind() == Kind.GEOMETRY;
            if (geometry && type.kind() != Kind.GEOMETRY) throw token.error("GEOMETRY requires a geometry attribute");
            if ((aggregate || query.distinct()) && !type.scalar()) throw token.error("Expected a scalar projection");
            if (aggregate && !grouped && selection.aggregate() == null) throw token.error("Expected a grouping key");
            columns.add(new Projection(selection, type, geometry));
        }
        if (query.filter() != null) predicate(scope, query.filter());
        var groups = new LinkedHashMap<Key, Expression>();
        for (var group : query.group()) {
            // An existing model path takes precedence over a projection alias in GROUP BY.
            if (group instanceof Path p && p.segments().size() == 1 && !scope.aliases().containsKey(p.name())
                    && model.member(source, p.name()).isEmpty()) {
                int index = aliasIndex(columns, p);
                if (index >= 0) {
                    var selection = columns.get(index).selection();
                    if (selection.aggregate() != null) throw p.last().error("Cannot group by an aggregate");
                    group = selection.expression();
                }
            }
            checkScalar(scope, group);
            groups.putIfAbsent(key(group), group);
        }
        for (var projection : columns) {
            if (projection.selection().aggregate() != null) continue;
            var expression = projection.selection().expression();
            if (grouped && !groups.containsKey(key(expression))) {
                throw anchor(expression).error("Selected values must appear in GROUP BY");
            }
            if (query.distinct() && !aggregate) groups.putIfAbsent(key(expression), expression);
        }
        Expression having = null;
        if (query.having() != null) {
            if (!aggregate) throw query.having().keyword().error("HAVING requires a group or aggregate");
            having = having(scope, query.having().condition(), columns, groups);
            predicate(scope, having);
        }
        var order = new ArrayList<Ordering>();
        for (var sort : query.order()) {
            var expression = sort.expression();
            int match = aliasIndex(columns, expression);
            Type type = match >= 0 ? columns.get(match).type() : checkScalar(scope, expression);
            if (!type.scalar()) throw anchor(expression).error("ORDER BY requires a scalar value");
            if (type.kind() == Kind.ENUMERATION && !grouped) {
                throw anchor(expression).error("Enumeration ordering is not supported");
            }
            if (match < 0 && !groups.isEmpty() && !groups.containsKey(key(expression))) {
                throw anchor(expression).error("ORDER BY requires a grouping key or SELECT alias");
            }
            order.add(new Ordering(expression, match, sort.descending()));
        }
        return new Bound(query, source, root, columns, paths, literals, List.copyOf(groups.values()), having, order,
                aggregate, navigable && !aggregate && !query.distinct());
    }

    private static int aliasIndex(List<Projection> columns, Expression expression) {
        if (!(expression instanceof Path p) || p.segments().size() != 1) return -1;
        int match = -1;
        for (int i = 0; i < columns.size(); i++) {
            var alias = columns.get(i).selection().alias();
            if (alias == null || !alias.text().equals(p.name())) continue;
            if (match >= 0) throw p.last().error("Ambiguous SELECT alias " + p.name());
            match = i;
        }
        return match;
    }

    // Resolve aliases before applying the usual comparison and literal rules. An
    // aggregate can read input rows, all other values must come from the group.
    private Expression having(Scope scope, Expression e, List<Projection> columns, Map<Key, Expression> groups) {
        return switch (e) {
            case Junction j -> new Junction(having(scope, j.left(), columns, groups), j.operator(),
                    having(scope, j.right(), columns, groups));
            case Not n -> new Not(having(scope, n.operand(), columns, groups));
            case Comparison c -> new Comparison(having(scope, c.left(), columns, groups), c.operator(),
                    having(scope, c.right(), columns, groups));
            case In i -> new In(having(scope, i.value(), columns, groups), i.options(), i.negated());
            case Between b -> new Between(having(scope, b.value(), columns, groups), b.lower(), b.upper(), b.negated());
            case Test t -> new Test(groupedPath(scope, t.path(), columns, groups), t.state(), t.negated());
            case TextSearch t -> new TextSearch(groupedPath(scope, t.path(), columns, groups), t.text(), t.prefix());
            case Literal l -> l;
            case AggregateCall call -> call;
            case Path p -> groupedValue(scope, p, columns, groups);
            case Function f -> groupedValue(scope, f, columns, groups);
            case Measurement m -> groupedValue(scope, m, columns, groups);
            default -> throw new IllegalStateException("Unexpected row predicate in HAVING");
        };
    }

    private Path groupedPath(Scope scope, Path path, List<Projection> columns, Map<Key, Expression> groups) {
        if (groupedValue(scope, path, columns, groups) instanceof Path grouped) return grouped;
        throw path.last().error("Expected a grouped attribute");
    }

    private Expression groupedValue(Scope scope, Expression e, List<Projection> columns, Map<Key, Expression> groups) {
        int index = aliasIndex(columns, e);
        if (index >= 0) return columns.get(index).selection().expression();
        checkScalar(scope, e);
        if (!groups.containsKey(key(e))) throw anchor(e).error("HAVING requires a grouping key or aggregate");
        return e;
    }

    // Compare bound members, independent of source offsets and optional root qualification.
    private Key key(Expression expression) {
        return key(expression, paths);
    }

    static Key key(Expression expression, Map<Path, BoundPath> paths) {
        if (expression instanceof Measurement m) {
            return new Key(m.name().text().toUpperCase(Locale.ROOT), paths.get(m.path()),
                    m.point() == null ? List.of() : List.of(m.point()));
        }
        if (expression instanceof Function f) {
            return new Key(f.name().text().toUpperCase(Locale.ROOT), paths.get(f.path()),
                    f.filter() == null ? List.of() : f.filter().signature());
        }
        return new Key("", paths.get((Path) expression), List.of());
    }

    private Type path(Scope scope, Path path) {
        boolean explicit = scope.aliases().containsKey(path.first().text());
        String root = explicit ? path.first().text() : scope.implicit();
        Type type = scope.aliases().get(root);
        var steps = new ArrayList<IqlModel.Member>();
        for (int i = explicit ? 1 : 0; i < path.segments().size(); i++) {
            Token token = path.segments().get(i);
            var owner = type.row();
            if (owner == null) {
                var previous = path.segments().get(i - 1);
                if (type.role() != null && type.role().multiple() || type.value() instanceof CollectionType) {
                    throw previous.error("Use EXISTS or EXPAND for a multi-valued path");
                }
                if (type.role() == null && type.value() == null) throw previous.error("This value has no members");
                owner = (type.role() == null ? model.target(type.value()) : model.target(type.role()))
                        .orElseThrow(() -> previous.error("No common model type is known for this path"));
            }
            var member = model.member(owner, token.text()).orElseThrow(() ->
                    token.error("Unknown or ambiguous member " + token.text()));
            steps.add(member);
            type = switch (member) {
                case IqlModel.Attribute a -> Type.attribute(a.type());
                case IqlModel.Role role -> new Type(Kind.VALUE, null, null, role, null);
            };
        }
        paths.put(path, new BoundPath(root, steps, type));
        return type;
    }

    private Type expression(Scope scope, Expression expression) {
        if (expression instanceof Path p) return path(scope, p);
        if (expression instanceof AggregateCall call) {
            if (call.argument() == null) return Type.computed(Kind.NUMBER);
            Type input = checkScalar(scope, call.argument());
            if (call.operation() == Aggregate.COUNT) return Type.computed(Kind.NUMBER);
            boolean extrema = call.operation() == Aggregate.MIN || call.operation() == Aggregate.MAX;
            if (input.kind() != Kind.NUMBER && !(extrema && input.kind() == Kind.DATE)) {
                throw anchor(call.argument()).error(extrema ? "Expected a number or date" : "Expected a numeric aggregate operand");
            }
            return input;
        }
        if (expression instanceof Measurement m) {
            var type = geometry(scope, m.path());
            if (m.name().is("AREA") && !IqlModel.isSurface(type.value())) {
                throw m.path().last().error("AREA requires a surface or area geometry");
            }
            if (m.name().is("LENGTH") && (!(type.value() instanceof GeometryType) || IqlModel.isSurface(type.value()))) {
                throw m.path().last().error("LENGTH requires a polyline geometry");
            }
            return new Type(Kind.NUMBER, null, null, null, m.name().is("AREA") ? Metric.SQUARE_METRES : Metric.METRES);
        }
        var fn = (Function) expression;
        var type = path(scope, fn.path());
        if (fn.name().is("STATE")) {
            if (type.row() != null) throw fn.path().last().error("STATE requires an attribute, role or position");
            return Type.computed(Kind.TEXT);
        }
        if (fn.name().is("ELEMENT_COUNT")) {
            if (!(type.value() instanceof CollectionType)
                    && (type.role() == null || model.collectionTarget(type.role()).isEmpty())) {
                throw fn.path().last().error("ELEMENT_COUNT requires a LIST, BAG or navigable multi-valued role");
            }
            if (fn.filter() != null) bindFilter(scope, element(type, fn.path().last(), false), fn.filter());
            return Type.computed(Kind.NUMBER);
        }
        if (type.row() == null || type.row().kind() == SymbolKind.STRUCTURE || fn.path().segments().size() != 1) {
            throw fn.path().last().error("Expected an object or association alias");
        }
        return Type.computed(Kind.TEXT);
    }

    private Type element(Type field, Token token, boolean exists) {
        if (field.role() != null && (field.role().multiple() || exists && field.role().many())) {
            return Type.object(model.commonTarget(field.role().target().role().targetRoots())
                    .orElseThrow(() -> token.error("No common role target")));
        }
        if (!(field.value() instanceof CollectionType collection)) {
            throw token.error("Expected a LIST, BAG or multi-valued role");
        }
        var type = model.type(collection.elementType());
        return type instanceof StructureValueType
                ? Type.object(model.target(type).orElseThrow(() -> token.error("No common element type")))
                : Type.attribute(type);
    }

    private void bindFilter(Scope scope, Type type, ElementFilter filter) {
        predicate(scope.with(filter.alias(), type, type.row() != null), filter.condition());
    }

    private void predicate(Scope scope, Expression filter) {
        switch (filter) {
            case Junction j -> { predicate(scope, j.left()); predicate(scope, j.right()); }
            case Not n -> predicate(scope, n.operand());
            case Test t -> {
                var field = path(scope, t.path());
                if (field.row() != null) {
                    throw t.path().last().error("Expected an attribute, role or position");
                }
                if ((t.state() == State.UNRESOLVED || t.state() == State.INCOMPATIBLE)
                        && !(field.value() instanceof ReferenceType) && (field.role() == null || field.role().multiple())) {
                    throw t.path().last().error("Expected a single reference or role endpoint");
                }
            }
            case Comparison c -> {
                Type left = c.left() instanceof Literal ? null : checkScalar(scope, c.left());
                Type right = c.right() instanceof Literal ? null : checkScalar(scope, c.right());
                if (left != null && right != null) validateComparison(left, right, c.operator());
                var a = c.left() instanceof Literal l ? bindLiteral(l, right) : left.kind();
                var b = c.right() instanceof Literal l ? bindLiteral(l, left) : right.kind();
                if (a != b) throw c.operator().error("Values have incompatible comparison types");
                if ((a == Kind.ENUMERATION || a == Kind.BOOLEAN) && !List.of("=", "!=", "<>").contains(c.operator().text())) {
                    throw c.operator().error("This value type supports equality comparisons only");
                }
            }
            case In in -> {
                var type = checkScalar(scope, in.value());
                in.options().forEach(option -> bindLiteral(option, type));
            }
            case Between between -> {
                var type = checkScalar(scope, between.value());
                if (type.kind() != Kind.NUMBER && type.kind() != Kind.DATE) {
                    throw anchor(between.value()).error("BETWEEN requires a number or ISO date");
                }
                bindLiteral(between.lower(), type);
                bindLiteral(between.upper(), type);
            }
            case TextSearch search -> {
                if (!(path(scope, search.path()).value() instanceof TextType)) throw search.path().last().error("Expected text");
            }
            case Exists exists -> {
                var type = element(path(scope, exists.path()), exists.path().last(), true);
                if (exists.filter() != null) bindFilter(scope, type, exists.filter());
            }
            case Intersects spatial -> geometry(scope, spatial.path());
            case SpatialRelation relation -> {
                geometry(scope, relation.path());
                geometry(scope, relation.other());
            }
            case Measurement m -> throw m.name().error("Expected a comparison with the measurement");
            case WithinDistance distance -> geometry(scope, distance.path());
            case Path p -> {
                if (path(scope, p).kind() != Kind.BOOLEAN) throw p.last().error("Expected a Boolean expression");
            }
            case Literal l -> {
                if (l.kind() != IqlSyntax.LiteralKind.BOOLEAN) throw l.token().error("Expected a Boolean expression");
            }
            case Function fn -> throw fn.name().error("Expected a Boolean expression");
            case AggregateCall call -> throw call.name().error("Expected a comparison with the aggregate");
        }
    }

    private Type checkScalar(Scope scope, Expression expression) {
        if (expression instanceof Literal) throw anchor(expression).error("Expected a scalar attribute or function");
        var type = expression(scope, expression);
        if (!type.scalar()) throw anchor(expression).error("Expected a scalar attribute or function");
        return type;
    }

    private Kind bindLiteral(Literal literal, Type expected) {
        var token = literal.token();
        Kind kind = switch (literal.kind()) {
            case TEXT -> expected != null && expected.kind() == Kind.DATE ? Kind.DATE : Kind.TEXT;
            case NUMBER -> Kind.NUMBER;
            case BOOLEAN -> Kind.BOOLEAN;
            case ENUMERATION -> Kind.ENUMERATION;
        };
        if (expected != null && kind != expected.kind()) throw token.error("Literal has an incompatible type");
        Object value = literal.value();
        try {
            if (kind == Kind.NUMBER) value = IqlNumbers.plain((java.math.BigDecimal) value);
            if (kind == Kind.DATE) java.time.LocalDate.parse(value.toString());
        } catch (java.time.format.DateTimeParseException ex) {
            throw token.error("Expected an ISO date such as '2026-01-15'");
        } catch (ArithmeticException ex) {
            throw new Iql.QueryException(Iql.Code.PRECISION, ex.getMessage(), token.start(), token.end());
        }
        if (expected != null && expected.value() instanceof EnumerationType enumeration
                && !IqlModel.validEnumerationValue(enumeration, value.toString())) {
            throw token.error("Unknown enumeration value #" + value);
        }
        literals.put(literal, new LiteralValue(kind, value));
        return kind;
    }

    private Type geometry(Scope scope, Path path) {
        var type = path(scope, path);
        if (type.kind() != Kind.GEOMETRY) throw path.last().error("Spatial search requires a geometry attribute");
        return type;
    }

    static IqlSyntax.Token anchor(IqlSyntax.Expression expression) {
        return switch (expression) {
            case IqlSyntax.Path path -> path.last();
            case IqlSyntax.Function function -> function.name();
            case Measurement m -> m.name();
            case AggregateCall call -> call.argument() == null ? call.name() : anchor(call.argument());
            case IqlSyntax.Literal literal -> literal.token();
            default -> throw new IllegalArgumentException("Expected a scalar expression");
        };
    }

    private List<IqlSyntax.Selection> star(ObjectDescriptor owner, IqlSyntax.Token anchor, IqlSyntax.Token rootAlias) {
        var columns = owner.slots().stream().filter(slot -> !(slot instanceof AttributeSlot attr)
                || !attr.attribute().transientAttribute()).map(slot -> {
                    var field = new IqlSyntax.Token(IqlSyntax.Kind.WORD, shortName(slot), anchor.start(), anchor.end());
                    return new IqlSyntax.Selection(new IqlSyntax.Path(List.of(rootAlias, field)), null, false);
                }).toList();
        if (columns.isEmpty()) throw anchor.error("This source has no selectable fields");
        return columns;
    }

    private void validateComparison(Type leftBinding, Type rightBinding, Token operator) {
        if (leftBinding.metric() != null || rightBinding.metric() != null) {
            if (leftBinding.metric() == rightBinding.metric()) return;
            var measurement = leftBinding.metric() != null ? leftBinding : rightBinding;
            var other = measurement == leftBinding ? rightBinding : leftBinding;
            if (other.value() instanceof NumericType numeric && numeric.range().unit().isPresent()
                    && numeric.range().referenceSystem().isEmpty() && numeric.range().direction() == NumericDirection.NONE
                    && !numeric.range().circular()
                    && model.metricUnit(numeric.range().unit().orElseThrow(), measurement.metric() == Metric.SQUARE_METRES)) {
                return;
            }
            throw operator.error("Spatial measurements require matching units (m or m²)");
        }
        TypeDescriptor left = leftBinding.value();
        TypeDescriptor right = rightBinding.value();
        if (left == null || right == null) {
            TypeDescriptor other = left == null ? right : left;
            if (other instanceof NumericType numeric && (numeric.range().unit().isPresent()
                    || numeric.range().referenceSystem().isPresent() || numeric.range().direction() != NumericDirection.NONE
                    || numeric.range().circular())) {
                throw operator.error("A LIST position or element count can only be compared with a unitless number");
            }
        }
        if (left instanceof NumericType a && right instanceof NumericType b) {
            var leftUnit = a.range().unit();
            var rightUnit = b.range().unit();
            if (!leftUnit.equals(rightUnit)) {
                if (leftUnit.isPresent() && rightUnit.isPresent()
                        && model.hasDeclaredUnitConversion(leftUnit.orElseThrow(), rightUnit.orElseThrow())) {
                    throw operator.error("Comparing these attributes requires unit conversion. IQL comparisons require the same unit");
                }
                throw operator.error("Comparing these attributes requires matching units");
            }
            if (!a.range().referenceSystem().equals(b.range().referenceSystem())) {
                throw operator.error("Comparing these attributes requires matching reference systems and axes");
            }
            if (a.range().direction() != b.range().direction() || a.range().circular() != b.range().circular()) {
                throw operator.error("Comparing these attributes requires matching numeric directions and circularity");
            }
        } else if (left instanceof EnumerationType a && right instanceof EnumerationType b
                && !model.relatedEnumerations(a, b)) {
            throw operator.error("Comparing these attributes requires related enumeration types");
        }
    }

    static Kind kindOf(TypeDescriptor type) {
        return switch (type) {
            case TextType ignored -> Kind.TEXT;
            case OidType ignored -> Kind.TEXT;
            case AlignmentType ignored -> Kind.TEXT;
            case FormattedType format -> format.predefined().orElse(null) == TemporalKind.DATE ? Kind.DATE : Kind.TEXT;
            case BooleanType ignored -> Kind.BOOLEAN;
            case EnumerationType ignored -> Kind.ENUMERATION;
            case NumericType ignored -> Kind.NUMBER;
            case GeometryType ignored -> Kind.GEOMETRY;
            case CoordinateType ignored -> Kind.GEOMETRY;
            case null, default -> Kind.VALUE;
        };
    }

}
