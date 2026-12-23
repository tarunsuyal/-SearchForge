# SearchForge engineering guide

## Code tour

1. src/main/java/forge/Engine.java contains tokenization, a prefix trie, posting lists, two ranking functions, a bounded min-heap and a hand-written LRU. Read EngineTest.java alongside it.
2. Catalog.java builds global term statistics and shard batches, plus the SQL store. Application.java starts Spring and exposes internal worker routes in worker mode.
3. Api.java handles uploads, document reads, deletion, caching, parallel fan-out, merging and measurements. ui/app.jsx renders the React UI. The HTML and CSS live in src/main/resources/static.
4. compose.yaml defines the coordinator, primary/standby pairs, MySQL and Redis. Only the coordinator is published to the host.

## Data flow

The coordinator is the sole writer. It stores UTF-8 text and titles using JDBC prepared statements. Uploads create new documents even if titles match. A batch is validated before insertion. On each edit the coordinator builds a replacement catalog, commits the SQL change, then publishes the new snapshot through a volatile reference. Readers finish against their starting snapshot. A restart loads committed records. Revisions use fresh UUIDs, so cached answers from an older snapshot cannot collide.

Each document is assigned by (id - 1) modulo shard count. Each group has one preferred node and one cold standby. Each worker owns a single shard. For a query, CompletableFuture sends one task per group to a 12-thread pool. The coordinator sends global document frequencies, document count and average length, so scores are comparable. If a worker lacks the revision it returns HTTP 409. The coordinator transfers that shard and retries. On error the next worker in the group is attempted. Timeouts apply per HTTP call, not to the entire query. A group with no responding copy is marked offline. Missing groups produce partial responses even if the result list is empty.

## Search and costs

Text is lowercased with Locale.ROOT. Unicode letter and number runs up to 64 characters become tokens. The title participates in scoring. The trie returns at most six alphabetical completions. Terms are unique within a query. Any word uses the union of postings. All words checks the matched term count. Neither mode is phrase search.
 
For N documents, term frequency f, document frequency d, length L and mean length A, the per-term BM25 contribution is log(1+(N-d+0.5)/(d+0.5)) times 2.2f/(f+1.2(0.25+0.75L/A)). The alternative is log-scaled TF-IDF, (1+log f)(1+log((N+1)/(d+1))). Contributions sum. Ties favor smaller IDs. Local top K is sufficient because every discarded item already has K better or equal items ahead of it in its own group using the same ordering.

For P posting visits and M candidates, scoring and selection take expected O(P + M log K) time plus sorting at most K hits, with O(M + K) extra space. The coordinator sorts at most shards times K hits. The trie uses ordered child maps. The LRU uses a hash map plus a doubly linked list for expected constant-time lookup and eviction. Redis stores complete results for five minutes. The in-process LRU holds 256 keys. Fresh requests bypass reads and refresh complete answers. Each coordinator restart changes the revision, so Redis is useful after LRU eviction within a revision.

## HTTP examples

- GET /api/search?q=distributed%20search&model=bm25&all=true&k=10&fresh=false
- GET /api/suggest?q=se
- GET /api/stats
- GET /api/documents and GET /api/documents/1
- POST /api/documents with multipart field files repeated per file and header X-SearchForge: upload
- DELETE /api/documents/11 removes that ID permanently if present.

PowerShell upload example from the project root:

~~~powershell
curl.exe -H "X-SearchForge: upload" -F "files=@examples/astronomy.txt" http://127.0.0.1:8090/api/documents
~~~

## Limits and interview discussion

This is a small-corpus demonstration. Full rebuilds simplify deletion and cache coherence but make frequent writes expensive. Catalog build rate covers coordinator work only in distributed mode. Search timings exclude browser rendering. A node marked up responds to health checks but may still need its shard. The coordinator, SQL instance and Docker host remain single points of failure. Standbys rebuild on demand rather than continuously replicating changes. There is no authentication, multi-tenant isolation, crawler, PDF extraction or public deployment configuration. Use plain text test documents. Future work includes incremental index segments, prewarming replicas and measuring larger corpora before making scaling claims.
