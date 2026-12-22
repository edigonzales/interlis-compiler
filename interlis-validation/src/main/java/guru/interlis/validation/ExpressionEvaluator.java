package guru.interlis.validation;

import guru.interlis.model.BinaryExpression;
import guru.interlis.model.BinaryOperator;
import guru.interlis.model.CollectionType;
import guru.interlis.model.DefinedExpression;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.FormattedType;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.FunctionSymbol;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.SymbolValueExpression;
import guru.interlis.model.NumericType;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.RoleSymbol;
import guru.interlis.model.ObjectArgumentType;
import guru.interlis.model.UnaryOperator;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.ObjectSetExpression;
import guru.interlis.model.PathExpression;
import guru.interlis.model.PathIndex;
import guru.interlis.model.PathStep;
import guru.interlis.model.SymbolId;
import guru.interlis.model.TypeKind;
import guru.interlis.model.UnaryExpression;
import guru.interlis.model.UndefinedExpression;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferValue;

import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.ArrayList;
import java.util.Map;
import java.util.OptionalInt;

import guru.interlis.validation.EvaluationResult.*;

final class ExpressionEvaluator {
    enum Family { BOOLEAN, TEXT, NUMBER, ENUM, COORDINATE, FORMATTED, UNDEFINED, OTHER }

    record Comparison(Family family, Map<List<String>, Integer> enumOrder) { }
    private final ExpressionProgram program;

    ExpressionEvaluator(ExpressionProgram program) {
        this.program = program;
    }

    EvaluationResult evaluate(EvaluationFrame context) {
        if (!program.snapshot().equals(context.plan().snapshotId())) {
            throw new IllegalArgumentException("Expression and evaluation frame belong to different snapshots");
        }
        return evaluate(program.root(), context);
    }

    EvaluationResult evaluateKey(EvaluationFrame frame) {
        return program.expression() instanceof PathExpression path ? readPath(path, frame, true) : evaluate(frame);
    }

    private EvaluationResult evaluate(ExpressionId id, EvaluationFrame context) {
        context.visit().run();
        var constant = program.constants().get(id);
        if (constant != null) {
            return constant;
        }
        return switch (program.nodes().get(id)) {
            case PathExpression path -> readPath(path, context, false);
            case FunctionCallExpression call -> function(call, context);
            case SymbolValueExpression symbol -> symbolValue(symbol, context);
            case DefinedExpression defined -> switch (evaluate(defined.operand(), context)) {
                case Known _, KnownNumber _ -> bool(true);
                case KnownObjects objects -> !objects.firstTwo().get().isEmpty() ? bool(true)
                        : objects.blocked().<EvaluationResult>map(blocked -> blocked).orElseGet(() -> bool(false));
                case UndefinedByData _ -> bool(false);
                case EvaluationResult result -> result;
            };
            case UnaryExpression unary -> unary(unary, evaluate(unary.operand(), context));
            case BinaryExpression binary -> binary(binary, context);
            default -> throw new IllegalStateException("Invalid compiled local expression");
        };
    }

    private EvaluationResult symbolValue(SymbolValueExpression expression, EvaluationFrame frame) {
        var plan = frame.plan();
        var id = new SymbolRef(plan.snapshotId(), plan.canonical(expression.target()));
        var parameter = plan.bindings().parameters().get(id);
        return parameter == null ? MissingContext.PARAMETER : value(parameter, false, frame);
    }

    private EvaluationResult function(FunctionCallExpression call, EvaluationFrame frame) {
        var plan = frame.plan();
        var invoker = plan.invoker(call.id());
        if (invoker != null && invoker.resultKey() != null && frame.session().isPresent()) {
            var results = frame.session().orElseThrow().functions.results;
            var cached = results.get(invoker.resultKey());
            if (cached != null) return cached;
            var result = function(call, frame, invoker);
            if (!(result instanceof BlockedByViolation)) results.put(invoker.resultKey(), result);
            return result;
        }
        return function(call, frame, invoker);
    }

