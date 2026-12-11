class Animal {
  static count = 0; #secret = 42; legs = 4;
  constructor(name) { this.name = name; Animal.count++; }
  speak() { return `${this.name} makes a sound`; }
  get secret() { return this.#secret; } set secret(v) { this.#secret = v; }
  static create(n) { return new this(n); }
  toString() { return `Animal(${this.name})`; }
}
class Dog extends Animal {
  constructor(name) { super(name); this.tricks = []; }
  speak() { return super.speak() + " (woof)"; }
  learn(t) { this.tricks.push(t); return this; }
}
const d = new Dog("Rex"); d.learn("sit").learn("roll");
console.log(d.speak(), d.secret, (d.secret = 7, d.secret), Animal.count, d instanceof Animal, d.tricks, `${d}`, d.legs);
console.log(Dog.create("Fido").name, Animal.count, Object.getPrototypeOf(Dog) === Animal, typeof Dog, Dog.name);
console.log(d);
class MyErr extends Error { constructor(m, code) { super(m); this.name = "MyErr"; this.code = code; } }
try { throw new MyErr("bad", 7); } catch (e) { console.log(e.name, e.message, e.code, e instanceof MyErr, e instanceof Error, String(e), Object.prototype.toString.call(e)); }
class Stack { #items = []; push(x) { this.#items.push(x); return this; } get size() { return this.#items.length; } }
