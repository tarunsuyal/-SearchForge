import React, { useState as state, useEffect as effect, useRef } from "react";
import { createRoot } from "react-dom/client";
async function api(path, opt) {
  const res = await fetch("/api/" + path, opt);
  if (!res.ok)
    throw Error(
      res.status === 400 || res.status === 413
        ? "Check the input, file type and collection limits."
        : "Request failed (" + res.status + "). Refresh and retry.",
    );
  return res.status === 204 ? null : res.json();
}
function mark(s, q) {
  const terms = q.toLowerCase().match(/[\p{L}\p{N}]+/gu) || [];
  return s
    .split(/([\p{L}\p{N}]+)/u)
    .map((w, i) =>
      terms.includes(w.toLowerCase()) ? <mark key={i}>{w}</mark> : w,
    );
}
function App() {
  const [tab, T] = state("Search"),
    [q, Q] = state("distributed search"),
    [model, M] = state("bm25"),
    [all, A] = state(false),
    [k, K] = state(10);
  const [res, R] = state(),
    [stats, S] = state(),
    [docs, D] = state([]),
    [doc, O] = state(),
    [msg, E] = state(""),
    [busy, B] = state(false),
    [suggest, G] = state([]);
  const input = useRef(),
    seq = useRef(0);
  const fail = (e) => E(e.message);
  async function refresh() {
    S(await api("stats"));
  }
  async function search(text = q, fresh = false) {
    let id = ++seq.current;
    B(true);
    E("");
    G([]);
    try {
      const data = await api(
        "search?" + new URLSearchParams({ q: text, k, all, model, fresh }),
      );
      if (id === seq.current) R({ ...data, text });
    } catch (e) {
      R(null);
      fail(e);
    } finally {
      B(false);
      refresh().catch(fail);
    }
  }
  effect(() => {
    search();
    let t = setInterval(() => refresh().catch(fail), 12000);
    return () => clearInterval(t);
  }, []);
  effect(() => {
    if (tab === "Library") api("documents").then(D).catch(fail);
  }, [tab]);
  async function change(id, files) {
    if (id && !confirm("Remove this document from your index?")) return;
    B(true);
    E("");
    try {
      if (id) {
        const r = await fetch("/api/documents/" + id, { method: "DELETE" });
        if (!r.ok) throw Error("Delete failed");
      } else {
        let body = new FormData();
        for (let file of files) body.append("files", file);
        await api("documents", { method: "POST", headers: {"X-SearchForge":"upload"}, body });
      }
      R(null);
      D(await api("documents"));
      await refresh();
      E(id ? "Document removed." : "Indexed " + files.length + " document(s).");
    } catch (e) {
      fail(e);
    } finally {
      B(false);
      input.current.value = "";
    }
  }
  const open = (id) =>
    api("documents/" + id)
      .then(O)
      .catch(fail);
  const last = useRef(0);
  function edit(t) {
    Q(t);
    let id = ++last.current,
      word = t.split(/\s/).pop();
    if (!word) return G([]);
    api("suggest?q=" + encodeURIComponent(word))
      .then((a) => {
        if (last.current === id) G(a);
      })
      .catch(() => G([]));
  }
  return (
    <>
      <header>
        <nav>
          <b>
            <i>⌕</i> SearchForge
          </b>
          {["Search", "Library", "Metrics"].map((t) => (
            <button
              key={t}
              className={tab === t ? "on" : ""}
              onClick={() => {
                T(t);
                E("");
                if (t === "Search" && !res) search();
              }}
            >
              {t}
            </button>
          ))}
          <small>{stats?.docs ?? "–"} documents</small>
        </nav>
      </header>
      <main>
        <label>
          {stats?.shards > 1 ? "DISTRIBUTED INDEX" : "LOCAL INDEX"} &nbsp; /
          &nbsp; {stats?.terms ?? "–"} TERMS
        </label>
        <h1>
          {
            {
              Search: "Search your documents",
              Library: "Document library",
              Metrics: "Search performance",
            }[tab]
          }
        </h1>
        {msg && <p role="status">{msg}</p>}
        {tab === "Search" && (
          <>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                last.current++;
                search();
              }}
            >
              <div className="bar">
                <input
                  aria-label="Search documents"
                  maxLength={250}
                  required
                  value={q}
                  onChange={(e) => edit(e.target.value)}
                  placeholder="Search by keyword"
                  onBlur={() => setTimeout(() => G([]), 180)}
                />
                <button className="primary" disabled={busy}>
                  {busy ? "Searching…" : "Search →"}
                </button>
                {suggest.length > 0 && (
                  <aside>
                    {suggest.map((w) => (
                      <button
                        type="button"
                        key={w}
                        onClick={() => {
                          let t = q.replace(/\S+$/, w);
                          Q(t);
                          search(t);
                        }}
                      >
                        {w}
                      </button>
                    ))}
                  </aside>
                )}
              </div>
              <section>
                <select
                  aria-label="Ranking"
                  value={model}
                  onChange={(e) => M(e.target.value)}
                >
                  <option value="bm25">BM25</option>
                  <option value="tfidf">TF-IDF</option>
                </select>
                <select
                  aria-label="Match"
                  value={String(all)}
                  onChange={(e) => A(e.target.value === "true")}
                >
                  <option value="false">Any word</option>
                  <option value="true">All words</option>
                </select>
                <select
                  aria-label="Limit"
                  value={k}
                  onChange={(e) => K(e.target.value)}
                >
                  {[5, 10, 20, 50].map((n) => (
                    <option key={n} value={n}>
                      Top {n}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => search(q, true)}
                >
                  Bypass cache ↗
                </button>
              </section>
            </form>
            {res && (
              <>
                {res.partial && (
                  <p role="alert">
                    Partial results. One or more shards are unavailable. Retry
                    with Bypass cache.
                  </p>
                )}
                <footer>
                  {res.results.length} shown for “{res.text}” ·{" "}
                  {res.ms.toFixed(2)} ms · {res.cache} {res.sources.join(" / ")}
                </footer>
                {!res.results.length && (
                  <p>
                    No matches. Try fewer words or upload documents in Library.
                  </p>
                )}
                {res.results.map((r) => (
                  <article key={r.id}>
                    <small>{r.score.toFixed(3)} score</small>
                    <button className="title" onClick={() => open(r.id)}>
                      {r.title}
                    </button>
                    <p>{mark(r.snippet, res.text)}</p>
                  </article>
                ))}
              </>
            )}
          </>
        )}
        {tab === "Library" && (
          <>
            <p>
              UTF-8 .txt or .md · up to 50 files per batch · 256 KiB each · 6 MB
              per request
            </p>
            <input
              hidden
              type="file"
              multiple
              accept=".txt,.md"
              ref={input}
              onChange={(e) =>
                e.target.files.length && change(null, e.target.files)
              }
            />
            <button
              className="primary"
              disabled={busy}
              onClick={() => input.current.click()}
            >
              {busy ? "Working…" : "+ Add documents"}
            </button>
            {docs.length === 0 && <p>Your library is empty.</p>}
            {docs.map((d) => (
              <article key={d.id}>
                <button
                  className="remove"
                  disabled={busy}
                  onClick={() => change(d.id)}
                >
                  Remove
                </button>
                <button className="title" onClick={() => open(d.id)}>
                  {d.title}
                </button>
              </article>
            ))}
          </>
        )}
        {tab === "Metrics" && stats && (
          <>
            <section>
              <button onClick={() => refresh().catch(fail)}>
                Refresh metrics ↻
              </button>
            </section>
            <div className="grid">
              {Object.entries({
                Searches: stats.queries,
                "Cache hits (%)": stats.hitRate,
                "Queries / second": stats.qps,
                "Mean (ms)": stats.avg,
                "P95 (ms)": stats.p95,
                "Catalog build (docs/s)": stats.buildRate,
              }).map(([name, n]) => (
                <article key={name}>
                  {name}
                  <h2>{+n.toFixed(2)}</h2>
                </article>
              ))}
            </div>
            <p>
              Latency covers the last 1,000 searches. Throughput is averaged
              since startup. Catalog build excludes remote indexing.
            </p>
            <h2>Search nodes</h2>
            {Object.entries(stats.nodes).map(([node, status]) => (
              <article key={node}>
                <small>{status}</small>
                {node}
              </article>
            ))}
          </>
        )}
        {doc && (
          <dialog
            ref={(el) => {
              if (el && !el.open) el.showModal();
            }}
            onCancel={() => O(null)}
          >
            <button onClick={() => O(null)}>Close ×</button>
            <h2>{doc.title}</h2>
            <div>{doc.body}</div>
          </dialog>
        )}
      </main>
    </>
  );
}
createRoot(document.getElementById("root")).render(<App />);
