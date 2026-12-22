package guru.interlis.validation;

import guru.interlis.model.AttributeSymbol;
import guru.interlis.model.BinaryExpression;
import guru.interlis.model.BinaryOperator;
import guru.interlis.model.ConstantExpression;
import guru.interlis.model.ClassSymbol;
import guru.interlis.model.StructureSymbol;
import guru.interlis.model.SymbolValueExpression;
import guru.interlis.model.ParameterSymbol;
import guru.interlis.model.DefinedExpression;
import guru.interlis.model.EnumerationType;
import guru.interlis.model.ExpressionId;
import guru.interlis.model.ExpressionTypeState;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.FunctionSymbol;
import guru.interlis.model.LiteralExpression;
import guru.interlis.model.NumericType;
import guru.interlis.model.ObjectArgumentType;
import guru.interlis.model.ObjectSetExpression;
import guru.interlis.model.Origin;
import guru.interlis.model.PathExpression;
import guru.interlis.model.PathStep;
import guru.interlis.model.SemanticGraph;
import guru.interlis.model.SymbolId;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeKind;
import guru.interlis.model.TypeRef;
import guru.interlis.model.TypedExpression;
import guru.interlis.model.UnaryExpression;
import guru.interlis.model.UndefinedExpression;
import guru.interlis.model.query.TypeRelations;
import guru.interlis.transfer.TransferValue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import guru.interlis.validation.EvaluationResult.*;
import guru.interlis.validation.ExpressionEvaluator.Comparison;
import guru.interlis.validation.ExpressionEvaluator.Family;

import static guru.interlis.validation.ExpressionEvaluator.bool;
import static guru.interlis.validation.ExpressionEvaluator.value;

final class ExpressionCompiler {
    private static final int MAX_DEPTH = 128;
    private static final int MAX_NODES = 16_384;

    private ExpressionCompiler() { }

    static Optional<ExpressionProgram> compile(SemanticGraph graph, TypeRelations types, ExpressionId root) {
        return compile(graph, types, root, function -> null);
    }

    static Optional<ExpressionProgram> compile(SemanticGraph graph, TypeRelations types, ExpressionId root,
                                               Function<SymbolId, FunctionBinding> hostFunction) {
        return compile(graph, types, root, Optional.empty(), hostFunction);
    }

    static Optional<ExpressionProgram> compileSet(SemanticGraph graph, TypeRelations types, ExpressionId root,
                                                  SymbolId extent, Function<SymbolId, FunctionBinding> hostFunction) {
        return compile(graph, types, root, Optional.of(extent), hostFunction);
    }

    private static Optional<ExpressionProgram> compile(SemanticGraph graph, TypeRelations types, ExpressionId root,
                                             Optional<SymbolId> extent, Function<SymbolId, FunctionBinding> hostFunction) {
        var compiler = new Compiler(graph, types, extent, hostFunction);
        return compiler.visit(root, 0)
                ? Optional.of(new ExpressionProgram(graph.snapshotId(), root, compiler.nodes, compiler.constants, compiler.comparisons,
                        new ExpressionRequirements(compiler.populationRequired, compiler.datasetPathRequired, compiler.relationPathRequired)))
                : Optional.empty();
    }

    private static final class Compiler {
        private final SemanticGraph graph;
        private final TypeRelations types;
        private final Optional<SymbolId> extent;
        private final Function<SymbolId, FunctionBinding> hostFunction;
        private final Map<ExpressionId, TypedExpression> nodes = new LinkedHashMap<>();
        private final Map<ExpressionId, EvaluationResult> constants = new LinkedHashMap<>();
        private final Map<ExpressionId, Comparison> comparisons = new LinkedHashMap<>();

        private final Map<ExpressionId, Integer> heights = new LinkedHashMap<>();
        private boolean populationRequired;
        private boolean datasetPathRequired;
        private boolean relationPathRequired;

        private Compiler(SemanticGraph graph, TypeRelations types, Optional<SymbolId> extent,
                         Function<SymbolId, FunctionBinding> hostFunction) {
            this.graph = graph;
            this.types = types;
            this.extent = extent;
            this.hostFunction = hostFunction;
        }