    private EvaluationResult function(FunctionCallExpression call, EvaluationFrame frame, FunctionInvoker invoker) {
        var plan = frame.plan();
        boolean supplied = invoker != null;
        var function = supplied ? invoker.declaration()
                : (FunctionSymbol) call.targetFunction().flatMap(plan::symbol).orElseThrow();
        var standard = supplied ? null : StandardFunctions.bind(function).orElse(null);
        boolean legacyArea = !call.argumentPaths().isEmpty()
                && (!supplied || program.nodes().get(call.children().getFirst()) instanceof ObjectSetExpression)
                && guru.interlis.model.internal.LegacyAreaFunctions.matches(function,
                function.owner().flatMap(plan::symbol).orElse(null), id -> plan.effectiveType(id).orElse(null));
        if (standard == StandardFunctions.GEOMETRY_LENGTH || standard == StandardFunctions.GEOMETRY_AREA) {
            var child = call.children().getFirst();
            var result = evaluate(child, frame);
            if (!(result instanceof Known known)) {
                return result;
            }
            var type = plan.effectiveType(program.nodes().get(child).typeId()).orElseThrow();
            if (!(type instanceof guru.interlis.model.GeometryType geometryType)
                    || !(known.value() instanceof TransferGeometry geometry)) {
                return Unsupported.INSTANCE;
            }
            return geometryMeasure(standard, geometry, geometryType, function, frame, known, program.nodes().get(child));
        }
        if (legacyArea || standard == StandardFunctions.AREAS || standard == StandardFunctions.AREAS_WITHOUT_GAPS) {
            var engine = plan.bindings().geometry();
            var paths = GeometrySelection.bind(call, plan);
            if (engine.isEmpty() || paths.isEmpty()) {
                return Unsupported.INSTANCE;
            }
            var selection = paths.orElseThrow();
            var geometry = engine.orElseThrow();
            var evidence = new ArrayList<GeometryEvidence>(1);
            var control = new GeometryEngine.Control(frame.visit(), finding -> {
                if (evidence.isEmpty()) {
                    finding.geometryEvidence().ifPresent(evidence::add);
                }
            });
            var purpose = standard == StandardFunctions.AREAS_WITHOUT_GAPS
                    ? GeometryEngine.CoveragePurpose.AREA_WITHOUT_GAPS : GeometryEngine.CoveragePurpose.AREA;
            var available = new GeometrySelection.Availability();
            var first = call.children().getFirst();
            if (program.nodes().get(first) instanceof ObjectSetExpression set
                    && plan.effectiveType(set.typeId()).orElse(null) instanceof ObjectArgumentType type) {
                var population = frame.population(type, set.explicitSelection());
                if (legacyArea && !selection.holders().isEmpty()) {
                    return areaResult(population.checkAreaGroups(selection, geometry, control, available),
                            MissingContext.POPULATION, evidence, available);
                }
                var source = population.geometries(selection, available);
                if (source.isEmpty()) {
                    return MissingContext.POPULATION;
                }
                return areaResult(geometry.checkCoverage(source.orElseThrow(), purpose, control),
                        MissingContext.POPULATION, evidence, available);
            }
            var root = evaluate(first, frame);
            if (!(root instanceof Known known)) {
                return root;
            }
            if (!(known.value() instanceof TransferValue.Structured)) {
                return Unsupported.INSTANCE;
            }
            var start = frame.withCurrent(known.value());
            if (known.referenceOrigin().isPresent()) {
                start = start.withDataset(known.referenceOrigin().orElseThrow());
            }
            return areaResult(selection.check(start, geometry, control, purpose, legacyArea, available),
                    MissingContext.ATTRIBUTE_VALUE, evidence, available);
        }
        if (standard == StandardFunctions.ELEMENT_COUNT) {
            var argument = call.children().getFirst();
            if (frame.row().isPresent() && frame.row().orElseThrow().groupSize().isPresent()
                    && program.nodes().get(argument) instanceof PathExpression path
                    && path.path().steps().getLast() instanceof PathStep.AttributeStep step
                    && plan.symbol(step.target()).filter(symbol -> symbol.name().value().equals("AGGREGATES")).isPresent()) {
                frame.visit().run();
                return StandardFunctions.count(frame.row().orElseThrow().groupSize().orElseThrow());
            }
            return StandardFunctions.elementCount(evaluate(argument, frame));
        }
        if (standard == StandardFunctions.OBJECT_COUNT
                && program.nodes().get(call.children().getFirst()) instanceof ObjectSetExpression set) {
            frame.visit().run();
            var type = (ObjectArgumentType) plan.effectiveType(set.typeId()).orElseThrow();
            var count = frame.population(type, set.explicitSelection()).count();
            return count.isEmpty() ? MissingContext.POPULATION : StandardFunctions.count(count.orElseThrow());
        }
        if (standard == StandardFunctions.CONVERT_UNIT) {
            var child = call.children().getFirst();
            var argument = evaluate(child, frame);
            var amount = number(argument);
            if (amount == null) {
                return argument instanceof Known ? Unsupported.INSTANCE : argument;
            }
            var source = (NumericType) plan.effectiveType(program.nodes().get(child).typeId()).orElseThrow();
            var target = (NumericType) plan.effectiveType(call.typeId()).orElseThrow();
            return UnitConversions.convert(frame, source.range().unit(), target.range().unit(), amount);
        }
        if (standard == null && !supplied) {
            return Unsupported.INSTANCE;
        }
        var args = new ArrayList<TransferValue>(call.children().size());
        RuntimeObjectSet[] sets = null;
        for (var child : call.children()) {
            if (supplied && invoker.population(args.size()) != null) {
                if (frame.session().isEmpty()) return MissingContext.POPULATION;
                var type = invoker.population(args.size());
                if (sets == null) sets = new RuntimeObjectSet[call.children().size()];
                var context = new FunctionContext(frame, invoker);
                sets[args.size()] = new RuntimeObjectSet() {
                    @Override public java.util.OptionalLong count() { return java.util.OptionalLong.empty(); }
                    @Override public void forEach(java.util.function.Consumer<EvaluationFrame> visitor) {
                        context.visitObjects(type, row -> visitor.accept(frame.session().orElseThrow().frame(row)));
                    }
                };
                args.add(null);
                continue;
            }
            if (supplied && program.nodes().get(child) instanceof ObjectSetExpression set) {
                var type = (ObjectArgumentType) plan.effectiveType(set.typeId()).orElseThrow();
                var selection = frame.population(type, set.explicitSelection());
                if (selection.count().isEmpty()) return MissingContext.POPULATION;
                if (sets == null) sets = new RuntimeObjectSet[call.children().size()];
                sets[args.size()] = selection;
                args.add(null); // No transfer representation for a scoped object set.
                continue;
            }
            var result = evaluate(child, frame);
            if (result instanceof KnownObjects objects && standard == StandardFunctions.OBJECT_COUNT) {
                return objects.blocked().<EvaluationResult>map(blocked -> blocked)
                        .orElseGet(() -> StandardFunctions.count(objects.size().getAsLong()));
            }
            if (result instanceof KnownObjects objects && supplied && invoker.sequence(args.size())) {
                if (objects.blocked().isPresent()) return objects.blocked().orElseThrow();
                var dataset = frame.dataset().orElseThrow().dataset();
                var values = new ArrayList<TransferValue>();
                for (var handle : objects.all().get()) {
                    frame.visit().run();
                    values.add(dataset.occurrence(handle).data());
                }
                args.add(new TransferValue.Repeated(guru.interlis.model.CollectionKind.BAG, values));
            } else if (result instanceof Known known) {
                args.add(known.value());
            } else if (result instanceof UndefinedByData && standard == null) {
                args.add(TransferValue.Undefined.INSTANCE);
            } else if (result instanceof KnownNumber numeric) {
                args.add(numeric.value().asValue());
            } else {
                return result;
            }
        }
        if (standard == null) {
            return invoker.invoke(args, sets, frame);
        }
        if (standard == StandardFunctions.OBJECT_COUNT) {
            return args.getFirst() instanceof TransferValue.Structured ? StandardFunctions.count(1) : Unsupported.INSTANCE;
        }
        var firstType = plan.effectiveType(program.nodes().get(call.children().getFirst()).typeId()).orElseThrow();
        return standard.evaluate(args, frame, firstType instanceof EnumerationType enumeration ? enumeration : null);
    }

