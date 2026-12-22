package guru.interlis.validation.functions;

import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.FunctionRegistry;
import guru.interlis.validation.ValidationFunctionProvider;

import java.util.List;

import static guru.interlis.model.TypeKind.*;
import static guru.interlis.transfer.TransferValue.Undefined.INSTANCE;

/** Text_V2 operations using zero-based UTF-16 offsets and an exclusive end. */
public final class TextFunctions implements ValidationFunctionProvider {
    private static final String VERSION = "2023-05-25";

    /** Creates a stateless provider. */
    public TextFunctions() {}

    @Override public void register(FunctionRegistry registry) {
        if (!registry.hasModel("Text_V2", VERSION)) return;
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
}