        boolean visit(ExpressionId id, int depth) {
            var knownHeight = heights.get(id);
            if (depth + (knownHeight == null ? 0 : knownHeight) > MAX_DEPTH
                    || knownHeight == null && nodes.size() >= MAX_NODES) {
                throw new ValidationLimitException("Expression exceeds the validation plan budget");
            }
            if (knownHeight != null) {
                return true;
            }
            var expression = expression(id);
            int height = 0;
            for (var child : expression.children()) {
                if (!visit(child, depth + 1)) {
                    return false;
                }
                height = Math.max(height, 1 + heights.get(child));
            }
            boolean supported = switch (expression) {
                case LiteralExpression literal -> {
                    constants.put(id, literal(literal));
                    yield true;
                }
                case UndefinedExpression _ -> {
                    constants.put(id, new UndefinedByData(false));
                    yield true;
                }
                case ConstantExpression constant -> constant(constant);
                case PathExpression path -> path.path().steps().stream().allMatch(this::pathStep);
                case ObjectSetExpression set -> objectSet(set);
                case FunctionCallExpression call -> function(call, depth);
                case SymbolValueExpression value -> {
                    var symbol = graph.symbol(value.target()).orElseThrow();
                    if (symbol instanceof ParameterSymbol) yield true;
                    if (symbol instanceof ClassSymbol || symbol instanceof StructureSymbol) {
                        constants.put(id, new Known(new TransferValue.ClassName(
                                ValidationPlan.qualifiedName(graph, value.target()))));
                    } else if (symbol instanceof AttributeSymbol
                            && effective(value.typeId()).orElse(null) instanceof guru.interlis.model.AttributePathType) {
                        constants.put(id, new Known(new TransferValue.AttributePath(
                                ValidationPlan.qualifiedName(graph, value.target()))));
                    } else yield false;
                    yield true;
                }
                case DefinedExpression _ -> true;
                case UnaryExpression unary -> switch (unary.operator()) {
                    case NOT -> family(expression(unary.operand())) == Family.BOOLEAN;
                    case NEGATE -> family(expression(unary.operand())) == Family.NUMBER;
                };
                case BinaryExpression binary -> binary(binary);
                default -> false;
            };
            if (supported) {
                if (nodes.size() >= MAX_NODES) {
                    throw new ValidationLimitException("Expression exceeds the validation plan budget");
                }
                nodes.put(id, expression);
                heights.put(id, height);
            }
            return supported;
        }

        private boolean objectSet(ObjectSetExpression set) {
            return extent.isPresent() && effective(set.typeId()).orElse(null) instanceof ObjectArgumentType argument
                    && argument.objects();
        }

        private boolean function(FunctionCallExpression call, int depth) {
            if (!(call.targetFunction().flatMap(graph::symbol).orElse(null) instanceof FunctionSymbol function)) {
                return false;
            }
            var standard = StandardFunctions.bind(function).orElse(null);
            var host = hostFunction.apply(function.id());
            boolean supplied = host != null;
            if (supplied && host.implementation().requiresDataset()) {
                datasetPathRequired = true;
                populationRequired = true;
            }
            boolean legacyArea = guru.interlis.model.internal.LegacyAreaFunctions.matches(function,
                    function.header().owner().flatMap(graph::symbol).orElse(null), id -> effective(id).orElse(null));
            if (standard == StandardFunctions.AREAS || standard == StandardFunctions.AREAS_WITHOUT_GAPS) {
                populationRequired = true;
            }
            boolean setArgument = !call.children().isEmpty()
                    && expression(call.children().getFirst()) instanceof ObjectSetExpression;
            boolean nativeArea = legacyArea && (!supplied || setArgument) && !call.argumentPaths().isEmpty();
            if (nativeArea) {
                populationRequired |= setArgument;
                for (var path : call.argumentPaths().values()) {
                    var binding = path.binding();
                    if (binding.isEmpty() || !visit(binding.orElseThrow(), depth + 1)) {
                        return false;
                    }
                }
            }
            if (standard == StandardFunctions.OBJECT_COUNT) {
                populationRequired |= call.children().stream().map(this::expression)
                        .anyMatch(ObjectSetExpression.class::isInstance);
            }
            return function.origin() instanceof Origin.PredefinedOrigin
                    ? standard != null : nativeArea || supplied && !(legacyArea && setArgument);
        }

