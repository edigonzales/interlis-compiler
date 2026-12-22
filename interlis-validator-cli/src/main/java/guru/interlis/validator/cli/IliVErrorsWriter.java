package guru.interlis.validator.cli;

import com.google.gson.JsonObject;
import guru.interlis.model.*;
import guru.interlis.transfer.TransferIdentity.IdOrigin;
import guru.interlis.validation.DataLocation;
import guru.interlis.validation.GeometryWitness;
import guru.interlis.validation.ValidationDiagnostic;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Fixed IliVErrors 2016-06-10 transfer. A single basket and monotonic TIDs need no growing identity index. */
final class IliVErrorsWriter {
    private final XMLStreamWriter xml;
    private final Map<SymbolId, String> names = new HashMap<>();
    private long sequence;

    IliVErrorsWriter(Writer output) throws XMLStreamException {
        xml = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(output);
        xml.writeStartDocument("UTF-8", "1.0");
        xml.writeStartElement("TRANSFER");
        xml.writeDefaultNamespace("http://www.interlis.ch/INTERLIS2.3");
        xml.writeStartElement("HEADERSECTION");
        xml.writeAttribute("VERSION", "2.3");
        xml.writeAttribute("SENDER", "interlis-validator");
        xml.writeStartElement("MODELS");
        xml.writeEmptyElement("MODEL");
        xml.writeAttribute("NAME", "IliVErrors");
        xml.writeAttribute("VERSION", "2016-06-10");
        xml.writeAttribute("URI", "mailto:ceis@localhost");
        xml.writeEndElement();
        xml.writeEndElement();
        xml.writeStartElement("DATASECTION");
        xml.writeStartElement("IliVErrors.ErrorLog");
        xml.writeAttribute("BID", "b1");
    }

    void models(SemanticGraph graph) {
        graph.qualifiedNames().forEach((name, ids) -> ids.forEach(id -> names.put(id, name.toString())));
    }

    void event(String type, String message, Path path, JsonObject details) throws XMLStreamException {
        start(type, message);
        details.addProperty("message", message);
        if (path != null) {
            field("DataSource", path.toString(), 255);
            details.addProperty("source", path.toString());
        }
        if (details.has("line")) line(details.get("line").getAsInt());
        end(details);
    }

    void diagnostic(ValidationDiagnostic diagnostic, SemanticGraph graph, String message) throws XMLStreamException {
        var data = diagnostic.data();
        var details = ValidationOutput.jsonDiagnostic(diagnostic, graph, message);
        var type = switch (diagnostic.severity()) {
            case ERROR -> "Error";
            case WARNING -> "Warning";
            case INFO -> "Info";
            case HINT -> "DetailInfo";
        };
        start(type, message);
        var tag = data.objectType().map(ref -> names.get(ref.symbol())).orElse(null);
        var rule = names.get(diagnostic.rule().declaration().symbol());
        if (tag != null) details.addProperty("objTag", tag);
        if (rule != null) details.addProperty("iliQName", rule);
        field("ObjTag", tag, 255);
        if (data.tid().isPresent()) {
            var id = data.tid().get();
            field(id.origin() == IdOrigin.SOURCE ? "Tid" : "TechId", id.value(), 40);
        }
        field("IliQName", rule, 255);
        field("DataSource", data.source().map(source -> source.value())
                .or(() -> data.wire().flatMap(DataLocation.WireLocation::input).map(input -> input.value()))
                .orElse(null), 255);
        line(data.wire().map(DataLocation.WireLocation::line).orElse(-1));
        if (diagnostic.geometryEvidence().isPresent()) {
            var evidence = diagnostic.geometryEvidence().get();
            geometry(evidence.witness(), crs(evidence.location(), graph), details.getAsJsonObject("geometryEvidence"));
        }
        end(details);
    }

    private void line(int number) throws XMLStreamException {
        if (number > 0 && number <= 1_000_000_000) element("Line", Integer.toString(number));
    }

    private void start(String type, String message) throws XMLStreamException {
        xml.writeCharacters("\n");
        xml.writeStartElement("IliVErrors.ErrorLog.Error");
        xml.writeAttribute("TID", "e" + ++sequence);
        field("Message", message.replace('–', '-'), 255);
        element("Type", type);
    }

    private void field(String key, String raw, int limit) throws XMLStreamException {
        if (raw == null || raw.isEmpty()) return;
        var value = ValidationLogs.escaped(raw, true);
        if (value.length() > limit) {
            value = value.substring(0, limit - 3) + "...";
        }
        element(key, value);
    }

    private void element(String key, String value) throws XMLStreamException {
        xml.writeStartElement(key);
        xml.writeCharacters(value);
        xml.writeEndElement();
    }

    private void end(JsonObject details) throws XMLStreamException {
        element("TechDetails", ValidationLogs.escaped(details.toString(), true));
        xml.writeEndElement();
    }

    private void geometry(GeometryWitness point, String crs, JsonObject details) throws XMLStreamException {
        if (crs != null) details.addProperty("crs", crs);
        if (!"EPSG:2056".equalsIgnoreCase(crs)) {
            details.addProperty("geometryOmitted", crs == null ? "unknown CRS" : "unsupported CRS");
        } else if (!within(point.x(), 2480000, 2850000) || !within(point.y(), 1060000, 1320000)) {
            details.addProperty("geometryOmitted", "outside IliVErrors extent");
        } else {
            xml.writeStartElement("Geometry");
            xml.writeStartElement("COORD");
            element("C1", point.x().setScale(2, RoundingMode.HALF_UP).toPlainString());
            element("C2", point.y().setScale(2, RoundingMode.HALF_UP).toPlainString());
            xml.writeEndElement();
            xml.writeEndElement();
        }
    }

    private static boolean within(BigDecimal value, int min, int max) {
        return value.compareTo(BigDecimal.valueOf(min)) >= 0 && value.compareTo(BigDecimal.valueOf(max)) <= 0;
    }

    private static String crs(DataLocation location, SemanticGraph graph) {
        for (var step : location.path().reversed()) {
            if (step instanceof DataLocation.Slot slot
                    && graph.symbol(slot.symbol().symbol()).orElse(null) instanceof AttributeSymbol attribute) {
                return crs(attribute, graph);
            }
        }
        return null;
    }

    private static String crs(AttributeSymbol attribute, SemanticGraph graph) {
        var type = graph.type(attribute.declaredType()).orElse(null);
        var meta = attribute.header().metaAttributes().values().get("CRS");
        while (type != null) {
            if (type instanceof CoordinateType coordinate) {
                return meta != null ? meta.text().strip() : coordinate.referenceSystem().orElse(null);
            }
            if (type instanceof CollectionType collection) {
                type = graph.type(collection.elementType()).orElse(null);
                continue;
            }
            var domainId = switch (type) {
                case GeometryType geometry -> geometry.vertexDomain().orElse(null);
                case DomainReferenceType reference -> reference.targetDomain();
                default -> null;
            };
            if (domainId == null || !(graph.symbol(domainId).orElse(null) instanceof DomainSymbol domain)
                    || domain.generic()) return null;
            for (var current = domain; current != null && meta == null;
                    current = (DomainSymbol) current.baseDomain().flatMap(graph::symbol).orElse(null)) {
                meta = current.header().metaAttributes().values().get("CRS");
            }
            type = graph.type(domain.typeId()).orElse(null);
        }
        return null;
    }

    void finish() throws XMLStreamException {
        xml.writeEndDocument();
        xml.close();
    }
}
