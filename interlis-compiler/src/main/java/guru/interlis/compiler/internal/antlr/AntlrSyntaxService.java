package guru.interlis.compiler.internal.antlr;

import guru.interlis.compiler.AnalysisBudget;
import guru.interlis.compiler.internal.AnalysisBudgetExceededException;
import guru.interlis.compiler.internal.DiagnosticCollector;
import guru.interlis.compiler.internal.Fingerprints;
import guru.interlis.compiler.internal.SyntaxWork;
import guru.interlis.diagnostics.Diagnostic;
import guru.interlis.diagnostics.DiagnosticArgument;
import guru.interlis.diagnostics.DiagnosticCatalog;
import guru.interlis.diagnostics.DiagnosticCode;
import guru.interlis.diagnostics.DiagnosticDraft;
import guru.interlis.diagnostics.DiagnosticId;
import guru.interlis.diagnostics.DiagnosticIds;
import guru.interlis.diagnostics.Phase;
import guru.interlis.diagnostics.Severity;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.LanguageVersion;
import guru.interlis.source.ContentFingerprint;
import guru.interlis.source.SourceRange;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.DetectionState;
import guru.interlis.syntax.DocumentSyntax;
import guru.interlis.syntax.FragmentKind;
import guru.interlis.syntax.FragmentSnapshot;
import guru.interlis.syntax.LanguageDetection;
import guru.interlis.syntax.ParseOptions;
import guru.interlis.syntax.SyntaxCoverage;
import guru.interlis.syntax.SyntaxFingerprint;
import guru.interlis.syntax.SourceMetadata;
import guru.interlis.syntax.SyntaxNodeId;
import guru.interlis.syntax.SyntaxService;
import guru.interlis.syntax.SyntaxSnapshot;
import guru.interlis.syntax.SyntaxToken;
import guru.interlis.syntax.TokenKind;
import guru.interlis.syntax.TokenOrigin;
import guru.interlis.syntax.TriviaKind;
import guru.interlis.syntax.TriviaSpan;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.DefaultErrorStrategy;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.WritableToken;
import org.antlr.v4.runtime.atn.PredictionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** ANTLR-backed syntax service; all ANTLR objects stay internal. */
public final class AntlrSyntaxService implements SyntaxService {
    private static final DiagnosticCatalog CATALOG = DiagnosticCatalog.initial();

    @FunctionalInterface
    public interface SnapshotFactory {
        SyntaxSnapshot create(SourceText source, ParseOptions options, LanguageDetection language, DocumentSyntax root,
                              List<SyntaxToken> tokens, List<TriviaSpan> trivia, List<Diagnostic> diagnostics,
                              SyntaxCoverage coverage, SyntaxFingerprint fingerprint, Map<SourceRange, SourceMetadata> metadata,
                              Optional<SyntaxSnapshot.Usage> usage);
    }

    private final SnapshotFactory snapshotFactory;

    public AntlrSyntaxService() {
        this(SyntaxSnapshot::new);
    }

    public AntlrSyntaxService(SnapshotFactory snapshotFactory) {
        this.snapshotFactory = Objects.requireNonNull(snapshotFactory, "snapshotFactory");
    }