    private static EvaluationResult areaResult(GeometryEngine.Check check, MissingContext missing,
                                               List<GeometryEvidence> evidence, GeometrySelection.Availability available) {
        return switch (check) {
            case VALID -> bool(true);
            case INVALID -> bool(false, evidence.stream().findFirst());
            case MISSING_PARAMETERS -> available.malformed == null ? missing : new BlockedByViolation(available.malformed);
            case UNSUPPORTED, NUMERICALLY_UNDETERMINED -> Unsupported.INSTANCE;
        };
    }

    private EvaluationResult geometryMeasure(StandardFunctions standard, TransferGeometry value,
                                            guru.interlis.model.GeometryType type, FunctionSymbol function,
                                            EvaluationFrame frame, Known known, guru.interlis.model.TypedExpression expression) {
        var engine = frame.plan().bindings().geometry();
        if (engine.isEmpty() || !GeometryRules.standardForms(GeometryRules.forms(frame.plan(), type))) {
            return Unsupported.INSTANCE;
        }
        var origin = known.referenceOrigin().or(frame::dataset);
        var location = origin.map(context -> context.occurrence().location(List.of()))
                .orElseGet(() -> new DataLocation(java.util.Optional.empty(), java.util.Optional.empty(),
                        java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.empty(), List.of()));
        if (expression instanceof PathExpression path) {
            var steps = new ArrayList<DataLocation.Step>();
            for (var step : path.path().steps()) {
                if (step instanceof PathStep.AttributeStep attribute) {
                    steps.add(new DataLocation.Slot(frame.plan().ref(attribute.target())));
                }
            }
            location = new DataLocation(location.source(), location.basket(), location.tid(), location.oid(),
                    location.objectType(), steps);
        }
        java.util.function.Function<SymbolId, guru.interlis.model.CoordinateType> coordinate = id -> {
            var model = frame.plan().symbol(id).orElse(null);
            var effective = model instanceof guru.interlis.model.DomainSymbol domain && domain.generic()
                    ? origin.flatMap(context -> java.util.Optional.ofNullable(context.domains().get(id)))
                            .flatMap(frame.plan()::domainType) : frame.plan().domainType(id);
            return effective.filter(guru.interlis.model.CoordinateType.class::isInstance)
                    .map(guru.interlis.model.CoordinateType.class::cast).orElse(null);
        };
        var input = GeometryParameters.input(value, type, location, function.languageVersion(), coordinate,
                frame.partial() || origin.map(context -> context.occurrence().partial()).orElse(false));
        if (input.coordinateDomain().isEmpty()) {
            return MissingContext.ATTRIBUTE_VALUE;
        }
        var operation = standard == StandardFunctions.GEOMETRY_LENGTH ? GeometryEngine.Measure.LENGTH : GeometryEngine.Measure.AREA;
        return switch (engine.orElseThrow().measure(operation, input, new GeometryEngine.Control(frame.visit(), ignored -> {}))) {
            case GeometryEngine.Measurement.Value measured -> {
                var number = java.math.BigDecimal.valueOf(measured.value());
                yield new Known(new TransferValue.NumberValue(number.toPlainString(), number));
            }
            case GeometryEngine.Measurement.Unavailable unavailable -> switch (unavailable.reason()) {
                case INVALID -> new BlockedByViolation(location);
                case MISSING_PARAMETERS -> MissingContext.ATTRIBUTE_VALUE;
                case VALID, UNSUPPORTED, NUMERICALLY_UNDETERMINED -> Unsupported.INSTANCE;
            };
        };
    }

