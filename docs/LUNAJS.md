# LunaJs: the on-device JavaScript engine

`app/src/main/java/com/example/domain/lunajs/` is a self-contained JavaScript interpreter (pure Kotlin, no Android
dependencies) so Luna can execute and test real projects without any external runtime.

**Why:** the previous script evaluator could not run realistic code (no `class`, `new`, destructuring, spread, `sort`,
regex, modules, or property assignment). An agent that writes real projects needs a real language.

## Supported
let/const/var, functions, arrows, closures, classes (extends, super, static, getters/setters, fields, `#private`),
destructuring, spread/rest, default params, template literals, optional chaining, `??`, logical assignment, labels,
switch, try/catch/finally, **generators** (`function*`, `yield`, `yield*`), **async/await** with real suspension,
Promises (`all/allSettled/race/any`), timers on a virtual clock (fast, deterministic), regex (named groups, lookbehind),
Map/Set/WeakMap, JSON, Math, Date (UTC), Error hierarchy with call-stack traces, `console.log` with Node-accurate layout.
Test framework: `describe/it/test` (+`.each/.skip/.only`), hooks, `expect` matchers, asymmetric matchers,
`jest.fn/spyOn`, fake-timer helpers, plus Node's `assert`.

## Not supported (by design, for now)
async generators / `for await`, tagged templates, `Symbol` as a real type (strings are used), Proxy/Reflect, typed arrays,
BigInt (parsed as Number), live ES-module bindings, real `Date` time zones (UTC only).

## Verification
18 programs (`app/src/test/resources/lunajs/*.js`) were run under Node 22; their output is stored as `.expected`.
`LunaJsConformanceTest` requires byte-identical output. They cover classes, closures, generators, async ordering
(microtasks, nextTick, timers, immediates), regex, collections, error messages, numeric formatting and `console.log` layout.
