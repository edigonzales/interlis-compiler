package guru.interlis.explorer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class IqlSyntax {
    enum Kind { WORD, STRING, NUMBER, SYMBOL, END }

    record Token(Kind kind, String text, int start, int end) {
        Iql.QueryException limit(String message) {
            return new Iql.QueryException(Iql.Code.LIMIT, message, start, end);
        }

        boolean is(String value) {
            return kind != Kind.STRING && text.equalsIgnoreCase(value);
        }

        Iql.QueryException error(String message) {
            return new Iql.QueryException(message, start, end);
        }
    }

    sealed interface Expression permits Path, Function, AggregateCall, Literal, Test, Not, Comparison, In, Between,
            Measurement, SpatialRelation, TextSearch, Junction, Exists, Intersects, WithinDistance {}

    enum LiteralKind { TEXT, NUMBER, BOOLEAN, ENUMERATION }
    enum State { MISSING, UNDEFINED, UNRESOLVED, INCOMPATIBLE, INVALID }

    record Path(List<Token> segments) implements Expression {
        Path { segments = List.copyOf(segments); }
        Token first() { return segments.getFirst(); }
        Token last() { return segments.getLast(); }
        String name() { return String.join(".", segments.stream().map(Token::text).toList()); }
    }

    record Function(Token name, Path path, ElementFilter filter) implements Expression {}
    record ElementFilter(Token alias, Expression condition, List<String> signature) {}
    record Literal(Token token, LiteralKind kind, Object value) implements Expression {}
    record Test(Path path, State state, boolean negated) implements Expression {}
    record Not(Expression operand) implements Expression {}
    record Comparison(Expression left, Token operator, Expression right) implements Expression {}
    record In(Expression value, List<Literal> options, boolean negated) implements Expression {}
    record Between(Expression value, Literal lower, Literal upper, boolean negated) implements Expression {}
    record TextSearch(Path path, Literal text, boolean prefix) implements Expression {}
    record Junction(Expression left, String operator, Expression right) implements Expression {}
    record Exists(Path path, ElementFilter filter) implements Expression {}
    record Intersects(Path path, List<Double> box, String operation) implements Expression {}
    record SpatialRelation(Path path, Path other, String operation) implements Expression {}
    record Point(double x, double y) {}
    record Measurement(Token name, Path path, Point point) implements Expression {}
    record WithinDistance(Path path, Token anchor, double x, double y, double radius) implements Expression {}
    enum Aggregate { COUNT, MIN, MAX, SUM, AVG }
    /** A null argument denotes COUNT(*). */
    record AggregateCall(Token name, Aggregate operation, Expression argument, boolean distinct) implements Expression {}
    record Selection(Expression expression, Token alias, boolean geometry) {
        Aggregate aggregate() { return expression instanceof AggregateCall call ? call.operation() : null; }
    }
    record Having(Token keyword, Expression condition) {}
    record Expansion(Path path, Token alias, Token position) {}
    record Order(Expression expression, boolean descending) {}
    record Query(List<Selection> selections, Path source, Token alias, List<Expansion> expansions, Expression filter,
                 List<Expression> group, Having having, List<Order> order, int limit, boolean distinct, boolean only) {}

    static final List<String> VALUE_FUNCTIONS = List.of("TID", "OID", "BID", "ELEMENT_COUNT", "CLASSNAME", "STATE", "AREA", "LENGTH", "DISTANCE");

    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final int MAX_TOKENS = 1024;
    private static final int MAX_DEPTH = 16;
    private final List<Token> tokens;
    private int index;
    private int depth;
    private boolean inHaving;

    private final Map<String, ?> parameters;
    private final Set<String> used = new HashSet<>();

    private IqlSyntax(String input, Map<String, ?> parameters) {
        this.parameters = Map.copyOf(parameters);
        tokens = scan(input, true);
    }

    static Query parse(String input) {
        return parse(input, Map.of());
    }

    static Query parse(String input, Map<String, ?> parameters) {
        return new IqlSyntax(input, parameters).query();
    }

    static List<Token> scan(String input, boolean strict) {
        var tokens = new ArrayList<Token>();
        var matcher = NUMBER.matcher(input);
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            int start = i;
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (input.startsWith("--", i)) {
                int newline = input.indexOf('\n', i + 2);
                i = newline < 0 ? input.length() : newline + 1;
                continue;
            }
            if (input.startsWith("/*", i)) {
                int end = input.indexOf("*/", i + 2);
                if (end < 0 && strict) throw new Iql.QueryException("Unterminated comment", start, input.length());
                i = end < 0 ? input.length() : end + 2;
                continue;
            }
            if (tokens.size() == MAX_TOKENS) {
                if (strict) throw new Iql.QueryException(Iql.Code.LIMIT, "Query contains too many tokens", start, input.length());
                break;
            }
            if (c == '\'') {
                var text = new StringBuilder();
                boolean closed = false;
                i++;
                while (i < input.length()) {
                    char value = input.charAt(i++);
                    if (value == '\'') {
                        if (i == input.length() || input.charAt(i) != '\'') {
                            closed = true;
                            break;
                        }
                        i++;
                    }
                    text.append(value);
                }
                if (!closed && strict) throw new Iql.QueryException("Unterminated string", start, i);
                tokens.add(new Token(Kind.STRING, text.toString(), start, i));
            } else if (Character.isLetter(c) || c == '_') {
                do { i++; } while (i < input.length()
                        && (Character.isLetterOrDigit(input.charAt(i)) || input.charAt(i) == '_'));
                tokens.add(new Token(Kind.WORD, input.substring(start, i), start, i));
            } else if ((Character.isDigit(c) || "+-.".indexOf(c) >= 0)
                    && matcher.region(i, input.length()).lookingAt()) {
                i = matcher.end();
                tokens.add(new Token(Kind.NUMBER, input.substring(start, i), start, i));
            } else {
                i++;
                if (i < input.length() && ("<>=!".indexOf(c) >= 0 && input.charAt(i) == '='
                        || c == '<' && input.charAt(i) == '>')) i++;
                tokens.add(new Token(Kind.SYMBOL, input.substring(start, i), start, i));
            }
        }
        tokens.add(new Token(Kind.END, "", input.length(), input.length()));
        return List.copyOf(tokens);
    }

    private Query query() {
        require("SELECT");
        boolean distinct = take("DISTINCT");
        var selections = new ArrayList<Selection>();
        if (!take("*")) {
            do {
                boolean geometry = takeCall("GEOMETRY");
                Expression expression = geometry ? path() : aggregateOrValue();
                if (geometry) require(")");
                selections.add(new Selection(expression, take("AS") ? word() : null, geometry));
            } while (take(","));
        }
        require("FROM");
        boolean only = peek().is("ONLY") && tokens.get(index + 1).kind() == Kind.WORD && take("ONLY");
        Path source = path();
        Token alias = take("AS") || hasImplicitSourceAlias() ? word() : null;
        var expansions = new ArrayList<Expansion>();
        while (take("EXPAND")) expansions.add(expansion());
        Expression filter = take("WHERE") ? condition() : null;
        var group = new ArrayList<Expression>();
        if (take("GROUP")) {
            require("BY");
            do { group.add(value()); } while (take(","));
        }
        Having having = null;
        if (peek().is("HAVING")) {
            Token keyword = word();
            inHaving = true;
            having = new Having(keyword, condition());
            inHaving = false;
        }
        var ordering = new ArrayList<Order>();
        if (take("ORDER")) {
            require("BY");
            do {
                Expression expression = value();
                boolean descending = take("DESC");
                if (!descending) take("ASC");
                ordering.add(new Order(expression, descending));
            } while (take(","));
        }
        int limit = Integer.MAX_VALUE;
        if (take("LIMIT")) {
            Token token = peek();
            try {
                limit = Integer.parseInt(token.text());
                if (token.kind() != Kind.NUMBER || limit < 0) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                throw token.error("Expected a non-negative whole number for LIMIT");
            }
            index++;
        }
        take(";");
        if (peek().kind() != Kind.END) throw peek().error("Expected the end of the query");
        for (String name : parameters.keySet()) {
            if (!used.contains(name)) throw new Iql.QueryException(Iql.Code.PARAMETER, "Unused parameter " + name, 0, 0);
        }
        return new Query(List.copyOf(selections), source, alias, List.copyOf(expansions), filter,
                List.copyOf(group), having, List.copyOf(ordering), limit, distinct, only);
    }

    private boolean hasImplicitSourceAlias() {
        Token current = peek();
        if (current.kind() != Kind.WORD || clause(current)) return false;
        if (!current.is("EXPAND")) return true;
        return !startsExpansion(tokens, index);
    }

    private Expansion expansion() {
        Path path = path();
        require("AS");
        Token alias = word();
        return new Expansion(path, alias, take("AT") ? word() : null);
    }

    static boolean startsExpansion(List<Token> tokens, int index) {
        if (index < 0 || index + 1 >= tokens.size() || !tokens.get(index).is("EXPAND")) return false;
        Token path = tokens.get(index + 1);
        return path.kind() == Kind.WORD && (!clause(path)
                || index + 2 < tokens.size() && (tokens.get(index + 2).is(".") || tokens.get(index + 2).is("AS")));
    }

    static boolean clause(Token token) {
        return token.is("WHERE") || token.is("HAVING") || token.is("GROUP") || token.is("ORDER") || token.is("LIMIT");
    }

    private Expression condition() {
        Expression value = conjunction();
        while (take("OR")) value = new Junction(value, "OR", conjunction());
        return value;
    }

    private Expression conjunction() {
        Expression value = predicate();
        while (take("AND")) value = new Junction(value, "AND", predicate());
        return value;
    }

    private Expression predicate() {
        if (++depth > MAX_DEPTH) throw peek().limit("Query is nested too deeply");
        try {
            if (take("NOT")) return new Not(predicate());
            if (take("(")) {
                Expression result = condition();
                require(")");
                return result;
            }
            if (inHaving && (peek().is("EXISTS") || peek().is("INTERSECTS") || peek().is("DISJOINT")
                    || peek().is("WITHIN") || peek().is("WITHIN_DISTANCE")) && tokens.get(index + 1).is("(")) {
                throw peek().error("Use row predicates in WHERE before grouping");
            }
            if (takeCall("EXISTS")) return exists();
            for (String operation : List.of("INTERSECTS", "WITHIN", "DISJOINT")) {
                if (takeCall(operation)) return intersects(operation);
            }
            if (takeCall("WITHIN_DISTANCE")) return withinDistance();
            if (takeCall("CONTAINS")) return textSearch(false);
            if (takeCall("STARTS_WITH")) return textSearch(true);
            Expression left = operand();
            if (take("IS")) return stateTest(left);
            boolean negated = take("NOT");
            if (take("IN")) return in(left, negated);
            if (take("BETWEEN")) {
                Literal lower = requireLiteral();
                require("AND");
                return new Between(left, lower, requireLiteral(), negated);
            }
            if (negated) throw peek().error("Expected IN or BETWEEN");
            Token operator = peek();
            if (operator.kind() == Kind.SYMBOL && List.of("=", "!=", "<>", "<", "<=", ">", ">=").contains(operator.text())) {
                index++;
                return new Comparison(left, operator, operand());
            }
            return left;
        } finally {
            depth--;
        }
    }

    private Test stateTest(Expression left) {
        if (!(left instanceof Path path)) throw peek().error("IS requires an attribute or role path");
        boolean negate = take("NOT");
        if (take("MISSING")) return new Test(path, State.MISSING, negate);
        if (take("UNDEFINED")) return new Test(path, State.UNDEFINED, negate);
        if (take("UNRESOLVED")) return new Test(path, State.UNRESOLVED, negate);
        if (take("INCOMPATIBLE")) return new Test(path, State.INCOMPATIBLE, negate);
        if (take("INVALID")) return new Test(path, State.INVALID, negate);
        throw peek().error("Expected MISSING, UNDEFINED, INVALID, UNRESOLVED or INCOMPATIBLE");
    }

    private In in(Expression value, boolean negated) {
        require("(");
        var options = new ArrayList<Literal>();
        do { options.add(requireLiteral()); } while (take(","));
        require(")");
        return new In(value, List.copyOf(options), negated);
    }

    private TextSearch textSearch(boolean prefix) {
        Path path = path();
        require(",");
        var text = requireLiteral();
        if (text.kind() != LiteralKind.TEXT) throw text.token().error("Expected a text literal");
        require(")");
        return new TextSearch(path, text, prefix);
    }

    private Exists exists() {
        Path path = path();
        ElementFilter filter = elementFilter();
        require(")");
        return new Exists(path, filter);
    }

    private ElementFilter elementFilter() {
        if (!take("AS")) return null;
        int start = index;
        Token alias = word();
        require("WHERE");
        boolean outerHaving = inHaving;
        inHaving = false;
        Expression filter = condition();
        inHaving = outerHaving;
        // Repeated filtered expressions share a grouping key independent of whitespace and offsets.
        var signature = tokens.subList(start, index).stream().map(t -> t.kind() + ":" + t.text()).toList();
        return new ElementFilter(alias, filter, signature);
    }

    private Expression intersects(String operation) {
        Path path = path();
        require(",");
        if (!takeCall("BOX")) {
            Path other = path();
            require(")");
            return new SpatialRelation(path, other, operation);
        }
        var coordinates = new ArrayList<Double>(4);
        Token start = peek();
        for (int i = 0; i < 4; i++) {
            if (i > 0) require(",");
            coordinates.add(finiteNumber("BOX coordinates must be finite"));
        }
        if (coordinates.get(0) >= coordinates.get(2) || coordinates.get(1) >= coordinates.get(3)) {
            throw start.error("BOX minimums must be smaller than its maximums");
        }
        require(")");
        require(")");
        return new Intersects(path, List.copyOf(coordinates), operation);
    }

    private WithinDistance withinDistance() {
        Path path = path();
        require(",");
        Token anchor = peek();
        Point point = point();
        require(",");
        Token radiusToken = peek();
        var exact = numericArgument();
        double radius = exact.doubleValue();
        if (!Double.isFinite(radius)) throw radiusToken.error("Radius must be finite");
        if (exact.signum() < 0) throw radiusToken.error("Radius must be non-negative");
        require(")");
        return new WithinDistance(path, anchor, point.x(), point.y(), radius);
    }

    private Point point() {
        require("POINT");
        require("(");
        double x = finiteNumber("POINT coordinates must be finite");
        require(",");
        double y = finiteNumber("POINT coordinates must be finite");
        require(")");
        return new Point(x, y);
    }

    private double finiteNumber(String message) {
        Token token = peek();
        double value = numericArgument().doubleValue();
        if (!Double.isFinite(value)) throw token.error(message);
        return value;
    }

    private BigDecimal numericArgument() {
        var value = requireLiteral();
        if (value.kind() != LiteralKind.NUMBER) throw value.token().error("Expected a number");
        return (BigDecimal) value.value();
    }

    private Expression operand() {
        Literal literal = literal();
        return literal != null ? literal : inHaving ? aggregateOrValue() : value();
    }

    private Expression aggregateOrValue() {
        Token name = peek();
        for (var operation : Aggregate.values()) {
            if (!takeCall(operation.name())) continue;
            boolean count = operation == Aggregate.COUNT;
            boolean distinct = count && peek().is("DISTINCT") && tokens.get(index + 1).kind() == Kind.WORD
                    && take("DISTINCT");
            Expression argument = count && !distinct && take("*") ? null : value();
            require(")");
            return new AggregateCall(name, operation, argument, distinct);
        }
        return value();
    }

    private Literal requireLiteral() {
        Literal literal = literal();
        if (literal == null) throw peek().error("Expected a literal");
        return literal;
    }

    private Literal literal() {
        Token token = peek();
        if (take(":")) {
            var name = word();
            var range = new Token(Kind.WORD, name.text(), token.start(), name.end());
            var value = parameters.get(name.text());
            used.add(name.text());
            return switch (value) {
                case String s -> new Literal(range, LiteralKind.TEXT, s);
                case java.time.LocalDate day -> new Literal(range, LiteralKind.TEXT, day.toString());
                case Boolean b -> new Literal(range, LiteralKind.BOOLEAN, b);
                case Iql.EnumValue e -> new Literal(range, LiteralKind.ENUMERATION, e.path());
                case BigDecimal n -> new Literal(range, LiteralKind.NUMBER, n);
                case Number n when n instanceof Integer || n instanceof Long || n instanceof Short
                        || n instanceof Byte || n instanceof java.math.BigInteger ->
                        new Literal(range, LiteralKind.NUMBER, new BigDecimal(n.toString()));
                case null, default -> throw new Iql.QueryException(Iql.Code.PARAMETER,
                        "Missing or unsupported parameter " + name.text(), range.start(), range.end());
            };
        }
        if (token.kind() == Kind.STRING) {
            index++;
            return new Literal(token, LiteralKind.TEXT, token.text());
        }
        if (token.kind() == Kind.NUMBER) {
            index++;
            return new Literal(token, LiteralKind.NUMBER, number(token));
        }
        if ((token.is("TRUE") || token.is("FALSE")) && !tokens.get(index + 1).is(".")) {
            index++;
            return new Literal(token, LiteralKind.BOOLEAN, token.is("TRUE"));
        }
        if (take("#")) {
            Path path = path();
            return new Literal(new Token(token.kind(), token.text(), token.start(), path.last().end()),
                    LiteralKind.ENUMERATION, path.name());
        }
        return null;
    }

    private Expression value() {
        Token name = peek();
        for (String function : VALUE_FUNCTIONS) {
            if (takeCall(function)) {
                Path path = path();
                if (name.is("AREA") || name.is("LENGTH") || name.is("DISTANCE")) {
                    Point point = null;
                    if (name.is("DISTANCE")) {
                        require(",");
                        point = point();
                    }
                    require(")");
                    return new Measurement(name, path, point);
                }
                ElementFilter filter = name.is("ELEMENT_COUNT") ? elementFilter() : null;
                require(")");
                return new Function(name, path, filter);
            }
        }
        return path();
    }

    private static BigDecimal number(Token token) {
        if (token.kind() != Kind.NUMBER) throw token.error("Expected a numeric literal");
        try {
            return new BigDecimal(token.text());
        } catch (NumberFormatException ex) {
            throw new Iql.QueryException(Iql.Code.PRECISION, "Numeric literal cannot be represented", token.start(), token.end());
        }
    }

    private Path path() {
        var segments = new ArrayList<Token>();
        segments.add(word());
        while (take(".")) {
            if (segments.size() == MAX_DEPTH) throw peek().limit("Path is too long");
            segments.add(word());
        }
        return new Path(segments);
    }

    private Token word() {
        Token token = peek();
        if (token.kind() != Kind.WORD) throw token.error("Expected an INTERLIS name");
        index++;
        return token;
    }

    private boolean take(String text) {
        if (!peek().is(text)) return false;
        index++;
        return true;
    }

    private boolean takeCall(String name) {
        if (!peek().is(name) || !tokens.get(index + 1).is("(")) return false;
        index += 2;
        return true;
    }

    private void require(String text) {
        if (!take(text)) throw peek().error("Expected " + text);
    }

    private Token peek() { return tokens.get(index); }
}