    private EvaluationResult binary(BinaryExpression binary, EvaluationFrame context) {
        var left = evaluate(binary.left(), context);
        return switch (binary.operator()) {
            case AND, OR, IMPLIES -> logical(binary, left, context);
            case EQ, NEQ, LT, LTE, GT, GTE -> comparison(binary, left, evaluate(binary.right(), context), context);
            case PLUS, MINUS, MUL, DIV -> arithmetic(binary.operator(), left, evaluate(binary.right(), context));
        };
    }

    private EvaluationResult logical(BinaryExpression binary, EvaluationResult left, EvaluationFrame context) {
        if (left instanceof BlockedByViolation) {
            var right = evaluate(binary.right(), context);
            if (right instanceof Known known && known.value() instanceof TransferValue.BooleanValue value
                    && value.value() == (binary.operator() != BinaryOperator.AND)) {
                return known;
            }
            return left;
        }
        if (left instanceof UndefinedByData undefined && undefined.nullPartner()) {
            var right = logicalOperand(evaluate(binary.right(), context));
            if (right instanceof Known known && known.value() instanceof TransferValue.BooleanValue value) {
                return switch (binary.operator()) {
                    case AND -> value.value() ? left : right;
                    case OR, IMPLIES -> value.value() ? right : left;
                    default -> throw new IllegalStateException("Unexpected logical operator");
                };
            }
            return right instanceof UndefinedByData ? left : right;
        }
        if (!(left instanceof Known known)) {
            return left;
        }
        if (!(known.value() instanceof TransferValue.BooleanValue value)) {
            return Unsupported.INSTANCE;
        }
        if (binary.operator() == BinaryOperator.AND && !value.value()
                || binary.operator() == BinaryOperator.OR && value.value()) {
            return known;
        }
        if (binary.operator() == BinaryOperator.IMPLIES && !value.value()) {
            return bool(true, known.geometryEvidence());
        }
        var right = logicalOperand(evaluate(binary.right(), context));
        if (!(right instanceof Known other && other.value() instanceof TransferValue.BooleanValue rhs)) {
            return right;
        }
        boolean leftAlsoDeterminesResult = switch (binary.operator()) {
            case AND -> rhs.value();
            case OR, IMPLIES -> !rhs.value();
            default -> throw new IllegalStateException("Unexpected logical operator");
        };
        return leftAlsoDeterminesResult && other.geometryEvidence().isEmpty()
                ? bool(rhs.value(), known.geometryEvidence()) : right;
    }

    private EvaluationResult comparison(BinaryExpression binary, EvaluationResult left, EvaluationResult right,
                                        EvaluationFrame context) {
        var gap = contextGap(left, right);
        if (gap != null) {
            return gap;
        }
        var comparison = program.comparisons().get(binary.id());
        if (left instanceof UndefinedByData || right instanceof UndefinedByData) {
            boolean testsUndefined = program.nodes().get(binary.left()) instanceof UndefinedExpression
                    || program.nodes().get(binary.right()) instanceof UndefinedExpression;
            if (testsUndefined && (binary.operator() == BinaryOperator.EQ || binary.operator() == BinaryOperator.NEQ)) {
                boolean equal = left instanceof UndefinedByData && right instanceof UndefinedByData;
                return bool(binary.operator() == BinaryOperator.EQ ? equal : !equal);
            }
            if (left instanceof Known lhs && !matches(comparison.family(), lhs.value())
                    || right instanceof Known rhs && !matches(comparison.family(), rhs.value())) {
                return Unsupported.INSTANCE;
            }
            boolean nullPartner = left instanceof UndefinedByData lhs && lhs.nullPartner()
                    || right instanceof UndefinedByData rhs && rhs.nullPartner();
            return new UndefinedByData(true, nullPartner);
        }
        if (comparison.family() == Family.NUMBER) {
            var lhs = number(left);
            var rhs = number(right);
            return lhs == null || rhs == null ? Unsupported.INSTANCE : bool(NumericSemantics.compare(binary.operator(), lhs, rhs));
        }
        if (!(left instanceof Known lhs) || !(right instanceof Known rhs)) {
            return Unsupported.INSTANCE;
        }
        var ordering = comparison.family() == Family.FORMATTED
                ? formatOrder(binary, context, lhs.value(), rhs.value()) : order(comparison, lhs.value(), rhs.value());
        if (ordering.isEmpty()) {
            return Unsupported.INSTANCE;
        }
        int order = ordering.getAsInt();
        boolean result = switch (binary.operator()) {
            case EQ -> order == 0;
            case NEQ -> order != 0;
            case LT -> order < 0;
            case LTE -> order <= 0;
            case GT -> order > 0;
            case GTE -> order >= 0;
            default -> throw new IllegalStateException("Unexpected comparison operator");
        };
        return comparison.family() == Family.BOOLEAN
                ? bool(result, lhs.geometryEvidence().or(rhs::geometryEvidence)) : bool(result);
    }

