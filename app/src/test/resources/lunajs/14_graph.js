class MinHeap {
  constructor(cmp = (a, b) => a - b) { this.h = []; this.cmp = cmp; }
  push(x) { this.h.push(x); let i = this.h.length - 1; while (i > 0) { const p = (i - 1) >> 1; if (this.cmp(this.h[i], this.h[p]) >= 0) break; [this.h[i], this.h[p]] = [this.h[p], this.h[i]]; i = p; } }
  pop() { const top = this.h[0]; const last = this.h.pop(); if (this.h.length) { this.h[0] = last; let i = 0; for (;;) { let l = 2 * i + 1, r = l + 1, m = i; if (l < this.h.length && this.cmp(this.h[l], this.h[m]) < 0) m = l; if (r < this.h.length && this.cmp(this.h[r], this.h[m]) < 0) m = r; if (m === i) break; [this.h[i], this.h[m]] = [this.h[m], this.h[i]]; i = m; } } return top; }
  get size() { return this.h.length; }
}
const graph = { A: { B: 7, C: 9, F: 14 }, B: { A: 7, C: 10, D: 15 }, C: { A: 9, B: 10, D: 11, F: 2 }, D: { B: 15, C: 11, E: 6 }, E: { D: 6, F: 9 }, F: { A: 14, C: 2, E: 9 } };
function dijkstra(g, src) {
  const dist = Object.fromEntries(Object.keys(g).map(k => [k, Infinity])); const prev = {}; dist[src] = 0;
  const pq = new MinHeap((a, b) => a[0] - b[0]); pq.push([0, src]);
  while (pq.size) { const [d, u] = pq.pop(); if (d > dist[u]) continue; for (const [v, w] of Object.entries(g[u])) { if (d + w < dist[v]) { dist[v] = d + w; prev[v] = u; pq.push([dist[v], v]); } } }
  return { dist, prev };
}
const { dist, prev } = dijkstra(graph, "A"); console.log(dist);
const path = t => { const p = []; for (let c = t; c; c = prev[c]) p.unshift(c); return p.join("->"); }; console.log(path("E"), path("D"));
function bfs(g, s) { const seen = new Set([s]), q = [s], order = []; while (q.length) { const u = q.shift(); order.push(u); for (const v of Object.keys(g[u]).sort()) if (!seen.has(v)) { seen.add(v); q.push(v); } } return order; } console.log(bfs(graph, "A"));
function topo(deps) { const out = [], state = {}; const visit = n => { if (state[n] === 2) return; if (state[n] === 1) throw new Error("cycle at " + n); state[n] = 1; (deps[n] || []).forEach(visit); state[n] = 2; out.push(n); }; Object.keys(deps).forEach(visit); return out; }
console.log(topo({ app: ["lib", "util"], lib: ["core"], util: ["core"], core: [] })); try { topo({ a: ["b"], b: ["a"] }); } catch (e) { console.log(e.message); }
