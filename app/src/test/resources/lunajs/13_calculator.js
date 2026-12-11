function tokenize(src) {
  const toks = []; const re = /\s*(?:(\d+\.?\d*)|(.))/gy; let m;
  while ((m = re.exec(src)) && m[0] !== "") { if (m[1] !== undefined) toks.push({ t: "num", v: parseFloat(m[1]) }); else toks.push({ t: "op", v: m[2] }); }
  return toks;
}
class Parser {
  constructor(toks) { this.toks = toks; this.i = 0; }
  peek() { return this.toks[this.i]; } next() { return this.toks[this.i++]; }
  expr() { let l = this.term(); while (this.peek() && "+-".includes(this.peek().v)) { const op = this.next().v; const r = this.term(); l = op === "+" ? l + r : l - r; } return l; }
  term() { let l = this.pow(); while (this.peek() && "*/%".includes(this.peek().v)) { const op = this.next().v; const r = this.pow(); if (op === "/" && r === 0) throw new Error("Division by zero"); l = op === "*" ? l * r : op === "/" ? l / r : l % r; } return l; }
  pow() { const b = this.unary(); if (this.peek() && this.peek().v === "^") { this.next(); return Math.pow(b, this.pow()); } return b; }
  unary() { if (this.peek() && this.peek().v === "-") { this.next(); return -this.unary(); } return this.atom(); }
  atom() { const t = this.next(); if (!t) throw new SyntaxError("Unexpected end"); if (t.t === "num") return t.v; if (t.v === "(") { const v = this.expr(); const c = this.next(); if (!c || c.v !== ")") throw new SyntaxError("Expected )"); return v; } throw new SyntaxError(`Unexpected token ${t.v}`); }
}
const evaluate = s => { const p = new Parser(tokenize(s)); const v = p.expr(); if (p.peek()) throw new SyntaxError("Trailing input"); return v; };
for (const e of ["1 + 2 * 3", "(1 + 2) * 3", "2 ^ 3 ^ 2", "-4 + 10 / 4", "10 % 4 * 2", "1 / 0", "2 * (3", "3 $ 4", "", "1.5 * 4"]) {
  try { console.log(e.padEnd(12), "=>", evaluate(e)); } catch (err) { console.log(e.padEnd(12), "=>", err.name + ":", err.message); }
}
