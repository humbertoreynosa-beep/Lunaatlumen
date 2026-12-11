outer: for (let i = 0; i < 3; i++) { for (let j = 0; j < 3; j++) { if (j === 1) continue outer; if (i === 2) break outer; console.log(i, j); } }
let i = 0; do { i++; } while (i < 5); console.log(i);
switch (3) { case 1: console.log("one"); case 3: console.log("three"); case 4: console.log("four"); break; default: console.log("dflt"); }
switch ("z") { default: console.log("d"); case "a": console.log("a-fall"); }
for (const k in { a: 1, b: 2 }) console.log(k); for (const ch of "hi") console.log(ch); for (const [k, v] of new Map([[1, "a"], [2, "b"]])) console.log(k, v);
for (const x of new Set([1, 1, 2])) console.log(x); for (const idx in [7, 8]) console.log(typeof idx, idx);
function t() { try { return "try"; } finally { console.log("fin"); } } console.log(t());
function t2() { try { throw new Error("x"); } catch (e) { return "caught " + e.message; } finally { console.log("fin2"); } } console.log(t2());
try { null.x; } catch (e) { console.log(e.constructor.name, e.message); }
try { undefinedVar; } catch (e) { console.log(e.name + ": " + e.message); }
try { const q = 1; q = 2; } catch (e) { console.log(e.message); }
try { let o = {}; o.a.b.c; } catch (e) { console.log(e.message); }
try { [].reduce((a, b) => a); } catch (e) { console.log(e.message); }
try { new Array(-1); } catch (e) { console.log(e.name, e.message); }
console.log([1, 2, 3].map(x => { if (x === 2) return; return x; }), (() => { try { throw 1; } catch { return "no binding"; } })());
const r = (a, b) => a ? b ? 1 : 2 : 3; console.log(r(1, 1), r(1, 0), r(0, 1), 0 || "x", 0 ?? "x", "" && "y");
let cnt = 0; const lazy = (cnt++, cnt++, cnt); console.log(lazy, void 0, (1, 2, 3));
