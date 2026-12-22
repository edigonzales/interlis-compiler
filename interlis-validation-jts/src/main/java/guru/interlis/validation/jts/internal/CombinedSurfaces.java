package guru.interlis.validation.jts.internal;

import guru.interlis.transfer.TransferGeometry;
import guru.interlis.validation.DataLocation;
import guru.interlis.validation.GeometryEngine;
import guru.interlis.validation.GeometryWitness;
import guru.interlis.validation.ValidationCode;
import guru.interlis.validation.ValidationLimitException;
import org.locationtech.jts.algorithm.locate.IndexedPointInAreaLocator;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.union.CascadedPolygonUnion;
import org.locationtech.jts.operation.union.UnionStrategy;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static guru.interlis.validation.GeometryEngine.Check.*;
import static guru.interlis.validation.jts.internal.TransferGeometryAdapter.*;

/** Conservative mutual XY coverage. No snapping to the model grid or repair of invalid inputs. */
public final class CombinedSurfaces implements GeometryEngine.SurfaceUnion {
    private static final GeometryFactory FACTORY = new GeometryFactory();
    private static final Position ZERO = new Position(BigDecimal.ZERO, BigDecimal.ZERO);
    private final List<Face> surfaces = new ArrayList<>();
    private final Envelope extent = new Envelope();
    private final DataLocation scope;
    private final List<GeometryEngine.Input> inputs;
    private GeometryEngine.SurfaceIndex originalIndex;
    private boolean arcs;
    private Approximation prepared;

    private CombinedSurfaces(List<GeometryEngine.Input> inputs) {
        this.inputs = List.copyOf(inputs);
        scope = new DataLocation(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                inputs.isEmpty() ? Optional.empty() : inputs.getFirst().location().objectType(), List.of());
    }

    /** Validates original curved rings before any polygonal interpolation. */
    public static Optional<GeometryEngine.SurfaceUnion> prepare(List<GeometryEngine.Input> inputs, Runnable visit) {
        var result = new CombinedSurfaces(inputs);
        var control = new GeometryEngine.Control(visit, ignored -> { });
        for (var input : inputs) {
            visit.run();
            if (input.partial()) return Optional.empty();
            var value = new TransferGeometryAdapter(input, control, ZERO).read();
            if (value.check() != VALID || value.surfaces().isEmpty() || value.threeDimensional()
                    || new CurveValidity(input, control).check(value) != VALID) return Optional.empty();
            for (var surface : value.surfaces()) {
                var shell = result.outline(surface.shell(), visit);
                var holes = surface.holes().stream().map(hole -> result.outline(hole, visit)).toList();
                result.surfaces.add(new Face(shell, holes));
            }
        }
        return Optional.of(result);
    }

    @Override public GeometryEngine.Check spatiallyEquals(GeometryEngine.SurfaceUnion other, BigDecimal tolerance,
                                                          GeometryEngine.Control control) {
        if (tolerance.signum() < 0) throw new IllegalArgumentException("Negative distance");
        if (!(other instanceof CombinedSurfaces that)) return UNSUPPORTED;
        var visit = control.visit();
        visit.run();
        if (surfaces.isEmpty() || that.surfaces.isEmpty()) {
            return surfaces.isEmpty() == that.surfaces.isEmpty() ? VALID : INVALID;
        }
        double limit = tolerance.doubleValue();
        if (!Double.isFinite(limit) || tolerance.signum() > 0 && limit == 0) return NUMERICALLY_UNDETERMINED;
        // Bounding boxes can disprove equality even before either union has been built.
        if (outside(that, limit, control) || that.outside(this, limit, control)) return INVALID;
        if (limit == 0 && (arcs || that.arcs)) return NUMERICALLY_UNDETERMINED;
        for (int level = 0; level < 3; level++) {
            visit.run();
            double error = limit / (20 << (level * 3));
            try {
                var a = approximation(error, visit);
                var b = that.approximation(error, visit);
                if (a == null || b == null) continue;
                double margin = a.error + b.error;
                int quadrants = 16 << (2 * level);
                double inner = limit - margin;
                var aInner = a.buffer(inner, quadrants, visit);
                var bInner = b.buffer(inner, quadrants, visit);
                if (aInner.covers(b.area) && bInner.covers(a.area)) return VALID;
                // Compensate for inscribed chords of round buffer joins as well as the input arcs.
                double outer = (limit + margin) / Math.cos(Math.PI / (2 * quadrants));
                if (mismatch(a.area, b.buffer(outer, quadrants, visit), control)
                        || that.mismatch(b.area, a.buffer(outer, quadrants, visit), control)) return INVALID;
                if (level == 0 && (uncoveredVertex(that, bInner, tolerance, control)
                        || that.uncoveredVertex(this, aInner, tolerance, control))) return INVALID;
            } catch (TopologyException ambiguous) {
                // A finer polygonal approximation can resolve contacts between arcs.
            }
        }
        return NUMERICALLY_UNDETERMINED;
    }