    private OptionalInt formatOrder(BinaryExpression binary, EvaluationFrame context,
                                    TransferValue left, TransferValue right) {
        if (!(left instanceof TransferValue.Text lhs) || !(right instanceof TransferValue.Text rhs)) {
            return OptionalInt.empty();
        }
        var leftType = context.plan().effectiveType(program.nodes().get(binary.left()).typeId()).orElseThrow();
        var rightType = context.plan().effectiveType(program.nodes().get(binary.right()).typeId()).orElseThrow();
        var leftFormat = leftType instanceof FormattedType format ? format : (FormattedType) rightType;
        var rightFormat = rightType instanceof FormattedType format ? format : leftFormat;
        return FormatRules.compare(context.plan(), leftFormat, rightFormat, lhs.value(), rhs.value(), context.visit());
    }

    private static EvaluationResult contextGap(EvaluationResult left, EvaluationResult right) {
        if (left instanceof BlockedByViolation || right instanceof BlockedByViolation) {
            return left instanceof BlockedByViolation ? left : right;
        }
        if (left instanceof MissingContext || right instanceof MissingContext) {
            return left instanceof MissingContext ? left : right;
        }
        return left instanceof Unsupported || right instanceof Unsupported ? Unsupported.INSTANCE : null;
    }

    private static NumericSemantics.Number number(EvaluationResult result) {
        return switch (result) {
            case KnownNumber known -> known.value();
            case Known known when known.value() instanceof TransferValue.NumberValue decimal ->
                    new NumericSemantics.Number(decimal.exactValue());
            default -> null;
        };
    }

    private static EvaluationResult arithmetic(BinaryOperator operator, EvaluationResult left, EvaluationResult right) {
        var gap = contextGap(left, right);
        if (gap != null) {
            return gap;
        }
        var lhs = number(left);
        var rhs = number(right);
        if (lhs == null) {
            return left instanceof Known ? Unsupported.INSTANCE : left;
        }
        if (rhs == null) {
            return right instanceof Known ? Unsupported.INSTANCE : right;
        }
        return switch (operator) {
            case PLUS -> new KnownNumber(NumericSemantics.add(lhs, rhs));
            case MINUS -> new KnownNumber(NumericSemantics.subtract(lhs, rhs));
            case MUL -> new KnownNumber(NumericSemantics.multiply(lhs, rhs));
            case DIV -> NumericSemantics.divide(lhs, rhs).<EvaluationResult>map(KnownNumber::new)
                    .orElseGet(() -> new UndefinedByData(false));
            default -> throw new IllegalArgumentException("Expected an arithmetic operator");
        };
    }

    private static EvaluationResult unary(UnaryExpression expression, EvaluationResult operand) {
        if (expression.operator() == UnaryOperator.NEGATE) {
            var number = number(operand);
            if (number != null) {
                return new KnownNumber(NumericSemantics.negate(number));
            }
        }
        if (!(operand instanceof Known known)) {
            return operand;
        }
        return known.value() instanceof TransferValue.BooleanValue value
                && expression.operator() == UnaryOperator.NOT
                ? bool(!value.value(), known.geometryEvidence()) : Unsupported.INSTANCE;
    }

    private static EvaluationResult logicalOperand(EvaluationResult result) {
        return result instanceof Known known && !(known.value() instanceof TransferValue.BooleanValue)
                ? Unsupported.INSTANCE : result;
    }

