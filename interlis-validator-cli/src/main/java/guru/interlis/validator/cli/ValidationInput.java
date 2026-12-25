package guru.interlis.validator.cli;

import guru.interlis.repository.header.XtfHeaderProbe;
import guru.interlis.validation.InputRole;

import java.nio.file.Path;

record ValidationInput(Path path, InputRole role, XtfHeaderProbe.Header header,
                       guru.interlis.validation.host.CsvSource csv) {
    ValidationInput(Path path, InputRole role, XtfHeaderProbe.Header header) {
        this(path, role, header, null);
    }
    String format() {
        return csv != null ? "csv" : header.xtf23() ? "xtf23" : "xtf24";
    }
}
