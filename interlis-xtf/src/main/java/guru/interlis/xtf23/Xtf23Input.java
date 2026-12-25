package guru.interlis.xtf23;

import guru.interlis.xtf.XtfXmlParser;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;

import javax.xml.XMLConstants;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import static guru.interlis.xtf23.Xtf23Exception.Reason.*;
import static javax.xml.stream.XMLStreamConstants.*;

/** Secure cursor over the XTF XML stream. */
final class Xtf23Input {
    static final int MAX_TEXT = 1_048_576;
    static final int MAX_TOKEN_BYTES = 8 * MAX_TEXT;
    static final int MAX_DEPTH = 128;
    static final int MAX_ATTRIBUTES = 64;
    private static final int MAX_NAME = 1024;

    private final BorrowedInput input;
    private final XtfXmlParser parser;
    private XMLStreamReader xml;
    private int depth;
    private final ArrayDeque<NamespaceScope> namespaces = new ArrayDeque<>();

    Xtf23Input(InputStream input) {
        this(input, Xtf23Input::openJdk);
    }

    Xtf23Input(InputStream input, XtfXmlParser parser) {
        this.parser = Objects.requireNonNull(parser);
        this.input = new BorrowedInput(Objects.requireNonNull(input, "input"));
    }

    void begin(CancellationToken cancellation) {
        input.cancellation = cancellation;
    }

    void finish() {
        input.cancellation = CancellationToken.none();
    }

    void open() throws XMLStreamException {
        input.remaining = MAX_TOKEN_BYTES;
        xml = parser.open(input, MAX_DEPTH, MAX_NAME);
        if (!"1.0".equals(xml.getVersion()) || !"UTF-8".equalsIgnoreCase(xml.getCharacterEncodingScheme())
                || !"UTF-8".equalsIgnoreCase(xml.getEncoding())) {
            throw error(INVALID_WIRE, "XTF 2.3 requires an XML 1.0 declaration and UTF-8 encoding");
        }
    }

    static XMLStreamReader openJdk(InputStream input, int depth, int nameLength) throws XMLStreamException {
        var factory = XMLInputFactory.newDefaultFactory();
        try {
            requireProperty(factory, XMLInputFactory.IS_NAMESPACE_AWARE, true);
            requireProperty(factory, XMLInputFactory.IS_COALESCING, false);
            requireProperty(factory, XMLInputFactory.IS_VALIDATING, false);
            requireProperty(factory, XMLInputFactory.SUPPORT_DTD, false);
            requireProperty(factory, XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            requireProperty(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
            requireProperty(factory, "jdk.xml.maxElementDepth", depth);
            requireProperty(factory, "jdk.xml.elementAttributeLimit", MAX_ATTRIBUTES);
            requireProperty(factory, "jdk.xml.maxXMLNameLimit", nameLength);
        } catch (IllegalArgumentException e) {
            throw failure(CONFIGURATION, "Cannot configure the JDK XML input factory", null, e);
        }
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw failure(UNSAFE_XML, "External XML resolution is forbidden", null, null);
        });
        return factory.createXMLStreamReader(input);
    }

    private static void requireProperty(XMLInputFactory factory, String property, Object value) {
        factory.setProperty(property, value);
        if (!value.toString().equals(Objects.toString(factory.getProperty(property), null))) {
            throw new IllegalArgumentException("JDK XML property did not take effect: " + property);
        }
    }

    XMLStreamReader cursor() {
        return xml;
    }

    int next() throws XMLStreamException {
        input.cancellation.throwIfCancellationRequested();
        input.remaining = MAX_TOKEN_BYTES;
        if (xml.getEventType() == END_ELEMENT) {
            if (!namespaces.isEmpty() && namespaces.peek().depth() == depth) {
                namespaces.pop();
            }
            depth--;
        }
        int token = xml.next();
        if (token == DTD || token == ENTITY_REFERENCE) {
            throw error(UNSAFE_XML, "DTD declarations and custom XML entities are forbidden");
        }
        if (token == START_ELEMENT) {
            depth++;
            if (xml.getNamespaceCount() > MAX_ATTRIBUTES) {
                throw error(LIMIT_EXCEEDED, "Too many namespace declarations on an XTF element");
            }
            if (xml.getNamespaceCount() > 0) {
                var declarations = new TreeMap<String, String>();
                for (int i = 0; i < xml.getNamespaceCount(); i++) {
                    String uri = Objects.toString(xml.getNamespaceURI(i), "");
                    if (uri.length() > MAX_TEXT) {
                        throw error(LIMIT_EXCEEDED, "XTF namespace URI exceeds the text limit");
                    }
                    declarations.put(Objects.toString(xml.getNamespacePrefix(i), ""), uri);
                }
                namespaces.push(new NamespaceScope(depth, declarations));
            }
        }
        return token;
    }

