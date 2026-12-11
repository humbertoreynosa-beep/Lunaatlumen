function* count(n) { for (let i = 0; i < n; i++) yield i; return "end"; }
console.log([...count(4)], Array.from(count(3)), Math.max(...count(5)));
const g = count(2); console.log(g.next(), g.next(), g.next(), g.next());
function* fibs() { let [a, b] = [0, 1]; while (true) { yield a; [a, b] = [b, a + b]; } }
const [f0, f1, f2, f3, f4] = fibs(); console.log(f0, f1, f2, f3, f4);
function* take(it, n) { let i = 0; for (const x of it) { if (i++ >= n) return; yield x; } }
console.log([...take(fibs(), 10)]);
function* two() { const x = yield 1; console.log("got", x); const y = yield x * 2; return x + y; }
const t = two(); console.log(t.next("ignored"), t.next(10), t.next(5), t.next());
function* inner() { yield "a"; yield "b"; return "r"; } function* outer() { const r = yield* inner(); yield r; yield* [1, 2]; }
console.log([...outer()]);
class Tree { constructor(v, l, r) { this.v = v; this.l = l; this.r = r; } *[Symbol.iterator]() { if (this.l) yield* this.l; yield this.v; if (this.r) yield* this.r; } }
console.log([...new Tree(2, new Tree(1), new Tree(3))]);
const obj = { *items() { yield 1; yield 2; }, [Symbol.iterator]: function* () { yield* this.items(); } }; console.log([...obj]);
function* cleanup() { try { yield 1; yield 2; } finally { console.log("cleanup"); } } for (const x of cleanup()) { console.log(x); break; }
const tg = cleanup(); tg.next(); console.log(tg.return(99), tg.next());
function* thrower() { try { yield 1; } catch (e) { console.log("caught", e); yield 2; } } const th = thrower(); th.next(); console.log(th.throw("oops"));
const entries = new Map([["a", 1]]); console.log([...entries].map(([k, v]) => k + v), typeof g[Symbol.iterator], g[Symbol.iterator]() === g);
console.log(Object.prototype.toString.call(count(1)));
