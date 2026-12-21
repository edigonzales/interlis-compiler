package guru.interlis.explorer;

import guru.interlis.execution.CancellationToken;
import guru.interlis.explorer.QueryCursor.Kind;
import guru.interlis.model.*;
import guru.interlis.transfer.TransferPlan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Logical model listings. No data or physical table names are involved. */
final class IqlCatalog {
    record Column(String name, Kind kind) {}
    record Table(List<Column> columns, List<List<Object>> rows) {
        Table {
            columns = List.copyOf(columns);
            rows = List.copyOf(rows);
        }
    }

    private final IqlModel model;
    private final TransferPlan plan;
    private final CancellationToken cancellation;
    private final List<List<Object>> rows = new ArrayList<>();

    IqlCatalog(IqlModel model, CancellationToken cancellation) {
        this.model = model;
        this.plan = model.plan();
        this.cancellation = cancellation;
    }

    private static Column text(String name) { return new Column(name, Kind.TEXT); }
    private static Column number(String name) { return new Column(name, Kind.NUMBER); }
    private static Column flag(String name) { return new Column(name, Kind.BOOLEAN); }

    private void row(Object... cells) {
        cancellation.throwIfCancellationRequested();
        rows.add(Collections.unmodifiableList(Arrays.asList(cells)));
    }

    Table describe(IqlSyntax.Catalog command) {
        var columns = switch (command.listing()) {
            case MODELS -> models();
            case TOPICS -> topics();
            case CLASSES -> objects(SymbolKind.CLASS);
            case STRUCTURES -> objects(SymbolKind.STRUCTURE);
            case ASSOCIATIONS -> objects(SymbolKind.ASSOCIATION);
            case VIEWS -> views();
            case DOMAINS -> domains();
        };
        return new Table(columns, rows);
    }

    private List<Column> models() {
        for (var entry : plan.models()) {
            if (!model.includes(entry.name().declared())) continue;
            long classes = plan.objects().stream().filter(o -> o.kind() == SymbolKind.CLASS
                    && o.model().equals(entry.symbol())).count();
            row(entry.name().declared().toString(), entry.languageVersion().literal(), entry.modelVersion(),
                    plan.rootModels().contains(entry.symbol()), entry.topics().size(), classes);
        }
        return List.of(text("name"), text("language_version"), text("model_version"), flag("is_root"),
                number("topic_count"), number("class_count"));
    }

    private List<Column> topics() {
        for (var topic : plan.topics()) {
            var name = topic.name().declared();
            if (!model.includes(name)) continue;
            row(name.last(), name.segments().getFirst(), name.toString(), topic.abstractTopic(),
                    topic.baseTopic().flatMap(plan::topic).map(t -> t.name().declared().toString()).orElse(null));
        }
        return List.of(text("name"), text("model"), text("qualified_name"), flag("abstract"), text("base_topic"));
    }

    private List<Column> objects(SymbolKind kind) {
        for (var object : plan.objects()) {
            var name = object.name().declared();
            if (object.kind() != kind || !model.visible(name)) continue;
            var base = object.baseType().flatMap(plan::object).map(t -> t.name().declared().toString()).orElse(null);
            row(name.last(), name.segments().getFirst(), topic(name), name.toString(),
                    object.modifiers().contains(Modifier.ABSTRACT), base, IqlModel.attributes(object).size(),
                    object.transferable());
        }
        return List.of(text("name"), text("model"), text("topic"), text("qualified_name"),
                flag("abstract"), text(kind == SymbolKind.CLASS ? "base_class" : "base_type"),
                number("attribute_count"), flag("transferable"));
    }

    private static String topic(QualifiedName name) {
        return name.segments().size() == 3 ? name.segments().get(1) : null;
    }

    private List<Column> views() {
        for (var entry : model.declarations(ViewSymbol.class)) {
            var name = entry.name();
            if (!model.visible(name)) continue;
            var view = entry.symbol();
            var bound = model.bindView(name, view);
            String kind = switch (view.formation().orElse(null)) {
                case ViewSymbol.Projection ignored -> "PROJECTION";
                case ViewSymbol.Join ignored -> "JOIN";
                case ViewSymbol.Union ignored -> "UNION";
                case ViewSymbol.Aggregation ignored -> "AGGREGATION";
                case ViewSymbol.Inspection ignored -> "INSPECTION";
                case null -> null;
            };
            String base = null;
            if (view.formation().orElse(null) instanceof ViewSymbol.Projection projection) {
                var basis = (ViewSymbol.Base) plan.schema().semanticGraph().symbol(projection.base()).orElseThrow();
                base = plan.object(new SymbolRef(plan.snapshotId(), basis.target()))
                        .map(t -> t.name().declared().toString()).orElse(null);
            }
            row(name.last(), name.toString(), kind, base, bound.isPresent(),
                    bound.map(v -> v.shape().slots().size()).orElse(null));
        }
        return List.of(text("name"), text("qualified_name"), text("view_kind"), text("base_class"),
                flag("queryable"), number("attribute_count"));
    }

    private List<Column> domains() {
        for (var entry : model.declarations(DomainSymbol.class)) {
            var name = entry.name();
            if (!model.visible(name)) continue;
            var domain = entry.symbol();
            row(name.last(), name.segments().getFirst(), topic(name), name.toString(),
                    model.domainType(domain).kind().name(), domain.mandatory(), domain.generic());
        }
        return List.of(text("name"), text("model"), text("topic"), text("qualified_name"), text("type"),
                flag("mandatory"), flag("generic"));
    }
}
