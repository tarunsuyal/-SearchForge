package forge;

import static forge.Engine.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class EngineTest {
  Catalog c = new Catalog(Store.SAMPLES, 1, true);

  @Test
  void tokens() {
    assertEquals(List.of("java", "21", "café"), words("JAVA-21, Café!"));
  }

  @Test
  void completion() {
    assertTrue(c.trie.suggest("inv").contains("inverted"));
    assertTrue(c.trie.suggest("zzz").isEmpty());
  }

  @Test
  void eviction() {
    var cache = new Lru<String, Integer>(2);
    cache.put("a", 1);
    cache.put("b", 2);
    cache.get("a");
    cache.put("c", 3);
    assertNull(cache.get("b"));
    assertEquals(1, cache.get("a"));
    cache.put("a", 7);
    assertEquals(7, cache.get("a"));
  }

  @Test
  void allTerms() {
    var q = c.query(List.of("distributed", "search"), 10, true, true);
    assertEquals(List.of(3), c.local.getFirst().search(q).stream().map(Hit::id).toList());
  }

  @Test
  void unknown() {
    assertTrue(c.local.getFirst().search(c.query(List.of("zzzzz"), 5, false, true)).isEmpty());
  }

  @Test
  void identicalScoresBreakTiesById() {
    var catalog = new Catalog(List.of(new Doc(2, "a", "x"), new Doc(1, "a", "x")), 1, true);
    assertEquals(
        1,
        catalog
            .local
            .getFirst()
            .search(catalog.query(List.of("x"), 1, false, true))
            .getFirst()
            .id());
  }

  @Test
  void distributedRankingMatchesSingleIndex() {
    var split = new Catalog(Store.SAMPLES, 2, true);
    for (boolean bm25 : List.of(true, false)) {
      var terms = List.of("search", "index", "cache");
      var q = split.query(terms, 4, false, bm25);
      var merged =
          split.local.stream().flatMap(i -> i.search(q).stream()).sorted(BEST).limit(4).toList();
      assertEquals(c.local.getFirst().search(c.query(terms, 4, false, bm25)), merged);
    }
  }
}
