module example.heights {
    requires guru.interlis.validation;
    provides guru.interlis.validation.ValidationFunctionProvider with example.heights.HeightFunctions;
}