    private static EvaluationResult readPath(PathExpression expression, EvaluationFrame context, boolean terminalIdentity) {
        EvaluationResult current = value(context.current(), false, context);
        var frame = context;
        for (var step : expression.path().steps()) {
            context.visit().run();
            if (!(current instanceof Known known)) {
                // For items[1]->parts, an omitted items list tells us nothing about parts.
                if (current instanceof UndefinedByData absent && absent.omittedCollection()) {
                    return new UndefinedByData(false);
                }
                if (current instanceof BlockedByViolation blocked && step instanceof PathStep.IndexStep index
                        && blocked.geometry().isPresent()) {
                    current = damagedAxis(blocked, index.index(), frame.visit());
                    continue;
                }
                return current;
            }
            if (step instanceof PathStep.ViewBaseStep base) {
                if (frame.row().isEmpty()) {
                    return MissingContext.VIEW_ROW;
                }
                var data = frame.row().orElseThrow().bases().get(base.base());
                if (data == null) {
                    return new UndefinedByData(false, frame.row().orElseThrow().nullBases().contains(base.base()));
                }
                frame = frame.forBase(data);
                current = value(data.value(), false, frame);
                continue;
            }
            if (step instanceof PathStep.AssociationAccessStep || step instanceof PathStep.AssociationSourceStep
                    || step instanceof PathStep.RoleStep) {
                var target = relation(frame, known.value(), step);
                if (!(target instanceof KnownObjects objects)) {
                    return target;
                }
                var resultType = switch (step) {
                    case PathStep.AssociationAccessStep access -> frame.plan().effectiveType(access.resultType()).orElseThrow();
                    case PathStep.AssociationSourceStep source -> frame.plan().effectiveType(source.resultType()).orElseThrow();
                    default -> null;
                };
                if (resultType instanceof ObjectArgumentType argument && argument.objects()) {
                    current = objects;
                    continue;
                }
                if (objects.blocked().isPresent()) {
                    return objects.blocked().orElseThrow();
                }
                var handles = objects.firstTwo().get();
                if (handles.isEmpty()) {
                    return new UndefinedByData(false);
                }
                if (handles.size() != 1) {
                    return new BlockedByViolation(frame.dataset().orElseThrow().occurrence().location(List.of()));
                }
                var destination = frame.dataset().orElseThrow().target(handles.getFirst());
                var object = destination.occurrence().object().data();
                frame = frame.withDataset(destination).withCurrent(object);
                current = value(object, false, frame);
                continue;
            }
            if (step instanceof PathStep.ParentStep
                    || step instanceof PathStep.InspectionStep inspection && inspection.kind() == PathStep.InspectionKind.PARENT) {
                if (frame.parents().isEmpty()) {
                    return MissingContext.STRUCTURE_PARENT;
                }
                frame = frame.ascend();
                current = value(frame.current(), false, frame);
                continue;
            }
            current = switch (step) {
                case PathStep.ThisStep _ -> value(frame.current(), false, frame);
                case PathStep.AttributeStep attribute -> attribute(frame, known.value(), attribute.target());
                case PathStep.IndexStep index -> index(frame, known.value(), index.index(),
                        frame.plan().effectiveType(index.resultType()).map(type -> type.kind() == TypeKind.TEXT).orElse(false));
                default -> throw new IllegalStateException("Unexpected compiled path step");
            };
            if (step instanceof PathStep.AttributeStep attribute && current instanceof Known read
                    && read.value() instanceof TransferValue.Reference reference
                    && frame.plan().valueType(attribute.target()).orElse(null) instanceof ReferenceType type) {
                if (terminalIdentity && step == expression.path().steps().getLast()) {
                    return new Known(reference, read.referenceOrigin().or(frame::dataset));
                }
                var origin = read.referenceOrigin().or(frame::dataset);
                if (origin.isEmpty()) {
                    return MissingContext.DATASET_REFERENCE;
                }
                var dataset = origin.orElseThrow();
                var resolved = dataset.resolve(reference, type);
                if (resolved instanceof ReferenceResolver.Found found) {
                    var target = dataset.target(found.target());
                    frame = frame.withDataset(target);
                    var targetData = target.occurrence().object().data();
                    frame = frame.withCurrent(targetData);
                    current = value(targetData, false, frame);
                } else if (resolved instanceof ReferenceResolver.Ambiguous || resolved instanceof ReferenceResolver.InvalidTarget) {
                    return new BlockedByViolation(dataset.occurrence().location(
                            List.of(new DataLocation.Slot(frame.plan().ref(attribute.target())))));
                } else {
                    return MissingContext.DATASET_REFERENCE;
                }
            } else if (step != expression.path().steps().getLast() && known.value() instanceof TransferValue.Structured parent
                    && current instanceof Known result && result.value() != parent) {
                frame = frame.descend(parent, result.value());
            }
        }
        return current;
    }

