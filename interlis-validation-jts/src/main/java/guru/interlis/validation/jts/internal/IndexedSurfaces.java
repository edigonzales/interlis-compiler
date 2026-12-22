package guru.interlis.validation.jts.internal;

import guru.interlis.transfer.TransferGeometry;
import guru.interlis.validation.GeometryEngine;
import guru.interlis.validation.jts.internal.CurveSegment.Point;
import guru.interlis.validation.jts.internal.CurveValidity.SurfaceLocator;
import guru.interlis.validation.jts.internal.TransferGeometryAdapter.Position;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Optional;

import static guru.interlis.validation.jts.internal.CurvePointLocation.Position.*;

/** One shared local coordinate origin and conservative bounds for all candidate surfaces. */
public final class IndexedSurfaces implements GeometryEngine.SurfaceIndex {
    // Correlated filters commonly return just one surface. Avoid a tree per point.
    private STRtree tree;
    private SurfaceLocator single;
    private final Position origin;
    private BigDecimal lastLimit;
    private double radius;

    private IndexedSurfaces(Position origin) {
        this.origin = origin;
    }

    public static Optional<GeometryEngine.SurfaceIndex> prepare(List<GeometryEngine.Input> surfaces, Runnable visit) {
        var control = new GeometryEngine.Control(visit, ignored -> { });
        Position origin = null;
        for (var input : surfaces) {
            visit.run();
            if (input.partial() || !(input.value() instanceof TransferGeometry.Surface
                    || input.value() instanceof TransferGeometry.MultiSurface)) return Optional.empty();
            origin = TransferGeometryAdapter.coverageOrigin(input.value(), origin, visit);
        }
        var index = new IndexedSurfaces(origin == null ? new Position(BigDecimal.ZERO, BigDecimal.ZERO) : origin);
        for (var input : surfaces) {
            var value = new TransferGeometryAdapter(input, control, index.origin).read();
            if (value.surfaces().isEmpty()
                    || new CurveValidity(input, control).check(value) != GeometryEngine.Check.VALID) return Optional.empty();
            for (var surface : value.surfaces()) {
                var locator = new SurfaceLocator(surface);
                var bounds = locator.bounds(visit);
                if (bounds == null || bounds.isNull()) return Optional.empty();
                if (surfaces.size() == 1 && value.surfaces().size() == 1) index.single = locator;
                else {
                    if (index.tree == null) index.tree = new STRtree();
                    index.tree.insert(bounds, locator);
                }
            }
        }
        visit.run();
        if (index.tree != null) index.tree.build();
        return Optional.of(index);
    }

    @Override
    public Optional<Boolean> covers(TransferGeometry.Coordinate coordinate, BigDecimal toleranceSquared, Runnable visit) {
        visit.run();
        if (toleranceSquared.signum() < 0) throw new IllegalArgumentException("Negative squared tolerance");
        if (coordinate.ordinates().size() < 2) return Optional.empty();
        var position = new Position(coordinate);
        var point = Point.exact(position.x().subtract(origin.x()), position.y().subtract(origin.y()));
        // Expand outwards at both conversions. Only the candidate search uses doubles.
        if (!toleranceSquared.equals(lastLimit)) {
            radius = Math.nextUp(toleranceSquared.sqrt(MathContext.DECIMAL128).doubleValue());
            lastLimit = toleranceSquared;
        }
        if (!Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !Double.isFinite(radius)) return Optional.empty();
        var box = new Envelope(Math.nextDown(Math.nextDown(point.x()) - radius),
                Math.nextUp(Math.nextUp(point.x()) + radius), Math.nextDown(Math.nextDown(point.y()) - radius),
                Math.nextUp(Math.nextUp(point.y()) + radius));
        boolean uncertain = false;
        if (tree == null && (single == null || !single.bounds(visit).intersects(box))) return Optional.of(false);
        for (var hit : tree == null ? List.of(single) : tree.query(box)) {
            visit.run();
            var surface = (SurfaceLocator) hit;
            var location = surface.locate(point, visit);
            if (location == INSIDE || location == BOUNDARY) return Optional.of(true);
            uncertain |= location == UNDETERMINED;
            if (toleranceSquared.signum() == 0) continue;
            for (var ring : surface.boundaries()) {
                if (!ring.bounds(visit).intersects(box)) continue;
                var candidates = ring.boundary().size() < CurvePointLocation.MIN_INDEXED_RING_SIZE
                        ? ring.boundary() : ring.candidates(box, visit);
                for (var item : candidates) {
                    visit.run();
                    var edge = CurvePointLocation.PreparedRing.segment(item).curve();
                    if (!edge.envelope().intersects(box)) continue;
                    if (edge instanceof CircularArc arc) {
                        var close = near(arc, point, toleranceSquared, visit);
                        if (close.orElse(false)) return Optional.of(true);
                        uncertain |= close.isEmpty();
                    } else if (near(edge.start(), edge.end(), point, toleranceSquared)) {
                        return Optional.of(true);
                    }
                }
            }
        }
        return uncertain ? Optional.empty() : Optional.of(false);
    }

    private static Optional<Boolean> near(CircularArc arc, Point point, BigDecimal limit, Runnable visit) {
        for (int digits = Interval.INITIAL_DIGITS; digits <= Interval.MAX_DIGITS; digits *= 2) {
            visit.run();
            var distance = arc.distanceSquared(point, digits);
            if (distance.high().compareTo(limit) <= 0) return Optional.of(true);
            if (distance.low().compareTo(limit) > 0) return Optional.of(false);
        }
        return Optional.empty();
    }

    // Exact projection on the closed straight segment, without division or square roots.
    private static boolean near(Point start, Point end, Point point, BigDecimal limit) {
        var dx = end.exactX().subtract(start.exactX());
        var dy = end.exactY().subtract(start.exactY());
        var x = point.exactX().subtract(start.exactX());
        var y = point.exactY().subtract(start.exactY());
        var projection = x.multiply(dx).add(y.multiply(dy));
        if (projection.signum() <= 0) return x.pow(2).add(y.pow(2)).compareTo(limit) <= 0;
        var length = dx.pow(2).add(dy.pow(2));
        if (projection.compareTo(length) >= 0) {
            return x.subtract(dx).pow(2).add(y.subtract(dy).pow(2)).compareTo(limit) <= 0;
        }
        return x.multiply(dy).subtract(y.multiply(dx)).pow(2).compareTo(limit.multiply(length)) <= 0;
    }
}
