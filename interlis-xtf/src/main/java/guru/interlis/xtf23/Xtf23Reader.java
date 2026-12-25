package guru.interlis.xtf23;

import guru.interlis.xtf.XtfXmlParser;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.BlackboxType;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CoordinateType;
import guru.interlis.model.FormattedType;
import guru.interlis.model.GeometryType;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.ModelSymbol;
import guru.interlis.model.Modifier;
import guru.interlis.model.OidType;
import guru.interlis.model.QualifiedName;
import guru.interlis.model.ReferenceType;
import guru.interlis.model.StructureValueType;
import guru.interlis.model.SymbolId;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.model.TextKind;
import guru.interlis.model.TextType;
import guru.interlis.model.TypeDescriptor;
import guru.interlis.model.TypeRef;
import guru.interlis.source.SourceId;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.ModelDescriptor;
import guru.interlis.transfer.ObjectDescriptor;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferName;
import guru.interlis.transfer.TransferObject;
import guru.interlis.transfer.TransferPlan;
import guru.interlis.transfer.TransferReader;
import guru.interlis.transfer.TransferValue;
import guru.interlis.xtf.internal.GeometryParts;
import guru.interlis.xtf.internal.ValueLexemes;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLStreamException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static guru.interlis.transfer.TransferEvent.*;
import static guru.interlis.transfer.TransferIdentity.*;
import static guru.interlis.xtf23.Xtf23Exception.Reason.*;
import static javax.xml.stream.XMLStreamConstants.*;

/**
 * Pulls one XTF 2.3 FULL transfer from a caller-owned byte stream. Constructing this reader
 * performs no input. Close releases the parser without closing the supplied stream.
 * Events are immutable and can be retained after the reader advances.
 * The XML reader bounds depth to 128 elements, scalar text to 1,048,576 UTF-16
 * code units, and input read during any individual parser advance to 8 MiB.
 * The reader holds a transfer-wide index of occurrence IDs whose size grows with
 * the number of distinct BIDs and TIDs.
 */
public final class Xtf23Reader extends TransferReader {
    static final String NAMESPACE = "http://www.interlis.ch/INTERLIS2.3";
    static final Pattern XML_ID = Pattern.compile("(?:" + Xtf23OidSpace.NC_NAME + ":)?[A-Za-z0-9_][A-Za-z0-9_.-]*");
    private static final String VERSION = "2.3";
    static final int MAX_OID_SPACES = 4096;
    static final int MAX_IDENTIFIER = 4096;

    private final TransferPlan plan;
    private final Xtf23Input xml;
    private final Optional<SourceId> source;
    private final Map<String, ModelDescriptor> models;
    private final Map<String, TopicDescriptor> topics;
    private final Map<String, ObjectDescriptor> objects;
    private final Xtf23Layout layout;
    private final Map<SymbolRef, Map<String, PositionedField>> fieldIndexes = new HashMap<>();
    private Map<String, Xtf23OidSpace> oidSpaces = Map.of();
    private Set<SymbolRef> activeTypes = Set.of();
    private List<Xtf23OidSpace> oidSpaceDeclarations = List.of();
    private State state = State.BEFORE_TRANSFER;
    private BasketId basket;

    /** Creates a reader over the nonnull plan and caller-owned input. */
    public Xtf23Reader(TransferPlan plan, InputStream input) {
        this(plan, input, Optional.empty());
    }

    /** Creates a reader with an optional nonnull opaque source identity for events. */
    public Xtf23Reader(TransferPlan plan, InputStream input, Optional<SourceId> source) {
        this(plan, input, source, Xtf23Input::openJdk);
    }

    /** Uses a trusted XML adapter with nonnull arguments. The caller owns the input.
     * Construction performs no I/O. See {@link XtfXmlParser} for mandatory safeguards. */
    public Xtf23Reader(TransferPlan plan, InputStream input, Optional<SourceId> source,
                       XtfXmlParser parser) {
        super(plan, false, IdentityScope.SHARED_BID_FULL_TID);
        this.plan = plan;
        this.source = Objects.requireNonNull(source, "source");
        xml = new Xtf23Input(input, parser);
        models = index(plan.models(), ModelDescriptor::name);
        topics = index(plan.topics(), TopicDescriptor::name);
        objects = index(plan.objects(), ObjectDescriptor::name);
        layout = new Xtf23Layout(plan);
    }

    /** Returns the immutable, ordered OIDSPACE declarations after reading the header.
     * An empty list represents no declarations, including before the first read. */
    public List<Xtf23OidSpace> oidSpaces() {
        return oidSpaceDeclarations;
    }

    @Override
    public Optional<XtfEncoding> xtfEncoding() {
        return Optional.of(XtfEncoding.XTF23);
    }

