package guru.interlis.validator.cli;

import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.header.XtfHeaderProbe;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferReader;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.DatasetRuleCoverage;
import guru.interlis.validation.DatasetScope;
import guru.interlis.validation.InputRole;
import guru.interlis.validation.ValidationPlan;
import guru.interlis.validation.host.PrimaryTopics;
import guru.interlis.validation.UncheckedRuleInfo;
import guru.interlis.validation.ValidationCoverage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Selects gaps that apply to values in this input, using the validator's rule report. */
final class ActiveCoverage {
    private final ValidationPlan validation;
    private final PrimaryTopics observed;

    List<String> primaryTopics() { return observed.names(); }

    private final List<UncheckedRuleInfo> planned;
    private final Set<UncheckedRuleInfo> applicable = new LinkedHashSet<>();

    ActiveCoverage(ValidationPlan validation) {
        this.validation = validation;
        this.observed = new PrimaryTopics(validation);
        this.planned = validation.uncheckedRules();
    }

    void observe(TransferReader reader, ValidationInput input, boolean explicitPrimary) {
        var plan = reader.transferPlan();
        var role = input.role();
        boolean requirePrimary = role == InputRole.PRIMARY && explicitPrimary;
        class InputObservation {
            private boolean selected;

            void accept(TransferEvent event, CancellationToken token) {
                if (event instanceof TransferEvent.StartTransfer transfer) {
                    if (!matchesHeader(input.header(), plan, transfer, reader)) {
                        throw new IllegalStateException("Transfer model declarations differ from the prepared header");
                    }
                    if (requirePrimary && transfer.models().stream()
                            .noneMatch(model -> validation.selectsPrimaryModel(model.model()))) {
                        throw new PrimaryModelMismatch("No declared transfer model matches the requested primary models");
                    }
                } else if (event instanceof TransferEvent.StartBasket basket) {
                    selected = observed.observe(role, basket);
                    if (requirePrimary && !selected) {
                        throw new PrimaryModelMismatch("Basket is outside the requested primary models");
                    }
                } else if (selected && !planned.isEmpty() && event instanceof TransferEvent.ObjectEvent object) {
                    collect(object.object().data(), token);
                }
            }
        }
        reader.observeEvents(new InputObservation()::accept);
    }

    private static boolean matchesHeader(XtfHeaderProbe.Header header, TransferPlan plan,
                                         TransferEvent.StartTransfer transfer, TransferReader reader) {
        var expected = header.models();
        var unmatched = new HashSet<>(expected.keySet());
        if (reader instanceof guru.interlis.xtf24.Xtf24Reader xtf) {
            if (!unmatched.equals(Set.copyOf(xtf.headerModelNames()))) return false;
            unmatched.removeAll(xtf.unresolvedHeaderModels());
        }
        for (var actual : transfer.models()) {
            var model = plan.model(actual.model()).orElseThrow();
            var name = model.name().declared().last();
            if (!header.xtf23() && !expected.containsKey(name) && !model.symbol().equals(model.name().canonical())) {
                // XTF 2.4 can decode the original wire name as the selected translated root.
                String original = plan.model(model.name().canonical()).orElseThrow().name().declared().last();
                var roots = plan.rootModels();
                if (roots.contains(model.symbol()) && roots.stream()
                        .map(root -> plan.model(root).orElseThrow())
                        .filter(root -> root.name().canonical().equals(model.name().canonical()))
                        .count() == 1) {
                    name = original;
                }
            }
            if (!unmatched.remove(name) || !actual.modelVersion().equals(expected.get(name))) {
                return false;
            }
        }
        return unmatched.isEmpty();
    }

    static final class PrimaryModelMismatch extends IllegalArgumentException {
        PrimaryModelMismatch(String message) {
            super(message);
        }
    }

