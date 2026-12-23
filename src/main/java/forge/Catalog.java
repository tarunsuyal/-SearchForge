package forge;

import static forge.Engine.*;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

class Catalog {
  final Map<Integer, Doc> docs = new LinkedHashMap<>();
  final String version = UUID.randomUUID().toString();
  final Trie trie = new Trie();
  final Map<String, Integer> df = new HashMap<>();
  final double avg;
  final List<Batch> batches = new ArrayList<>();
  final List<Index> local = new ArrayList<>();

  Catalog(List<Doc> input, int shards, boolean embedded) {
    input.forEach(d -> docs.put(d.id(), d));
    int total = 0;
    for (var terms : input.parallelStream().map(Engine::frequencies).toList()) {
      for (var pair : terms.entrySet()) {
        total += pair.getValue();
        df.merge(pair.getKey(), 1, Integer::sum);
      }
    }
    df.keySet().forEach(trie::add);
    avg = Math.max(1.0, total / (double) Math.max(1, input.size()));
    for (int i = 0; i < shards; i++) {
      int shard = i;
      var batch =
          new Batch(version, input.stream().filter(d -> (d.id() - 1) % shards == shard).toList());
      batches.add(batch);
      if (embedded) local.add(new Index(batch));
    }
  }

  Query query(List<String> terms, int k, boolean all, boolean bm25) {
    return new Query(
        version,
        terms,
        terms.stream().collect(Collectors.toMap(t -> t, t -> df.getOrDefault(t, 0))),
        docs.size(),
        avg,
        k,
        all,
        bm25);
  }
}

class Store {
  final String url =
      System.getenv().getOrDefault("DB_URL", "jdbc:h2:./data/forge;MODE=MySQL;DB_CLOSE_DELAY=-1");

  Connection connect() throws SQLException {
    return DriverManager.getConnection(
        url, "forge", System.getenv().getOrDefault("DB_PASSWORD", ""));
  }

  List<Doc> load() throws SQLException {
    try (var db = connect();
        var s = db.createStatement()) {
      boolean fresh;
      try (var tables =
          db.getMetaData()
              .getTables(db.getCatalog(), null, "%", new String[] {"TABLE", "BASE TABLE"})) {
        fresh = true;
        while (tables.next())
          if ("documents".equalsIgnoreCase(tables.getString("TABLE_NAME"))) fresh = false;
      }
      s.execute(
          "CREATE TABLE IF NOT EXISTS documents (id INT PRIMARY KEY, title VARCHAR(180), body"
              + " MEDIUMTEXT)");
      if (fresh) insert(SAMPLES);
      var list = new ArrayList<Doc>();
      try (var r = s.executeQuery("SELECT id,title,body FROM documents ORDER BY id")) {
        while (r.next()) list.add(new Doc(r.getInt(1), r.getString(2), r.getString(3)));
      }
      return list;
    }
  }

  void insert(List<Doc> docs) throws SQLException {
    try (var db = connect();
        var p = db.prepareStatement("INSERT INTO documents VALUES(?,?,?)")) {
      db.setAutoCommit(false);
      try {
        for (var d : docs) {
          p.setInt(1, d.id());
          p.setString(2, d.title());
          p.setString(3, d.body());
          p.addBatch();
        }
        p.executeBatch();
        db.commit();
      } catch (SQLException e) {
        db.rollback();
        throw e;
      }
    }
  }

  void delete(int id) throws SQLException {
    try (var db = connect();
        var p = db.prepareStatement("DELETE FROM documents WHERE id=?")) {
      p.setInt(1, id);
      p.executeUpdate();
    }
  }

  static final List<Doc> SAMPLES =
      List.of(
          new Doc(
              1,
              "Building an inverted index",
              "A search engine maps each term to a posting list of document IDs. An inverted index"
                  + " avoids scanning unrelated documents for each search."),
          new Doc(
              2,
              "Ranking search results with BM25",
              "BM25 combines term frequency and document length. A rare word contributes more to"
                  + " the search score than a common one. Repetition has diminishing returns."),
          new Doc(
              3,
              "Distributed search and replication",
              "Split the index into shards. Send each search to every shard in parallel and merge"
                  + " ranked results. A replica can answer when its primary fails."),
          new Doc(
              4,
              "A practical LRU cache",
              "A hash map locates a cache entry. A doubly linked list tracks recency so that a full"
                  + " cache can evict its least recently used entry in constant time."),
          new Doc(
              5,
              "Java thread pools",
              "Java executors queue tasks for worker threads. A bounded pool limits concurrent"
                  + " work. A timeout protects callers when a remote service is slow."),
          new Doc(
              6,
              "Prefix search with a trie",
              "Follow one edge for each character in a prefix. Visit descendant words to suggest"
                  + " search terms for autocomplete."),
          new Doc(
              7,
              "Redis and cache invalidation",
              "Version cache keys whenever the document collection changes. Redis expiry removes"
                  + " old keys while the new index serves fresh search results."),
          new Doc(
              8,
              "Measuring query latency",
              "Report median and p95 latency with throughput. Compare cold search requests against"
                  + " warm cache hits on the same dataset."),
          new Doc(
              9,
              "Transactions in MySQL",
              "Use a database transaction to insert a batch of documents. A rollback prevents a"
                  + " partially written batch from entering the next index."),
          new Doc(
              10,
              "TF-IDF for text retrieval",
              "Term frequency counts occurrences in a document. Inverse document frequency gives"
                  + " rare terms a higher weight across the collection."));
}
