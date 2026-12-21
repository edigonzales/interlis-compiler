package guru.interlis.explorer;

import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.CollectionType;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.NumericType;
import guru.interlis.transfer.ObjectDescriptor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static guru.interlis.explorer.IqlSyntax.*;

/** Builds model-dependent hints only after binding has failed. */
record IqlDiagnostics(IqlModel model, Query query) {
    private static final int MAX_HINTS = 5;

    Iql.QueryException source(Path path, List<ObjectDescriptor> matches, List<ObjectDescriptor> related) {
        String name = path.name();
        if (!matches.isEmpty()) {
            var names = matches.stream().map(t -> t.name().declared().toString()).sorted().limit(MAX_HINTS).toList();
            return path.first().error("Ambiguous class or association " + name + ". Qualify the name with "
                    + String.join(", ", names));
        }
        var candidates = new ArrayList<String>();
        var sources = related == null ? model.sources() : related;
        IqlModel.byShortName(sources).forEach((shortName, types) -> {
            if (types.size() == 1 && !name.contains(".")) candidates.add(shortName);
            else for (var type : types) candidates.add(type.name().declared().toString());
        });
        return path.first().error("Unknown class or association " + name + hint(name, candidates));
    }

    Iql.QueryException scalarElement(Token token, Collection<String> aliases) {
        return token.error("Use THIS for a scalar element or qualify an outer attribute" + hint(token.text(), aliases));
    }

    Iql.QueryException member(ObjectDescriptor owner, Token token, Collection<String> aliases) {
        var candidates = new ArrayList<>(aliases);
        IqlModel.attributes(owner).forEach(a -> candidates.add(IqlModel.shortName(a)));
        model.roles(owner).forEach(r -> candidates.add(IqlModel.shortName(r.target())));
        var seen = new java.util.HashSet<String>();
        var ambiguous = new java.util.HashSet<String>();
        for (String name : candidates) {
            if (!seen.add(name) && !aliases.contains(name)) ambiguous.add(name);
        }
        candidates.removeAll(ambiguous);
        return token.error("Unknown member " + token.text() + " on " + owner.name().declared()
                + hint(token.text(), candidates));
    }

    Iql.QueryException collection(Path path, int index, IqlBinder.Type type) {
        var token = path.segments().get(index);
        var collection = type.value() instanceof CollectionType c ? c : null;
        var cardinality = collection == null ? type.role().target().role().cardinality() : collection.cardinality();
        String kind = collection == null ? "multi-valued role" : collection.collectionKind().name();
        String upper = cardinality.upper() instanceof CardinalityUpper.Finite f ? f.value().toString() : "*";
        String message = token.text() + " is a " + kind + " with cardinality " + cardinality.lower() + ".." + upper;
        boolean selected = query.selections().stream().anyMatch(s -> s.expression() == path);
        return token.error(message + (selected
                ? ". Use EXPAND for one row per element, LEFT EXPAND to keep empty owners or ELEMENT_COUNT to count elements"
                : ". Use EXISTS with a collection filter to test whether an element matches, or EXPAND for one row per element"));
    }

    Iql.QueryException grouping(Token token) {
        return token.error(token.text() + " is selected alongside a group aggregate. Add GROUP BY ALL or group by the selected expressions");
    }

    Iql.QueryException enumeration(EnumerationType type, Literal literal, boolean branch, Token operator) {
        String name = literal.value().toString();
        var candidates = new ArrayList<String>();
        for (int i = 0; i < type.values().size(); i++) {
            var path = type.values().get(i).path();
            if (branch || IqlModel.selectable(type, i)) candidates.add(path);
            else if (path.equals(name)) {
                String comparison = operator != null && (operator.is("!=") || operator.is("<>")) ? "NOT IN" : "IN";
                return literal.token().error("#" + name + " is an enumeration branch. Use " + comparison
                        + " #" + name + " to test the branch and its descendants");
            }
        }
        return literal.token().error("Unknown enumeration " + (branch ? "node" : "value") + " #" + name
                + hint(name, candidates));
    }

    Iql.QueryException quantities(Token token, IqlBinder.Type left, IqlBinder.Type right, String message) {
        return token.error(message + ". Left operand [" + quantity(left) + "], right operand [" + quantity(right) + "]");
    }

    private String quantity(IqlBinder.Type type) {
        if (type.metric() != null) return type.metric() == IqlBinder.Metric.METRES ? "m" : "m²";
        if (!(type.value() instanceof NumericType number)) return "unitless";
        var range = number.range();
        return range.unit().map(model::symbolName).orElse("unitless")
                + range.referenceSystem().map(r -> ", " + model.symbolName(r.target())
                + (r.axis().isPresent() ? " axis " + r.axis().getAsInt() : "")
                + r.startBasket().map(b -> " in " + model.symbolName(b)).orElse("")).orElse("")
                + (range.circular() ? ", circular" : "")
                + (range.direction() == guru.interlis.model.NumericDirection.NONE ? "" : ", " + range.direction());
    }

    private record Candidate(String name, int score) {}

    private static String hint(String name, Collection<String> candidates) {
        String search = name.toLowerCase(Locale.ROOT);
        int limit = Math.min(3, (search.length() + 2) / 3);
        var ranked = new ArrayList<Candidate>();
        for (var candidate : candidates) {
            String key = candidate.toLowerCase(Locale.ROOT);
            if (!search.contains(".")) key = key.substring(key.lastIndexOf('.') + 1);
            int score = distance(search, key, limit);
            if (score <= limit || search.length() >= 2 && key.startsWith(search)) {
                ranked.add(new Candidate(candidate, score));
            }
        }
        var names = ranked.stream().sorted(Comparator.comparingInt(Candidate::score).thenComparing(Candidate::name))
                .map(Candidate::name).distinct().limit(MAX_HINTS).toList();
        return names.isEmpty() ? "" : ". Did you mean " + String.join(", ", names) + "?";
    }

    // Banded edit distance with adjacent transpositions. Stop once no alignment can qualify.
    private static int distance(String a, String b, int limit) {
        int out = limit + 1;
        if (Math.abs(a.length() - b.length()) > limit) return out;
        int[] older = new int[b.length() + 1], last = new int[b.length() + 1], row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) last[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int start = Math.max(1, i - limit), end = Math.min(i + limit, b.length());
            row[start - 1] = start == 1 ? i : out;
            if (end < b.length()) row[end + 1] = out;
            int best = row[start - 1];
            for (int j = start; j <= end; j++) {
                row[j] = Math.min(1 + Math.min(row[j - 1], last[j]),
                        last[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    row[j] = Math.min(row[j], older[j - 2] + 1);
                }
                best = Math.min(best, row[j]);
            }
            if (best > limit) return out;
            var swap = older;
            older = last;
            last = row;
            row = swap;
        }
        return last[b.length()];
    }
}
