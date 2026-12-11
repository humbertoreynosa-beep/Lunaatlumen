const o = { a: 1, b: { c: [1, 2, { d: 3 }] }, "key with space": true, 5: "five", f() { return this.a; }, get g() { return this.a + 1; }, set g(v) { this.a = v; } };
console.log(o.f(), o.g, (o.g = 10, o.a), Object.keys(o), JSON.stringify(o));
console.log(o);
const { a, b: { c: [first, , { d }] }, ...rest } = o; console.log(a, first, d, Object.keys(rest));
console.log({ ...{ x: 1, y: 2 }, y: 3, z: 4 }, Object.assign({}, { a: 1 }, { b: 2 }), Object.entries({ x: 1, y: 2 }), Object.fromEntries([["k", 1], ["j", 2]]));
const key = "dyn"; console.log({ [key + 1]: 1, [`${key}2`]: 2 });
console.log("a" in { a: 1 }, delete o.a, o.a, Object.hasOwn({ q: 1 }, "q"), ({}).hasOwnProperty("z"));
const frozen = Object.freeze({ v: 1 }); frozen.v = 2; console.log(frozen.v, Object.isFrozen(frozen));
const proto = { hello() { return "hi " + this.name; } }; const child = Object.create(proto); child.name = "kid"; console.log(child.hello(), Object.getPrototypeOf(child) === proto);
console.log(JSON.stringify({ a: [1, { b: 2 }], c: "x", d: undefined, e: () => 1, f: null, g: NaN }), JSON.stringify([undefined, function () {}]), JSON.stringify({ a: 1, b: [1, 2] }, null, 2));
console.log(JSON.parse('{"a":[1,2,{"b":null}],"c":"\\u0041"}'), JSON.parse("[1,2]").length, JSON.stringify("he\"llo\n"));
try { JSON.parse("{bad"); } catch (e) { console.log(e.name, e instanceof SyntaxError); }
console.log(Object.entries({ b: 1, a: 2, 1: "x", 0: "y" }), Object.keys("ab"));
const optional = { p: { q: null } }; console.log(optional?.p?.q?.r, optional.x?.y.z, optional.p.q ?? "dflt", optional.nope?.(), optional.p?.["q"]);
