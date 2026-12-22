package guru.interlis.validation.functions;

import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.FunctionRegistry;
import guru.interlis.validation.ValidationFunctionProvider;

import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.CompiledSchema;
import guru.interlis.model.FunctionCallExpression;
import guru.interlis.model.LiteralExpression;
import guru.interlis.validation.FunctionContext;
import guru.interlis.validation.ValidationFunction;

import static guru.interlis.model.TypeKind.*;
import static guru.interlis.transfer.TransferValue.Undefined.INSTANCE;

/** Text_V2 operations using zero-based UTF-16 offsets and an exclusive end. */
public final class TextFunctions implements ValidationFunctionProvider {
    private static final String VERSION = "2023-05-25";

    /** Creates a stateless provider. */
    public TextFunctions() {}

    @Override public void register(FunctionRegistry registry) {
        if (!registry.hasModel("Text_V2", VERSION)) return;
        registry.register("Text_V2.matches", VERSION, List.of(TEXT, TEXT), BOOLEAN,
                "guru.interlis.text", "1", new Matches(null));
        registry.register("Text_V2.substring", VERSION, List.of(TEXT, NUMERIC, NUMERIC), TEXT,
                "guru.interlis.text", "1", (args, context, token) -> {
                    if (!(args.getFirst() instanceof TransferValue.Text text)
                            || !(args.get(1) instanceof TransferValue.NumberValue start)) return INSTANCE;
                    try {
                        int from = start.exactValue().intValueExact();
                        int end = args.getLast() instanceof TransferValue.NumberValue n
                                ? n.exactValue().intValueExact() : text.value().length();
                        if (from < 0 || from > end || end > text.value().length()) return INSTANCE;
                        return new TransferValue.Text(text.value().substring(from, end));
                    } catch (ArithmeticException invalidIndex) {
                        return INSTANCE;
                    }
                });
    }

    private record Matches(Pattern pattern) implements ValidationFunction {
        @Override public ValidationFunction prepare(CompiledSchema schema, FunctionCallExpression call) {
            var source = schema.semanticGraph().expression(call.children().getLast()).orElseThrow();
            if (source instanceof LiteralExpression literal && literal.textValue().isPresent()) {
                var compiled = compile(literal.textValue().orElseThrow());
                return compiled == null ? (args, context, token) -> context.unsupported() : new Matches(compiled);
            }
            return this;
        }

        private static Pattern compile(String regex) {
            if (regex.length() > 1024) return null;
            try {
                return Pattern.compile(regex);
            } catch (PatternSyntaxException invalid) {
                return null;
            }
        }

        @Override public TransferValue evaluate(List<TransferValue> args, FunctionContext context, CancellationToken token) {
            if (!(args.getFirst() instanceof TransferValue.Text text)
                    || !(args.getLast() instanceof TransferValue.Text regex)) return INSTANCE;
            var compiled = pattern == null ? compile(regex.value()) : pattern;
            if (compiled == null) return context.unsupported();
            try {
                return new TransferValue.BooleanValue(compiled.matcher(new Input(text.value(), context)).matches());
            } catch (StackOverflowError excessiveBacktracking) {
                return context.unsupported();
            }
        }
    }

    // Charge the session visit budget even inside backtracking, and observe cancellation.
    private record Input(String text, FunctionContext context) implements CharSequence {
        @Override public int length() { return text.length(); }
        @Override public char charAt(int i) { context.checkpoint(); return text.charAt(i); }
        @Override public CharSequence subSequence(int from, int to) { return new Input(text.substring(from, to), context); }
        @Override public String toString() { return text; }
    }
}
