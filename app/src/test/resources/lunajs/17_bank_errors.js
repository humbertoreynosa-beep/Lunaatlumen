class InsufficientFunds extends Error { constructor(need, have) { super(`Need ${need}, have ${have}`); this.name = "InsufficientFunds"; this.need = need; this.have = have; } }
class Account {
  static #nextId = 1; #balance = 0; #log = [];
  constructor(owner) { this.id = Account.#nextId++; this.owner = owner; }
  deposit(n) { if (!(n > 0)) throw new TypeError("amount must be positive"); this.#balance += n; this.#log.push({ type: "dep", n }); return this; }
  withdraw(n) { if (n > this.#balance) throw new InsufficientFunds(n, this.#balance); this.#balance -= n; this.#log.push({ type: "wd", n }); return this; }
  get balance() { return this.#balance; } get history() { return this.#log.map(e => ({ ...e })); }
  static transfer(a, b, n) { a.withdraw(n); b.deposit(n); }
}
const a = new Account("ann"), b = new Account("bob"); a.deposit(100).withdraw(30);
Account.transfer(a, b, 50); console.log(a.balance, b.balance, a.id, b.id, a.history);
for (const f of [() => a.withdraw(1000), () => a.deposit(-5), () => Account.transfer(b, a, 51), () => a.nope()]) {
  try { f(); } catch (e) { console.log(e.constructor.name, "|", e.message, "|", e instanceof InsufficientFunds, e instanceof Error, e.need); }
}
const e = new InsufficientFunds(1, 0); console.log(Object.keys(e), JSON.stringify(e), e.toString(), typeof e.stack, e.stack.split("\n")[0]);
console.log(a);
