/** Host for the JVM validator command. */
module guru.interlis.validator.cli {
    uses guru.interlis.validation.ValidationFunctionProvider;
    requires java.xml;
    requires com.google.gson;
    requires guru.interlis.compiler;
    requires guru.interlis.workspace;
    requires guru.interlis.repository;
    requires guru.interlis.transfer;
    requires guru.interlis.xtf;
    requires guru.interlis.csv;
    requires guru.interlis.validation;
    requires guru.interlis.validation.host;
    requires guru.interlis.validation.functions;
    requires guru.interlis.validation.jts;
    requires guru.interlis.validation.mvstore;
}
