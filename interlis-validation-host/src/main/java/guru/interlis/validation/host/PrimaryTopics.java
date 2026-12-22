package guru.interlis.validation.host;

import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.validation.InputRole;
import guru.interlis.validation.ValidationPlan;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Single-session basket observer. Topic names are resolved once per distinct selected topic. */
public final class PrimaryTopics {
    private final ValidationPlan plan;
    private final Set<SymbolRef> observed = new LinkedHashSet<>();

    public PrimaryTopics(ValidationPlan plan) { this.plan = Objects.requireNonNull(plan); }

    /** Records empty baskets and explicit extensions too. Returns whether this is a selected primary basket. */
    public boolean observe(InputRole role, TransferEvent.StartBasket basket) {
        if (role != InputRole.PRIMARY || !plan.selectsPrimaryBasket(basket)) return false;
        observed.add(basket.topic());
        observed.addAll(basket.additionalTopics());
        return true;
    }

    /** Immutable snapshot in first occurrence order. */
    public List<String> names() {
        return observed.stream().map(topic -> plan.declarationName(topic).toString()).distinct().toList();
    }
}
