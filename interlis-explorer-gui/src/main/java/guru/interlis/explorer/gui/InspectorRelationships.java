package guru.interlis.explorer.gui;

import guru.interlis.explorer.DuckDbStore;
import guru.interlis.explorer.DuckDbStore.StoredObject;
import guru.interlis.explorer.ObjectRelationships.Association;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferValue.Reference;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

record InspectorRelationships(Map<Reference, Long> targets, List<Association> associations, boolean limited) {
    private static final int RELATIONSHIP_LIMIT = 100;
    static final InspectorRelationships EMPTY = new InspectorRelationships(Map.of(), List.of(), false);

    static InspectorRelationships read(TransferPlan plan, DuckDbStore store, StoredObject selected)
            throws SQLException {
        plan.object(selected.object().data().type()).orElseThrow();
        var result = store.relationships(selected, RELATIONSHIP_LIMIT);
        return new InspectorRelationships(result.targets(), result.associations(), result.limited());
    }
}
