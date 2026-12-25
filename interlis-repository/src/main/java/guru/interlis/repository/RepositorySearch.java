package guru.interlis.repository;

import guru.interlis.compiler.ModelSelector;
import guru.interlis.execution.*;
import guru.interlis.model.LanguageVersion;
import guru.interlis.source.SourceId;
import java.net.URI;
import java.util.*;
import static guru.interlis.repository.RepositorySearchStep.Kind.*;

/** Run-local, lazy repository visitor. Traversal and version reduction follow ili2c 5.6.9. */
final class RepositorySearch {
    private final SourceLoader loader;
    private final RepositoryConfig config;
    private final CancellationToken token;
    private final long limit;
    private final int maxDiagnostics;
    private int warningCount;
    private long work;
    private boolean indexFailures;
    private final Map<SourceLocator,Optional<RepositoryIndex>> indexes=new LinkedHashMap<>();
    private final Map<URI,RepositorySiteReader.Site> sites=new LinkedHashMap<>();
    private final Map<SourceId,SourceLoadException.Reason> unavailable=new LinkedHashMap<>();
    private final Set<SourceId> indexSources=new LinkedHashSet<>();
    private final List<RepositorySearchStep> steps=new ArrayList<>();
    private final Map<URI,Integer> ranks=new LinkedHashMap<>();
    private final java.util.function.Consumer<RepositorySearchStep> observer;
    RepositorySearch(SourceLoader loader,RepositoryConfig config,CancellationToken token,long limit) {
        this(loader,config,token,limit,1000);
    }
    RepositorySearch(SourceLoader loader,RepositoryConfig config,CancellationToken token,long limit,int maxDiagnostics) {
        this(loader, config, token, limit, maxDiagnostics, event -> { });
    }
    RepositorySearch(SourceLoader loader,RepositoryConfig config,CancellationToken token,long limit,int maxDiagnostics,
                     java.util.function.Consumer<RepositorySearchStep> observer) {
        this.loader=loader;this.config=config;this.token=token;this.limit=limit;this.maxDiagnostics=maxDiagnostics;
        this.observer=Objects.requireNonNull(observer,"observer");
        for (var source : config.sources()) {
            var locator = SourceUris.canonicalFile(source.indexLocator().location());
            ranks.computeIfAbsent(URI.create(locator), ignored -> ranks.size());
        }
    }
    List<RepositorySearchStep> steps() { return List.copyOf(steps); }
    Map<SourceId,SourceLoadException.Reason> unavailable() { return Collections.unmodifiableMap(new LinkedHashMap<>(unavailable)); }
    /** Required index failures only; optional sites remain in provenance and warnings. */
    Map<SourceId,SourceLoadException.Reason> unavailableIndexes() {
        var result=new LinkedHashMap<SourceId,SourceLoadException.Reason>();
        unavailable.forEach((source,reason) -> { if(indexSources.contains(source))result.put(source,reason); });
        return Collections.unmodifiableMap(result);
    }
    boolean hasIndexFailures() { return indexFailures; }
    boolean hasOtherVersion(ModelSelector.ByName query) {
        return indexes.values().stream().flatMap(Optional::stream).flatMap(i->i.models().stream()).anyMatch(m->m.name().equals(query.modelName()) && query.modelVersion().filter(v -> !v.equals(m.version())).isPresent()
                && query.sourceHint().filter(id -> !id.value().equals(m.location().toString())).isEmpty());
    }
    private void tick() { token.throwIfCancellationRequested(); if(++work>limit)throw new OperationCancelledException(CancellationReason.RESOURCE_LIMIT); }
    private void note(String model,URI base,RepositorySearchStep.Kind kind,String detail) {
        tick();var step=new RepositorySearchStep(model,base,kind,detail);
        if(step.warning() && ++warningCount>maxDiagnostics)throw new OperationCancelledException(CancellationReason.RESOURCE_LIMIT);
        steps.add(step);
        observer.accept(step);
    }
    private URI base(URI uri) { String s=SourceUris.canonicalFile(uri.toString().trim());return URI.create(s.endsWith("/")?s:s+"/"); }
    Optional<ModelCandidate> find(ModelSelector.ByName query,Optional<LanguageVersion> language) {
        var visited=new HashSet<URI>();var parents=new ArrayDeque<URI>();var children=new ArrayDeque<URI>();
        var roots=new LinkedHashSet<URI>();
        var explicitIndexes=new HashSet<SourceLocator>();
        for (var source : config.sources()) {
            var root=base(source.base().uri());
            roots.add(root);
            visited.add(root);
            var locator=new SourceLocator(SourceUris.canonicalFile(source.indexLocator().location()));
            if (!explicitIndexes.add(locator)) continue;
            var found=visit(query,language,root,locator);if(found.isPresent())return found;
        }
        for(var root:roots) { var site=site(root,query.modelName());parents.addAll(site.parents());children.addAll(site.subsidiaries()); }
        var found=parents(query,language,visited,parents);if(found.isPresent())return found;
        while(!children.isEmpty()) {
            tick();var uri=base(children.removeFirst());if(!visited.add(uri))continue;
            found=visit(query,language,uri);if(found.isPresent())return found;
            var site=site(uri,query.modelName());children.addAll(site.subsidiaries());parents.addAll(site.parents());
            found=parents(query,language,visited,parents);if(found.isPresent())return found;
        }
        return Optional.empty();
    }
    private Optional<ModelCandidate> parents(ModelSelector.ByName query,Optional<LanguageVersion> language,Set<URI> visited,Deque<URI> parents) {
        while(!parents.isEmpty()) {
            tick();var uri=base(parents.removeFirst());if(!visited.add(uri))continue;
            var found=visit(query,language,uri);if(found.isPresent())return found;
            parents.addAll(site(uri,query.modelName()).parents());
        }
        return Optional.empty();
    }
    private Optional<ModelCandidate> visit(ModelSelector.ByName query,Optional<LanguageVersion> language,URI uri) {
        return visit(query, language, uri, new SourceLocator(SourceUris.canonicalFile(uri.resolve("ilimodels.xml").toString())));
    }

