package com.example.domain.lunajs

/** Node's `assert` module (the subset projects actually use). */
internal object AssertModule {
    fun build(h: TestHarness, assertionError: NativeFunction): JsFunction {
        val it = h.it
        val c = h.c
        fun fail(msg: String?, default: String): Nothing = throw h.failure(msg ?: default)
        fun msgArg(a: List<Any?>, idx: Int): String? = if (a.a(idx) === Undefined) null else if (a.a(idx) is JsObject && (a.a(idx) as JsObject).className == "Error") throw JsThrow(a.a(idx)) else it.toStr(a.a(idx))
        fun f(v: Any?) = Inspect.format(it, v, false)
        val main = c.fn("ok", 2) { _, _, a -> h.assertions++; if (!it.toBool(a.a(0))) fail(msgArg(a, 1), "The expression evaluated to a falsy value:\n\n  assert(${f(a.a(0))})\n"); Undefined }
        fun def(name: String, arity: Int, impl: (List<Any?>) -> Unit) { main.props[name] = c.fn(name, arity) { _, _, a -> h.assertions++; impl(a); Undefined }; main.hide(name) }
        def("ok", 2) { a -> if (!it.toBool(a.a(0))) fail(msgArg(a, 1), "The expression evaluated to a falsy value:\n\n  assert.ok(${f(a.a(0))})\n") }
        def("equal", 3) { a -> if (!it.looseEq(a.a(0), a.a(1))) fail(msgArg(a, 2), "${f(a.a(0))} == ${f(a.a(1))}") }
        def("notEqual", 3) { a -> if (it.looseEq(a.a(0), a.a(1))) fail(msgArg(a, 2), "${f(a.a(0))} != ${f(a.a(1))}") }
        def("strictEqual", 3) { a -> if (!(it.strictEq(a.a(0), a.a(1)) || (a.a(0) is Double && a.a(1) is Double && (a.a(0) as Double).isNaN() && (a.a(1) as Double).isNaN()))) fail(msgArg(a, 2), "Expected values to be strictly equal:\n\n${f(a.a(0))} !== ${f(a.a(1))}\n") }
        def("notStrictEqual", 3) { a -> if (it.strictEq(a.a(0), a.a(1))) fail(msgArg(a, 2), "Expected \"actual\" to be strictly unequal to: ${f(a.a(1))}") }
        def("deepEqual", 3) { a -> if (!h.deepEqual(a.a(0), a.a(1), false)) fail(msgArg(a, 2), "Expected values to be loosely deep-equal:\n\n${f(a.a(0))}\n\nshould loosely deep-equal\n\n${f(a.a(1))}") }
        def("deepStrictEqual", 3) { a -> if (!h.deepEqual(a.a(0), a.a(1), true)) fail(msgArg(a, 2), "Expected values to be strictly deep-equal:\n${f(a.a(0))}\n\nshould equal\n\n${f(a.a(1))}") }
        def("notDeepStrictEqual", 3) { a -> if (h.deepEqual(a.a(0), a.a(1), true)) fail(msgArg(a, 2), "Expected \"actual\" not to be strictly deep-equal to: ${f(a.a(1))}") }
        def("notDeepEqual", 3) { a -> if (h.deepEqual(a.a(0), a.a(1), false)) fail(msgArg(a, 2), "Expected \"actual\" not to be loosely deep-equal to: ${f(a.a(1))}") }
        def("fail", 1) { a -> fail(msgArg(a, 0), "Failed") }
        def("match", 3) { a -> val s = a.a(0); val re = a.a(1) as? JsRegExp; if (s !is String || re == null || !re.pattern.matcher(s).find()) fail(msgArg(a, 2), "The input did not match the regular expression ${f(a.a(1))}. Input:\n\n${f(a.a(0))}\n") }
        fun matches(exp: Any?, thrown: Any?): Boolean = when {
            exp === Undefined -> true
            exp is JsRegExp -> exp.pattern.matcher(it.toStr(if (thrown is JsObject) it.get(thrown, "message") else thrown)).find()
            exp is JsFunction -> thrown is JsObject && (it.toBool(it.binaryOp("instanceof", thrown, exp)))
            exp is JsObject -> exp.ownKeys().all { k -> if (exp.props[k] is JsRegExp) (exp.props[k] as JsRegExp).pattern.matcher(it.toStr(it.get(thrown, k))).find() else h.deepEqual(it.get(thrown, k), it.get(exp, k), true) }
            else -> true
        }
        def("throws", 3) { a ->
            val fn = a.a(0) as? JsFunction ?: throw it.typeError("The \"fn\" argument must be of type function.")
            var thrown: Any? = Undefined; var did = false
            try { fn.call(it, Undefined, emptyList()) } catch (e: JsThrow) { did = true; thrown = e.value }
            if (!did) fail(null, "Missing expected exception.")
            if (!matches(a.a(1), thrown)) throw JsThrow(thrown)
        }
        def("doesNotThrow", 2) { a -> try { (a.a(0) as JsFunction).call(it, Undefined, emptyList()) } catch (e: JsThrow) { fail(null, "Got unwanted exception.\nActual message: \"${it.toStr(it.get(e.value, "message"))}\"") } }
        def("rejects", 2) { a ->
            val p = (a.a(0) as? JsFunction)?.call(it, Undefined, emptyList()) ?: a.a(0)
            var thrown: Any? = Undefined; var did = false
            try { it.awaitValue(p) } catch (e: JsThrow) { did = true; thrown = e.value }
            if (!did) fail(null, "Missing expected rejection.")
            if (!matches(a.a(1), thrown)) throw JsThrow(thrown)
        }
        def("doesNotReject", 2) { a -> val p = (a.a(0) as? JsFunction)?.call(it, Undefined, emptyList()) ?: a.a(0); try { it.awaitValue(p) } catch (e: JsThrow) { fail(null, "Got unwanted rejection.") } }
        main.props["AssertionError"] = assertionError; main.hide("AssertionError")
        main.props["strict"] = main; main.hide("strict")
        return main
    }
}
