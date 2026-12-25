# Gezielte Prüfwerkzeuge

Die JVM-Artefakte erzeugt Gradle. Für Node-Prüfungen die in
`gradle.properties` gepinnte Node-Version verwenden.

## Installierte Prozesse

```sh
./gradlew :interlis-compiler-cli:installDist
node tools/verification/repository-cache-processes.cjs interlis-compiler-cli/build/install/interlis-compiler/bin/interlis-compiler
node tools/verification/http-network-processes.cjs interlis-compiler-cli/build/install/interlis-compiler/bin/interlis-compiler
node tools/verification/http-redirect-processes.cjs interlis-compiler-cli/build/install/interlis-compiler/bin/interlis-compiler
```

Die CLI-Prüfer betreiben einen lokalen HTTP-Server
und speichern ihre isolierten Läufe unter `build/verification`. Unter Windows
prüft `gradlew.bat packageTest` den installierten
`.bat`-Launcher einschliesslich einer lokalen HTTP-Gegenstelle.