    public static List<guru.interlis.syntax.SyntaxServices.ModelDeclaration> scanModels(
            String text, CancellationToken cancellation) {
        cancellation.throwIfCancellationRequested();
        var lexer = new InterlisLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        if (nextVisible(lexer, cancellation).getType() != InterlisLexer.INTERLIS) return List.of();
        var versionToken = nextVisible(lexer, cancellation);
        if (nextVisible(lexer, cancellation).getType() != InterlisLexer.SEMI) return List.of();
        var language = LanguageVersion.fromLiteral(versionToken.getText()).orElse(LanguageVersion.ILI23);
        var models = new ArrayList<guru.interlis.syntax.SyntaxServices.ModelDeclaration>();
        int codePointOffset = 0;
        int utf16Offset = 0;
        var token = nextVisible(lexer, cancellation);
        while (token.getType() != Token.EOF) {
            int start = token.getStartIndex();
            if (token.getType() == InterlisLexer.CONTRACTED) {
                token = nextVisible(lexer, cancellation);
            }
            if (token.getType() == InterlisLexer.TYPE || token.getType() == InterlisLexer.REFSYSTEM
                    || token.getType() == InterlisLexer.SYMBOLOGY) {
                token = nextVisible(lexer, cancellation);
            }
            if (token.getType() != InterlisLexer.MODEL) break;
            token = nextVisible(lexer, cancellation);
            if (token.getType() != InterlisLexer.Name) break;
            String name = token.getText();
            String version = "";
            token = nextVisible(lexer, cancellation);
            while (token.getType() != InterlisLexer.EQ && token.getType() != InterlisLexer.SEMI
                    && token.getType() != InterlisLexer.MODEL && token.getType() != Token.EOF) {
                if (token.getType() == InterlisLexer.VERSION) {
                    token = nextVisible(lexer, cancellation);
                    if (token.getType() != InterlisLexer.STRING) continue;
                    version = guru.interlis.compiler.internal.InterlisStrings.decode(token.getText()).text();
                }
                token = nextVisible(lexer, cancellation);
            }
            utf16Offset = text.offsetByCodePoints(utf16Offset, start - codePointOffset);
            codePointOffset = start;
            models.add(new guru.interlis.syntax.SyntaxServices.ModelDeclaration(name, version, language, utf16Offset));
            // Model terminators use a dot. Topic and class terminators use semicolons.
            while (token.getType() != Token.EOF && token.getType() != InterlisLexer.MODEL) {
                if (token.getType() == InterlisLexer.END) {
                    token = nextVisible(lexer, cancellation);
                    if (token.getType() == InterlisLexer.Name) {
                        token = nextVisible(lexer, cancellation);
                        if (token.getType() == InterlisLexer.DOT) {
                            token = nextVisible(lexer, cancellation);
                            break;
                        }
                    }
                } else {
                    token = nextVisible(lexer, cancellation);
                }
            }
        }
        return List.copyOf(models);
    }

    private static Token nextVisible(InterlisLexer lexer, CancellationToken cancellation) {
        Token token;
        do {
            cancellation.throwIfCancellationRequested();
            token = lexer.nextToken();
        } while (token.getChannel() != Token.DEFAULT_CHANNEL);
        return token;
    }

    @Override
    public SyntaxSnapshot parse(SourceText source, ParseOptions options,
                                CancellationToken cancellation) {
        return parse(source, options, cancellation, null);
    }

    /** Internal entry point that extracts layout roles from the same concrete syntax tree. */
    public SyntaxSnapshot parseForFormatting(SourceText source, ParseOptions options,
                                             CancellationToken cancellation, FormatStructure structure) {
        return parse(source, options, cancellation, Objects.requireNonNull(structure));
    }

    private SyntaxSnapshot parse(SourceText source, ParseOptions options,
                                 CancellationToken cancellation, FormatStructure structure) {
        try { return parseDocument(source, options, cancellation, structure, new SyntaxWork(options.budget(), cancellation)); }
        catch(AnalysisBudgetExceededException limit) {
            throw new guru.interlis.execution.OperationCancelledException(guru.interlis.execution.CancellationReason.RESOURCE_LIMIT);
        }
    }

    public SyntaxSnapshot parseDocument(SourceText source, ParseOptions options,
                                        CancellationToken cancellation, SyntaxWork work) {
        return parseDocument(source, options, cancellation, null, work);
    }