    private Optional<ModelCandidate> visit(ModelSelector.ByName query,Optional<LanguageVersion> language,URI uri,SourceLocator locator) {
        note(query.modelName(),uri,LOOKUP,language.map(l -> l==LanguageVersion.ILI23 ? "INTERLIS 2.3" : "INTERLIS 2.4").orElse("INTERLIS 2.4/2.3")+query.modelVersion().map(v -> " version="+v).orElse("")+query.sourceHint().map(id -> " source="+RepositorySearchStep.safeUri(id.value())).orElse(""));
        var index=index(uri,locator,query.modelName());if(index.isEmpty())return Optional.empty();
        var languages=language.map(l->List.of(l==LanguageVersion.ILI23?"ili2_3":"ili2_4")).orElse(List.of("ili2_4","ili2_3"));
        for(String schema:languages) {
            var matches = index.orElseThrow().select(query.modelName(), schema, query.modelVersion(),
                    query.sourceHint().map(SourceId::value), this::tick,
                    (kind, detail) -> note(query.modelName(), uri, kind, detail));
            if (matches.isEmpty()) continue;
            if (matches.size() > 1) throw new AmbiguousSelection(query.modelName(), matches);
            var chosen = matches.getFirst();
            note(query.modelName(),uri,SELECTED,chosen.version()+" "+RepositorySearchStep.safeUri(chosen.location().toString()));
            int rank=ranks.getOrDefault(URI.create(locator.location()), ranks.size());
            return Optional.of(new ModelCandidate(chosen,new RepositoryBase(uri),URI.create(locator.location()),rank));
        }
        return Optional.empty();
    }
    private Optional<RepositoryIndex> index(URI uri,SourceLocator locator,String model) {
        return indexes.computeIfAbsent(locator,key->{
            indexSources.add(new SourceId(locator.location()));
            try { var loaded=loader.load(locator,config.fetchPolicy(),RepositoryCacheRequest.metadata(),token);return Optional.of(new RepositoryIndexReader().read(new IndexPayload(loaded.text()),new RepositoryBase(uri))); }
            catch(SourceLoadException failure) { unavailable.put(new SourceId(locator.location()),failure.reason());note(model,uri,REPOSITORY_UNAVAILABLE,failure.reason().name()); }
            catch(RepositoryIndexException failure) { indexFailures=true;note(model,uri,REPOSITORY_UNAVAILABLE,"INVALID_INDEX"); }
            return Optional.empty();
        });
    }
    private RepositorySiteReader.Site site(URI uri,String model) {
        return sites.computeIfAbsent(uri,key->{
            var locator=new SourceLocator(SourceUris.canonicalFile(uri.resolve("ilisite.xml").toString()));
            try { var loaded=loader.load(locator,config.fetchPolicy(),RepositoryCacheRequest.metadata(),token);return new RepositorySiteReader().read(new IndexPayload(loaded.text()),new RepositoryBase(uri)); }
            catch(SourceLoadException failure) {
                unavailable.put(new SourceId(locator.location()),failure.reason());
                if(failure.reason()!=SourceLoadException.Reason.NOT_FOUND)note(model,uri,SITE_UNAVAILABLE,failure.reason().name());
            } catch(RepositoryIndexException failure) { note(model,uri,SITE_UNAVAILABLE,"INVALID_INDEX"); }
            return new RepositorySiteReader.Site(List.of(),List.of());
        });
    }
    static final class AmbiguousSelection extends RuntimeException {
        final String model;final List<RepositoryModelMetadata> candidates;
        AmbiguousSelection(String model,List<RepositoryModelMetadata> candidates) { this.model=model;this.candidates=List.copyOf(candidates); }
    }
}
