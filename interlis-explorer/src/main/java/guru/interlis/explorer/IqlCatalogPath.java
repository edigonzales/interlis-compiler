package guru.interlis.explorer;

import guru.interlis.transfer.ObjectDescriptor;

import java.util.List;

import static guru.interlis.explorer.IqlSyntax.Path;

/** Resolves a type and its members statically, without selecting any particular collection occurrence. */
record IqlCatalogPath(ObjectDescriptor owner, IqlModel.Member member) {
    ObjectDescriptor target(IqlModel model) {
        return member == null ? owner : model.elementTarget(member).orElse(null);
    }

    static IqlCatalogPath resolve(IqlModel model, IqlDiagnostics diagnostics, Path path) {
        var tokens = path.segments();
        // Prefer a complete declared type name to a shorter type followed by member names.
        int length = path.qualification() == 0 ? Math.min(3, tokens.size()) : path.qualification();
        ObjectDescriptor type;
        while (true) {
            var prefix = new Path(tokens.subList(0, length));
            var candidates = model.describable(prefix.name());
            if (candidates.size() == 1) {
                type = candidates.getFirst();
                break;
            }
            if (model.unsupportedView(prefix.name())) {
                throw prefix.last().error("Unsupported INTERLIS view " + prefix.name());
            }
            boolean qualified = length >= 2 && model.modelNames().contains(tokens.getFirst().text())
                    && (length == 2 || model.topicNames(tokens.getFirst().text()).contains(tokens.get(1).text()));
            if (path.qualification() > 0 || !candidates.isEmpty() || length == 1 || qualified) {
                throw diagnostics.source(prefix, candidates, model.describable(null), "class, association, structure or view");
            }
            length--;
        }
        var result = new IqlCatalogPath(type, null);
        for (int i = length; i < tokens.size(); i++) {
            var token = tokens.get(i);
            var owner = result.target(model);
            if (owner == null) throw tokens.get(i - 1).error("No common model type is known for this path");
            var member = model.member(owner, token.text()).orElse(null);
            if (member == null) {
                if (model.roles(owner).stream().anyMatch(r -> r.name().equals(token.text()))) {
                    throw token.error("Ambiguous member " + token.text() + " on " + owner.name().declared());
                }
                throw diagnostics.member(owner, token, List.of());
            }
            result = new IqlCatalogPath(owner, member);
        }
        return result;
    }
}
