package guru.interlis.xtf;

import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.transfer.TransferReader.XtfEncoding;
import guru.interlis.xtf24.Xtf24Limits;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static javax.xml.stream.XMLStreamConstants.*;

/** Reads the transfer encoding and model declarations before a transfer plan is available. */
public final class XtfHeaderProbe {
    private static final String ILI23 = "http://www.interlis.ch/INTERLIS2.3";
    private static final String ILI24 = "http://www.interlis.ch/xtf/2.4/INTERLIS";
    private static final int MAX_MODELS = 4096;
    private static final int MAX_ADVANCE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_MODEL_TEXT = Xtf24Limits.defaults().maxScalarCodeUnits();

    /**
     * Transfer encoding and declarations in wire order. XTF 2.3 supplies model versions;
     * XTF 2.4 supplies names only.
     */
    public record Header(XtfEncoding encoding, Map<String, Optional<String>> models) {
        /** Copies the nonnull declarations in iteration order into an unmodifiable map. */
        public Header {
            Objects.requireNonNull(encoding, "encoding");
            Map.copyOf(models); // Reject null keys and values before retaining the order.
            models = Collections.unmodifiableMap(new LinkedHashMap<>(models));
        }
    }

    /** The transfer encoding or model declarations could not be read. */
    public static final class InvalidHeader extends Exception {
        InvalidHeader(String message) { super(message); }
    }

    private XtfHeaderProbe() { }

    /**
     * Reads through the model list. The nonnull caller-owned stream remains open at an
     * unspecified position. No basket data is decoded; use a fresh stream for the full reader.
     * @param maxNameCodeUnits positive model-name limit in UTF-16 code units
     * @throws InvalidHeader if the XML or model declarations cannot be read
     * @throws IOException on an input error or exceeded probe resource limit
     */
    public static Header inspect(InputStream input, int maxNameCodeUnits, CancellationToken token)
            throws IOException, InvalidHeader {
        return inspect(input, maxNameCodeUnits, token, XtfHeaderProbe::openJdk);
    }