    private void collect(TransferValue value, CancellationToken token) {
        token.throwIfCancellationRequested();
        switch (value) {
            case TransferValue.Structured structure -> {
                for (var rule : planned) {
                    if (rule.objectType().equals(structure.type()) && rule.slot().map(slot ->
                            hasValue(structure.values().get(slot), rule.depth())).orElse(true)) {
                        applicable.add(rule);
                    }
                }
                structure.values().values().forEach(child -> collect(child, token));
            }
            case TransferValue.Repeated repeated -> repeated.values().forEach(child -> collect(child, token));
            case TransferValue.InvalidGeometry geometry -> geometry.parts().forEach(part -> collect(part.value(), token));
            case TransferGeometry.Polyline line -> line.lineAttributes().ifPresent(child -> collect(child, token));
            case TransferGeometry.MultiPolyline multi -> multi.lines().forEach(child -> collect(child, token));
            case TransferGeometry.Surface surface -> {
                surface.shell().lines().forEach(child -> collect(child, token));
                surface.holes().forEach(ring -> ring.lines().forEach(child -> collect(child, token)));
            }
            case TransferGeometry.MultiSurface multi -> multi.surfaces().forEach(child -> collect(child, token));
            default -> { }
        }
    }

    private static boolean hasValue(TransferValue value, int depth) {
        if (depth == 0) return value != null && value != TransferValue.Undefined.INSTANCE;
        return value instanceof TransferValue.Repeated repeated
                && repeated.values().stream().anyMatch(child -> hasValue(child, depth - 1));
    }

    List<String> gaps(ValidationCoverage coverage, DatasetScope scope) {
        var gaps = new ArrayList<String>();
        applicable.forEach(rule -> gaps.add(describe(rule.reason(), rule.constraint())));
        for (var rule : coverage.datasetRules()) {
            if (rule.scopes() == 0) {
                continue;
            }
            if (rule.outcome() == DatasetRuleCoverage.Outcome.UNSUPPORTED) {
                var key = rule.rule();
                var plannedGap = planned.stream().filter(gap ->
                        gap.reason() == UncheckedRuleInfo.Reason.OUT_OF_SCOPE_GLOBAL
                                && gap.constraint().equals(key.declaration())
                                && gap.objectType().equals(key.applicationRoot())
                                && gap.slot().equals(key.slot())).findFirst();
                if (plannedGap.isPresent()) {
                    var gap = plannedGap.orElseThrow();
                    if (!applicable.contains(gap)) {
                        gaps.add(describe(gap.reason(), gap.constraint()));
                    }
                    continue;
                }
            }
            if (switch (rule.outcome()) {
                case UNSUPPORTED, UNSUPPORTED_VALUE_SEMANTICS, UNDETERMINED -> true;
                case NO_VIOLATION_IN_AVAILABLE_SCOPE -> scope == DatasetScope.SUPPLIED_DATASET;
                case VIOLATED -> rule.undecidedCandidates() > 0;
                default -> false;
            }) gaps.add((rule.outcome() == DatasetRuleCoverage.Outcome.VIOLATED
                    ? DatasetRuleCoverage.Outcome.UNDETERMINED : rule.outcome())
                    + " " + rule.rule().declaration().symbol().value());
        }
        for (var constraint : coverage.constraints()) {
            switch (constraint.status()) {
                case CHECKED, UNDEFINED_BY_DATA -> { }
                default -> gaps.add(describe(constraint.status(), constraint.constraint()));
            }
        }
        coverage.unsupportedValues().forEach(rule -> gaps.add("Unsupported value in " + rule.family()));
        coverage.missingRuntimeContext().forEach(rule -> gaps.add(rule.relationGap()
                .map(gap -> relationMessage(gap, rule.occurrences()))
                .orElseGet(() -> "Missing runtime context for " + rule.family())));
        coverage.incompleteContext().forEach(rule -> gaps.add("Incomplete context for " + rule.family()));
        return gaps;
    }

    private String describe(Enum<?> status, guru.interlis.model.SymbolRef constraint) {
        var missing = validation.missingFunctions(constraint);
        return status + " " + validation.declarationName(constraint)
                + (missing.isEmpty() ? "" : " (missing functions: " + String.join(", ",
                        missing.stream().map(Object::toString).toList()) + ")");
    }

    private static String relationMessage(ValidationCoverage.RelationGap gap, long occurrences) {
        var message = new StringBuilder("Undetermined CARDINALITY for ").append(gap.rule())
                .append(" (").append(occurrences).append(") ").append(gap.reason());
        var example = gap.example();
        example.source().ifPresent(source -> message.append(" | ").append(source.value()));
        example.basket().ifPresent(id -> message.append(" BID=").append(id.value()));
        example.tid().ifPresent(id -> message.append(" TID=").append(id.value()));
        example.oid().ifPresent(id -> message.append(" OID=").append(id.value()));
        return message.toString();
    }
}
