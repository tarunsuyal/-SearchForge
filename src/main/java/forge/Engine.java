package forge;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class Engine {
  record Doc(int id, String title, String body) {}

  record Query(
      String version,
      List<String> terms,
      Map<String, Integer> df,
      int size,
      double avg,
      int k,
      boolean all,
      boolean bm25) {}

  record Hit(int id, double score) {}

  record Batch(String version, List<Doc> docs) {}

  static final Comparator<Hit> BEST =
      Comparator.comparingDouble(Hit::score).reversed().thenComparingInt(Hit::id);
  static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");

  static List<String> words(String text) {
    return WORD.matcher(text.toLowerCase(Locale.ROOT))
        .results()
        .map(m -> m.group())
        .filter(s -> s.length() <= 64)
        .toList();
  }

  static Map<String, Integer> frequencies(Doc d) {
    var map = new HashMap<String, Integer>();
    for (String term : words(d.title + " " + d.body)) map.merge(term, 1, Integer::sum);
    return map;
  }

  static class Trie {
    final Map<Character, Trie> children = new TreeMap<>();
    boolean end;

    void add(String term) {
      Trie node = this;
      for (char c : term.toCharArray()) node = node.children.computeIfAbsent(c, x -> new Trie());
      node.end = true;
    }

    List<String> suggest(String prefix) {
      Trie node = this;
      for (char c : prefix.toCharArray()) {
        node = node.children.get(c);
        if (node == null) return List.of();
      }
      var out = new ArrayList<String>();
      node.collect(prefix, out);
      return out;
    }

    private void collect(String prefix, List<String> out) {
      if (end) out.add(prefix);
      for (var entry : children.entrySet()) {
        if (out.size() >= 6) break;
        entry.getValue().collect(prefix + entry.getKey(), out);
      }
    }
  }

  // Build once per installed revision. Concurrent readers share the finished index.
  static class Index {
    final String version;
    final Map<String, Map<Integer, Integer>> postings = new HashMap<>();
    final Map<Integer, Integer> lengths = new HashMap<>();

    Index(Batch batch) {
      version = batch.version;
      var counts =
          batch.docs.parallelStream().collect(Collectors.toMap(Doc::id, Engine::frequencies));
      counts.forEach(
          (id, terms) -> {
            lengths.put(id, terms.values().stream().mapToInt(i -> i).sum());
            terms.forEach(
                (term, tf) -> postings.computeIfAbsent(term, x -> new HashMap<>()).put(id, tf));
          });
    }

    List<Hit> search(Query q) {
      var scores = new HashMap<Integer, Double>();
      var matched = new HashMap<Integer, Integer>();
      for (String term : q.terms) {
        int df = q.df.getOrDefault(term, 0);
        double idf = Math.log1p((q.size - df + 0.5) / (df + 0.5));
        for (var p : postings.getOrDefault(term, Map.of()).entrySet()) {
          int id = p.getKey(), tf = p.getValue();
          double score =
              q.bm25
                  ? idf * tf * 2.2 / (tf + 1.2 * (0.25 + 0.75 * lengths.get(id) / q.avg))
                  : (1 + Math.log(tf)) * (1 + Math.log((q.size + 1.0) / (df + 1.0)));
          scores.merge(id, score, Double::sum);
          matched.merge(id, 1, Integer::sum);
        }
      }
      var heap = new PriorityQueue<Hit>(BEST.reversed());
      scores.forEach(
          (id, score) -> {
            if (!q.all || matched.get(id) == q.terms.size()) {
              heap.add(new Hit(id, score));
              if (heap.size() > q.k) heap.poll();
            }
          });
      return heap.stream().sorted(BEST).toList();
    }
  }

  static final class Lru<K, V> {
    private class Node {
      K key;
      V value;
      Node prev, next;

      Node(K k, V v) {
        key = k;
        value = v;
      }
    }

    private final Map<K, Node> nodes = new HashMap<>();
    private final Node root = new Node(null, null);
    private final int limit;

    Lru(int limit) {
      this.limit = limit;
      root.prev = root.next = root;
    }

    private void detach(Node n) {
      n.prev.next = n.next;
      n.next.prev = n.prev;
    }

    private void front(Node n) {
      n.prev = root;
      n.next = root.next;
      root.next.prev = n;
      root.next = n;
    }

    synchronized V get(K key) {
      Node n = nodes.get(key);
      if (n == null) return null;
      detach(n);
      front(n);
      return n.value;
    }

    synchronized void put(K key, V value) {
      Node n = nodes.remove(key);
      if (n != null) detach(n);
      n = new Node(key, value);
      front(n);
      nodes.put(key, n);
      if (nodes.size() > limit) {
        Node tail = root.prev;
        detach(tail);
        nodes.remove(tail.key);
      }
    }
  }
}
