package guru.interlis.validation;

import guru.interlis.model.Modifier;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.TopicSymbol;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.ViewSymbol;
import guru.interlis.transfer.TransferEvent;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class SubjectSelection {
    private final ValidationPlan plan;
    private final Set<SymbolRef> topics;
    private final Set<SymbolRef> viewTopics;

    SubjectSelection(ValidationPlan plan, List<SymbolRef> validationModels) {
        this.viewTopics = validationModels.stream()
                .map(root -> (ModelSymbol) plan.symbol(root.symbol()).orElseThrow())
                .flatMap(model -> model.members().stream())
                .map(id -> plan.symbol(id).orElseThrow())
                .filter(symbol -> symbol instanceof TopicSymbol && symbol.header().has(Modifier.VIEW))
                .map(symbol -> plan.ref(symbol.id())).collect(Collectors.toUnmodifiableSet());
        this.plan = plan;
        this.topics = plan.rootModels().stream()
                .flatMap(model -> plan.transferPlan().model(model).orElseThrow().topics().stream())
                .collect(Collectors.collectingAndThen(Collectors.toCollection(LinkedHashSet::new),
                        Collections::unmodifiableSet));
    }

    Set<SymbolRef> rootTopics() {
        return topics;
    }

    boolean selects(InputRole role, TransferEvent.StartBasket basket) {
        return role == InputRole.PRIMARY && (selectsTopic(basket.topic())
                || basket.additionalTopics().stream().anyMatch(this::selectsTopic));
    }

    boolean selectsView(ViewSymbol view) {
        return view.owner().map(plan::ref).filter(topic -> viewTopics.contains(topic) || selectsTopic(topic)).isPresent();
    }

    boolean selectsTopic(SymbolRef topic) {
        var current = plan.transferPlan().topic(topic);
        while (current.isPresent()) {
            var descriptor = current.orElseThrow();
            if (topics.contains(descriptor.symbol())) {
                return true;
            }
            current = descriptor.baseTopic().flatMap(plan.transferPlan()::topic);
        }
        return false;
    }
}
