package forge;

import static forge.Engine.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.nio.*;
import java.nio.charset.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import redis.clients.jedis.Jedis;

@RestController
@RequestMapping("/api")
@ConditionalOnProperty(name = "role", havingValue = "coordinator", matchIfMissing = true)
class Api {
  final Store store = new Store();
  final String routes = System.getenv().getOrDefault("NODES", "");
  final String[] groups = routes.isEmpty() ? new String[] {"local"} : routes.split(";");
  final String redis = System.getenv("REDIS_HOST");
  final ObjectMapper json = new ObjectMapper();
  final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(600)).build();
  final ExecutorService pool = Executors.newFixedThreadPool(12);
  final Lru<String, List<Hit>> cache = new Lru<>(256);
  final AtomicLong requests = new AtomicLong(), hits = new AtomicLong();
  final long start = System.nanoTime();
  final ArrayDeque<Double> samples = new ArrayDeque<>();
  volatile Catalog catalog;
  volatile double rate;
  int next;

  Api() throws Exception {
    var docs = store.load();
    next = docs.stream().mapToInt(Doc::id).max().orElse(0) + 1;
    catalog = build(docs);
  }

  Catalog build(List<Doc> docs) {
    long begin = System.nanoTime();
    var c = new Catalog(docs, groups.length, routes.isEmpty());
    rate = docs.size() * 1e9 / Math.max(1, System.nanoTime() - begin);
    return c;
  }

  static ResponseStatusException bad() {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST);
  }

  @PostMapping(value = "/documents", headers = "X-SearchForge=upload")
  synchronized int add(@RequestParam("files") MultipartFile[] files) throws Exception {
    if (files.length == 0 || files.length > 50) throw bad();
    var additions = new ArrayList<Doc>();
    for (var file : files) {
      String title =
          Objects.requireNonNullElse(file.getOriginalFilename(), "")
              .replaceAll(".*[/\\\\]", "")
              .strip();
      if (!title.matches("(?i).{1,170}\\.(txt|md)") || file.getSize() > 262144) throw bad();
      String body;
      try {
        body =
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
      } catch (CharacterCodingException e) {
        throw bad();
      }
      if (body.isBlank() || body.indexOf(0) >= 0) throw bad();
      additions.add(new Doc(next++, title, body));
    }
    var docs = new ArrayList<>(catalog.docs.values());
    docs.addAll(additions);
    if (docs.size() > 5000 || docs.stream().mapToLong(d -> d.body().length()).sum() > 8000000)
      throw bad();
    var replacement = build(docs);
    store.insert(additions);
    catalog = replacement;
    return additions.size();
  }

  @DeleteMapping("/documents/{id}")
  synchronized void delete(@PathVariable("id") int id) throws Exception {
    var docs = new ArrayList<>(catalog.docs.values());
    if (!docs.removeIf(d -> d.id() == id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    var replacement = build(docs);
    store.delete(id);
    catalog = replacement;
  }

  record Title(int id, String title) {}

  @GetMapping("/documents")
  List<Title> list() {
    return catalog.docs.values().stream().map(d -> new Title(d.id(), d.title())).toList();
  }

  @GetMapping("/documents/{id}")
  Doc read(@PathVariable("id") int id) {
    Doc d = catalog.docs.get(id);
    if (d == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return d;
  }

  @GetMapping("/suggest")
  List<String> suggest(@RequestParam("q") String q) {
    return q.isBlank() || q.length() > 64
        ? List.of()
        : catalog.trie.suggest(q.toLowerCase(Locale.ROOT));
  }

  HttpResponse<String> post(String url, Object body) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  record Part(String source, List<Hit> results) {}

  Part shard(Catalog c, Query q, int i) {
    if (routes.isEmpty()) return new Part("local", c.local.get(i).search(q));
    for (String node : groups[i].split(",")) {
      try {
        var r = post(node + "/rank", q);
        if (r.statusCode() == 409) {
          if (post(node + "/index", c.batches.get(i)).statusCode() != 200) continue;
          r = post(node + "/rank", q);
        }
        if (r.statusCode() == 200)
          return new Part(
              URI.create(node).getHost(), Arrays.asList(json.readValue(r.body(), Hit[].class)));
      } catch (Exception ignored) {
        /* try the next replica */
      }
    }
    return new Part("offline", List.of());
  }

  List<Hit> shared(String key, List<Hit> value) {
    if (redis != null)
      try (var j = new Jedis(redis, 6379, 350)) {
        if (value != null) j.setex(key, 300, json.writeValueAsString(value));
        else {
          var data = j.get(key);
          if (data != null) return Arrays.asList(json.readValue(data, Hit[].class));
        }
      } catch (Exception ignored) {
        /* cache failures must not block search */
      }
    return null;
  }

  record Row(int id, String title, String snippet, double score) {}

  record Answer(
      List<Row> results, boolean partial, List<String> sources, String cache, double ms) {}

  @GetMapping("/search")
  Answer search(
      @RequestParam("q") String text,
      @RequestParam(value = "k", defaultValue = "10") int k,
      @RequestParam(value = "all", defaultValue = "false") boolean all,
      @RequestParam(value = "model", defaultValue = "bm25") String model,
      @RequestParam(value = "fresh", defaultValue = "false") boolean fresh) {
    long begin = System.nanoTime();
    if (text.length() > 250 || k < 1 || k > 50 || !Set.of("bm25", "tfidf").contains(model))
      throw bad();
    var terms = words(text).stream().distinct().sorted().toList();
    if (terms.isEmpty()) throw bad();
    Catalog c = catalog;
    Query query = c.query(terms, k, all, model.equals("bm25"));
    String key =
        "sf:" + c.version + ":" + k + ":" + all + ":" + model + ":" + String.join(" ", terms);
    List<Hit> found = fresh ? null : cache.get(key);
    String layer = "LRU";
    if (found == null && !fresh) {
      found = shared(key, null);
      layer = "Redis";
      if (found != null) cache.put(key, found);
    }
    var sources = new ArrayList<String>();
    boolean partial = false;
    if (found == null) {
      layer = "Index";
      var futures =
          IntStream.range(0, groups.length)
              .mapToObj(i -> CompletableFuture.supplyAsync(() -> shard(c, query, i), pool))
              .toList();
      var merged = new ArrayList<Hit>();
      for (var f : futures) {
        Part p = f.join();
        sources.add(p.source);
        merged.addAll(p.results);
        partial |= p.source.equals("offline");
      }
      found = merged.stream().sorted(BEST).limit(k).toList();
      if (!partial) {
        cache.put(key, found);
        shared(key, found);
      }
    } else hits.incrementAndGet();
    var rows =
        found.stream()
            .map(
                h -> {
                  Doc d = c.docs.get(h.id());
                  String body = d.body(), lower = body.toLowerCase(Locale.ROOT);
                  int pos =
                      terms.stream().mapToInt(lower::indexOf).filter(i -> i >= 0).min().orElse(0);
                  int from = Math.min(body.length(), Math.max(0, pos - 55));
                  return new Row(
                      d.id(),
                      d.title(),
                      (from > 0 ? "…" : "")
                          + body.substring(from, Math.min(body.length(), from + 240)),
                      h.score());
                })
            .toList();
    double ms = (System.nanoTime() - begin) / 1e6;
    requests.incrementAndGet();
    synchronized (samples) {
      if (samples.size() == 1000) samples.removeFirst();
      samples.add(ms);
    }
    return new Answer(rows, partial, sources, layer, ms);
  }

  @GetMapping("/stats")
  Map<String, Object> stats() {
    var c = catalog;
    double[] times;
    synchronized (samples) {
      times = samples.stream().mapToDouble(x -> x).sorted().toArray();
    }
    long n = requests.get();
    var nodes = new TreeMap<String, String>();
    if (routes.isEmpty()) nodes.put("embedded", "up");
    else
      for (String node : routes.split("[,;]")) {
        boolean up = false;
        try {
          up =
              http.send(
                          HttpRequest.newBuilder(URI.create(node + "/health"))
                              .timeout(Duration.ofMillis(450))
                              .build(),
                          HttpResponse.BodyHandlers.discarding())
                      .statusCode()
                  == 200;
        } catch (Exception ignored) {
        }
        nodes.put(URI.create(node).getAuthority(), up ? "up" : "down");
      }
    return Map.of(
        "docs",
        c.docs.size(),
        "terms",
        c.df.size(),
        "queries",
        n,
        "hitRate",
        100.0 * hits.get() / Math.max(1, n),
        "avg",
        Arrays.stream(times).average().orElse(0),
        "p95",
        times.length == 0 ? 0 : times[(int) Math.ceil(times.length * .95) - 1],
        "qps",
        n * 1e9 / (System.nanoTime() - start),
        "buildRate",
        rate,
        "nodes",
        nodes,
        "shards",
        groups.length);
  }
}
