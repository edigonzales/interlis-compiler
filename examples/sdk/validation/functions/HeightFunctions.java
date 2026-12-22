package example.heights;

import guru.interlis.model.TypeKind;
import guru.interlis.transfer.TransferValue;
import guru.interlis.validation.FunctionRegistry;
import guru.interlis.validation.ValidationFunctionProvider;

import java.util.List;

public final class HeightFunctions implements ValidationFunctionProvider {
    @Override
    public void register(FunctionRegistry registry) {
        registry.register("HeightFunctions_V1.isValidHeight", "1", List.of(TypeKind.NUMERIC),
                TypeKind.BOOLEAN, "example.heights", "1.0", (args, context, cancellation) -> {
                    if (args.getFirst() == TransferValue.Undefined.INSTANCE) {
                        return TransferValue.Undefined.INSTANCE;
                    }
                    var height = (TransferValue.NumberValue) args.getFirst();
                    return new TransferValue.BooleanValue(height.exactValue().signum() != 0);
                });
    }
}