    @Override
    public Map<String, guru.interlis.model.QualifiedName> stableIdentityNamespaces() {
        var result = new LinkedHashMap<String, guru.interlis.model.QualifiedName>();
        for (var space : oidSpaceDeclarations) {
            result.put(space.alias(), new guru.interlis.model.QualifiedName(List.of(space.domain().split("\\."))));
        }
        return Map.copyOf(result);
    }

    private static <T> Map<String, T> index(List<T> descriptors, Function<T, TransferName> names) {
        return descriptors.stream().collect(Collectors.toUnmodifiableMap(
                value -> names.apply(value).declared().toString(), Function.identity()));
    }

    @Override
    protected Optional<TransferEvent> readEvent(CancellationToken cancellation) {
        xml.begin(cancellation);
        try {
            return switch (state) {
                case BEFORE_TRANSFER -> Optional.of(startTransfer());
                case BETWEEN_BASKETS -> Optional.of(basketOrEndTransfer());
                case IN_BASKET -> Optional.of(objectOrEndBasket());
                case DONE -> Optional.empty();
            };
        } catch (XMLStreamException failure) {
            clearTransferState();
            throw xml.translate(failure);
        } catch (RuntimeException failure) {
            clearTransferState();
            throw failure instanceof Xtf23Exception xtfFailure ? xml.locate(xtfFailure) : failure;
        } finally {
            xml.finish();
        }
    }

    @Override
    protected void release() {
        clearTransferState();
        xml.close();
    }

    private void clearTransferState() {
        basket = null;
        oidSpaces = Map.of();
        clearBasketState();
    }

    private void clearBasketState() {
        activeTypes = Set.of();
        fieldIndexes.clear();
    }

    private StartTransfer startTransfer() throws XMLStreamException {
        xml.open();
        require(START_ELEMENT, xml.nextTag(), "TRANSFER");
        attributes(true);
        require(START_ELEMENT, xml.nextTag(), "HEADERSECTION");
        var header = attributes(false, "VERSION", "SENDER");
        if (!VERSION.equals(required(header, "VERSION"))) {
            throw xml.error(INVALID_WIRE, "Expected XTF header VERSION " + VERSION);
        }
        String sender = required(header, "SENDER");
        require(START_ELEMENT, xml.nextTag(), "MODELS");
        attributes(false);
        var declarations = readModels();

        int token = xml.nextTag();
        if (is(START_ELEMENT, token, "ALIAS")) {
            attributes(false);
            if (!is(END_ELEMENT, xml.nextTag(), "ALIAS")) {
                throw xml.error(UNSUPPORTED, "Nonempty polymorphic ALIAS tables are unsupported");
            }
            token = xml.nextTag();
        }
        Map<String, Xtf23OidSpace> spaces = Map.of();
        if (is(START_ELEMENT, token, "OIDSPACES")) {
            spaces = readOidSpaces();
            token = xml.nextTag();
        }
        Optional<String> comment = Optional.empty();
        if (is(START_ELEMENT, token, "COMMENT")) {
            attributes(false);
            comment = Optional.of(xml.text());
            token = xml.nextTag();
        }
        require(END_ELEMENT, token, "HEADERSECTION");
        require(START_ELEMENT, xml.nextTag(), "DATASECTION");
        attributes(false);
        oidSpaces = spaces;
        oidSpaceDeclarations = List.copyOf(spaces.values());
        state = State.BETWEEN_BASKETS;
        return new StartTransfer(source, Optional.of(sender), comment, declarations);
    }

    private List<ModelDeclaration> readModels() throws XMLStreamException {
        var declarations = new ArrayList<ModelDeclaration>();
        var declared = new HashSet<SymbolRef>();
        int token = xml.nextTag();
        while (!is(END_ELEMENT, token, "MODELS")) {
            require(START_ELEMENT, token, "MODEL");
            var attributes = attributes(false, "NAME", "VERSION", "URI");
            String name = required(attributes, "NAME");
            String version = required(attributes, "VERSION");
            String issuer = required(attributes, "URI");
            var model = models.get(name);
            if (model == null) {
                throw xml.error(INVALID_WIRE, "Unknown XTF model " + name);
            }
            if (model.languageVersion() != LanguageVersion.ILI23) {
                throw xml.error(UNSUPPORTED, "Model " + name + " does not use INTERLIS 2.3");
            }
            var symbol = (ModelSymbol) plan.symbol(model.symbol()).known().orElseThrow();
            if (symbol.translation().isPresent()) {
                throw xml.error(UNSUPPORTED, "Translated models require an XTF ALIAS table");
            }
            if (!version.equals(model.modelVersion())) {
                throw xml.error(INVALID_WIRE, "XTF version conflicts with model " + name);
            }
            if (!declared.add(model.symbol())) {
                throw xml.error(INVALID_WIRE, "Repeated XTF model declaration " + name);
            }
            require(END_ELEMENT, xml.nextTag(), "MODEL");
            declarations.add(new ModelDeclaration(model.symbol(), model.languageVersion(),
                    Optional.of(version), Optional.of(issuer)));
            token = xml.nextTag();
        }
        if (declarations.isEmpty()) {
            throw xml.error(INVALID_WIRE, "MODELS requires at least one MODEL");
        }
        return declarations;
    }

