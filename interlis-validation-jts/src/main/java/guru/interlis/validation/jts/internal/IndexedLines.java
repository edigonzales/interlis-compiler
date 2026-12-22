package guru.interlis.validation.jts.internal;

import guru.interlis.validation.GeometryEngine;
import guru.interlis.validation.GeometryEngine.Check;
import guru.interlis.validation.GeometryEngine.Input;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static guru.interlis.validation.GeometryEngine.Check.*;
import static guru.interlis.validation.jts.internal.TransferGeometryAdapter.*;

/** Direction-independent membership in original segments. Each polygon ring is a distinct reference. */
public final class IndexedLines implements GeometryEngine.LineIndex {
    private static final Position ZERO = new Position(BigDecimal.ZERO, BigDecimal.ZERO);
    private record Entry(int group, Edge edge, Position support, Entry next) { }
    private final Map<Edge, Entry> exact = new HashMap<>();
    private STRtree endpoints;
    private int groups;

    private IndexedLines() { }

    public static Optional<GeometryEngine.LineIndex> prepare(List<Input> references, Runnable visit) {
        var index = new IndexedLines();
        for (var input : references) {
            var value = read(input, visit);
            if (value == null) return Optional.empty();
            if (!value.lines().isEmpty()) {
                int group = index.groups++;
                for (var part : value.lines()) index.add(group, part.segments(), visit);
            } else if (value.surfaces().isEmpty()) {
                return Optional.empty();
            }
            for (var surface : value.surfaces()) {
                index.add(index.groups++, surface.shell().segments(), visit);
                for (var hole : surface.holes()) index.add(index.groups++, hole.segments(), visit);
            }
        }
        visit.run();
        return Optional.of(index);
    }

    private static Result read(Input input, Runnable visit) {
        visit.run();
        if (input.partial()) return null;
        var control = new GeometryEngine.Control(visit, ignored -> { });
        // A shared origin makes exact circle definitions comparable across inputs.
        var value = new TransferGeometryAdapter(input, control, ZERO).read();
        return value.threeDimensional() || new CurveValidity(input, control).check(value) != VALID ? null : value;
    }

    private void add(int group, List<Segment> segments, Runnable visit) {
        for (var segment : segments) {
            visit.run();
            var key = canonical(segment.edge());
            exact.put(key, new Entry(group, key, segment.arcSupport(), exact.get(key)));
        }
    }

    private static Edge canonical(Edge edge) {
        int x = edge.start().x().compareTo(edge.end().x());
        return x < 0 || x == 0 && edge.start().y().compareTo(edge.end().y()) < 0 ? edge : edge.reversed();
    }

    @Override public Check covers(Input lines, Runnable visit) {
        var value = read(lines, visit);
        if (value == null || value.lines().isEmpty()) return UNSUPPORTED;
        for (var part : value.lines()) {
            for (var segment : part.segments()) {
                visit.run();
                if (!exact.containsKey(canonical(segment.edge()))) return INVALID;
            }
        }
        return VALID;
    }

    @Override public Check coversWithTolerance(Input lines, BigDecimal tolerance, Runnable visit) {
        if (tolerance.signum() < 0) throw new IllegalArgumentException("Negative line tolerance");
        var value = read(lines, visit);
        if (value == null || value.lines().isEmpty()) return UNSUPPORTED;
        if (exactCover(value.lines(), visit)) return VALID;
        if (tolerance.signum() == 0 || exact.isEmpty()) return INVALID;

        // An exact hit in one ring must not exclude a close match in another.
        // Reconsider all segments once if no single ring matched exactly.
        if (endpoints == null) endpoints = buildEndpoints(visit);
        Map<Integer, Check> remaining = null;
        Map<Integer, Check> matches = new HashMap<>();
        for (var part : value.lines()) {
            for (var segment : part.segments()) {
                visit.run();
                var p = segment.edge().start();
                var box = new Envelope(CurveSegment.lower(p.x().subtract(tolerance)), CurveSegment.upper(p.x().add(tolerance)),
                        CurveSegment.lower(p.y().subtract(tolerance)), CurveSegment.upper(p.y().add(tolerance)));
                matches.clear();
                for (var hit : endpoints.query(box)) {
                    visit.run();
                    var entry = (Entry) hit;
                    int group = entry.group();
                    if (remaining != null && !remaining.containsKey(group) || matches.get(group) == VALID) continue;
                    var match = compare(segment, entry, tolerance, visit);
                    if (match == INVALID) continue;
                    if (remaining != null && remaining.get(group) == NUMERICALLY_UNDETERMINED) {
                        match = NUMERICALLY_UNDETERMINED;
                    }
                    matches.put(group, match);
                }
                if (matches.isEmpty()) return INVALID;
                var previous = remaining;
                remaining = matches;
                matches = previous == null ? new HashMap<>() : previous;
            }
        }
        return remaining != null && remaining.containsValue(VALID) ? VALID : NUMERICALLY_UNDETERMINED;
    }

