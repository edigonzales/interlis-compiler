package guru.interlis.gui;

import guru.interlis.compiler.WarningPolicy;
import guru.interlis.diagnostics.DiagnosticLanguage;
import guru.interlis.gui.application.ConfiguredRepository;
import guru.interlis.gui.application.SessionOptions;
import guru.interlis.gui.infrastructure.GuiSettings;
import guru.interlis.repository.FetchPolicy;
import guru.interlis.repository.internal.LocalModelDiscovery;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.util.Optional;
import java.util.stream.Collectors;

final class SettingsDialog {
    record Choice(GuiSettings.Theme theme, SessionOptions options) {}

    private SettingsDialog() {}

    static Optional<Choice> edit(Component parent, GuiSettings.Theme theme, SessionOptions options) {
        var themes = new JComboBox<>(GuiSettings.Theme.values());
        themes.setSelectedItem(theme);
        themes.setName("settings-theme");
        var languages = new JComboBox<>(new String[]{"English", "German"});
        languages.setSelectedIndex(options.diagnosticLanguage() == DiagnosticLanguage.EN ? 0 : 1);
        languages.setName("settings-language");
        var warnings = new JCheckBox("Reject warnings", options.warnings() == WarningPolicy.REJECT_WARNINGS);
        warnings.setName("settings-warnings");
        var policy = options.fetchPolicy();
        var offline = new JCheckBox("Offline", policy.offline());
        offline.setName("settings-offline");
        var fields = new JPanel(new GridLayout(0, 2, 12, 8));
        fields.add(new JLabel("Theme"));
        fields.add(themes);
        fields.add(new JLabel("Diagnostic language"));
        fields.add(languages);
        fields.add(warnings);
        fields.add(offline);

        var entries = new JTextArea(4, 36);
        entries.setName("settings-repositories");
        entries.setText(options.repositories().stream().map(row ->
                (row.enabled() ? "" : "# ") + row.source().base().uri()).collect(Collectors.joining("\n")));
        var repositories = new JPanel(new BorderLayout(0, 6));
        var label = new JLabel("Model repositories in search order");
        label.setLabelFor(entries);
        repositories.add(label, BorderLayout.NORTH);
        repositories.add(new JScrollPane(entries), BorderLayout.CENTER);
        var notes = new JPanel(new GridLayout(0, 1, 0, 4));
        notes.add(new JLabel("One folder or URL per line. Prefix with # to disable."));
        notes.add(new JLabel("Empty uses file folders, then " + LocalModelDiscovery.DEFAULT_REPOSITORY));
        repositories.add(notes, BorderLayout.SOUTH);
        var panel = new JPanel(new BorderLayout(0, 14));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        panel.add(fields, BorderLayout.NORTH);
        panel.add(repositories, BorderLayout.CENTER);
        var problem = new JLabel();

        while (JOptionPane.showConfirmDialog(parent, panel, "Compiler settings",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                var sources = entries.getText().lines().map(String::strip).filter(line -> !line.isEmpty())
                        .map(line -> new ConfiguredRepository(ConfiguredRepository.source(
                                line.startsWith("#") ? line.substring(1) : line), !line.startsWith("#"))).toList();
                var fetch = new FetchPolicy(offline.isSelected(), policy.maxBytes(), policy.connectTimeout(),
                        policy.readTimeout(), policy.requestTimeout());
                var session = new SessionOptions(sources, fetch, options.cache(), options.proxy(),
                        warnings.isSelected() ? WarningPolicy.REJECT_WARNINGS : WarningPolicy.ALLOW_WARNINGS,
                        languages.getSelectedIndex() == 0 ? DiagnosticLanguage.EN : DiagnosticLanguage.DE);
                return Optional.of(new Choice((GuiSettings.Theme) themes.getSelectedItem(), session));
            } catch (IllegalArgumentException invalid) {
                problem.setText("Use unique absolute folders or HTTP(S) bases without credentials, queries or fragments.");
                panel.add(problem, BorderLayout.SOUTH);
            }
        }
        return Optional.empty();
    }
}
