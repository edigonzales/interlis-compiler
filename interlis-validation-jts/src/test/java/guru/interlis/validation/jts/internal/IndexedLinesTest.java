package guru.interlis.validation.jts.internal;

import guru.interlis.execution.CancellationReason;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.model.GeometryKind;
import guru.interlis.model.GeometryType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.Origin;
import guru.interlis.model.TypeId;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferGeometry.*;
import guru.interlis.validation.DataLocation;
import guru.interlis.validation.GeometryEngine;
import guru.interlis.validation.jts.JtsGeometryEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static guru.interlis.validation.GeometryEngine.Check.*;
import static guru.interlis.validation.jts.internal.TransferGeometryAdapterTest.point;
import static org.junit.jupiter.api.Assertions.*;

class IndexedLinesTest {
    private static final BigDecimal MM2 = new BigDecimal("0.002");
    private static final Runnable VISIT = () -> { };

    @Test
    void includesExactlyTwoMillimetresOnBothAxesAndBothEndsInEitherDirection() {
        var a = point("2587249.734", "1224157.525");
        var b = point("2588981.084", "1224691.970");
        var index = prepare(line(a, b));
        assertEquals(VALID, index.covers(input(line(b, a)), VISIT));
        var offset = input(line(point("2588981.086", "1224691.972"), point("2587249.736", "1224157.527")));
        assertEquals(INVALID, index.covers(offset, VISIT));
        assertEquals(VALID, index.coversWithTolerance(offset, MM2, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(input(line(a, point("2588981.087", "1224691.970"))), MM2, VISIT));
        assertThrows(IllegalArgumentException.class, () -> index.coversWithTolerance(offset, MM2.negate(), VISIT));
    }

    @Test
    void preservesSegmentationInnerRingsAndReferenceIdentity() {
        var a = point("0", "0");
        var b = point("10", "0");
        var c = point("3", "3");
        var d = point("5", "3");
        var square = new Surface(ring(a, b, point("10", "10"), point("0", "10")),
                List.of(ring(c, d, point("5", "5"), point("3", "5"))));
        var index = prepare(square);
        var inner = input(line(d, c));
        assertEquals(VALID, index.coversWithTolerance(inner, MM2, VISIT));
        var both = input(new MultiPolyline(List.of(line(a, b), line(c, d))));
        assertEquals(VALID, index.covers(both, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(both, MM2, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(input(line(a, point("5", "0"))), MM2, VISIT));
        assertEquals(INVALID, prepare().covers(inner, VISIT));
        assertThrows(OperationCancelledException.class, () -> index.covers(inner,
                () -> { throw new OperationCancelledException(CancellationReason.USER_REQUESTED); }));
    }

    @Test
    void exactHitInAnotherLineCannotMaskASingleFuzzyMatch() {
        var a = point("0", "0");
        var b = point("1", "0");
        var c = point("2", "0");
        var target = input(path(a, b, c));
        assertEquals(INVALID, prepare(line(a, b), line(b, c)).coversWithTolerance(target, MM2, VISIT));
        assertEquals(VALID, prepare(line(a, b), path(a, b, c)).coversWithTolerance(target, MM2, VISIT));
        var shifted = path(point("0", "0.002"), point("1", "0.002"), point("2", "0.002"));
        assertEquals(VALID, prepare(line(a, b), shifted).coversWithTolerance(target, MM2, VISIT));
    }

    @Test
    void comparesTheOriginalArcAndItsHalfSweepWithoutTessellation() {
        var start = point("5", "0");
        var end = point("-5", "0");
        var index = prepare(arc(start, point("0", "5"), end));
        assertEquals(VALID, index.covers(input(arc(end, point("3", "4"), start)), VISIT));
        assertEquals(VALID, index.coversWithTolerance(input(arc(point("-5", "0.001"),
                point("3", "4.001"), point("5", "0.001"))), MM2, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(input(arc(start, point("0", "-5"), end)), MM2, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(input(arc(start, point("0", "5.003"), end)), MM2, VISIT));
        assertEquals(INVALID, index.coversWithTolerance(input(line(start, end)), MM2, VISIT));
        assertTrue(JtsGeometryEngine.standard().prepareLines(List.of(input(line(start, start))), VISIT).isEmpty());
    }

    private static GeometryEngine.LineIndex prepare(TransferGeometry... lines) {
        return JtsGeometryEngine.standard().prepareLines(java.util.Arrays.stream(lines)
                .map(IndexedLinesTest::input).toList(), VISIT).orElseThrow();
    }

    private static GeometryEngine.Input input(TransferGeometry value) {
        var kind = value instanceof Surface ? GeometryKind.SURFACE
                : value instanceof MultiPolyline ? GeometryKind.MULTIPOLYLINE : GeometryKind.POLYLINE;
        var type = new GeometryType(new TypeId("geometry"), new Origin.PredefinedOrigin(LanguageVersion.ILI24, "geometry"),
                kind, List.of(), Optional.empty(), Optional.empty(), false, false, Optional.empty());
        var location = new DataLocation(Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), List.of());
        return new GeometryEngine.Input(value, type, location, LanguageVersion.ILI24,
                Optional.of(new BigDecimal("0.001")), Optional.empty(), false);
    }

    private static Ring ring(Coordinate a, Coordinate b, Coordinate c, Coordinate d) {
        return new Ring(List.of(new Polyline(List.of(new CurvePart(a,
                List.of(new Straight(b), new Straight(c), new Straight(d), new Straight(a)))))));
    }

    private static Polyline path(Coordinate a, Coordinate b, Coordinate c) {
        return new Polyline(List.of(new CurvePart(a, List.of(new Straight(b), new Straight(c)))));
    }

    private static Polyline line(Coordinate start, Coordinate end) {
        return new Polyline(List.of(new CurvePart(start, List.of(new Straight(end)))));
    }

    private static Polyline arc(Coordinate start, Coordinate support, Coordinate end) {
        return new Polyline(List.of(new CurvePart(start, List.of(new Arc(support, end, Optional.empty())))));
    }
}
