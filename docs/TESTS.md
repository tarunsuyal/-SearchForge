# Verification record

Executed in a Linux workspace using Java 21, Spring Boot 3.5.7, H2, locally compiled classes and the JUnit Platform console. Dependencies were downloaded directly for these tests. The UI was built with npm and esbuild.

- Seven JUnit tests passed. They cover tokenization, suggestions, LRU eviction and replacement, all-term filtering, missing terms, deterministic ties and single-index versus two-shard rankings for both models.
- HTTP checks confirmed the LRU hit, a new astronomy.txt upload matching quasar and disappearance of the result after deletion.
- A headless Chromium test loaded the React page, uploaded an example through Library, searched for quasar and opened Metrics. preview.png is an actual local screenshot.
- A separate coordinator and four worker JVMs served two logical shards over loopback HTTP. With the seeded ten documents, the query search returned the same six ranked results as the embedded index. Stopping one primary retained the six results. Stopping its standby too produced three results with partial=true.
- The Python benchmark completed 100 bypassed and 100 warmed requests with four clients in embedded mode. This tiny test validates the harness, not production performance.

Docker Desktop, the MySQL and Redis integrations, Maven packaging, JMeter and Windows launch scripts were not run here. The Compose YAML and JMeter XML were parsed. Run the README checks before making claims about your own installation.
