# SearchForge
A local document search engine in Java 21, Spring Boot and React. Search plain text, compare two ranking methods, and stop a worker to see how a replica takes over. Ten original sample documents are loaded on first start.

![SearchForge running locally](docs/preview.png)

## Windows quick start

1. Extract the ZIP into a new folder such as C:\Projects\SearchForge. Keep SmartPark separate. Open Docker Desktop in Linux container mode. Initial builds need internet for images, Maven and npm.
2. Double-click **Start-Windows.cmd** inside the folder containing compose.yaml. Or open PowerShell there and run .\Start-Windows.cmd. The script creates a private .env once, builds a shared image, starts MySQL, Redis, four workers and the coordinator, and opens http://127.0.0.1:8090. Allow time for the first build.
3. Search for **distributed search**. Compare Any word and All words by pressing Search after changing each option. Repeat the same query to see LRU. Bypass cache forces the workers to answer. Click a title to read the full text.
4. In Library add examples/astronomy.txt. Search for **quasar**, then remove the file and repeat the search. Metrics shows the node list and timings. Only use non-sensitive files. This is a single-user local demo with no accounts or access control. Keep it on loopback.
5. Double-click **Stop-Windows.cmd** to remove containers while retaining MySQL data. Keep .env with that database. Never commit .env or upload private documents.

### Manual Docker commands

In PowerShell, from this folder, use these if you prefer the terminal.

~~~powershell
if (!(Test-Path .env)) { @(('DB_PASSWORD='+[guid]::NewGuid().ToString('N')), 'WEB_PORT=8090') | Set-Content -Encoding ascii .env }
docker compose build app
docker compose up -d --pull missing
docker compose ps
docker compose logs --tail 40 app
~~~

On Linux or macOS create .env from .env.example using a fresh random hexadecimal password. Run the same docker commands. Build app before starting workers since they use the same local image. Stop with docker compose down. Avoid the -v flag unless discarding the entire database.

### Local alternative without Docker

Install JDK 21, Maven 3.9 and Node 22 or 24 with npm. Close the Docker version before using the same port. Run Local-Windows.cmd. This uses one embedded index, H2 under data/ and the in-memory LRU. It has a separate document collection. Open http://127.0.0.1:8090. Ctrl+C stops the local server. Equivalent PowerShell steps:

~~~powershell
cd ui
npm ci
npm run build
cd ..
New-Item -ItemType Directory -Force public
Copy-Item ui/app.js public/app.js
mvn clean package
java -jar target/searchforge-1.0.jar
~~~

Keep the public folder alongside the working directory when running this local JAR. The Docker build embeds the JavaScript directly.

## Demonstrate failover

Start the full stack, search for search with **Bypass cache** and check the sources. Stop the first primary with docker compose stop alpha. Bypass again. The alpha-copy worker should take over and return the same ranking. Stop its replica with docker compose stop alpha-copy. Bypass again and look for the partial-results warning. Restore both with docker compose start alpha alpha-copy. Wait for Metrics to show both up and retry. Cached complete answers may be served during outages. Partial answers never populate either cache.

## Tests and measurement

- mvn test runs the seven engine tests. The Docker build runs them during packaging.
- With Python 3 and the original sample set, run python docs/check.py 8090 for an HTTP smoke test.
- Run python docs/benchmark.py --port 8090 --workers 4 --requests 100 to compare bypassed and warmed searches. It prints client-side p50, p95 and throughput. A tiny index may be faster without cache overhead.
- Optional JMeter plan for 100 requests to the default port: jmeter -n -t docs/search.jmx -l results.jtl -Jfresh=true. Choose a new results file for each run. Check partial responses separately. The supplied Python benchmark rejects partial responses.
- [Design, API examples and limitations](docs/DESIGN.md) and [verification](docs/TESTS.md).

## Troubleshooting

- Port blocked on Windows: change only WEB_PORT in .env to 8096, rerun Start-Windows.cmd and use http://127.0.0.1:8096.
- Docker engine unavailable: open Docker Desktop and check docker info. If dependency downloads fail, check internet access and retry the build.
- Startup issues: run docker compose ps -a and docker compose logs --tail 40 app alpha. Keep credentials and database logs private.
- Empty results: try Any word or upload a UTF-8 text file. After a restart, a worker builds its index on the first uncached request. Retry with Bypass cache if needed.
- Upload errors: UTF-8 .txt and .md only, max 256 KiB per file, 50 per batch and 6 MB per multipart request. The catalog cap is 5,000 documents or 8 million body characters. Use smaller collections on memory-limited machines.
