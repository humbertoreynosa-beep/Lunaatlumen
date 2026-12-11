class Emitter {
  #h = new Map();
  on(e, f) { (this.#h.get(e) ?? this.#h.set(e, []).get(e)).push(f); return () => this.off(e, f); }
  off(e, f) { this.#h.set(e, (this.#h.get(e) || []).filter(x => x !== f)); }
  once(e, f) { const un = this.on(e, (...a) => { un(); f(...a); }); return un; }
  emit(e, ...a) { const hs = this.#h.get(e) || []; hs.slice().forEach(h => h(...a)); return hs.length > 0; }
}
const em = new Emitter(); const log = []; const un = em.on("x", v => log.push("a" + v)); em.once("x", v => log.push("once" + v));
em.emit("x", 1); em.emit("x", 2); un(); console.log(em.emit("x", 3), log);
const delay = (ms, v, fail) => new Promise((res, rej) => setTimeout(() => fail ? rej(new Error(v)) : res(v), ms));
async function retry(fn, n, base = 10) { let last; for (let i = 0; i < n; i++) { try { return await fn(i); } catch (e) { last = e; console.log("attempt", i, "failed:", e.message); await delay(base * 2 ** i); } } throw new Error("gave up: " + last.message); }
async function flaky(i) { if (i < 2) throw new Error("boom" + i); return "ok@" + i; }
function debounce(fn, ms) { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; }
async function pool(tasks, limit) { const res = []; let idx = 0; const worker = async id => { while (idx < tasks.length) { const my = idx++; res[my] = await tasks[my](); console.log("w" + id, "done", my); } }; await Promise.all(Array.from({ length: limit }, (_, i) => worker(i))); return res; }
(async () => {
  console.log(await retry(flaky, 5));
  try { await retry(() => Promise.reject(new Error("always")), 2, 1); } catch (e) { console.log(e.message); }
  const d = debounce(v => console.log("debounced", v), 20); d(1); d(2); d(3); await delay(50);
  console.log(await pool([30, 10, 20, 5].map((ms, i) => () => delay(ms, "t" + i)), 2));
  const results = await Promise.allSettled([delay(5, "fine"), delay(5, "bad", true)]); console.log(results.map(r => r.status));
  const timeline = []; const p1 = delay(20).then(() => timeline.push("p1")); const p2 = delay(10).then(() => timeline.push("p2")); await Promise.all([p1, p2]); console.log(timeline);
  async function a() { console.log("a1"); await null; console.log("a2"); } async function b() { console.log("b1"); await a(); console.log("b3"); }
  const pr = b(); console.log("sync after b()"); await pr;
  process.nextTick(() => console.log("tick")); queueMicrotask(() => console.log("micro")); setTimeout(() => console.log("timeout"), 0); setImmediate?.(() => console.log("immediate")); await null; console.log("after await");
})();
