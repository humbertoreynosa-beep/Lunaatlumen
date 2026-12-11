const re = /(\d{4})-(\d{2})-(\d{2})/; const mm = "on 2024-05-17 ok".match(re); console.log(mm[0], mm[1], mm.index, mm.length);
const g = /a(b)?/g; let r; const found = []; while ((r = g.exec("ab a ab")) !== null) found.push(r[0] + "@" + r.index); console.log(found);
console.log(/^[\w.+-]+@[\w-]+\.[\w.]+$/.test("a.b@c.io"), /colou?r/i.test("COLOR"), "a1b2".replace(/\d/g, d => d * 2), [..."a1b2c3".matchAll(/\d/g)].map(m => m[0]));
console.log("x".codePointAt(0), String.fromCharCode(72, 105), "abc".search(/c/), /a.c/s.test("a\nc"), new RegExp("h(.)llo", "i").exec("HELLO")[1]);
console.log(Math.round(2.5), Math.round(-2.5), Math.round(0.49999999999999994), Math.trunc(-4.7), Math.sign(-3), Math.hypot(3, 4), Math.cbrt(27), Math.max(), Math.min(1, "2"), Math.abs(-0));
console.log(Number.isInteger(5.0), Number.isSafeInteger(2 ** 53), Number.EPSILON > 0, (25).toString(36), (1e21 + 1).toLocaleString === undefined, (1234567.891).toLocaleString());
console.log(new Date(0).toISOString(), new Date(2020, 0, 15).getDay(), new Date("2020-02-29T12:00:00Z").getTime(), Date.UTC(2000, 1, 1));
console.log([1, 2, 3].includes(NaN), [NaN].includes(NaN), [NaN].indexOf(NaN), Object.is(NaN, NaN), Object.is(0, -0));
label: { console.log("in block"); break label; }
var hoistedVar = typeof laterFn; function laterFn() {} console.log(hoistedVar, typeof undeclared, this === undefined || typeof this);
console.log([1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map(n => n * 1000), "x".repeat(100).length, [..."👍a"].length, "👍".length);
console.log([undefined, null, NaN, -0, 0n === undefined].map(String), [[], [1], {}].map(x => !!x), String(Symbol("s")) === undefined);
