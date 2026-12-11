class LRUCache {
  #cap; #map = new Map(); hits = 0; misses = 0;
  constructor(cap) { if (!Number.isInteger(cap) || cap <= 0) throw new RangeError("capacity must be a positive integer"); this.#cap = cap; }
  get(k) { if (!this.#map.has(k)) { this.misses++; return undefined; } const v = this.#map.get(k); this.#map.delete(k); this.#map.set(k, v); this.hits++; return v; }
  set(k, v) { if (this.#map.has(k)) this.#map.delete(k); else if (this.#map.size >= this.#cap) this.#map.delete(this.#map.keys().next ? [...this.#map.keys()][0] : null); this.#map.set(k, v); return this; }
  get size() { return this.#map.size; }
  keys() { return [...this.#map.keys()]; }
  stats() { const total = this.hits + this.misses; return { hits: this.hits, misses: this.misses, ratio: total ? +(this.hits / total).toFixed(3) : 0 }; }
}
const c = new LRUCache(3); c.set("a", 1).set("b", 2).set("c", 3); c.get("a"); c.set("d", 4);
console.log(c.keys(), c.get("b"), c.get("a"), c.size, c.stats());
try { new LRUCache(0); } catch (e) { console.log(e.name, e.message, e instanceof RangeError); }
try { new LRUCache("3"); } catch (e) { console.log(`${e}`); }
console.log(c, JSON.stringify(c), Object.keys(c));