    private boolean exactCover(List<Part> parts, Runnable visit) {
        HashSet<Integer> common = null;
        for (var part : parts) {
            for (var segment : part.segments()) {
                visit.run();
                var head = exact.get(canonical(segment.edge()));
                if (head == null) return false;
                if (common == null) {
                    common = new HashSet<>();
                    for (var entry = head; entry != null; entry = entry.next()) {
                        visit.run();
                        common.add(entry.group());
                    }
                } else {
                    common.removeIf(group -> {
                        for (var entry = head; entry != null; entry = entry.next()) {
                            visit.run();
                            if (entry.group() == group) return false;
                        }
                        return true;
                    });
                    if (common.isEmpty()) return false;
                }
            }
        }
        return common != null;
    }

    private STRtree buildEndpoints(Runnable visit) {
        var tree = new STRtree();
        for (var head : exact.values()) {
            for (var entry = head; entry != null; entry = entry.next()) {
                visit.run();
                for (var p : List.of(entry.edge().start(), entry.edge().end())) {
                    double x = p.x().doubleValue(), y = p.y().doubleValue();
                    tree.insert(new Envelope(x, x, y, y), entry);
                }
            }
        }
        tree.build();
        return tree;
    }

    private static Check compare(Segment target, Entry entry, BigDecimal tolerance, Runnable visit) {
        var a = target.edge();
        var b = entry.edge();
        if (!(a.direction() == b.direction() && near(a.start(), b.start(), tolerance) && near(a.end(), b.end(), tolerance)
                || a.direction() == -b.direction() && near(a.start(), b.end(), tolerance) && near(a.end(), b.start(), tolerance))) {
            return INVALID;
        }
        if (a.circle() == null || near(target.arcSupport(), entry.support(), tolerance)) return VALID;
        // Different intermediate points may define the same arc. Compare the
        // half-sweep positions with outward bounds, including major arcs.
        for (int digits = Interval.INITIAL_DIGITS; digits <= Interval.MAX_DIGITS; digits *= 2) {
            visit.run();
            var x = midpoint(a, digits);
            var y = midpoint(b, digits);
            var dx = x.x().subtract(y.x()).abs();
            var dy = x.y().subtract(y.y()).abs();
            if (dx.low().max(dy.low()).compareTo(tolerance) > 0) return INVALID;
            if (dx.high().max(dy.high()).compareTo(tolerance) <= 0) return VALID;
        }
        return NUMERICALLY_UNDETERMINED;
    }

    private record Midpoint(Interval x, Interval y) { }

    private static Midpoint midpoint(Edge edge, int digits) {
        var dx = Interval.exact(edge.end().x().subtract(edge.start().x()), digits);
        var dy = Interval.exact(edge.end().y().subtract(edge.start().y()), digits);
        var circle = edge.circle();
        var ratio = circle.radiusSquared().interval(digits).divide(dx.square().add(dy.square())).sqrt();
        if (edge.direction() < 0) ratio = ratio.negate();
        return new Midpoint(circle.centreX(digits).add(dy.multiply(ratio)),
                circle.centreY(digits).subtract(dx.multiply(ratio)));
    }

    private static boolean near(Position a, Position b, BigDecimal tolerance) {
        return a.x().subtract(b.x()).abs().compareTo(tolerance) <= 0
                && a.y().subtract(b.y()).abs().compareTo(tolerance) <= 0;
    }
}
