package guru.interlis.model.calculation;

import guru.interlis.model.Cardinality;
import guru.interlis.model.CardinalityUpper;

/** Multiplicity of one navigation from a participant, before any preceding collection steps. */
public final class AssociationCardinalities {
    private AssociationCardinalities() {}

    /** In an n-ary association one participant leaves the other combinations unconstrained. */
    public static Cardinality participants(int arity, Cardinality opposite) {
        return arity == 2 ? opposite : Cardinality.unboundedFrom(0);
    }

    /** Each binary participant pair can have several distinct association occurrences. */
    public static Cardinality links(int arity, Cardinality opposite, Cardinality perPair) {
        if (arity != 2) return Cardinality.unboundedFrom(0);
        var upper = opposite.upper() instanceof CardinalityUpper.Finite a
                && perPair.upper() instanceof CardinalityUpper.Finite b
                ? new CardinalityUpper.Finite(a.value().multiply(b.value())) : CardinalityUpper.unbounded();
        return new Cardinality(opposite.lower().multiply(perPair.lower()), upper);
    }
}
