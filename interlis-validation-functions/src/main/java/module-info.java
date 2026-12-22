/** Optional, explicitly registered function providers for data validation. */
module guru.interlis.validation.functions {
    requires transitive guru.interlis.validation;
    requires guru.interlis.compiler;
    exports guru.interlis.validation.functions;
}