    private static XMLStreamReader openJdk(InputStream input, int depth, int nameLength) throws XMLStreamException {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty("jdk.xml.maxElementDepth", depth);
        factory.setProperty("jdk.xml.elementAttributeLimit", 64);
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("External XML resolution is disabled");
        });
        return factory.createXMLStreamReader(input);
    }

    /** Inspects the header using a trusted nonnull adapter. Ownership and errors match the JDK overload. */
    public static Header inspect(InputStream input, int maxNameCodeUnits, CancellationToken token, XtfXmlParser parser)
            throws IOException, InvalidHeader {
        if (maxNameCodeUnits <= 0) throw new IllegalArgumentException("maxNameCodeUnits must be positive");
        token.throwIfCancellationRequested();
        var stream = new HeaderStream(input, token);
        try {
            var reader = parser.open(stream, 128, 1024);
            try {
                return inspect(reader, stream, maxNameCodeUnits);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException failure) {
            if (failure instanceof XtfXmlParser.LimitExceeded) throw new IOException(failure.getMessage(), failure);
            if (failure.getNestedException() instanceof OperationCancelledException cancelled) throw cancelled;
            if (failure.getNestedException() instanceof IOException io) throw io;
            throw new InvalidHeader(failure.getMessage());
        }
    }

    private static Header inspect(XMLStreamReader reader, HeaderStream stream, int maxNameCodeUnits)
            throws XMLStreamException, InvalidHeader, IOException {
        if (tag(reader, stream) != START_ELEMENT) throw new InvalidHeader("Expected an XTF transfer");
        boolean legacy = named(reader, ILI23, "TRANSFER");
        if (!legacy && !named(reader, ILI24, "transfer")) throw new InvalidHeader("Expected XTF 2.3 or 2.4");
        String namespace = legacy ? ILI23 : ILI24;
        start(reader, stream, namespace, legacy ? "HEADERSECTION" : "headersection");
        if (legacy) {
            if (!"2.3".equals(required(reader, "VERSION"))) throw new InvalidHeader("Expected XTF header VERSION 2.3");
            required(reader, "SENDER");
        }
        String modelsTag = legacy ? "MODELS" : "models";
        String modelTag = legacy ? "MODEL" : "model";
        start(reader, stream, namespace, modelsTag);
        var models = new LinkedHashMap<String, Optional<String>>();
        while (tag(reader, stream) == START_ELEMENT) {
            if (!named(reader, namespace, modelTag)) throw new InvalidHeader("Expected " + modelTag);
            if (models.size() == MAX_MODELS) throw new IOException("XTF header exceeds the model count limit");
            String name;
            Optional<String> version;
            if (legacy) {
                name = required(reader, "NAME");
                version = Optional.of(required(reader, "VERSION"));
                required(reader, "URI");
                if (tag(reader, stream) != END_ELEMENT) throw new InvalidHeader("Expected end of MODEL");
            } else {
                name = modelText(reader, stream);
                version = Optional.empty();
            }
            if (name.length() > maxNameCodeUnits) throw new IOException("XTF header model name exceeds the length limit");
            if (name.isBlank() || models.putIfAbsent(name, version) != null) {
                throw new InvalidHeader("Invalid or repeated header model name");
            }
        }
        if (!reader.isEndElement() || !named(reader, namespace, modelsTag) || models.isEmpty()) {
            throw new InvalidHeader("Expected at least one header model");
        }
        return new Header(legacy ? XtfEncoding.XTF23 : XtfEncoding.XTF24, models);
    }

    private static String modelText(XMLStreamReader reader, HeaderStream stream)
            throws XMLStreamException, InvalidHeader, IOException {
        var text = new StringBuilder();
        while (reader.hasNext()) {
            switch (stream.next(reader)) {
                case END_ELEMENT -> { return text.toString().trim(); }
                case CHARACTERS, CDATA, SPACE -> {
                    if (reader.getTextLength() > MAX_MODEL_TEXT - text.length()) {
                        throw new IOException("XTF header model text exceeds the length limit");
                    }
                    text.append(reader.getText());
                }
                case COMMENT, PROCESSING_INSTRUCTION -> { }
                default -> throw new InvalidHeader("Invalid model name element");
            }
        }
        throw new InvalidHeader("Unexpected end of model name element");
    }

    private static boolean named(XMLStreamReader reader, String namespace, String local) {
        return reader.getName().equals(new QName(namespace, local));
    }

    private static void start(XMLStreamReader reader, HeaderStream stream, String namespace, String local)
            throws XMLStreamException, InvalidHeader {
        if (tag(reader, stream) != START_ELEMENT || !named(reader, namespace, local)) {
            throw new InvalidHeader("Expected " + local);
        }
    }

    private static String required(XMLStreamReader reader, String name) throws InvalidHeader {
        var value = reader.getAttributeValue(null, name);
        if (value == null) throw new InvalidHeader("Missing XTF attribute " + name);
        return value;
    }

    private static int tag(XMLStreamReader reader, HeaderStream stream) throws XMLStreamException, InvalidHeader {
        while (reader.hasNext()) {
            int event = stream.next(reader);
            switch (event) {
                case START_ELEMENT, END_ELEMENT, END_DOCUMENT -> { return event; }
                case COMMENT, PROCESSING_INSTRUCTION, SPACE -> { }
                case CHARACTERS, CDATA -> {
                    if (!reader.isWhiteSpace()) throw new InvalidHeader("Unexpected XML text in header");
                }
                default -> throw new InvalidHeader("Unsupported XML event in header: " + event);
            }
        }
        return END_DOCUMENT;
    }

    private static final class HeaderStream extends FilterInputStream {
        private final CancellationToken token;
        private int remaining = MAX_ADVANCE_BYTES;

        HeaderStream(InputStream input, CancellationToken token) {
            super(Objects.requireNonNull(input, "input"));
            this.token = token;
        }

        int next(XMLStreamReader reader) throws XMLStreamException {
            token.throwIfCancellationRequested();
            remaining = MAX_ADVANCE_BYTES;
            return reader.next();
        }

        @Override public void close() { /* Borrowed stream. */ }

        @Override public int read() throws IOException {
            checkBudget();
            int value = in.read();
            if (value != -1) remaining--;
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            checkBudget();
            int count = in.read(buffer, offset, Math.min(length, remaining));
            if (count > 0) remaining -= count;
            return count;
        }

        private void checkBudget() throws IOException {
            token.throwIfCancellationRequested();
            if (remaining == 0) throw new IOException("XTF header exceeds the parser advance limit");
        }
    }
}
