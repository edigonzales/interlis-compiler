package guru.interlis.validation.jts;

import guru.interlis.transfer.TransferGeometry;
import guru.interlis.validation.GeometryEngine;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

import java.util.ArrayList;
import java.util.List;

/** Conservative XY bounds only. Curved shells bypass pruning to avoid missing arc extrema. */
final class SurfaceEnvelopes implements GeometryEngine.SurfaceCandidates {
    private final STRtree tree = new STRtree();
    private final List<Integer> curved = new ArrayList<>();

    @Override public boolean add(int ordinal, TransferGeometry value, Runnable checkpoint) {
        var surfaces = switch (value) {
            case TransferGeometry.Surface single -> List.of(single);
            case TransferGeometry.MultiSurface multi -> multi.surfaces();
            default -> List.<TransferGeometry.Surface>of();
        };
        var box = new Envelope();
        for (var surface : surfaces) {
            for (var line : surface.shell().lines()) {
                for (var part : line.parts()) {
                    if (!extend(box, part.start())) return false;
                    for (var segment : part.segments()) {
                        checkpoint.run();
                        if (segment instanceof TransferGeometry.Arc) {
                            curved.add(ordinal);
                            return true;
                        }
                        if (!extend(box, segment.end())) return false;
                    }
                }
            }
        }
        if (box.isNull()) return false;
        tree.insert(box, ordinal);
        return true;
    }

    private static boolean extend(Envelope box, TransferGeometry.Coordinate position) {
        if (position.ordinates().size() < 2) return false;
        double x = position.ordinates().get(0).exactValue().doubleValue();
        double y = position.ordinates().get(1).exactValue().doubleValue();
        if (!Double.isFinite(x) || !Double.isFinite(y)) return false;
        box.expandToInclude(x, y);
        return true;
    }

    @Override public List<Integer> query(TransferGeometry.Coordinate point, Runnable checkpoint) {
        var box = new Envelope();
        if (!extend(box, point)) throw new IllegalArgumentException("Expected finite XY");
        var hits = new ArrayList<>(curved);
        tree.query(box, item -> {
            checkpoint.run();
            hits.add((Integer) item);
        });
        hits.sort(null);
        return hits;
    }
}