    // Only test original vertices in the uncertainty band. A point farther than the exact tolerance
    // from every opposing surface proves inequality without a finer union of the entire dataset.
    private boolean uncoveredVertex(CombinedSurfaces other, Geometry inner, BigDecimal tolerance,
                                    GeometryEngine.Control control) {
        var locator = new IndexedPointInAreaLocator(inner);
        var squared = tolerance.multiply(tolerance);
        for (var input : inputs) {
            var parts = input.value() instanceof TransferGeometry.MultiSurface multi
                    ? multi.surfaces() : List.of((TransferGeometry.Surface) input.value());
            for (var surface : parts) {
                for (var line : surface.shell().lines()) {
                    for (var part : line.parts()) {
                        for (var segment : part.segments()) {
                            control.visit().run();
                            var point = segment.end();
                            var x = point.ordinates().get(0).exactValue();
                            var y = point.ordinates().get(1).exactValue();
                            if (locator.locate(new Coordinate(x.doubleValue(), y.doubleValue())) != Location.EXTERIOR) continue;
                            if (other.originalIndex == null) {
                                other.originalIndex = IndexedSurfaces.prepare(other.inputs, control.visit()).orElse(null);
                                if (other.originalIndex == null) return false;
                            }
                            if (!other.originalIndex.covers(point, squared, control.visit()).orElse(true)) {
                                report(input.location(), x, y, control, GeometryWitness.Kind.VERTEX);
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean outside(CombinedSurfaces other, double limit, GeometryEngine.Control control) {
        var box = new Envelope(other.extent);
        box.expandBy(limit);
        if (box.covers(extent)) return false;
        for (var surface : surfaces) {
            for (var point : surface.shell()) {
                control.visit().run();
                if (!box.covers(point.x(), point.y())) {
                    report(scope, BigDecimal.valueOf(point.x()), BigDecimal.valueOf(point.y()), control, GeometryWitness.Kind.VERTEX);
                    return true;
                }
            }
        }
        return false;
    }

    private boolean mismatch(Geometry candidate, Geometry expanded, GeometryEngine.Control control) {
        control.visit().run();
        if (expanded.covers(candidate)) return false;
        var difference = candidate.difference(expanded);
        if (difference.isEmpty()) return false;
        var point = difference.getInteriorPoint().getCoordinate();
        report(scope, BigDecimal.valueOf(point.x), BigDecimal.valueOf(point.y), control, GeometryWitness.Kind.OUTSIDE_BOUNDARY);
        return true;
    }

    private static void report(DataLocation location, BigDecimal x, BigDecimal y,
                               GeometryEngine.Control control, GeometryWitness.Kind kind) {
        var witness = new GeometryWitness(kind, x, y);
        control.findings().accept(new GeometryEngine.Finding(location, List.of(), ValidationCode.GEOMETRY_BOUNDARY_MISMATCH,
                "Combined surface extends beyond the comparison tolerance.", List.of(), Optional.of(witness)));
    }

    private Approximation approximation(double error, Runnable visit) {
        if (prepared != null && prepared.error <= error) return prepared;
        var polygons = new ArrayList<Geometry>(surfaces.size());
        for (var surface : surfaces) {
            visit.run();
            var holes = new LinearRing[surface.holes().size()];
            for (int i = 0; i < holes.length; i++) holes[i] = ring(surface.holes().get(i), error, visit);
            var polygon = FACTORY.createPolygon(ring(surface.shell(), error, visit), holes);
            if (!polygon.isValid()) return null;
            polygons.add(polygon);
        }
        visit.run();
        var area = CascadedPolygonUnion.union(polygons, new UnionStrategy() {
            @Override public boolean isFloatingPrecision() { return true; }
            @Override public Geometry union(Geometry a, Geometry b) {
                visit.run();
                return OverlayNGRobust.overlay(a, b, OverlayNG.UNION);
            }
        });
        visit.run();
        if (area.isEmpty() || !area.isValid()) return null;
        prepared = new Approximation(area, arcs ? error : 0);
        return prepared;
    }

    // Discard validity graphs, exact circle equations and occurrence paths after validating each input.
    private record Face(Vertex[] shell, List<Vertex[]> holes) { }
    private record Vertex(double x, double y, Arc arc) { }

    private Vertex[] outline(Ring ring, Runnable visit) {
        var vertices = new Vertex[ring.segments().size()];
        int i = 0;
        for (var edge : ring.segments()) {
            visit.run();
            var curve = edge.curve();
            extent.expandToInclude(curve.envelope());
            var start = curve.start();
            var arc = curve instanceof CircularArc circle ? new Arc(circle) : null;
            arcs |= arc != null;
            vertices[i++] = new Vertex(start.x(), start.y(), arc);
        }
        return vertices;
    }

    // Interpolate shared arcs in a canonical direction so adjacent faces use bit-identical chords.
    private record Arc(double x, double y, double dx, double dy, double radius, double sweep, boolean reverse) {
        Arc(CircularArc arc) {
            this(arc, arc.start().x() > arc.end().x()
                    || arc.start().x() == arc.end().x() && arc.start().y() > arc.end().y());
        }

        Arc(CircularArc arc, boolean reverse) {
            this(reverse ? arc.end() : arc.start(), arc, reverse);
        }

        Arc(CurveSegment.Point start, CircularArc arc, boolean reverse) {
            this(start.x(), start.y(), start.exactX().subtract(arc.center().exactX()).doubleValue(),
                    start.exactY().subtract(arc.center().exactY()).doubleValue(), arc.radius(),
                    reverse ? -arc.sweep() : arc.sweep(), reverse);
        }

        void append(List<Coordinate> coords, double error, Runnable visit) {
            // Sagitta r*(1-cos(theta/2)) = 2*r*sin(theta/4)^2.
            double step = 4 * Math.asin(Math.sqrt(Math.min(1, error / (2 * radius))));
            int count = (int) Math.ceil(Math.abs(sweep) / step);
            if (count > 1_000_000) throw new ValidationLimitException("Arc exceeds the comparison subdivision budget");
            for (int i = 1; i < count; i++) {
                visit.run();
                double angle = sweep * ((reverse ? count - i : i) / (double) count);
                double half = Math.sin(angle / 2);
                double cosineMinusOne = -2 * half * half;
                double sine = Math.sin(angle);
                coords.add(new Coordinate(x + Math.fma(cosineMinusOne, dx, -sine * dy),
                        y + Math.fma(cosineMinusOne, dy, sine * dx)));
            }
        }
    }

    private static LinearRing ring(Vertex[] ring, double error, Runnable visit) {
        var coords = new ArrayList<Coordinate>(ring.length + 1);
        for (var point : ring) {
            visit.run();
            coords.add(new Coordinate(point.x, point.y));
            if (point.arc != null) point.arc.append(coords, error, visit);
        }
        coords.add(coords.getFirst().copy());
        return FACTORY.createLinearRing(coords.toArray(Coordinate[]::new));
    }

    // Bound retained buffers independently of the number of callers and distinct tolerance values.
    private static final class Approximation {
        final Geometry area;
        final double error;
        private double radius;
        private int segments;
        private Geometry expanded;

        Approximation(Geometry area, double error) {
            this.area = area;
            this.error = error;
        }

        Geometry buffer(double distance, int quadrants, Runnable visit) {
            visit.run();
            if (distance == 0) return area;
            if (expanded == null || radius != distance || segments != quadrants) {
                var parameters = new BufferParameters(quadrants);
                parameters.setSimplifyFactor(0);
                expanded = BufferOp.bufferOp(area, distance, parameters);
                radius = distance;
                segments = quadrants;
                visit.run();
            }
            return expanded;
        }
    }
}
