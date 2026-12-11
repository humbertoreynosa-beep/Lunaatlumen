const sleep = (ms, v) => new Promise(r => setTimeout(() => r(v), ms));
async function main() {
  console.log("start");
  const a = await sleep(20, "A"); console.log(a);
  const [b, c] = await Promise.all([sleep(30, "B"), sleep(10, "C")]); console.log(b, c);
  try { await Promise.reject(new Error("boom")); } catch (e) { console.log("caught", e.message); }
  console.log(await Promise.race([sleep(50, "slow"), sleep(5, "fast")]));
  console.log(await Promise.allSettled([Promise.resolve(1), Promise.reject("no")]));
  console.log(await Promise.any([Promise.reject(1), sleep(1, "any-ok")]));
  const r = await new Promise(res => res(Promise.resolve("flattened"))); console.log(r);
  const order = []; setTimeout(() => order.push("t2"), 20); setTimeout(() => order.push("t1"), 10); await sleep(30); console.log(order);
  return "done";
}
main().then(v => console.log(v)).finally(() => console.log("finally"));
Promise.resolve().then(() => console.log("micro")); setTimeout(() => console.log("macro"), 0); console.log("sync");