        private TypedExpression expression(ExpressionId id) {
            var node = graph.expression(id).orElseThrow(() -> new IllegalArgumentException("Missing expression " + id));
            if (node.typeState() != ExpressionTypeState.RESOLVED) {
                throw new IllegalArgumentException("Unresolved expression " + id);
            }
            return node;
        }

        private boolean pathStep(PathStep step) {
            if (step instanceof PathStep.ThisStep || step instanceof PathStep.IndexStep || step instanceof PathStep.ParentStep
                    || step instanceof PathStep.InspectionStep inspection && inspection.kind() == PathStep.InspectionKind.PARENT) {
                return true;
            }
            if (step instanceof PathStep.ViewBaseStep) {
                return true;
            }
            if (step instanceof PathStep.RoleStep || step instanceof PathStep.AssociationAccessStep
                    || step instanceof PathStep.AssociationSourceStep) {
                datasetPathRequired = true;
                relationPathRequired = true;
                return true;
            }
            if (step instanceof PathStep.AttributeStep attribute
                    && graph.symbol(attribute.target()).orElse(null) instanceof AttributeSymbol symbol) {
                var type = effective(symbol.declaredType()).orElseThrow();
                if (type.kind() == TypeKind.OBJECT_ARGUMENT
                        && symbol.owner().flatMap(graph::symbol).orElse(null) instanceof guru.interlis.model.ViewSymbol) {
                    datasetPathRequired = true;
                    relationPathRequired = true;
                    return true;
                }
                datasetPathRequired |= type.kind() == TypeKind.REFERENCE;
                return type.kind() != TypeKind.OBJECT_ARGUMENT && type.kind() != TypeKind.OBJECT_SET;
            }
            return false;
        }

        private boolean constant(ConstantExpression constant) {
            var name = constant.constantName();
            var family = family(constant);
            if (family == Family.NUMBER && (name.equals("PI") || name.equals("LNBASE"))) {
                constants.put(constant.id(), new KnownNumber(NumericSemantics.constant(name)));
                return true;
            }
            if (family == Family.BOOLEAN && (name.equals("#true") || name.equals("#false"))) {
                constants.put(constant.id(), bool(name.equals("#true")));
                return true;
            }
            if ((family == Family.ENUM || effective(constant.typeId())
                    .filter(type -> type.kind() == TypeKind.ENUM_ARGUMENT).isPresent()) && name.startsWith("#")) {
                // OTHERS selects extension values at a level, so literal enum
                // comparison cannot execute an expression containing it.
                if (name.equals("#OTHERS") || name.endsWith(".OTHERS")) return false;
                constants.put(constant.id(), new Known(new TransferValue.Enumeration(
                        List.of(name.substring(1).split("\\.")))));
                return true;
            }
            return false;
        }

        private boolean binary(BinaryExpression binary) {
            var left = expression(binary.left());
            var right = expression(binary.right());
            var lhs = family(left);
            var rhs = family(right);
            if (lhs == Family.FORMATTED && rhs == Family.TEXT && right instanceof LiteralExpression) {
                rhs = Family.FORMATTED;
            }
            if (rhs == Family.FORMATTED && lhs == Family.TEXT && left instanceof LiteralExpression) {
                lhs = Family.FORMATTED;
            }
            return switch (binary.operator()) {
                case AND, OR, IMPLIES -> lhs == Family.BOOLEAN && rhs == Family.BOOLEAN;
                case PLUS, MINUS, MUL, DIV -> lhs == Family.NUMBER && rhs == Family.NUMBER;
                case EQ, NEQ, LT, LTE, GT, GTE -> {
                    boolean equality = binary.operator() == BinaryOperator.EQ || binary.operator() == BinaryOperator.NEQ;
                    if (equality && (lhs == Family.UNDEFINED || rhs == Family.UNDEFINED)) {
                        comparisons.put(binary.id(), new Comparison(Family.UNDEFINED, Map.of()));
                        yield true;
                    }
                    if (lhs != rhs || lhs == Family.OTHER || lhs == Family.UNDEFINED) {
                        yield false;
                    }
                    if (lhs == Family.NUMBER && !compatibleNumbers(left, right)
                            || lhs == Family.COORDINATE && !left.typeId().equals(right.typeId())) {
                        yield false;
                    }
                    Map<List<String>, Integer> enumOrder = Map.of();
                    if (!equality && lhs != Family.NUMBER && lhs != Family.FORMATTED) {
                        if (lhs != Family.ENUM) {
                            yield false;
                        }
                        enumOrder = enumOrder(left, right);
                        if (enumOrder.isEmpty()) {
                            yield false;
                        }
                    }
                    comparisons.put(binary.id(), new Comparison(lhs, enumOrder));
                    yield true;
                }
            };
        }

