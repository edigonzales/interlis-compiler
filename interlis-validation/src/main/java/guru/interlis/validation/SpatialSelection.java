package guru.interlis.validation;

import guru.interlis.model.CollectionKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Session-local spatial selection. The streaming path retains handles, not the input BAG. */
final class SpatialSelection {
    private final GeometryEngine engine;
    private final GeometryEngine.SurfaceCandidates bounds;
    private final SymbolRef field;
    private final List<ObjectHandle> handles = new ArrayList<>();
    private final List<TransferValue> supplied;
    // Reuse the canonical payload already retained for navigation of a hit. Loading it again
    // would otherwise pin a fresh copy of the same geometry for every input point.
    private final java.util.Map<Integer, TransferValue.Structured> matched = new java.util.HashMap<>();
    private final LinkedHashMap<Integer, GeometryEngine.SurfaceIndex> prepared = new LinkedHashMap<>(16, .75f, true);
    private TransferGeometry.Coordinate last;
    private TransferValue.Repeated result;

    SpatialSelection(FunctionArguments args, int position, SymbolRef field, FunctionContext context) {
        this.field = field;
        engine = context.geometry().orElseThrow(SpatialSelection::unsupported);
        bounds = engine.surfaceCandidates().orElseThrow(SpatialSelection::unsupported);
        if (args.isObjectSet(position)) {
            supplied = null;
            args.forEachObject(position, member -> {
                var row = member.frame.dataset().orElseThrow().occurrence();
                if (row.embeddedLink() != null || !(member.attribute(field) instanceof TransferGeometry geometry)
                        || !bounds.add(handles.size(), geometry, member::checkpoint)) throw unsupported();
                handles.add(row.handle());
            });
        } else {
            if (!(args.value(position) instanceof TransferValue.Repeated bag)) throw unsupported();
            supplied = bag.values();
            for (int i = 0; i < supplied.size(); i++) {
                if (!(supplied.get(i) instanceof TransferValue.Structured row)
                        || !(context.attribute(row, field) instanceof TransferGeometry geometry)
                        || !bounds.add(i, geometry, context::checkpoint)) throw unsupported();
            }
        }
    }

    private static FunctionContext.Unavailable unsupported() {
        return new FunctionContext.Unavailable(EvaluationResult.Unsupported.INSTANCE);
    }

    TransferValue matches(TransferGeometry.Coordinate point, FunctionContext context) {
        if (point.equals(last)) return result;
        var data = context.frame.session().orElseThrow();
        var hits = new ArrayList<TransferValue>();
        for (int index : bounds.query(point, context::checkpoint)) {
            context.checkpoint();
            var preparedSurface = prepared.get(index);
            DatasetRuleContext.Occurrence member = null;
            if (preparedSurface == null) {
                FunctionContext source = context;
                TransferValue.Structured row;
                if (supplied == null) {
                    member = data.occurrence(handles.get(index));
                    row = member.data();
                    source = context.forOccurrence(member);
                } else row = (TransferValue.Structured) supplied.get(index);
                var geometry = (TransferGeometry) source.attribute(row, field);
                var input = source.geometryInput(row, field, geometry);
                preparedSurface = engine.prepareSurfaces(List.of(input), context::checkpoint)
                        .orElseThrow(SpatialSelection::unsupported);
                if (prepared.size() >= 32) prepared.pollFirstEntry();
                prepared.put(index, preparedSurface);
            }
            if (preparedSurface.covers(point, BigDecimal.ZERO, context::checkpoint).orElseThrow(SpatialSelection::unsupported)) {
                if (supplied != null) hits.add(supplied.get(index));
                else {
                    var hit = matched.get(index);
                    if (hit == null) {
                        if (member == null) member = data.occurrence(handles.get(index));
                        hit = member.data();
                        matched.put(index, hit);
                        data.functions.origins.put(hit, member);
                    }
                    hits.add(hit);
                }
            }
        }
        last = point;
        result = new TransferValue.Repeated(CollectionKind.BAG, hits);
        return result;
    }
}