    Map<String, String> fragmentNamespaces(boolean root) {
        if (!root) {
            return !namespaces.isEmpty() && namespaces.peek().depth() == depth
                    ? namespaces.peek().declarations() : Map.of();
        }
        var bindings = new TreeMap<String, String>();
        bindings.put("", "");
        for (var scope : namespaces.reversed()) {
            bindings.putAll(scope.declarations());
        }
        return bindings;
    }

    private record NamespaceScope(int depth, Map<String, String> declarations) { }

    int nextTag() throws XMLStreamException {
        while (true) {
            int token = next();
            switch (token) {
                case START_ELEMENT, END_ELEMENT, END_DOCUMENT -> { return token; }
                case COMMENT, PROCESSING_INSTRUCTION -> { }
                case CHARACTERS, CDATA, SPACE -> {
                    if (!xml.isWhiteSpace()) {
                        throw error(INVALID_WIRE, "Unexpected text between XTF elements");
                    }
                }
                default -> throw error(INVALID_WIRE, "Unexpected XML event " + token);
            }
        }
    }

    String text() throws XMLStreamException {
        String first = null;
        StringBuilder chunks = null;
        int remaining = MAX_TEXT;
        while (true) {
            int token = next();
            switch (token) {
                case END_ELEMENT -> { return chunks != null ? chunks.toString() : Objects.toString(first, ""); }
                case COMMENT, PROCESSING_INSTRUCTION -> { }
                case CHARACTERS, CDATA, SPACE -> {
                    int units = xml.getTextLength();
                    if (units > remaining) {
                        throw error(LIMIT_EXCEEDED, "XTF text value exceeds " + MAX_TEXT + " UTF-16 units");
                    }
                    remaining -= units;
                    if (first == null) {
                        first = xml.getText();
                    } else {
                        if (chunks == null) chunks = new StringBuilder(first);
                        chunks.append(xml.getTextCharacters(), xml.getTextStart(), units);
                    }
                }
                default -> throw error(INVALID_WIRE, "Expected text without child elements");
            }
        }
    }

    void close() {
        if (xml != null) {
            try {
                xml.close();
            } catch (XMLStreamException e) {
                throw translate(e);
            } finally {
                xml = null;
                namespaces.clear();
            }
        }
    }

    Xtf23Exception error(Xtf23Exception.Reason reason, String message) {
        return failure(reason, message, xml == null ? null : xml.getLocation(), null);
    }

    Xtf23Exception locate(Xtf23Exception error) {
        if (xml == null || error.line() > 0) {
            return error;
        }
        return failure(error.reason(), error.getMessage(), xml.getLocation(), error);
    }

    Xtf23Exception translate(XMLStreamException e) {
        Throwable nested = e.getNestedException();
        if (nested instanceof Xtf23Exception failure) {
            return failure;
        }
        if (nested instanceof OperationCancelledException cancelled) {
            throw cancelled;
        }
        String message = e.getMessage();
        if (e instanceof XtfXmlParser.LimitExceeded || nested instanceof TokenLimit
                || message != null && message.contains("JAXP0001")) {
            return failure(LIMIT_EXCEEDED, "XML structure or token exceeds the XTF reader limits", e.getLocation(), e);
        }
        if (nested instanceof SourceFailure) {
            return failure(IO, "Cannot read the XTF input stream", e.getLocation(), e);
        }
        return failure(MALFORMED_XML, "Malformed XML: " + message, e.getLocation(), e);
    }

    private static Xtf23Exception failure(Xtf23Exception.Reason reason, String message,
                                          Location location, Throwable cause) {
        return new Xtf23Exception(reason, message, location == null ? -1 : location.getLineNumber(),
                location == null ? -1 : location.getColumnNumber(), cause);
    }

    private static final class TokenLimit extends IOException { }

    private static final class SourceFailure extends IOException {
        SourceFailure(IOException cause) {
            super(cause);
        }
    }

    /** StAX can close the source at EOF. Limit parser reads within an individual XML advance. */
    private static final class BorrowedInput extends FilterInputStream {
        private CancellationToken cancellation = CancellationToken.none();
        private int remaining;

        BorrowedInput(InputStream input) {
            super(input);
        }

        private void requireBudget() throws TokenLimit {
            cancellation.throwIfCancellationRequested();
            if (remaining == 0) {
                throw new TokenLimit();
            }
        }

        @Override
        public int read() throws IOException {
            requireBudget();
            int value;
            try {
                value = in.read();
            } catch (IOException failure) {
                throw new SourceFailure(failure);
            }
            if (value != -1) {
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            requireBudget();
            int count;
            try {
                count = in.read(buffer, offset, Math.min(length, remaining));
            } catch (IOException failure) {
                throw new SourceFailure(failure);
            }
            if (count > 0) {
                remaining -= count;
            }
            return count;
        }

        @Override
        public void close() {
            // The caller owns the source even when StAX reaches EOF or abandons parsing.
        }
    }
}