    private Map<String, Xtf23OidSpace> readOidSpaces() throws XMLStreamException {
        attributes(false);
        var spaces = new LinkedHashMap<String, Xtf23OidSpace>();
        int token = xml.nextTag();
        while (!is(END_ELEMENT, token, "OIDSPACES")) {
            if (spaces.size() == MAX_OID_SPACES) {
                throw xml.error(LIMIT_EXCEEDED, "Too many XTF OIDSPACE declarations");
            }
            require(START_ELEMENT, token, "OIDSPACE");
            var attributes = attributes(false, "NAME", "OIDDOMAIN");
            String alias = required(attributes, "NAME");
            String domain = required(attributes, "OIDDOMAIN");
            Xtf23OidSpace space;
            try {
                space = new Xtf23OidSpace(alias, domain);
            } catch (IllegalArgumentException e) {
                throw xml.error(INVALID_WIRE, e.getMessage());
            }
            if (spaces.putIfAbsent(alias, space) != null) {
                throw xml.error(INVALID_WIRE, "Repeated OIDSPACE alias " + alias);
            }
            require(END_ELEMENT, xml.nextTag(), "OIDSPACE");
            token = xml.nextTag();
        }
        if (spaces.isEmpty()) {
            throw xml.error(INVALID_WIRE, "OIDSPACES requires at least one OIDSPACE");
        }
        return spaces;
    }

    private TransferEvent basketOrEndTransfer() throws XMLStreamException {
        int token = xml.nextTag();
        if (is(END_ELEMENT, token, "DATASECTION")) {
            require(END_ELEMENT, xml.nextTag(), "TRANSFER");
            if (xml.nextTag() != END_DOCUMENT) {
                throw xml.error(INVALID_WIRE, "Unexpected XML after the XTF transfer");
            }
            state = State.DONE;
            clearTransferState();
            return new EndTransfer();
        }
        String tag = elementName(token);
        var topic = topic(tag);
        var attributes = attributes(false, "BID", "TOPICS", "KIND", "STARTSTATE", "ENDSTATE", "CONSISTENCY");
        switch (attributes.getOrDefault("KIND", "FULL")) {
            case "FULL" -> { }
            case "INITIAL", "UPDATE" -> throw xml.error(UNSUPPORTED, "Incremental XTF baskets are unsupported");
            default -> throw xml.error(INVALID_WIRE, "Unknown XTF basket KIND");
        }
        if (attributes.containsKey("STARTSTATE") || attributes.containsKey("ENDSTATE")) {
            throw xml.error(INVALID_WIRE, "A FULL basket cannot carry incremental state");
        }
        var id = basketId(required(attributes, "BID"));
        var extensions = new ArrayList<SymbolRef>();
        if (attributes.containsKey("TOPICS")) {
            var seen = new HashSet<SymbolRef>();
            for (String name : attributes.get("TOPICS").split(",", -1)) {
                SymbolRef extension = topic(name).symbol();
                if (!seen.add(extension)) {
                    throw xml.error(INVALID_WIRE, "Repeated XTF extension topic " + name);
                }
                extensions.add(extension);
            }
        }
        var consistency = consistency(attributes);
        if (isSharedIdentityRegistered(id.value())) {
            throw xml.error(DUPLICATE_ID, "XTF FULL BID/TID collision for " + id.value());
        }
        var allowed = new HashSet<>(topic.objectTypes());
        for (var extension : extensions) {
            allowed.addAll(plan.topic(extension).orElseThrow().objectTypes());
        }
        activeTypes = Set.copyOf(allowed);
        basket = id;
        state = State.IN_BASKET;
        return new StartBasket(id, topic.symbol(), extensions, BasketKind.FULL, consistency,
                Optional.empty(), Optional.empty(), stableId(id.value()), List.of());
    }

    private TransferEvent objectOrEndBasket() throws XMLStreamException {
        int token = xml.nextTag();
        if (token == END_ELEMENT) {
            var event = new EndBasket(basket);
            basket = null;
            clearBasketState();
            state = State.BETWEEN_BASKETS;
            return event;
        }
        String tag = elementName(token);
        var descriptor = objects.get(tag);
        if (descriptor == null || !descriptor.transferable()) {
            throw xml.error(INVALID_WIRE, "Unknown or nontransferable XTF object tag " + tag);
        }
        if (layout.embedded(descriptor).isPresent()) {
            throw xml.error(INVALID_WIRE, "Embedded XTF association cannot occur as a standalone object: " + tag);
        }
        return readObject(descriptor, tag);
    }

