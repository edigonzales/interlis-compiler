package guru.interlis.validation;

import guru.interlis.diagnostics.Severity;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** A diagnostic with separate data and model provenance and an optional spatial witness. */
public record ValidationDiagnostic(ValidationCode code, Severity severity, DataLocation data,
                                   RuleLocation rule, List<String> arguments, Optional<DataLocation> relatedData,
                                   Optional<GeometryEvidence> geometryEvidence) {
    static final String UUID_UPPERCASE = "UUID_UPPERCASE";
    static final String MISSING_TARGET_BID = "MISSING_TARGET_BID";

    public ValidationDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(rule, "rule");
        arguments = List.copyOf(arguments);
        Objects.requireNonNull(relatedData, "relatedData");
        Objects.requireNonNull(geometryEvidence, "geometryEvidence");
    }

    public ValidationDiagnostic(ValidationCode code, Severity severity, DataLocation data,
                                RuleLocation rule, List<String> arguments, Optional<DataLocation> relatedData) {
        this(code, severity, data, rule, arguments, relatedData, Optional.empty());
    }

    public ValidationDiagnostic(ValidationCode code, Severity severity, DataLocation data,
                                RuleLocation rule, List<String> arguments) {
        this(code, severity, data, rule, arguments, Optional.empty());
    }

    /** English fallback message for presentation. */
    public String message() {
        return switch (code) {
            case MALFORMED_TRANSFER_VALUE -> "Supplied value cannot be interpreted.";
            case REQUIRED_VALUE_MISSING -> "Required attribute is absent.";
            case REQUIRED_VALUE_UNDEFINED -> "Required value is undefined.";
            case CARDINALITY_VIOLATION -> "Collection cardinality is outside its bounds.";
            case TYPE_MISMATCH -> "Value has a different family than the model type.";
            case TEXT_TOO_LONG -> "Text exceeds its model length.";
            case TEXT_CHARACTER_NOT_ALLOWED -> arguments.size() == 3
                    ? "Control character " + arguments.get(0) + " is not allowed in " + arguments.get(1)
                            + " at character position " + arguments.get(2) + "."
                    : "Text contains a character outside its repertoire.";
            case TEXT_CHARACTER_OUTSIDE_REPERTOIRE -> repertoireMessage();
            case INVALID_NAME -> "Value is not an INTERLIS name.";
            case INVALID_URI -> "Value is not an INTERLIS URI.";
            case VALUE_OUT_OF_RANGE -> "Value is outside its model range.";
            case ENUM_VALUE_NOT_ALLOWED -> "Enumeration value is outside its model domain.";
            case INVALID_TEMPORAL_VALUE -> "Value does not match its calendar or time domain.";
            case DERIVED_VALUE_MISMATCH -> "Delivered value differs from the bound derivation.";
            case INVALID_FORMATTED_VALUE -> "Value does not match its declared format or bounds.";
            case INVALID_OID -> arguments.contains(UUID_UPPERCASE)
                    ? "INTERLIS.UUIDOID requires lowercase hexadecimal characters (a–f)."
                    : "Identifier does not match its OID domain.";
            case REQUIRED_OID_MISSING -> "The required stable identifier is absent.";
            case REQUIRED_TID_MISSING -> "The required transfer identifier is absent.";
            case COORDINATE_DIMENSION_MISMATCH -> "Coordinate has the wrong number of axes.";
            case SEGMENT_FORM_NOT_ALLOWED -> "Segment form is not allowed by the model.";
            case GEOMETRY_DEGENERATE_SEGMENT -> "Segment has coincident projected endpoints.";
            case GEOMETRY_RING_NOT_CLOSED -> "Surface boundary is not closed and continuous.";
            case GEOMETRY_SELF_INTERSECTION -> geometryEvidence.map(GeometryEvidence::detail)
                    .filter(detail -> !detail.isBlank())
                    .orElse("Geometry contains an invalid segment intersection.");
            case GEOMETRY_HOLE_OUTSIDE_SHELL -> geometryEvidence.map(GeometryEvidence::detail)
                    .filter(detail -> !detail.isBlank())
                    .orElse("Surface hole is outside its allowed region.");
            case GEOMETRY_INTERIOR_DISCONNECTED -> "Surface interior is disconnected.";
            case GEOMETRY_GAP -> "Area coverage has a bounded uncovered region.";
            case GEOMETRY_BOUNDARY_MISMATCH -> geometryEvidence.map(GeometryEvidence::detail)
                    .filter(detail -> !detail.isBlank())
                    .orElse("Surface components have an incompatible shared boundary.");
            case GEOMETRY_AREA_OVERLAP -> "Surface interiors overlap.";
            case GEOMETRY_INVALID_ARC -> "Circular segment does not define a valid arc.";
            case MODEL_VALUE_NOT_ALLOWED -> "Model name is outside the allowed type or attribute path.";
            case MANDATORY_CONSTRAINT_FALSE -> "Mandatory constraint evaluated to false.";
            case DATASET_UNIQUE_DUPLICATE -> "Key duplicates another object in the comparison scope.";
            case EXISTENCE_TARGET_MISSING -> "No permitted target contains the required value.";
            case LOCAL_UNIQUE_DUPLICATE -> "Local structure key duplicates an earlier occurrence.";
            case AMBIGUOUS_OBJECT_IDENTITY -> "More than one object has the referenced identity.";
            case REFERENCE_TARGET_MISSING -> "The referenced object is absent from the closed extent.";
            case ORDER_POSITION_DUPLICATE -> "Ordered relationship contains a duplicate position.";
            case ORDER_POSITION_GAP -> "Complete ordered relationship contains a gap.";
            case COMPOSITION_MULTIPLE_OWNERS -> "A composition part has more than one owner.";
            case COMPOSITION_CYCLE -> "Composition ownership contains a cycle.";
            case REFERENCE_TARGET_TYPE -> "The referenced object is outside the allowed type hierarchy.";
            case REFERENCE_TARGET_BASKET -> arguments.size() > 1 && MISSING_TARGET_BID.equals(arguments.get(1))
                    ? "A cross-basket reference in INTERLIS 2.3 requires the target basket identifier (BID)."
                    : "The referenced object is outside the allowed basket.";
            case SET_CONSTRAINT_FALSE -> "Set constraint evaluated to false for the selected extent.";
            case PLAUSIBILITY_CONSTRAINT_FALSE -> "Population does not meet the required percentage.";
            case DOMAIN_CONSTRAINT_FALSE -> "Domain constraint evaluated to false.";
            case STRUCTURE_TYPE_MISMATCH -> "Structure type is outside the allowed hierarchy.";
        };
    }

    private String repertoireMessage() {
        if (arguments.size() != 4 || arguments.get(1).isEmpty()) return "Character outside the selected repertoire.";
        var name = Character.getName(arguments.get(1).codePointAt(0));
        return "Character " + arguments.get(0) + (name == null ? "" : " (" + name + ")")
                + " at character position " + arguments.get(2) + " is outside " + arguments.get(3) + ".";
    }
}