    private static EvaluationResult relation(EvaluationFrame frame, TransferValue value, PathStep step) {
        if (frame.dataset().isEmpty()) {
            return MissingContext.DATASET_REFERENCE;
        }
        var path = frame.dataset().orElseThrow();
        var occurrence = path.occurrence();
        return switch (step) {
            case PathStep.AssociationAccessStep access -> path.dataset().relationTargets(
                    occurrence, access.association(), access.sourceRole(), access.associationObject() ? access.sourceRole() : access.targetRole());
            case PathStep.AssociationSourceStep source -> path.dataset().relationTargets(
                    occurrence, source.association(), source.sourceRole(), source.sourceRole());
            case PathStep.RoleStep roleStep when value instanceof TransferValue.Structured structure -> {
                var role = (RoleSymbol) frame.plan().symbol(roleStep.target()).orElseThrow();
                var roleRef = frame.plan().ref(role.id());
                var implicit = path.implicitRole(structure, roleRef);
                if (implicit.isPresent()) {
                    yield new KnownObjects(List.of(implicit.orElseThrow()));
                }
                var supplied = structure.values().get(roleRef);
                if (supplied instanceof TransferValue.Malformed) {
                    yield blocked(frame, List.of(new DataLocation.Slot(roleRef)));
                }
                if (!(supplied instanceof TransferValue.Reference reference)) {
                    yield new UndefinedByData(false);
                }
                var result = path.dataset().resolveRole(occurrence, reference, role);
                yield switch (result) {
                    case ReferenceResolver.Found found -> new KnownObjects(List.of(found.target()));
                    case ReferenceResolver.Ambiguous _, ReferenceResolver.InvalidTarget _ ->
                            new BlockedByViolation(occurrence.location(List.of(new DataLocation.Slot(frame.plan().ref(role.id())))));
                    case ReferenceResolver.Missing _ -> MissingContext.DATASET_REFERENCE;
                };
            }
            default -> Unsupported.INSTANCE;
        };
    }

    static EvaluationResult attribute(EvaluationFrame context, TransferValue current, SymbolId target) {
        if (!(current instanceof TransferValue.Structured object)) {
            return Unsupported.INSTANCE;
        }
        var type = context.plan().object(object.type());
        if (type == null) {
            var view = context.plan().views().get(object.type().symbol());
            if (view == null) {
                return MissingContext.OBJECT_TYPE;
            }
            var slot = context.plan().ref(target);
            var stored = object.values().get(slot);
            if (stored != null) {
                return stored instanceof TransferValue.Malformed malformed
                        ? blocked(context, List.of(new DataLocation.Slot(slot)), malformed)
                        : value(stored, false);
            }
            var attribute = context.plan().effectiveAttribute(view.view().id(), target);
            return attribute == null ? MissingContext.ATTRIBUTE_VALUE
                    : DerivedValueResolver.resolve(attribute, context.withCurrent(object));
        }
        var field = context.plan().field(type, target);
        if (field == null) {
            var attribute = context.plan().effectiveAttribute(object.type().symbol(), target);
            return attribute != null && attribute.transientAttribute()
                    ? DerivedValueResolver.resolve(attribute, context.withCurrent(object)) : MissingContext.ATTRIBUTE_VALUE;
        }
        var slot = field.slot().symbol();
        var found = object.values().get(slot);
        if (found instanceof TransferValue.Malformed malformed) {
            return blocked(context, List.of(new DataLocation.Slot(slot)), malformed);
        }
        if (field.derived()) {
            return DerivedValueResolver.resolve(field.slot().attribute(), context.withCurrent(object));
        }
        var effective = context.effectiveType(field.values().getFirst());
        if (found == null) {
            if (effective instanceof CollectionType collection && collection.cardinality().lower().signum() == 0
                    && !field.values().getFirst().required() && field.values().get(1).type().kind() == TypeKind.STRUCTURE_VALUE) {
                return context.partial() ? UndefinedByData.INCOMPLETE_COLLECTION : UndefinedByData.EMPTY_COLLECTION;
            }
            return context.partial() && effective.kind() == TypeKind.GEOMETRY
                    ? MissingContext.ATTRIBUTE_VALUE : new UndefinedByData(false);
        }
        if (found != TransferValue.Undefined.INSTANCE && ValueFamilies.match(effective, found) == ValueFamilies.Match.NO) {
            return blocked(context, List.of(new DataLocation.Slot(slot)));
        }
        return value(found, effective.kind() == TypeKind.TEXT);
    }

    private static EvaluationResult index(EvaluationFrame frame, TransferValue current, PathIndex index, boolean textType) {
        List<? extends TransferValue> values = switch (current) {
            case TransferValue.Repeated repeated when repeated.kind() == guru.interlis.model.CollectionKind.LIST ->
                    repeated.values();
            case TransferGeometry.Coordinate coordinate -> coordinate.ordinates();
            default -> null;
        };
        if (values == null) {
            return Unsupported.INSTANCE;
        }
        BigInteger position = switch (index.kind()) {
            case FIRST -> BigInteger.ONE;
            case LAST -> BigInteger.valueOf(values.size());
            case POSITION -> index.position().orElseThrow();
        };
        if (position.signum() <= 0 || position.compareTo(BigInteger.valueOf(values.size())) > 0) {
            return new UndefinedByData(false);
        }
        int oneBased = position.intValueExact();
        var item = values.get(oneBased - 1);
        return item instanceof TransferValue.Malformed malformed
                ? blocked(frame, List.of(new DataLocation.Index(oneBased)), malformed)
                : value(item, textType);
    }