    private ObjectEvent readObject(ObjectDescriptor descriptor, String tag) throws XMLStreamException {
        var attributes = attributes(false, "TID", "BID", "OPERATION", "CONSISTENCY");
        if (attributes.containsKey("OPERATION")) {
            throw xml.error(INVALID_WIRE, "A FULL object cannot carry an incremental OPERATION");
        }
        boolean requiresTid = descriptor.kind() == SymbolKind.CLASS || layout.identified(descriptor);
        if (requiresTid != attributes.containsKey("TID")) {
            throw xml.error(INVALID_WIRE, requiresTid ? "Missing XTF attribute TID"
                    : "A link without its own identification cannot carry TID");
        }
        var tid = Optional.ofNullable(attributes.get("TID"))
                .map(value -> new TransferId(identifier(value), IdOrigin.SOURCE));
        tid.ifPresent(value -> {
            if (isSharedIdentityRegistered(value.value())) {
                throw xml.error(DUPLICATE_ID, "XTF FULL BID/TID collision for " + value.value());
            }
        });
        var originalBasket = Optional.ofNullable(attributes.get("BID")).map(this::basketId);
        var consistency = consistency(attributes);
        var identity = new TransferIdentity(basket, originalBasket, tid,
                tid.flatMap(value -> stableId(value.value())).map(ObjectOid::new), source);
        var data = readFields(descriptor, tag, false);
        return new ObjectEvent(new TransferObject(identity,
                new TransferValue.Structured(descriptor.symbol(), data)), Optional.empty(), consistency);
    }

    private record PositionedField(Xtf23Layout.Field field, int position) { }

