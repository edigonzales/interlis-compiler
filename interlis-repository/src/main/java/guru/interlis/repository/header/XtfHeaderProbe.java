package guru.interlis.repository.header;

import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferReader.XtfEncoding;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/** Repository and validator model selection before decoding with the selected plan. */
public final class XtfHeaderProbe {
    public record Header(boolean xtf23, Map<String, Optional<String>> models) { }

    public static final class InvalidHeader extends Exception {
        InvalidHeader(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private XtfHeaderProbe() { }

    public static Header inspect(Path input, CancellationToken token) throws IOException, InvalidHeader {
        token.throwIfCancellationRequested();
        try (var stream = Files.newInputStream(input)) {
            return inspect(stream, token);
        }
    }

    /** Reads the model list without closing the caller's stream. */
    public static Header inspect(InputStream input, CancellationToken token) throws IOException, InvalidHeader {
        try {
            var header = guru.interlis.xtf.XtfHeaderProbe.inspect(input, 512, token);
            return new Header(header.encoding() == XtfEncoding.XTF23, header.models());
        } catch (guru.interlis.xtf.XtfHeaderProbe.InvalidHeader failure) {
            throw new InvalidHeader(failure.getMessage(), failure);
        }
    }
}