        private boolean compatibleNumbers(TypedExpression left, TypedExpression right) {
            var lhs = (NumericType) effective(left.typeId()).orElseThrow();
            var rhs = (NumericType) effective(right.typeId()).orElseThrow();
            // External NUMERIC results may carry the magnitude in the comparison unit.
            // Never convert two explicit units or infer a coordinate reference system.
            return (compatible(lhs.range().unit(), rhs.range().unit(), left, right)
                    || contextualNumber(left, lhs) || contextualNumber(right, rhs))
                    && compatible(lhs.range().referenceSystem(), rhs.range().referenceSystem(), left, right);
        }

        private boolean contextualNumber(TypedExpression expression, NumericType type) {
            return expression instanceof FunctionCallExpression call
                    && type.range().equals(guru.interlis.model.NumericRange.unbounded())
                    && call.targetFunction().map(hostFunction).isPresent();
        }

        private static boolean compatible(Optional<?> left, Optional<?> right, TypedExpression lhs, TypedExpression rhs) {
            return left.equals(right) || left.isEmpty() && lhs instanceof LiteralExpression
                    || right.isEmpty() && rhs instanceof LiteralExpression;
        }

        private Map<List<String>, Integer> enumOrder(TypedExpression left, TypedExpression right) {
            var lhs = effective(left.typeId()).orElseThrow();
            var rhs = effective(right.typeId()).orElseThrow();
            if (lhs instanceof EnumerationType a && rhs instanceof EnumerationType b
                    && a.ordered() && b.ordered() && !a.circular() && !b.circular() && a.id().equals(b.id())) {
                var result = new LinkedHashMap<List<String>, Integer>();
                a.values().forEach(value -> result.put(List.of(value.path().split("\\.")), value.order()));
                return Map.copyOf(result);
            }
            return Map.of();
        }

        private Family family(TypedExpression expression) {
            if (expression instanceof UndefinedExpression) {
                return Family.UNDEFINED;
            }
            return effective(expression.typeId()).map(type -> switch (type.kind()) {
                case BOOLEAN -> Family.BOOLEAN;
                case TEXT -> Family.TEXT;
                case FORMATTED -> Family.FORMATTED;
                case NUMERIC -> Family.NUMBER;
                case ENUMERATION, ALIGNMENT -> Family.ENUM;
                case COORDINATE -> ((guru.interlis.model.CoordinateType) type).multiCoordinate()
                        ? Family.OTHER : Family.COORDINATE;
                default -> Family.OTHER;
            }).orElse(Family.OTHER);
        }

        private Optional<TypeDescriptor> effective(guru.interlis.model.TypeId type) {
            return types.resolveAliases(new TypeRef(graph.snapshotId(), type)).known()
                    .flatMap(result -> graph.type(result.effectiveType()));
        }
    }

    private static EvaluationResult literal(LiteralExpression expression) {
        return switch (expression.literalKind()) {
            case TEXT -> value(new TransferValue.Text(expression.textValue().orElseThrow()), true);
            case NUMBER -> {
                var number = expression.decimal().orElseThrow();
                yield new Known(new TransferValue.NumberValue(number.lexeme(), number.exactValue()));
            }
        };
    }

}