    private static EvaluationResult damagedAxis(BlockedByViolation blocked, PathIndex index, Runnable visit) {
        if (index.kind() != PathIndex.Kind.POSITION) {
            return blocked;
        }
        var position = index.position().orElseThrow();
        TransferValue selected = null;
        for (var part : blocked.geometry().orElseThrow().parts()) {
            visit.run();
            var path = part.path();
            if (path.size() != 1 || path.getFirst().kind() != TransferValue.InvalidGeometry.Kind.AXIS) {
                return blocked;
            }
            if (position.equals(BigInteger.valueOf(path.getFirst().position()))) {
                selected = part.value();
            }
        }
        if (selected instanceof TransferValue.NumberValue) {
            return new Known(selected);
        }
        return blocked;
    }

    private static EvaluationResult value(TransferValue value, boolean textType, EvaluationFrame frame) {
        return value instanceof TransferValue.Malformed malformed ? blocked(frame, List.of(), malformed) : value(value, textType);
    }

    private static BlockedByViolation blocked(EvaluationFrame frame, List<DataLocation.Step> path) {
        return new BlockedByViolation(frame.geometryLocation(path));
    }

    private static BlockedByViolation blocked(EvaluationFrame frame, List<DataLocation.Step> path,
                                              TransferValue.Malformed value) {
        var location = frame.geometryLocation(path);
        return value instanceof TransferValue.InvalidGeometry geometry
                ? new BlockedByViolation(location, Optional.of(geometry)) : new BlockedByViolation(location);
    }

    static EvaluationResult value(TransferValue value, boolean textType) {
        if (value == TransferValue.Undefined.INSTANCE
                || textType && value instanceof TransferValue.Text text && ScalarRules.textLength(text.value()) == 0) {
            return new UndefinedByData(false);
        }
        return new Known(value);
    }

    static Known bool(boolean value) {
        return new Known(new TransferValue.BooleanValue(value));
    }

    static Known bool(boolean value, Optional<GeometryEvidence> evidence) {
        return new Known(new TransferValue.BooleanValue(value), Optional.empty(), evidence);
    }

    private static boolean matches(Family family, TransferValue value) {
        return switch (family) {
            case NUMBER -> value instanceof TransferValue.NumberValue;
            case BOOLEAN -> value instanceof TransferValue.BooleanValue;
            case TEXT, FORMATTED -> value instanceof TransferValue.Text;
            case ENUM -> value instanceof TransferValue.Enumeration;
            case COORDINATE -> value instanceof TransferGeometry.Coordinate;
            case OTHER, UNDEFINED -> false;
        };
    }

    private static OptionalInt order(Comparison comparison, TransferValue left, TransferValue right) {
        return switch (comparison.family()) {
            case NUMBER -> left instanceof TransferValue.NumberValue a && right instanceof TransferValue.NumberValue b
                    ? OptionalInt.of(numberOrder(a, b)) : OptionalInt.empty();
            case BOOLEAN -> left instanceof TransferValue.BooleanValue a && right instanceof TransferValue.BooleanValue b
                    ? OptionalInt.of(Boolean.compare(a.value(), b.value())) : OptionalInt.empty();
            case TEXT -> left instanceof TransferValue.Text a && right instanceof TransferValue.Text b
                    ? OptionalInt.of(a.value().equals(b.value()) ? 0 : 1) : OptionalInt.empty();
            case ENUM -> {
                if (!(left instanceof TransferValue.Enumeration a) || !(right instanceof TransferValue.Enumeration b)) {
                    yield OptionalInt.empty();
                }
                if (comparison.enumOrder().isEmpty()) {
                    yield OptionalInt.of(a.path().equals(b.path()) ? 0 : 1);
                }
                var lhs = comparison.enumOrder().get(a.path());
                var rhs = comparison.enumOrder().get(b.path());
                yield lhs == null || rhs == null ? OptionalInt.empty() : OptionalInt.of(lhs.compareTo(rhs));
            }
            case COORDINATE -> {
                if (!(left instanceof TransferGeometry.Coordinate a) || !(right instanceof TransferGeometry.Coordinate b)
                        || a.ordinates().size() != b.ordinates().size()) {
                    yield OptionalInt.empty();
                }
                int order = 0;
                for (int i = 0; i < a.ordinates().size() && order == 0; i++) {
                    order = numberOrder(a.ordinates().get(i), b.ordinates().get(i));
                }
                yield OptionalInt.of(order);
            }
            case OTHER, UNDEFINED, FORMATTED -> OptionalInt.empty();
        };
    }

    private static int numberOrder(TransferValue.NumberValue left, TransferValue.NumberValue right) {
        ScalarRules.requireNumericBudget(left.exactValue());
        ScalarRules.requireNumericBudget(right.exactValue());
        return left.exactValue().compareTo(right.exactValue());
    }
}
