package guru.interlis.validation.jts;

import guru.interlis.validation.GeometryEngine;

import java.util.List;
import java.util.Optional;

/** Explicit entry point for JVM geometry validation using LocationTech JTS. */
public final class JtsGeometryEngine implements GeometryEngine {
    private static final JtsGeometryEngine STANDARD = new JtsGeometryEngine();

    private JtsGeometryEngine() { }

    /** Returns the shared stateless engine. Prepared geometries belong to the caller's session. */
    public static JtsGeometryEngine standard() {
        return STANDARD;
    }

    @Override public Optional<SurfaceCandidates> surfaceCandidates() {
        return Optional.of(new SurfaceEnvelopes());
    }

    @Override public Optional<SurfaceIndex> prepareSurfaces(List<Input> surfaces, Runnable checkpoint) {
        return guru.interlis.validation.jts.internal.IndexedSurfaces.prepare(surfaces, checkpoint);
    }

    @Override public Optional<LineIndex> prepareLines(List<Input> references, Runnable checkpoint) {
        return guru.interlis.validation.jts.internal.IndexedLines.prepare(references, checkpoint);
    }

    @Override public Optional<SurfaceUnion> prepareSurfaceUnion(List<Input> inputs, Runnable checkpoint) {
        return guru.interlis.validation.jts.internal.CombinedSurfaces.prepare(inputs, checkpoint);
    }

    @Override public Check checkValue(Input input, Control control) {
        return guru.interlis.validation.jts.internal.CurveChecks.check(input, control);
    }

    @Override public Measurement measure(Measure operation, Input input, Control control) {
        return guru.interlis.validation.jts.internal.CurveChecks.measure(operation, input, control);
    }

    @Override public Check checkCoverage(Source source, CoveragePurpose purpose, Control control) {
        return guru.interlis.validation.jts.internal.CurveChecks.coverage(source, purpose, control);
    }
}
