const m = new Map([["a", 1], ["b", 2]]); m.set("c", 3).set("a", 10);
console.log(m.size, m.get("a"), m.has("z"), [...m.keys()], [...m.values()], [...m.entries()], m.delete("b"), m);
const s = new Set([3, 1, 3, 2]); s.add(1).add(9); console.log(s.size, [...s], s.has(2), s);
const wm = new WeakMap(); const k = {}; wm.set(k, 1); console.log(wm.get(k), wm.has({}));
console.log(new Map([[NaN, "nan"]]).get(NaN), new Set([0, -0]).size, [...new Set("aabbc")].join(""));
const grouped = [1, 2, 3, 4, 5].reduce((acc, n) => { (acc[n % 2 ? "odd" : "even"] ||= []).push(n); return acc; }, {}); console.log(grouped);
const objKey = { id: 1 }; const m2 = new Map([[objKey, "v"]]); console.log(m2.get(objKey), m2.get({ id: 1 }));
m.forEach((v, k) => console.log(k, v)); console.log(Array.from(m, ([k, v]) => k + v), structuredClone({ a: [1, { b: 2 }], d: new Date(0) }));
console.log(Object.groupBy([1, 2, 3, 4], x => x % 2 ? "odd" : "even"));
