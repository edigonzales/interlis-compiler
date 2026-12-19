package guru.interlis.validation;

import guru.interlis.model.LanguageVersion;
import guru.interlis.model.SymbolId;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferValue.Reference;
import guru.interlis.transfer.TransferEvent.StartBasket;
import guru.interlis.model.SymbolRef;
import java.util.ArrayList;
import java.util.HashSet;

import java.util.List;

import static guru.interlis.transfer.TransferReader.XtfEncoding.XTF23;

/** Resolves a reference against the sealed occurrence index. */
final class ReferenceResolver {
    private final ValidationPlan plan;
    private final IdentityIndex identities;
    private final DatasetObjectStore objects;
    private final DatasetMetadata metadata;

    ReferenceResolver(ValidationPlan plan, IdentityIndex identities, DatasetObjectStore objects,
                      DatasetMetadata metadata) {
        this.plan = plan;
        this.identities = identities;
        this.objects = objects;
        this.metadata = metadata;
    }

    Result resolve(DatasetMetadata.Basket source, Reference reference, List<SymbolId> allowedRoots, boolean external) {
        var candidates = switch (reference.target()) {
            case TransferId tid -> identities.temporaryTarget(source.handle().input(), tid.value());
            case ObjectOid oid -> {
                var identity = StableIdentity.bind(source.input().namespaces(), oid.value());
                yield identities.stableTarget(identity.namespace(), identity.value());
            }
        };
        return switch (candidates) {
            case IdentityIndex.Missing ignored -> Missing.OPEN;
            case IdentityIndex.Ambiguous conflict -> new Ambiguous(conflict.first(), conflict.second());
            case IdentityIndex.Found candidate -> check(source, reference, allowedRoots, external, candidate.handle());
        };
    }

    private Result check(DatasetMetadata.Basket source, Reference reference, List<SymbolId> allowedRoots,
                         boolean external, ObjectHandle handle) {
        var target = objects.getHeader(handle);
        var descriptor = plan.transferPlan().object(target.type()).orElseThrow();
        if (!ModelValueRules.specializes(plan, descriptor, allowedRoots)) {
            return new InvalidTarget(handle, Reason.TYPE);
        }
        boolean sameBasket = source.handle().ordinal() == target.basket();
        var sourceBasket = source.event();
        var targetBid = reference.targetBasket().orElse(null);
        if (!sameBasket) {
            if (!external || descriptor.topic().filter(topic -> !topicReachable(sourceBasket, topic)).isPresent()) {
                return new InvalidTarget(handle, Reason.BASKET);
            }
            if (targetBid == null) {
                var sourceTopic = plan.transferPlan().topic(sourceBasket.topic()).orElseThrow();
                if (plan.transferPlan().model(sourceTopic.model()).orElseThrow().languageVersion() == LanguageVersion.ILI23) {
                    return new InvalidTarget(handle, Reason.MISSING_TARGET_BID);
                }
            }
        }
        if (targetBid != null) {
            var basket = sameBasket ? source : metadata.basket(target.basket());
            if (!matchesBasket(source, targetBid, basket)) {
                return new InvalidTarget(handle, Reason.BASKET);
            }
        }
        return new Found(handle);
    }

    private static boolean matchesBasket(DatasetMetadata.Basket source, BasketId requested,
                                         DatasetMetadata.Basket target) {
        var expected = requested.value();
        var actual = target.event().id().value();
        if (source.input().xtfEncoding().orElse(null) == XTF23
                && expected.indexOf(':') >= 0 && actual.indexOf(':') >= 0) {
            return source.handle().input() == target.handle().input() && expected.equals(actual)
                    || StableIdentity.bind(source.input().namespaces(), expected)
                            .equals(StableIdentity.bind(target.input().namespaces(), actual));
        }
        return expected.equals(actual);
    }

    private boolean topicReachable(StartBasket source, SymbolRef target) {
        var allowed = new HashSet<SymbolRef>();
        var active = new ArrayList<>(source.additionalTopics());
        active.addFirst(source.topic());
        for (var ref : active) {
            var topic = plan.transferPlan().topic(ref);
            while (topic.isPresent()) {
                var current = topic.orElseThrow();
                allowed.add(current.symbol());
                allowed.addAll(current.dependencies());
                topic = current.baseTopic().flatMap(plan.transferPlan()::topic);
            }
        }
        var candidate = plan.transferPlan().topic(target);
        while (candidate.isPresent()) {
            var current = candidate.orElseThrow();
            if (allowed.contains(current.symbol())) {
                return true;
            }
            candidate = current.baseTopic().flatMap(plan.transferPlan()::topic);
        }
        return false;
    }

    sealed interface Result permits Found, Missing, Ambiguous, InvalidTarget { }

    record Found(ObjectHandle target) implements Result { }

    enum Missing implements Result { OPEN, CLOSED }

    record Ambiguous(ObjectHandle first, ObjectHandle second) implements Result { }

    record InvalidTarget(ObjectHandle target, Reason reason) implements Result { }

    enum Reason { TYPE, BASKET, MISSING_TARGET_BID }
}
