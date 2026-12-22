package guru.interlis.validation;

import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.ConstraintSymbol;
import guru.interlis.model.ViewSymbol;

import java.util.List;

/** Bound execution information for a virtual view in one schema. */
record ViewPlan(ViewSymbol view, ViewSymbol.Formation formation, List<ViewSymbol> inheritance,
                List<AttributeSymbol> eagerAttributes, List<ConstraintSymbol> constraints) {
    ViewPlan {
        inheritance = List.copyOf(inheritance);
        eagerAttributes = List.copyOf(eagerAttributes);
        constraints = List.copyOf(constraints);
    }
}