    private SyntaxSnapshot parseDocument(SourceText source, ParseOptions options,
                                         CancellationToken cancellation, FormatStructure structure, SyntaxWork work) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(cancellation, "cancellation");
        cancellation.throwIfCancellationRequested();
        AnalysisBudget budget = options.budget();
        if (source.length() > budget.maxSourceUtf16Length()) {
            throw new AnalysisBudgetExceededException("maxSourceUtf16Length",
                    budget.maxSourceUtf16Length());
        }
        DiagnosticCollector collector = new DiagnosticCollector(CATALOG, budget.maxDiagnostics());
        AntlrOffsetMap offsets = new AntlrOffsetMap(source);
        var charStream = CharStreams.fromString(source.text());
        InterlisLexer lexer = boundedLexer(charStream, work);
        lexer.removeErrorListeners();
        var lexerListener = new CollectingLexerErrorListener(source, offsets, collector);
        lexer.addErrorListener(lexerListener);
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        LanguageDetection detection = detectHeader(tokens, offsets, lexerListener);
        LanguageDetection effectiveDetection = detection;
        if (detection.state() == DetectionState.ABSENT && options.expectedVersion().isPresent()) {
            effectiveDetection = new LanguageDetection(options.expectedVersion(),
                    java.util.Optional.empty(), DetectionState.ASSUMED_FOR_RECOVERY,
                    java.util.Optional.empty());
        }
        if (detection.state() == DetectionState.UNSUPPORTED) {
            collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0005"),
                            Severity.ERROR, Phase.PARSING, "diagnostic.syntax.version")
                    .at(detection.headerRange().orElseGet(() -> source.range(0, 0)))
                    .argument(new DiagnosticArgument.TextArgument("actual",
                            detection.rawVersion().orElse("<unknown>")))
                    .argument(new DiagnosticArgument.IdentifierListArgument("supported",
                            List.of("2.3", "2.4"))));
        }
        if (options.expectedVersion().isPresent() && detection.version().isPresent()
                && !options.expectedVersion().get().equals(detection.version().get())) {
            collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0006"),
                            Severity.ERROR, Phase.PARSING, "diagnostic.syntax.versionConstruct")
                    .at(detection.headerRange().orElseGet(() -> source.range(0, 0)))
                    .argument(new DiagnosticArgument.TextArgument("construct", "language version"))
                    .argument(new DiagnosticArgument.TextArgument("language",
                            detection.rawVersion().orElse("<unknown>"))));
        }

        tokens.fill();
        LanguageVersion language = effectiveDetection.version().orElse(LanguageVersion.ILI23);
        checkTokenProfile(tokens, language, offsets, collector, lexerListener);

        InterlisParser parser = new InterlisParser(tokens);
        parser.getInterpreter().setPredictionMode(PredictionMode.SLL);
        parser.setErrorHandler(new DefaultErrorStrategy() {
            @Override
            protected Token singleTokenDeletion(Parser recognizer) {
                var context = recognizer.getContext();
                var token = recognizer.getCurrentToken();
                // The semicolon ends the damaged domain. The next declaration may
                // start with a token that also introduces a domain type.
                if (context instanceof InterlisParser.DomainDefContext && token.getType() == InterlisParser.SEMI) {
                    return null;
                }
                // A class or structure ending here must keep its closing name.
                if (context instanceof InterlisParser.AttributeDefContext && token.getType() == InterlisParser.END) {
                    return null;
                }
                // Deleting the delimiter would turn the next attribute or closing name into the reference target.
                if (token.getType() == InterlisParser.SEMI || token.getType() == InterlisParser.END) {
                    if (context instanceof InterlisParser.ReferenceAttrContext) return null;
                    if (context instanceof InterlisParser.RestrictedClassOrAssRefContext target
                            && target.getParent() instanceof InterlisParser.ReferenceAttrContext
                            && target.getStart() == token) return null;
                }
                return super.singleTokenDeletion(recognizer);
            }
        });
        parser.removeErrorListeners();
        var parserListener = new CollectingParserErrorListener(offsets, collector);
        parser.addErrorListener(parserListener);
        int recoveriesBefore = work.recoveries();
        var parseBudget = new ParseBudget(budget, cancellation, work);
        parser.addParseListener(parseBudget);parser.addErrorListener(parseBudget);

        InterlisParser.Interlis2defContext tree = null;
        AnalysisBudgetExceededException parseLimit = null;
        try {
            tree = parser.interlis2def();
        } catch (AnalysisBudgetExceededException limit) {
            parseLimit = limit;
        }
        cancellation.throwIfCancellationRequested();

        boolean consumed = tokenAt(tokens) == Token.EOF;
        // The start rule is also used without EOF; the syntax service owns trailing-input diagnostics.
        if (!consumed && tree != null) {
            Token next = tokens.LT(1);
            if (next != null && next.getType() != Token.EOF) {
                collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0004"),
                                Severity.ERROR, Phase.PARSING, "diagnostic.syntax.trailing")
                        .at(offsets.tokenRange(next))
                        .argument(new DiagnosticArgument.TokenArgument("actual",
                                safeTokenText(next))));
            }
        }
        long nodesBefore = work.nodes();
        SyntaxTreeBuilder builder = new SyntaxTreeBuilder(source, offsets, tokens, language, budget, work, collector);
        DocumentSyntax document;
        if(parseLimit!=null) {
            document=new DocumentSyntax(new SyntaxNodeId("syntax-0"),source.range(source.length(),source.length()),List.of());
            return snapshotWithBudget(source,options,effectiveDetection,tokens,offsets,collector,document,builder,parseLimit);
        }
        try {
            document = builder.build(tree);
        } catch (AnalysisBudgetExceededException budgetError) {
            document = new DocumentSyntax(new SyntaxNodeId("syntax-0"),
                    source.range(source.length(), source.length()), List.of());
            return snapshotWithBudget(source, options, effectiveDetection, tokens, offsets,
                    collector, document, builder, budgetError);
        }
        collectVersionViolations(builder, language, collector);
        var metadata=SourceAnnotations.read(source,tokens,offsets,collector,cancellation);
        List<Diagnostic> diagnostics = collector.freeze();
        SyntaxCoverage coverage = new SyntaxCoverage(consumed,
                diagnostics.stream().noneMatch(d -> d.code().value().equals("ILI-SYN-0001")),
                tree != null && diagnostics.stream().noneMatch(d -> d.code().value().startsWith("ILI-SYN-0002")
                        || d.code().value().startsWith("ILI-SYN-0003")
                        || d.code().value().startsWith("ILI-SYN-0004")),
                builder.recoveredRanges(), builder.unsupportedFeatures(), false, false);
        if (structure != null && coverage.parseComplete() && coverage.lexicallyComplete()
                && diagnostics.stream().noneMatch(diagnostic -> diagnostic.severity() == Severity.ERROR)) {
            structure.index(tree, offsets, cancellation);
        }
        var publishedTokens = buildTokens(offsets, tokens);
        return snapshotFactory.create(source, options, effectiveDetection, document,
                publishedTokens, buildTrivia(source, publishedTokens),
                diagnostics, coverage, fingerprint(source, options, effectiveDetection), metadata,
                Optional.of(new SyntaxSnapshot.Usage(work.nodes() - nodesBefore, work.recoveries() - recoveriesBefore)));
    }

    private static LanguageDetection detectHeader(CommonTokenStream tokens, AntlrOffsetMap offsets,
                                                  CollectingLexerErrorListener lexerListener) {
        Token keyword = tokens.LT(1);
        SourceRange keywordRange = offsets.tokenRange(keyword);
        if (keyword.getType() != InterlisLexer.INTERLIS
                || lexerListener.firstErrorOffset() < keywordRange.startOffset()) {
            return LanguageDetection.absent();
        }

        Token number = tokens.LT(2);
        if (number.getType() != InterlisLexer.DecimalNumber && number.getType() != InterlisLexer.PosNumber) {
            return new LanguageDetection(Optional.empty(), Optional.of(keywordRange),
                    DetectionState.UNSUPPORTED, Optional.empty());
        }
        Token end = tokens.LT(3);
        SourceRange endRange = offsets.tokenRange(end);
        boolean terminated = end.getType() == InterlisLexer.SEMI;
        SourceRange header = offsets.source().range(keywordRange.startOffset(),
                terminated ? endRange.endOffset() : endRange.startOffset());
        String rawVersion = number.getText();
        Optional<LanguageVersion> version = terminated && lexerListener.firstErrorOffset() >= header.endOffset()
                ? LanguageVersion.fromLiteral(rawVersion) : Optional.empty();
        return new LanguageDetection(version, Optional.of(header),
                version.isPresent() ? DetectionState.DETECTED : DetectionState.UNSUPPORTED, Optional.of(rawVersion));
    }

    private static InterlisLexer boundedLexer(org.antlr.v4.runtime.CharStream input, SyntaxWork work) {
        return new InterlisLexer(input) {
            @Override
            public Token nextToken() {
                work.token();
                var token = super.nextToken();
                if (token instanceof WritableToken writable && token.getType() != Token.EOF) {
                    writable.setText(token.getText());
                }
                return token;
            }
        };
    }

    private static void collectVersionViolations(SyntaxTreeBuilder builder, LanguageVersion language,
                                                 DiagnosticCollector collector) {
        for (int i = 0; i < builder.versionViolations().size(); i++) {
            LanguageProfile.Feature feature = builder.versionViolations().get(i);
            collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0006"),
                            Severity.ERROR, Phase.PARSING, "diagnostic.syntax.versionConstruct")
                    .at(builder.versionViolationRanges().get(i))
                    .argument(new DiagnosticArgument.TextArgument("construct", feature.label()))
                    .argument(new DiagnosticArgument.TextArgument("language", language.literal())));
        }
    }

    private static int tokenAt(CommonTokenStream tokens) {
        Token token = tokens.LT(1);
        return token == null ? Token.EOF : token.getType();
    }

    private SyntaxSnapshot snapshotWithBudget(SourceText source, ParseOptions options,
                                              LanguageDetection detection,
                                              CommonTokenStream tokens, AntlrOffsetMap offsets,
                                              DiagnosticCollector collector,
                                              DocumentSyntax document,
                                              SyntaxTreeBuilder builder,
                                              AnalysisBudgetExceededException budgetError) {
        DiagnosticId id = DiagnosticIds.create(new DiagnosticCode("ILI-INF-0002"),
                Phase.INFRASTRUCTURE, java.util.Optional.empty(), "diagnostic.limit",
                List.of(new DiagnosticArgument.TextArgument("resource", budgetError.resource()),
                        new DiagnosticArgument.IntegerArgument("limit",
                                java.math.BigInteger.valueOf(budgetError.limit()))));
        Diagnostic diagnostic = new Diagnostic(id, new DiagnosticCode("ILI-INF-0002"),
                Severity.ERROR, Phase.INFRASTRUCTURE, "diagnostic.limit",
                List.of(new DiagnosticArgument.TextArgument("resource", budgetError.resource()),
                        new DiagnosticArgument.IntegerArgument("limit",
                                java.math.BigInteger.valueOf(budgetError.limit()))),
                java.util.Optional.empty(), List.of(), java.util.Optional.empty(), List.of(),
                java.util.Optional.empty(), java.util.Optional.empty(), List.of());
        SyntaxCoverage coverage = new SyntaxCoverage(false, false, false,
                builder.recoveredRanges(), builder.unsupportedFeatures(), true, false);
        var publishedTokens = buildTokens(offsets, tokens);
        return new SyntaxSnapshot(source, options, detection, document,
                publishedTokens, buildTrivia(source, publishedTokens),
                List.of(diagnostic), coverage, fingerprint(source, options, detection),java.util.Map.of());
    }

    private static List<SyntaxToken> buildTokens(AntlrOffsetMap offsets, CommonTokenStream tokens) {
        List<SyntaxToken> result = new ArrayList<>(tokens.size());
        long counter = 0;
        for (Token token : tokens.getTokens()) {
            SourceRange range = offsets.tokenRange(token);
            int channel = token.getChannel();
            String text = Objects.requireNonNullElse(token.getText(), "");
            TokenKind kind = tokenKind(token, text);
            result.add(new SyntaxToken(new SyntaxNodeId("token-" + (++counter)), kind, range,
                    channel, TokenOrigin.SOURCE, text));
        }
        return result;
    }

    private static TokenKind tokenKind(Token token, String text) {
        if (token.getType() == Token.EOF) {
            return TokenKind.EOF;
        }
        if (token.getType() == InterlisLexer.Name) {
            return TokenKind.IDENTIFIER;
        }
        if (token.getType() == InterlisLexer.STRING) {
            return TokenKind.STRING;
        }
        if (token.getType() == InterlisLexer.PosNumber || token.getType() == InterlisLexer.DecimalNumber) {
            return TokenKind.NUMBER;
        }
        if (!text.isEmpty()) {
            // The same ASCII categories as before, with constant stack usage.
            // Hidden-channel separator comments can contain thousands of glyphs.
            boolean keyword = text.charAt(0) >= 'A' && text.charAt(0) <= 'Z';
            boolean punctuation = true;
            for (int index = 0; index < text.length() && (keyword || punctuation); index++) {
                char value = text.charAt(index);
                keyword &= value >= 'A' && value <= 'Z' || index > 0
                        && (value >= '0' && value <= '9' || value == '_');
                punctuation &= value >= '!' && value <= '/' || value >= ':' && value <= '@'
                        || value >= '[' && value <= '`' || value >= '{' && value <= '~';
            }
            if (keyword) return TokenKind.KEYWORD;
            if (punctuation) return TokenKind.PUNCTUATION;
        }
        return TokenKind.OTHER;
    }

    private static List<TriviaSpan> buildTrivia(SourceText source, List<SyntaxToken> tokens) {
        List<TriviaSpan> result = new ArrayList<>();
        int cursor = 0;
        for (SyntaxToken token : tokens) {
            SourceRange range = token.range();
            if (range.startOffset() > cursor) {
                result.add(new TriviaSpan(TriviaKind.WHITESPACE_GAP,
                        source.range(cursor, range.startOffset()),
                        source.text().substring(cursor, range.startOffset())));
            }
            String text = token.text();
            if (token.channel() != Token.DEFAULT_CHANNEL
                    && (text.startsWith("!!") || text.startsWith("/*"))) {
                TriviaKind kind = text.startsWith("!!") ? TriviaKind.DOCUMENTATION_COMMENT
                        : TriviaKind.COMMENT;
                result.add(new TriviaSpan(kind, range, text));
            }
            cursor = Math.max(cursor, range.endOffset());
        }
        if (cursor < source.length()) {
            result.add(new TriviaSpan(TriviaKind.WHITESPACE_GAP,
                    source.range(cursor, source.length()),
                    source.text().substring(cursor)));
        }
        return result;
    }

    private static SyntaxFingerprint fingerprint(SourceText source, ParseOptions options,
                                                 LanguageDetection detection) {
        ContentFingerprint content = source.contentFingerprint();
        String budget = options.budget().toString();
        return new SyntaxFingerprint("SHA-256/syntax-v1",
                Fingerprints.syntax(content.value(), options.mode().name(),
                        detection.version().map(LanguageVersion::literal).orElse("unknown"), budget));
    }

    @Override
    public FragmentSnapshot parseFragment(SourceText source, SourceRange fragment,
                                          FragmentKind kind, LanguageVersion languageVersion,
                                          CancellationToken cancellation) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(fragment, "fragment");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(languageVersion, "languageVersion");
        Objects.requireNonNull(cancellation, "cancellation");
        cancellation.throwIfCancellationRequested();
        if (!source.id().equals(fragment.source())
                || !source.revision().equals(fragment.revision())) {
            throw new IllegalArgumentException("fragment belongs to another source revision");
        }
        return parseMappedFragment(source,fragment,kind,languageVersion,cancellation,source.slice(fragment),n->fragment.startOffset()+n);
    }

    /** Internal typed-path consumer; source IDs/revisions and escape boundaries
     * refer to the original string token, not to a fabricated source document. */
    public FragmentSnapshot parsePathLiteral(SourceText source,SourceRange literal,LanguageVersion language,CancellationToken cancellation) {
        var decoded=guru.interlis.compiler.internal.InterlisStrings.decode(source.slice(literal));
        SourceRange content=source.range(literal.startOffset()+1,literal.endOffset()-1);
        return parseMappedFragment(source,content,FragmentKind.OBJECT_PATH,language,cancellation,decoded.text(),n->literal.startOffset()+decoded.rawOffset(n));
    }

    private FragmentSnapshot parseMappedFragment(SourceText source,SourceRange fragment,FragmentKind kind,
            LanguageVersion languageVersion,CancellationToken cancellation,String fragmentText,java.util.function.IntUnaryOperator originalOffset) {
        cancellation.throwIfCancellationRequested();
        var limits = AnalysisBudget.defaults();
        var work = new SyntaxWork(limits, cancellation);
        DiagnosticCollector collector = new DiagnosticCollector(CATALOG, limits.maxDiagnostics());
        AntlrOffsetMap offsets = new AntlrOffsetMap(source,fragmentText,originalOffset);
        var charStream = CharStreams.fromString(fragmentText);
        InterlisLexer lexer = boundedLexer(charStream, work);
        lexer.removeErrorListeners();
        var lexerListener = new CollectingLexerErrorListener(source, offsets, collector);
        lexer.addErrorListener(lexerListener);
        CommonTokenStream fragmentTokens=new CommonTokenStream(lexer);
        try {
            fragmentTokens.fill();
        } catch (AnalysisBudgetExceededException limit) {
            var root = failedFragment(fragment, kind, collector, limit);
            return new FragmentSnapshot(source, kind, fragment, root, false, collector.freeze(), languageVersion);
        }
        checkTokenProfile(fragmentTokens, languageVersion, offsets, collector, lexerListener);
        InterlisParser parser = new InterlisParser(fragmentTokens);
        parser.removeErrorListeners();
        parser.addErrorListener(new CollectingParserErrorListener(offsets, collector));
        var fragmentBudget=new ParseBudget(limits, cancellation, work);
        parser.addParseListener(fragmentBudget);parser.addErrorListener(fragmentBudget);
        org.antlr.v4.runtime.ParserRuleContext context;
        AnalysisBudgetExceededException fragmentLimit=null;
        try {
            context = switch (kind) {
                case EXPRESSION -> parser.expression();
                case OBJECT_PATH -> parser.objectOrAttributePath();
                case ATTRIBUTE_DECLARATION -> parser.attributeDef();
            };
        } catch (AnalysisBudgetExceededException limit) {
            context=null;fragmentLimit=limit;
        }
        cancellation.throwIfCancellationRequested();
        boolean consumed = fragmentTokens.LA(1) == Token.EOF;
        if (!consumed) {
            Token next = fragmentTokens.LT(1);
            if (next != null && next.getType() != Token.EOF) {
                collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0004"),
                                Severity.ERROR, Phase.PARSING, "diagnostic.syntax.trailing")
                        .at(offsets.tokenRange(next))
                        .argument(new DiagnosticArgument.TokenArgument("actual",
                                safeTokenText(next))));
            }
        }
        SyntaxTreeBuilder builder = new SyntaxTreeBuilder(source, offsets, fragmentTokens,
                languageVersion, limits, work, collector);
        guru.interlis.syntax.SyntaxNode root;
        if (fragmentLimit != null) {
            root = failedFragment(fragment, kind, collector, fragmentLimit);
            consumed = false;
        } else if (context == null) {
            SourceRange range = fragment;
            collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0002"),
                            Severity.ERROR, Phase.PARSING, "diagnostic.syntax.unexpected")
                    .at(range)
                    .argument(new DiagnosticArgument.TokenArgument("actual", "<invalid-fragment>"))
                    .argument(new DiagnosticArgument.IdentifierListArgument("expected",
                            List.of(kind.name()))));
            root = switch (kind) {
                case EXPRESSION, OBJECT_PATH -> new guru.interlis.syntax.UnsupportedExpressionSyntax(
                        new SyntaxNodeId("fragment-root"), range, "FRAGMENT",
                        "fragment could not be parsed");
                case ATTRIBUTE_DECLARATION -> new guru.interlis.syntax.UnsupportedDeclarationSyntax(
                        new SyntaxNodeId("fragment-root"), range, "FRAGMENT",
                        "fragment could not be parsed");
            };
        } else try {
            root = switch (kind) {
                case EXPRESSION -> builder.buildExpressionFragment(
                        (InterlisParser.ExpressionContext) context);
                case OBJECT_PATH -> builder.buildPathFragment(
                        (InterlisParser.ObjectOrAttributePathContext) context);
                case ATTRIBUTE_DECLARATION -> builder.buildAttributeFragment(
                        (InterlisParser.AttributeDefContext) context);
            };
        }
        catch (AnalysisBudgetExceededException limit) {
            root = failedFragment(fragment, kind, collector, limit);
            consumed = false;
        }
        collectVersionViolations(builder, languageVersion, collector);
        return new FragmentSnapshot(source, kind, fragment, root, consumed,
                collector.freeze(), languageVersion);
    }

    private static guru.interlis.syntax.SyntaxNode failedFragment(SourceRange fragment, FragmentKind kind,
            DiagnosticCollector collector, AnalysisBudgetExceededException limit) {
        collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-INF-0002"), Severity.ERROR,
                        Phase.INFRASTRUCTURE, "diagnostic.limit")
                .argument(new DiagnosticArgument.TextArgument("resource", limit.resource()))
                .argument(new DiagnosticArgument.IntegerArgument("limit", java.math.BigInteger.valueOf(limit.limit()))));
        var id = new SyntaxNodeId("fragment-root");
        return kind == FragmentKind.ATTRIBUTE_DECLARATION
                ? new guru.interlis.syntax.UnsupportedDeclarationSyntax(id, fragment, "RESOURCE_LIMIT", limit.resource())
                : new guru.interlis.syntax.UnsupportedExpressionSyntax(id, fragment, "RESOURCE_LIMIT", limit.resource());
    }

    private static void checkTokenProfile(CommonTokenStream tokens, LanguageVersion language,
                                          AntlrOffsetMap offsets, DiagnosticCollector collector,
                                          CollectingLexerErrorListener lexerListener) {
        LanguageProfile.classify(tokens,language);
        for (Token token : tokens.getTokens()) {
            switch (token.getType()) {
                case InterlisLexer.STRING, InterlisLexer.Explanation,
                        InterlisLexer.SingleLineComment, InterlisLexer.BlockComment ->
                    lexerListener.checkUnicode(token);
                default -> { }
            }
            LanguageProfile.featureForToken(token.getType()).ifPresent(feature -> {
                if (!LanguageProfile.supports(language, feature)) {
                    collector.emit(DiagnosticDraft.of(new DiagnosticCode("ILI-SYN-0006"),
                                    Severity.ERROR, Phase.PARSING,
                                    "diagnostic.syntax.versionConstruct")
                            .at(offsets.tokenRange(token))
                            .argument(new DiagnosticArgument.TextArgument("construct",
                                    feature.label()))
                            .argument(new DiagnosticArgument.TextArgument("language",
                                    language.literal())));
                }
            });
        }

    }



    private static String safeTokenText(Token token) {
        String text = token.getText();
        if (text == null) {
            return "<eof>";
        }
        return text.length() > 80 ? text.substring(0, 77) + "..." : text;
    }
}
