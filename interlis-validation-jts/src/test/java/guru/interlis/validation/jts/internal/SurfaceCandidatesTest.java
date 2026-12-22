package guru.interlis.validation.jts.internal;

import guru.interlis.transfer.TransferGeometry.*;
import guru.interlis.validation.jts.JtsGeometryEngine;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static guru.interlis.validation.jts.internal.TransferGeometryAdapterTest.point;
import static org.junit.jupiter.api.Assertions.*;

class SurfaceCandidatesTest {
    private static final Runnable VISIT = () -> {};

    @Test void boundsIncludeSharedEdgesAndPreserveOccurrencesAndCurves() {
        var index = JtsGeometryEngine.standard().surfaceCandidates().orElseThrow();
        assertTrue(index.add(0, square(0), VISIT));
        assertTrue(index.add(1, new MultiSurface(List.of(square(1), square(2))), VISIT));
        assertTrue(index.add(2, square(0), VISIT));
        var a = point("10", "1");
        var b = point("10", "-1");
        var arc = new CurvePart(a, List.of(new Arc(point("9", "0"), b, Optional.empty()), new Straight(a)));
        assertTrue(index.add(3, new Surface(new Ring(List.of(new Polyline(List.of(arc)))), List.of()), VISIT));
        assertEquals(List.of(0, 1, 2, 3), index.query(point("1", "0.5"), VISIT));
        assertEquals(List.of(1, 3), index.query(point("2", "1"), VISIT));
        assertEquals(List.of(3), index.query(point("9", "0"), VISIT));
        assertThrows(IllegalStateException.class, () ->
                index.query(point("1", "0.5"), () -> { throw new IllegalStateException(); }));
    }

    private static Surface square(int x) {
        var a = point(Integer.toString(x), "0");
        var b = point(Integer.toString(x + 1), "0");
        var c = point(Integer.toString(x + 1), "1");
        var d = point(Integer.toString(x), "1");
        var part = new CurvePart(a, List.of(new Straight(b), new Straight(c), new Straight(d), new Straight(a)));
        return new Surface(new Ring(List.of(new Polyline(List.of(part)))), List.of());
    }
}
