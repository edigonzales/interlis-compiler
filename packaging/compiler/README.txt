INTERLIS Compiler CLI
Requires Java 25. Set JAVA_HOME or make java available on PATH.

macOS/Linux: ./cli/bin/interlis-compiler check model.ili
Windows:     cli\bin\interlis-compiler.bat check model.ili

Both launchers use -XX:TieredStopAtLevel=1 (C1) for faster short checks.
For large batches, set INTERLIS_COMPILER_OPTS to -XX:TieredStopAtLevel=4
to allow all HotSpot compilation tiers.
