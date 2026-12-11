function add(a, b = 2, ...rest) { return a + b + rest.length; }
console.log(add(1), add(1, 5), add(1, 2, 3, 4), add.length, add.name, (() => {}).name);
const compose = (...fns) => x => fns.reduceRight((v, f) => f(v), x); console.log(compose(x => x + 1, x => x * 2)(5));
function counter() { let c = 0; return { inc: () => ++c, get value() { return c; } }; } const c1 = counter(); c1.inc(); c1.inc(); console.log(c1.value);
const fs = []; for (var i = 0; i < 3; i++) fs.push(() => i); console.log(fs.map(f => f()));
const gs = []; for (let i = 0; i < 3; i++) gs.push(() => i); console.log(gs.map(f => f()));
function Person(name) { this.name = name; } Person.prototype.greet = function () { return "I am " + this.name; };
const pp = new Person("Ann"); console.log(pp.greet(), pp instanceof Person, pp.constructor === Person, Object.keys(pp));
console.log(function () { return typeof this; }(), (function () { return arguments.length; })(1, 2, 3), (() => typeof this)());
const bound = function () { return this.v; }.bind({ v: 42 }); console.log(bound(), Math.max.apply(null, [1, 5, 3]), Math.min.call(null, 4, 2));
function fact(n) { return n <= 1 ? 1 : n * fact(n - 1); } console.log(fact(10), fact(20));
const fib = n => n < 2 ? n : fib(n - 1) + fib(n - 2); console.log(fib(15));
console.log(hoisted(), typeof notYet); function hoisted() { return "ok"; } var notYet = 1;
const memo = (f, cache = new Map()) => n => cache.has(n) ? cache.get(n) : (cache.set(n, f(n)), cache.get(n)); console.log(memo(x => x * x)(9));
console.log([1, 2, 3].map(parseInt), ["1", "2", "3"].map(Number), [..."abc"].map((c, i) => c + i));
(function iife() { console.log("iife", typeof iife); })();
