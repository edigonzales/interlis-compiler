package guru.interlis.transfer;

import guru.interlis.model.Cardinality;
import guru.interlis.model.CollectionKind;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.EffectiveMember;
import guru.interlis.model.EffectiveMemberOrigin;
import guru.interlis.model.GeometryKind;
import guru.interlis.model.GeometryType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.NumericType;
import guru.interlis.model.OidRule;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.SnapshotMismatchException;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TopicSymbol;
import guru.interlis.model.TypeRef;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static guru.interlis.transfer.TransferTestSchemas.compile;
import static guru.interlis.transfer.TransferTestSchemas.compileInline;
import static guru.interlis.transfer.TransferTestSchemas.fixture;
import static guru.interlis.transfer.TransferTestSchemas.ref;
import static guru.interlis.transfer.TransferTestSchemas.survey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferPlannerContractTest {
    @Test
    void projectsCanonicalOriginalsForIdenticalDirectSiblingAndSkippedImports() {
        for (var edition : List.of("2.3", "2.4")) {
            for (var scenario : List.of("identical", "direct", "siblings", "skipped")) {
                String parentModel = scenario.equals("siblings") ? "FirstLang" : "Common";
                String parentType = scenario.equals("siblings") ? "FirstLang.FirstT.FirstC" : "Common.BaseT.BaseC";
                String childModel = scenario.equals("identical") ? "Common" : "OtherLang";
                String childType = scenario.equals("identical") ? "Common.BaseT.BaseC" : "OtherLang.OtherT.OtherC";
                var schema = compileInline("Child", """
                        INTERLIS %s;
                        MODEL Common AT "https://example.org" VERSION "1" =
                          TOPIC BaseT = CLASS BaseC = keyValue: TEXT; END BaseC; END BaseT;
                        END Common.
                        MODEL FirstLang AT "https://example.org" VERSION "1" TRANSLATION OF Common ["1"] =
                          TOPIC FirstT = CLASS FirstC = cle: TEXT; END FirstC; END FirstT;
                        END FirstLang.
                        MODEL OtherLang AT "https://example.org" VERSION "1" TRANSLATION OF %s ["1"] =
                          TOPIC OtherT = CLASS OtherC = clave: TEXT; END OtherC; END OtherT;
                        END OtherLang.
                        MODEL ParentM AT "https://example.org" VERSION "1" =
                          IMPORTS %s;
                          TOPIC LocalT = CLASS LocalC EXTENDS %s = END LocalC; END LocalT;
                        END ParentM.
                        MODEL Child AT "https://example.org" VERSION "1" TRANSLATION OF ParentM ["1"] =
                          IMPORTS %s;
                          TOPIC LocalT = CLASS LocalC EXTENDS %s = END LocalC; END LocalT;
                        END Child.
                        """.formatted(edition, scenario.equals("skipped") ? "FirstLang" : "Common",
                        parentModel, parentType, childModel, childType));
                var originalName = QualifiedName.of("Common", "BaseT", "BaseC");
                var original = ref(schema, "Common", "BaseT", "BaseC");
                var local = ref(schema, "Child", "LocalT", "LocalC");
                var childBase = ref(schema, childType.split("\\."));
                for (var names : TransferPlanner.Names.values()) {
                    var plan = assertInstanceOf(TransferPlanningResult.Ready.class, TransferPlanner.plan(schema, names),
                            edition + " " + scenario + " " + names).plan();
                    assertEquals(Optional.of(childBase), plan.object(local).orElseThrow().baseType());
                    assertEquals(ref(schema, "Common", "BaseT", "BaseC", "keyValue"),
                            plan.object(local).orElseThrow().slots().getFirst().name().canonical());
                    var paths = new java.util.LinkedHashSet<>(List.of("Common.BaseT.BaseC", parentType, childType));
                    if (scenario.equals("skipped")) paths.add("FirstLang.FirstT.FirstC");
                    for (var path : paths) {
                        var segments = path.split("\\.");
                        var declared = QualifiedName.of(segments);
                        var symbol = ref(schema, segments);
                        var name = plan.object(symbol).orElseThrow().name();
                        assertEquals(original, name.canonical());
                        assertEquals(original, plan.canonicalSymbol(symbol));
                        assertEquals(declared, name.declared());
                        assertEquals(names == TransferPlanner.Names.ORIGINAL ? originalName : declared, name.transfer());
                    }
                }
            }
        }
    }

    @Test
    void selectingTheDataModelKeepsTheValidationViewInTheSchemaOnly() {
        for (var edition : List.of("2.3", "2.4")) {
            var schema = compileInline("Checks", """
                    INTERLIS %s;
                    MODEL SourceData AT "https://example.org" VERSION "1" =
                      TOPIC Data = CLASS Item = label : TEXT; END Item; END Data;
                    END SourceData.
                    MODEL Checks AT "https://example.org" VERSION "1" =
                      IMPORTS SourceData;
                      VIEW TOPIC Output = DEPENDS ON SourceData.Data;
                        VIEW Copy PROJECTION OF src~SourceData.Data.Item; = ALL OF src; END Copy;
                      END Output;
                    END Checks.
                    """.formatted(edition));
            var data = ref(schema, "SourceData");
            var checks = ref(schema, "Checks");
            var view = ref(schema, "Checks", "Output", "Copy");
            var names = TransferPlanner.Names.ORIGINAL;
            var plan = assertInstanceOf(TransferPlanningResult.Ready.class,
                    TransferPlanner.plan(schema, names, List.of(data))).plan();
            assertSame(schema, plan.schema());
            assertEquals(List.of(checks), schema.rootModels());
            assertEquals(List.of(data), plan.rootModels());
            assertTrue(plan.model(checks).isEmpty());
            assertTrue(plan.object(view).isEmpty());
            assertTrue(plan.object(ref(schema, "SourceData", "Data", "Item")).isPresent());
            assertInstanceOf(TransferPlanningResult.Unsupported.class, TransferPlanner.plan(schema));
            assertThrows(IllegalArgumentException.class, () -> TransferPlanner.plan(schema, names, List.of(view)));
            assertThrows(IllegalArgumentException.class, () -> TransferPlanner.plan(schema, names, List.of()));
        }
    }

    @Test
    void abstractViewsDoNotBlockTransferOfConcreteClasses() {
        for (var edition : List.of("2.3", "2.4")) {
            var text = """
                    INTERLIS %s;
                    MODEL M AT "https://example.org" VERSION "1" =
                      TOPIC Data = CLASS Item = label : TEXT; END Item; END Data;
                      VIEW TOPIC Output = DEPENDS ON Data;
                        VIEW Base (ABSTRACT) PROJECTION OF src~M.Data.Item; = ALL OF src; END Base;
                        VIEW Local (TRANSIENT) EXTENDS Base = END Local;
                      END Output;
                    END M.
                    """.formatted(edition);
            var schema = compileInline("M", text);
            var plan = ready(schema);
            var item = ref(schema, "M", "Data", "Item");
            assertEquals(List.of(item), plan.topic(ref(schema, "M", "Data")).orElseThrow().objectTypes());
            assertEquals(List.of(), plan.topic(ref(schema, "M", "Output")).orElseThrow().objectTypes());
            assertEquals(List.of("label"), slotNames(plan.object(item).orElseThrow()));
            assertTrue(plan.object(ref(schema, "M", "Output", "Base")).isEmpty());
            assertTrue(plan.object(ref(schema, "M", "Output", "Local")).isEmpty());
            var concrete = compileInline("M", text.replace("Local (TRANSIENT)", "Local"));
            var unsupported = assertInstanceOf(TransferPlanningResult.Unsupported.class,
                    TransferPlanner.plan(concrete, TransferPlanner.Names.DECLARED));
            assertEquals(List.of(new TransferPlanningResult.Issue(QualifiedName.of("M", "Output", "Local"),
                    TransferPlanningResult.Feature.VIEW)), unsupported.issues());
        }
    }

    @Test
    void projectsEffectiveMemberOrderAndOriginAcrossTheImportClosure() throws IOException {
        var schema = survey();
        var snapshot = schema.snapshotId();
        var fingerprint = schema.fingerprint();
        var graph = schema.semanticGraph();
        var plan = ready(schema);

        var survey = ref(schema, "Survey");
        var base = ref(schema, "Base");
        var data = ref(schema, "Survey", "Data");
        var common = ref(schema, "Base", "Common");
        var building = ref(schema, "Survey", "Data", "Building");
        var baseBuilding = ref(schema, "Base", "Common", "BaseBuilding");
        var ownerLink = ref(schema, "Survey", "Data", "OwnerLink");

        assertEquals(List.of(survey), plan.rootModels());
        assertEquals(List.of(data), plan.model(survey).orElseThrow().topics());
        assertEquals(List.of(common), plan.model(base).orElseThrow().topics());
        var model = plan.model(survey).orElseThrow();
        assertEquals(LanguageVersion.ILI24, model.languageVersion());
        assertEquals("1.0", model.modelVersion());
        assertEquals("http://www.interlis.ch/xtf/2.4/Survey", model.xmlNamespace());
        var topic = plan.topic(data).orElseThrow();
        assertEquals(survey, topic.model());
        assertEquals(List.of(common), topic.dependencies());
        assertEquals(List.of(building, ownerLink), topic.objectTypes());

        var object = plan.object(building).orElseThrow();
        assertEquals(SymbolKind.CLASS, object.kind());
        assertEquals(Optional.of(baseBuilding), object.baseType());
        assertEquals(Optional.of(data), object.topic());
        assertEquals(List.of("height", "label", "ownerName"), slotNames(object));
        var members = object.slots().stream().map(TransferSlot::member).toList();
        assertEquals(List.of(0, 1, 2), members.stream().map(EffectiveMember::position).toList());
        assertEquals(List.of(EffectiveMemberOrigin.OVERRIDDEN, EffectiveMemberOrigin.INHERITED,
                EffectiveMemberOrigin.LOCAL), members.stream().map(EffectiveMember::origin).toList());
        assertEquals(List.of(true, false, false), members.stream().map(EffectiveMember::overridden).toList());
        assertEquals(List.of(building.symbol()), members.getFirst().inheritancePath());
        assertEquals(List.of(baseBuilding.symbol(), building.symbol()), members.get(1).inheritancePath());
        var height = assertInstanceOf(AttributeSlot.class, object.slots().getFirst());
        assertEquals(Optional.of(ref(schema, "Base", "Common", "BaseBuilding", "height").symbol()),
                height.attribute().overrides());
        assertEquals(Cardinality.of(0, 1), height.cardinality());
        assertInstanceOf(NumericType.class, plan.type(height.effectiveType()).known().orElseThrow());

        var uuid = ref(schema, "INTERLIS", "UUIDOID");
        assertEquals(plan.topic(common).orElseThrow().oidRules(), object.oidRules());
        assertEquals(Optional.of(uuid.symbol()), object.oidRules().getFirst().domain());
        assertTrue(plan.symbol(uuid).known().isPresent());
        assertTrue(plan.model(ref(schema, "INTERLIS")).isEmpty());
        var association = plan.object(ownerLink).orElseThrow();
        assertEquals(SymbolKind.ASSOCIATION, association.kind());
        assertEquals(List.of("building", "ownerRole"), slotNames(association));
        var ownerRole = assertInstanceOf(RoleSlot.class, association.slots().get(1)).role();
        assertEquals(List.of(baseBuilding.symbol()), ownerRole.targetRoots());
        assertEquals(Cardinality.exactly(1), ownerRole.cardinality());
        assertTrue(ownerRole.external());

        assertThrows(UnsupportedOperationException.class, () -> plan.rootModels().clear());
        assertThrows(UnsupportedOperationException.class, () -> topic.objectTypes().clear());
        assertThrows(UnsupportedOperationException.class, () -> object.slots().clear());
        assertSame(graph, schema.semanticGraph());
        assertEquals(snapshot, schema.snapshotId());
        assertEquals(snapshot, plan.snapshotId());
        assertEquals(fingerprint, schema.fingerprint());
        assertEquals(fingerprint, plan.schemaFingerprint());
    }

    @Test
    void retainsStructureListsAssociationRolesAndExactGeometryFromTheReferenceModel() throws IOException {
        var schema = compile("Reference23", fixture("reference/iox/ili23/Reference23.ili"));
        var plan = ready(schema);
        var records = ref(schema, "Reference23", "Records");
        var detail = ref(schema, "Reference23", "Records", "Detail");
        var parent = ref(schema, "Reference23", "Records", "Parent");
        var item = ref(schema, "Reference23", "Records", "Item");
        var link = ref(schema, "Reference23", "Records", "ParentLink");
        var parcel = ref(schema, "Reference23", "Records", "Parcel");
        var model = plan.model(ref(schema, "Reference23")).orElseThrow();
        assertEquals(LanguageVersion.ILI23, model.languageVersion());
        assertEquals("2026-11-06", model.modelVersion());
        assertEquals("http://www.interlis.ch/INTERLIS2.3", model.xmlNamespace());
        assertEquals(List.of(parent, item, link, parcel), plan.topic(records).orElseThrow().objectTypes());

        var structure = plan.object(detail).orElseThrow();
        assertEquals(SymbolKind.STRUCTURE, structure.kind());
        assertFalse(structure.transferable());
        assertEquals(List.of("description"), slotNames(structure));
        var itemObject = plan.object(item).orElseThrow();
        assertEquals(List.of("code", "details"), slotNames(itemObject));
        var details = assertInstanceOf(AttributeSlot.class, itemObject.slots().get(1));
        var list = assertInstanceOf(CollectionType.class, plan.type(details.effectiveType()).known().orElseThrow());
        assertEquals(CollectionKind.LIST, list.collectionKind());
        assertEquals(Cardinality.unboundedFrom(0), details.cardinality());
        var element = assertInstanceOf(StructureValueType.class,
                plan.type(new TypeRef(plan.snapshotId(), list.elementType())).known().orElseThrow());
        assertEquals(List.of(detail.symbol()), element.targetRoots());

        var association = plan.object(link).orElseThrow();
        assertEquals(List.of("parent", "children"), slotNames(association));
        var children = assertInstanceOf(RoleSlot.class, association.slots().get(1)).role();
        assertEquals(List.of(item.symbol()), children.targetRoots());
        assertEquals(Cardinality.unboundedFrom(0), children.cardinality());

        var shape = assertInstanceOf(AttributeSlot.class, plan.object(parcel).orElseThrow().slots().getFirst());
        var area = assertInstanceOf(GeometryType.class, plan.type(shape.effectiveType()).known().orElseThrow());
        assertEquals(GeometryKind.AREA, area.geometryKind());
        assertEquals(List.of(ref(schema, "INTERLIS", "STRAIGHTS").symbol(), ref(schema, "INTERLIS", "ARCS").symbol()),
                area.lineForms());
        assertTrue(area.withoutOverlaps());
        var tolerance = assertInstanceOf(GeometryType.Explicit.class, area.overlap().orElseThrow()).value();
        assertEquals("0.01", tolerance.lexeme());
        assertEquals(new BigDecimal("0.01"), tolerance.exactValue());
    }

    @Test
    void keepsDeclaredTransferAndCanonicalNamesSeparateForTranslations() {
        var schema = compileInline("Target", """
                INTERLIS 2.3;
                MODEL Source AT "https://example.interlis.ch" VERSION "1.0" =
                  TOPIC T = CLASS A = a : TEXT*10; END A; END T;
                END Source.
                MODEL Target (de) AT "https://example.interlis.ch" VERSION "1.0" TRANSLATION OF Source ["1.0"] =
                  TOPIC U = CLASS B = b : TEXT*10; END B; END U;
                END Target.
                """);
        var originalPlan = ready(schema);
        var declaredPlan = assertInstanceOf(TransferPlanningResult.Ready.class,
                TransferPlanner.plan(schema, TransferPlanner.Names.DECLARED)).plan();
        var translatedRef = ref(schema, "Target", "U", "B");
        var originalRef = ref(schema, "Source", "T", "A");
        var original = originalPlan.object(translatedRef).orElseThrow();
        var declared = declaredPlan.object(translatedRef).orElseThrow();
        assertNotEquals(originalRef, translatedRef);
        assertEquals(translatedRef, original.symbol());
        assertEquals(new TransferName(QualifiedName.of("Target", "U", "B"), QualifiedName.of("Source", "T", "A"),
                originalRef), original.name());
        assertEquals(new TransferName(QualifiedName.of("Target", "U", "B"), QualifiedName.of("Target", "U", "B"),
                originalRef), declared.name());
        assertEquals(new TransferName(QualifiedName.of("Target", "U", "B", "b"),
                QualifiedName.of("Source", "T", "A", "a"), ref(schema, "Source", "T", "A", "a")),
                original.slots().getFirst().name());
        assertEquals(QualifiedName.of("Target", "U", "B", "b"), declared.slots().getFirst().name().transfer());
        assertEquals(originalPlan.schemaFingerprint(), declaredPlan.schemaFingerprint());
    }

    @Test
    void retainsSeparateBasketOidRulesAndDeferredDomainAlternatives() {
        var schema = compileInline("GenericExample", """
                INTERLIS 2.4;
                MODEL GenericExample AT "https://example.org" VERSION "1" =
                  DOMAIN BasketId = OID TEXT*20; ObjectId = OID TEXT*20;
                         G (GENERIC) = COORD NUMERIC, NUMERIC;
                         A = COORD 0..100,0..100; B = COORD 200..300,200..300;
                  CONTEXT Default = G = A OR B;
                  TOPIC T =
                    BASKET OID AS BasketId; OID AS ObjectId;
                    DEFERRED GENERICS G;
                    CLASS C = NO OID; p: G; END C;
                  END T;
                  TOPIC U = CLASS D = END D; END U;
                END GenericExample.
                """);
        var plan = ready(schema);
        var topic = plan.topic(ref(schema, "GenericExample", "T")).orElseThrow();
        assertEquals(List.of(true, false), topic.oidRules().stream().map(OidRule::basket).toList());
        assertEquals(List.of(ref(schema, "GenericExample", "BasketId").symbol(),
                ref(schema, "GenericExample", "ObjectId").symbol()), topic.oidRules().stream()
                .map(rule -> rule.domain().orElseThrow()).toList());
        var rules = plan.object(ref(schema, "GenericExample", "T", "C")).orElseThrow().oidRules();
        assertEquals(1, rules.size());
        assertFalse(rules.getFirst().basket());
        assertEquals(Optional.empty(), rules.getFirst().domain());
        assertEquals(List.of(), plan.object(ref(schema, "GenericExample", "U", "D")).orElseThrow().oidRules());

        assertEquals(List.of(new TopicSymbol.GenericBinding(ref(schema, "GenericExample", "G").symbol(),
                List.of(ref(schema, "GenericExample", "A").symbol(), ref(schema, "GenericExample", "B").symbol()),
                List.of(ref(schema, "GenericExample", "Default").symbol()), TopicSymbol.BindingState.DEFERRED)),
                topic.genericBindings());
    }

    @Test
    void rejectsReferencesFromAnotherRevisionBeforeLookingUpTheId() throws IOException {
        var source = fixture("models/legacy23.ili");
        var schema = compile("Legacy", source);
        var foreignSchema = compile("Legacy", new SourceText(source.id(), new SourceRevision(2), source.text()));
        var plan = ready(schema);
        var foreignPlan = ready(foreignSchema);
        var item = ref(schema, "Legacy", "Data", "Item");
        var foreignItem = ref(foreignSchema, "Legacy", "Data", "Item");
        assertNotEquals(plan.snapshotId(), foreignPlan.snapshotId());
        assertEquals(List.of("label", "count"), slotNames(plan.object(item).orElseThrow()));
        assertThrows(SnapshotMismatchException.class, () -> plan.object(foreignItem));
        assertThrows(SnapshotMismatchException.class,
                () -> plan.object(new SymbolRef(foreignPlan.snapshotId(), item.symbol())));
        assertThrows(SnapshotMismatchException.class, () -> plan.symbol(foreignItem));
        assertThrows(SnapshotMismatchException.class, () -> plan.topic(ref(foreignSchema, "Legacy", "Data")));
        assertThrows(SnapshotMismatchException.class, () -> plan.model(ref(foreignSchema, "Legacy")));
        var foreignCount = assertInstanceOf(AttributeSlot.class, foreignPlan.object(foreignItem).orElseThrow()
                .slots().get(1));
        assertThrows(SnapshotMismatchException.class, () -> plan.type(foreignCount.effectiveType()));
    }

    private static TransferPlan ready(CompiledSchema schema) {
        return assertInstanceOf(TransferPlanningResult.Ready.class, TransferPlanner.plan(schema)).plan();
    }

    private static List<String> slotNames(ObjectDescriptor object) {
        return object.slots().stream().map(slot -> slot.name().declared().last()).toList();
    }
}
