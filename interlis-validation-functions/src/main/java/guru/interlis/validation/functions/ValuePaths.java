package guru.interlis.validation.functions;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.LiteralExpression;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.FragmentKind;
import guru.interlis.syntax.PathExpressionSyntax;
import guru.interlis.syntax.SyntaxServices;
import guru.interlis.validation.FunctionPath;

final class ValuePaths {
    private ValuePaths() {}

    static FunctionPath literal(CompiledSchema schema, FunctionCallExpression call) {
        var arg = schema.semanticGraph().expression(call.children().getLast()).orElseThrow();
        if (!(arg instanceof LiteralExpression literal) || literal.textValue().isEmpty()) return null;
        var text = new SourceText(new SourceId("memory:/path.ili"), new SourceRevision(1), literal.textValue().orElseThrow());
        var parsed = SyntaxServices.create().parseFragment(text, text.range(0, text.length()),
                FragmentKind.EXPRESSION, LanguageVersion.ILI24, CancellationToken.none());
        if (!parsed.consumedEntireFragment() || !parsed.diagnostics().isEmpty()
                || !(parsed.root() instanceof PathExpressionSyntax path)) return null;
        var steps = path.segments();
        if (steps.isEmpty() || steps.stream().anyMatch(s -> s.associationAccess()
                || s.associationQualifier().isPresent() || s.index().isPresent())) return null;
        var names = steps.stream().skip(steps.getFirst().name().text().equals("THIS") ? 1 : 0)
                .map(step -> step.name().text()).toList();
        return names.isEmpty() || names.size() > 3 ? null : FunctionPath.bind(schema, names);
    }
}