    private static Map<String, PositionedField> indexFields(List<Xtf23Layout.Field> fields) {
        var index = new HashMap<String, PositionedField>();
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            if (index.putIfAbsent(field.name(), new PositionedField(field, i)) != null) {
                index.put(field.name(), new PositionedField(field, -1));
            }
        }
        return index;
    }

    private Map<SymbolRef, TransferValue> readFields(ObjectDescriptor descriptor, String tag, boolean payloadOnly)
            throws XMLStreamException {
        var fields = payloadOnly ? indexFields(layout.fields(descriptor, activeTypes, true))
                : fieldIndexes.computeIfAbsent(descriptor.symbol(), unused -> indexFields(layout.fields(descriptor, activeTypes, false)));
        var data = new LinkedHashMap<SymbolRef, TransferValue>();
        int lastPosition = -1;
        int token = xml.nextTag();
        while (!is(END_ELEMENT, token, tag)) {
            String name = elementName(token);
            var positioned = fields.get(name);
            if (positioned == null) {
                throw xml.error(INVALID_WIRE, "Unknown XTF field " + name + " on " + tag);
            }
            if (positioned.position() < 0) {
                throw xml.error(UNSUPPORTED, "Ambiguous XTF field " + name + " on " + tag);
            }
            if (positioned.position() <= lastPosition) {
                throw xml.error(INVALID_WIRE, "Repeated or out-of-order XTF field " + name);
            }
            lastPosition = positioned.position();
            var field = positioned.field();
            var value = field.embeddings().isEmpty() ? switch (field.slot()) {
                case AttributeSlot attribute -> readValue(layout.type(attribute.effectiveType()), name);
                case RoleSlot role -> readRole(role, name);
            } : readEmbedded(field, name);
            data.put(field.slot().symbol(), value);
            token = xml.nextTag();
        }
        return data;
    }

    private TransferValue readValue(TypeDescriptor type, String tag) throws XMLStreamException {
        return switch (type.kind()) {
            case TEXT -> readText(((TextType) type).textKind() == TextKind.MTEXT);
            case FORMATTED -> readFormatted((FormattedType) type);
            case BOOLEAN -> readBoolean();
            case ENUMERATION, ALIGNMENT -> readEnumeration();
            case NUMERIC -> {
                attributes(false);
                yield readNumber();
            }
            case REFERENCE -> {
                var result = reference(valueAttributes("REF", "BID"), ((ReferenceType) type).external(), false);
                require(END_ELEMENT, xml.nextTag(), tag);
                yield result;
            }
            case STRUCTURE_VALUE -> {
                attributes(false);
                var result = readStructure(((StructureValueType) type).targetRoots(), xml.nextTag());
                require(END_ELEMENT, xml.nextTag(), tag);
                yield result;
            }
            case COLLECTION -> readCollection((CollectionType) type, tag);
            case BLACKBOX -> readBlackbox((BlackboxType) type, tag);
            case OID -> readOid((OidType) type, tag);
            case CLASS_VALUE -> readModelPath(false);
            case ATTRIBUTE_PATH -> readModelPath(true);
            case COORDINATE, GEOMETRY -> readGeometry(type, tag);
            default -> throw xml.error(UNSUPPORTED, "Unsupported XTF type " + type.kind() + " for " + tag);
        };
    }

    private TransferValue readOid(OidType type, String tag) throws XMLStreamException {
        String lexeme = required(valueAttributes("OID"), "OID");
        String problem = identifierProblem(lexeme);
        if (problem == null && !Xtf23Lexemes.oidValue(type, lexeme)) {
            problem = "Invalid XTF OID value for " + type.oidKind();
        }
        var value = problem == null ? new TransferValue.Oid(lexeme) : invalid(lexeme, problem);
        require(END_ELEMENT, xml.nextTag(), tag);
        return value;
    }

    private TransferValue readModelPath(boolean attribute) throws XMLStreamException {
        attributes(false);
        String lexeme = xml.text();
        if (lexeme.length() > Xtf23Lexemes.MAX_MODEL_PATH_LENGTH) {
            throw xml.error(LIMIT_EXCEEDED, "XTF model path exceeds the length limit");
        }
        var segments = List.of(lexeme.split("\\.", -1));
        if (!Xtf23Lexemes.modelPath(segments, attribute)) {
            return invalid(lexeme, "Invalid qualified XTF model path");
        }
        var path = new QualifiedName(segments);
        return attribute ? new TransferValue.AttributePath(path) : new TransferValue.ClassName(path);
    }

    private TransferValue readBlackbox(BlackboxType type, String tag) throws XMLStreamException {
        attributes(false);
        int token = xml.nextTag();
        var value = switch (type.blackboxKind()) {
            case BINARY -> {
                require(START_ELEMENT, token, "BINBLBOX");
                attributes(false);
                String encoded = xml.text();
                byte[] decoded = ValueLexemes.binary(encoded);
                yield decoded == null ? invalid(encoded, "Invalid XTF BINBLBOX Base64")
                        : new TransferValue.Binary(decoded);
            }
            case XML -> {
                require(START_ELEMENT, token, "XMLBLBOX");
                attributes(false);
                yield new TransferValue.XmlFragment(Xtf23XmlFragment.read(xml));
            }
        };
        require(END_ELEMENT, xml.nextTag(), tag);
        return value;
    }

    private TransferValue readText(boolean multiline) throws XMLStreamException {
        attributes(false);
        String lexeme = xml.text();
        return multiline || Xtf23Lexemes.singleLine(lexeme) ? new TransferValue.Text(lexeme)
                : invalid(lexeme, "Expected single-line XTF text");
    }

    private TransferValue readFormatted(FormattedType type) throws XMLStreamException {
        attributes(false);
        String lexeme = xml.text();
        if (!Xtf23Lexemes.singleLine(lexeme)
                || type.predefined().isPresent() && !ValueLexemes.formatted(type.predefined().orElseThrow(), lexeme, true)) {
            return invalid(lexeme, "Invalid XTF formatted value syntax");
        }
        return new TransferValue.Text(lexeme);
    }

    private TransferValue readBoolean() throws XMLStreamException {
        attributes(false);
        String lexeme = xml.text();
        return switch (lexeme) {
            case "true" -> new TransferValue.BooleanValue(true);
            case "false" -> new TransferValue.BooleanValue(false);
            default -> invalid(lexeme, "Expected XTF BOOLEAN true or false");
        };
    }

    private TransferValue readEnumeration() throws XMLStreamException {
        attributes(false);
        String lexeme = xml.text();
        if (lexeme.length() > Xtf23Lexemes.MAX_MODEL_PATH_LENGTH) {
            throw xml.error(LIMIT_EXCEEDED, "XTF enumeration path exceeds the length limit");
        }
        var path = List.of(lexeme.split("\\.", -1));
        return Xtf23Lexemes.enumeration(path) ? new TransferValue.Enumeration(path)
                : invalid(lexeme, "Invalid XTF enumeration path");
    }

    private TransferValue readNumber() throws XMLStreamException {
        String lexeme = xml.text();
        if (lexeme.length() > Xtf23Lexemes.MAX_NUMERIC_LENGTH) {
            throw xml.error(LIMIT_EXCEEDED, "XTF numeric lexeme exceeds the numeric length limit");
        }
        if (!Xtf23Lexemes.decimal(lexeme)) {
            if (Xtf23Lexemes.nonDecimalNumber(lexeme)) {
                throw xml.error(UNSUPPORTED, "Nondecimal XTF numbers are unsupported");
            }
            return invalid(lexeme, "Invalid XTF decimal value");
        }
        try {
            return Xtf23Lexemes.number(lexeme);
        } catch (NumberFormatException e) {
            throw xml.error(LIMIT_EXCEEDED, "XTF decimal exceeds the supported exact exponent range");
        }
    }

    private TransferValue.Invalid invalid(String lexeme, String problem) {
        return ValueLexemes.invalid(xml.cursor().getLocation(), lexeme, problem);
    }

    private TransferValue readGeometry(TypeDescriptor type, String tag) throws XMLStreamException {
        attributes(false);
        int token = xml.nextTag();
        TransferValue geometry = switch (type) {
            case CoordinateType coordinate -> readCoordinate(token, layout.dimensions(coordinate));
            case GeometryType line -> {
                var curve = layout.curveEncoding(line);
                yield switch (line.geometryKind()) {
                    case POLYLINE -> readPolyline(token, curve);
                    case SURFACE, AREA -> readSurface(token, curve);
                    default -> throw xml.error(UNSUPPORTED, "XTF 2.3 does not encode " + line.geometryKind());
                };
            }
            default -> throw new IllegalStateException("Expected a plan geometry type");
        };
        require(END_ELEMENT, xml.nextTag(), tag);
        return geometry;
    }

    private TransferValue readCoordinate(int token, int dimensions) throws XMLStreamException {
        require(START_ELEMENT, token, "COORD");
        attributes(false);
        var coordinate = readPosition("C", dimensions);
        require(END_ELEMENT, xml.nextTag(), "COORD");
        return coordinate;
    }

    private TransferValue readPosition(String prefix, int dimensions) throws XMLStreamException {
        var ordinates = new ArrayList<TransferValue>(dimensions);
        for (int axis = 1; axis <= dimensions; axis++) {
            require(START_ELEMENT, xml.nextTag(), prefix + axis);
            attributes(false);
            ordinates.add(readNumber());
        }
        return GeometryParts.coordinate(ordinates);
    }

    private TransferValue readPolyline(int token, Xtf23Layout.CurveEncoding curve) throws XMLStreamException {
        require(START_ELEMENT, token, "POLYLINE");
        attributes(false);
        token = xml.nextTag();
        rejectGeometryExtension(token);
        Optional<TransferValue.Structured> lineAttributes = Optional.empty();
        if (!curve.lineAttributeRoots().isEmpty()) {
            require(START_ELEMENT, token, "LINEATTR");
            attributes(false);
            lineAttributes = Optional.of(readStructure(curve.lineAttributeRoots(), xml.nextTag()));
            require(END_ELEMENT, xml.nextTag(), "LINEATTR");
            token = xml.nextTag();
            rejectGeometryExtension(token);
        }
        var start = readCoordinate(token, curve.dimensions());
        var segments = new ArrayList<Object>();
        token = xml.nextTag();
        while (!is(END_ELEMENT, token, "POLYLINE")) {
            rejectGeometryExtension(token);
            String segment = elementName(token);
            segments.add(switch (segment) {
                case "COORD" -> GeometryParts.straight(readCoordinate(token, curve.dimensions()));
                case "ARC" -> readArc(curve.dimensions());
                default -> throw xml.error(INVALID_WIRE, "Unexpected XTF line segment " + segment);
            });
            token = xml.nextTag();
        }
        if (segments.isEmpty()) {
            throw xml.error(INVALID_WIRE, "XTF POLYLINE requires at least one segment after its start position");
        }
        return GeometryParts.line(start, segments, lineAttributes);
    }

    private Object readArc(int dimensions) throws XMLStreamException {
        attributes(false);
        var end = readPosition("C", dimensions);
        var support = readPosition("A", 2);
        TransferValue radius = null;
        int token = xml.nextTag();
        if (is(START_ELEMENT, token, "R")) {
            attributes(false);
            radius = readNumber();
            token = xml.nextTag();
        }
        require(END_ELEMENT, token, "ARC");
        return GeometryParts.arc(end, support, radius, TransferGeometry.RadiusConvention.SIGNED_CLOCKWISE);
    }

    private TransferValue readSurface(int token, Xtf23Layout.CurveEncoding curve) throws XMLStreamException {
        require(START_ELEMENT, token, "SURFACE");
        attributes(false);
        var shell = readBoundary(xml.nextTag(), curve);
        var holes = new ArrayList<Object>();
        token = xml.nextTag();
        while (!is(END_ELEMENT, token, "SURFACE")) {
            holes.add(readBoundary(token, curve));
            token = xml.nextTag();
        }
        return GeometryParts.surface(shell, holes);
    }

    private Object readBoundary(int token, Xtf23Layout.CurveEncoding curve) throws XMLStreamException {
        rejectGeometryExtension(token);
        require(START_ELEMENT, token, "BOUNDARY");
        attributes(false);
        var lines = new ArrayList<TransferValue>();
        token = xml.nextTag();
        while (!is(END_ELEMENT, token, "BOUNDARY")) {
            lines.add(readPolyline(token, curve));
            token = xml.nextTag();
        }
        if (lines.isEmpty()) {
            throw xml.error(INVALID_WIRE, "XTF BOUNDARY requires at least one POLYLINE");
        }
        return GeometryParts.ring(lines);
    }

    private void rejectGeometryExtension(int token) {
        if (is(START_ELEMENT, token, "CLIPPED")) {
            throw xml.error(UNSUPPORTED, "Unsupported XTF geometry element " + elementName(token));
        }
    }

    private TransferValue.Structured readStructure(List<SymbolId> roots, int token) throws XMLStreamException {
        String tag = elementName(token);
        var descriptor = objects.get(tag);
        if (descriptor == null || descriptor.kind() != SymbolKind.STRUCTURE
                || descriptor.modifiers().contains(Modifier.ABSTRACT) || !layout.matchesRoots(descriptor, roots)) {
            throw xml.error(INVALID_WIRE, "Unexpected concrete XTF structure " + tag);
        }
        attributes(false);
        return new TransferValue.Structured(descriptor.symbol(), readFields(descriptor, tag, false));
    }

    private TransferValue.Repeated readCollection(CollectionType collection, String tag) throws XMLStreamException {
        attributes(false);
        if (!(layout.type(new TypeRef(plan.snapshotId(), collection.elementType())) instanceof StructureValueType structure)) {
            throw xml.error(UNSUPPORTED, "XTF 2.3 collections require structure values");
        }
        var values = new ArrayList<TransferValue>();
        int token = xml.nextTag();
        while (!is(END_ELEMENT, token, tag)) {
            values.add(readStructure(structure.targetRoots(), token));
            token = xml.nextTag();
        }
        if (values.isEmpty()) {
            throw xml.error(INVALID_WIRE, "Present XTF collection requires at least one structure");
        }
        return new TransferValue.Repeated(collection.collectionKind(), values);
    }

    private TransferValue readRole(RoleSlot role, String tag) throws XMLStreamException {
        var value = reference(valueAttributes("REF", "BID", "ORDER_POS"), role.role().external(), role.role().ordered());
        require(END_ELEMENT, xml.nextTag(), tag);
        return value;
    }

    private TransferValue readEmbedded(Xtf23Layout.Field field, String tag) throws XMLStreamException {
        var attributes = valueAttributes("REF", "BID", "ORDER_POS");
        var variants = field.embeddings();
        var first = variants.getFirst();
        if (variants.stream().anyMatch(value -> !value.rootOpposite().symbol().equals(first.rootOpposite().symbol()))) {
            throw xml.error(UNSUPPORTED, "Ambiguous embedded XTF role " + tag);
        }
        var firstRole = first.opposite().role();
        var reference = reference(attributes, firstRole.external(), true);
        int token = xml.nextTag();
        if (is(END_ELEMENT, token, tag)) {
            var role = firstRole;
            if (variants.stream().anyMatch(value -> value.opposite().role().external() != role.external()
                    || value.opposite().role().ordered() != role.ordered())) {
                throw xml.error(UNSUPPORTED, "Embedded XTF role needs a concrete association tag: " + tag);
            }
            checkOrdered(attributes.get("ORDER_POS"), role.ordered());
            return reference;
        }
        String associationTag = elementName(token);
        var variant = variants.stream().filter(value -> value.association().name().declared().toString().equals(associationTag))
                .findFirst().orElseThrow(() -> xml.error(INVALID_WIRE, "Unexpected embedded XTF association " + associationTag));
        attributes(false);
        var role = variant.opposite();
        checkOrdered(attributes.get("ORDER_POS"), role.role().ordered());
        if (reference instanceof TransferValue.Reference target && target.external() != role.role().external()) {
            reference = new TransferValue.Reference(target.target(), target.targetBasket(), role.role().external(),
                    target.orderPosition(), target.invalidOrderPosition());
        }
        var fields = readFields(variant.association(), associationTag, true);
        require(END_ELEMENT, xml.nextTag(), tag);
        var values = new LinkedHashMap<SymbolRef, TransferValue>();
        values.put(role.symbol(), reference);
        values.putAll(fields);
        return new TransferValue.Structured(variant.association().symbol(), values);
    }

    private TransferValue reference(Map<String, String> attributes, boolean external, boolean ordered) {
        String ref = required(attributes, "REF");
        String refProblem = identifierProblem(ref);
        String bid = attributes.get("BID");
        String bidProblem = bid == null ? null : identifierProblem(bid);
        String order = attributes.get("ORDER_POS");
        BigInteger position = null;
        TransferValue.Invalid invalidPosition = null;
        if (order != null) {
            if (order.length() > Xtf23Lexemes.MAX_NUMERIC_LENGTH) {
                throw xml.error(LIMIT_EXCEEDED, "XTF ORDER_POS exceeds the numeric length limit");
            }
            checkOrdered(order, ordered);
            if (Xtf23Lexemes.POSITION.matcher(order).matches()) {
                position = new BigInteger(order);
            }
            if (position == null || position.signum() <= 0) {
                position = null;
                invalidPosition = invalid(order, "ORDER_POS requires a positive integer");
            }
        }
        if (refProblem != null || bidProblem != null) {
            var components = new LinkedHashMap<String, TransferValue.Invalid>();
            if (refProblem != null) components.put("REF", invalid(ref, refProblem));
            if (bidProblem != null) components.put("BID", invalid(bid, bidProblem));
            if (invalidPosition != null) components.put("ORDER_POS", invalidPosition);
            return new TransferValue.InvalidReference(components);
        }
        ObjectKey key = ref.indexOf(':') >= 0 ? new ObjectOid(ref) : new TransferId(ref, IdOrigin.SOURCE);
        var targetBasket = bid == null ? Optional.<BasketId>empty() : Optional.of(new BasketId(bid, IdOrigin.SOURCE));
        return new TransferValue.Reference(key, targetBasket, external, Optional.ofNullable(position),
                Optional.ofNullable(invalidPosition));
    }

    private void checkOrdered(String position, boolean ordered) {
        if (position != null && !ordered) {
            throw xml.error(INVALID_WIRE, "ORDER_POS requires an ordered role");
        }
    }

    private TopicDescriptor topic(String name) {
        var topic = topics.get(name);
        if (topic == null) {
            throw xml.error(INVALID_WIRE, "Unknown XTF topic " + name);
        }
        return topic;
    }

    private BasketId basketId(String value) {
        return new BasketId(identifier(value), IdOrigin.SOURCE);
    }

    private String identifier(String value) {
        String problem = identifierProblem(value);
        if (problem != null) throw xml.error(INVALID_WIRE, problem);
        return value;
    }

    private String identifierProblem(String value) {
        if (value.length() > MAX_IDENTIFIER) {
            throw xml.error(LIMIT_EXCEEDED, "XTF identifier exceeds " + MAX_IDENTIFIER + " characters");
        }
        if (!XML_ID.matcher(value).matches()) {
            return "Invalid XTF identifier";
        }
        int separator = value.indexOf(':');
        return separator >= 0 && !oidSpaces.containsKey(value.substring(0, separator))
                ? "Unknown XTF OIDSPACE prefix" : null;
    }

    static Optional<String> stableId(String value) {
        return value.indexOf(':') >= 0 ? Optional.of(value) : Optional.empty();
    }

    private Consistency consistency(Map<String, String> attributes) {
        try {
            return Consistency.valueOf(attributes.getOrDefault("CONSISTENCY", "COMPLETE"));
        } catch (IllegalArgumentException e) {
            throw xml.error(INVALID_WIRE, "Unknown XTF CONSISTENCY value");
        }
    }

    private boolean is(int event, int token, String tag) {
        var cursor = xml.cursor();
        return event == token && NAMESPACE.equals(cursor.getNamespaceURI()) && tag.equals(cursor.getLocalName());
    }

    private void require(int event, int token, String tag) {
        if (!is(event, token, tag)) {
            throw xml.error(INVALID_WIRE, "Expected " + (event == END_ELEMENT ? "end of " : "") + tag);
        }
    }

    private String elementName(int token) {
        var cursor = xml.cursor();
        if (token != START_ELEMENT || !NAMESPACE.equals(cursor.getNamespaceURI())) {
            throw xml.error(INVALID_WIRE, "Expected an element in the XTF 2.3 namespace");
        }
        return cursor.getLocalName();
    }

    private Map<String, String> attributes(boolean allowSchemaLocation, String... names) {
        return attributes(allowSchemaLocation, false, names);
    }

    private Map<String, String> valueAttributes(String... names) {
        return attributes(false, true, names);
    }

    private Map<String, String> attributes(boolean allowSchemaLocation, boolean valueAttributes, String... names) {
        var cursor = xml.cursor();
        int count = cursor.getAttributeCount();
        if (count == 0) return Map.of();
        var allowed = List.of(names);
        var values = new HashMap<String, String>();
        for (int index = 0; index < count; index++) {
            var attribute = cursor.getAttributeName(index);
            String name = attribute.getLocalPart();
            String value = cursor.getAttributeValue(index);
            if (value.length() > Xtf23Input.MAX_TEXT) {
                throw xml.error(LIMIT_EXCEEDED, "XTF attribute exceeds the text limit");
            }
            if (allowSchemaLocation && XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI.equals(attribute.getNamespaceURI())
                    && name.equals("schemaLocation")) {
                continue;
            }
            if (!attribute.getNamespaceURI().isEmpty() || !allowed.contains(name)) {
                throw xml.error(INVALID_WIRE, "Unexpected XTF attribute " + attribute);
            }
            if (!valueAttributes && !Xtf23Lexemes.singleLine(value)) {
                throw xml.error(INVALID_WIRE, "XTF attribute " + name + " must be single-line text");
            }
            values.put(name, value);
        }
        return values;
    }

    private String required(Map<String, String> attributes, String name) {
        var value = attributes.get(name);
        if (value == null) {
            throw xml.error(INVALID_WIRE, "Missing XTF attribute " + name);
        }
        return value;
    }

    private enum State {
        BEFORE_TRANSFER, BETWEEN_BASKETS, IN_BASKET, DONE
    }
}
