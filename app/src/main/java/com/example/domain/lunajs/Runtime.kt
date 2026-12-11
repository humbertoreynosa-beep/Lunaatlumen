package com.example.domain.lunajs

object Undefined { override fun toString() = "undefined" }
object Uninit

/** A thrown JS value. */
class JsThrow(val value: Any?) : RuntimeException(null, null, false, false)

/** Raised by the step / time watchdog; not catchable from JS code. */
class WatchdogError(message: String) : RuntimeException(message, null, false, false)

class ExitSignal(val code: Int) : RuntimeException(null, null, false, false)

class Ref(@JvmField var value: Any?, @JvmField val mutable: Boolean = true)

class Scope(@JvmField val parent: Scope?) {
    @JvmField val vars = HashMap<String, Ref>(8)
    @JvmField var args: List<Any?>? = null
    fun lookup(name: String): Ref? {
        var s: Scope? = this
        while (s != null) {
            val r = s.vars[name]
            if (r != null) return r
            s = s.parent
        }
        return null
    }
    fun declare(name: String, value: Any?, mutable: Boolean = true) { vars[name] = Ref(value, mutable) }
}

class Accessor(var getter: JsFunction?, var setter: JsFunction?)

open class JsObject(@JvmField var proto: JsObject?) {
    @JvmField val props = LinkedHashMap<String, Any?>()
    @JvmField var className = "Object"
    /** Own properties are not enumerable (builtin and class prototypes). */
    @JvmField var hidden = false
    @JvmField var frozen = false
    @JvmField var nonEnumerable: HashSet<String>? = null

    fun hide(key: String) { (nonEnumerable ?: HashSet<String>().also { nonEnumerable = it }).add(key) }

    open fun ownKeys(): List<String> {
        if (hidden) return emptyList()
        val ne = nonEnumerable
        val ints = ArrayList<String>()
        val rest = ArrayList<String>()
        for (k in props.keys) {
            if (ne != null && k in ne) continue
            if (k.startsWith("@@") || k.startsWith("#")) continue
            if (isArrayIndex(k)) ints += k else rest += k
        }
        if (ints.isEmpty()) return rest
        ints.sortBy { it.toLong() }
        return ints + rest
    }

    open fun hasOwn(key: String): Boolean = props.containsKey(key)

    companion object {
        fun isArrayIndex(k: String): Boolean {
            if (k.isEmpty() || k.length > 15) return false
            if (k.length > 1 && k[0] == '0') return false
            for (c in k) if (c !in '0'..'9') return false
            return true
        }
    }
}

class JsArray(proto: JsObject?, @JvmField val list: ArrayList<Any?> = ArrayList()) : JsObject(proto) {
    init { className = "Array" }
    override fun ownKeys(): List<String> = list.indices.map { it.toString() } + super.ownKeys()
    override fun hasOwn(key: String): Boolean {
        if (key == "length") return true
        if (isArrayIndex(key)) return key.toLong() < list.size
        return super.hasOwn(key)
    }
}

class JsMap(proto: JsObject?, val isSet: Boolean) : JsObject(proto) {
    val map = LinkedHashMap<Any?, Any?>()
    init { className = if (isSet) "Set" else "Map" }
    companion object {
        fun norm(k: Any?): Any? = if (k is Double && k == 0.0) 0.0 else k
    }
}

class JsRegExp(proto: JsObject?, val source: String, val flags: String) : JsObject(proto) {
    val pattern: java.util.regex.Pattern
    init {
        className = "RegExp"
        var f = 0
        if ('i' in flags) f = f or java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE
        if ('m' in flags) f = f or java.util.regex.Pattern.MULTILINE
        if ('s' in flags) f = f or java.util.regex.Pattern.DOTALL
        pattern = try { java.util.regex.Pattern.compile(source, f) } catch (e: Exception) {
            throw IllegalArgumentException("Invalid regular expression: /$source/: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        props["lastIndex"] = 0.0
        hide("lastIndex")
    }
    val global: Boolean get() = 'g' in flags
    val sticky: Boolean get() = 'y' in flags
}

class JsDate(proto: JsObject?, var time: Double) : JsObject(proto) { init { className = "Date" } }

class JsPromise(proto: JsObject?) : JsObject(proto) {
    var state = 0 // 0 pending, 1 fulfilled, 2 rejected
    var value: Any? = Undefined
    var handled = false
    val reactions = ArrayList<PromiseReaction>()
    init { className = "Promise" }
}

class PromiseReaction(val onFulfilled: Any?, val onRejected: Any?, val result: JsPromise?, val nativeFul: ((Any?) -> Unit)? = null, val nativeRej: ((Any?) -> Unit)? = null)

abstract class JsFunction(proto: JsObject?) : JsObject(proto) {
    init { className = "Function" }
    abstract val fname: String
    open val arity: Int get() = 0
    abstract fun call(it: Interp, thisV: Any?, args: List<Any?>): Any?
    open fun construct(it: Interp, args: List<Any?>, newTarget: JsFunction): Any? =
        throw it.typeError("${if (fname.isEmpty()) "anonymous" else fname} is not a constructor")
}

class NativeFunction(
    proto: JsObject?,
    override val fname: String,
    override val arity: Int,
    private val ctor: ((Interp, List<Any?>, JsFunction) -> Any?)? = null,
    private val impl: (Interp, Any?, List<Any?>) -> Any?
) : JsFunction(proto) {
    override fun call(it: Interp, thisV: Any?, args: List<Any?>): Any? = impl(it, thisV, args)
    override fun construct(it: Interp, args: List<Any?>, newTarget: JsFunction): Any? =
        ctor?.invoke(it, args, newTarget) ?: super.construct(it, args, newTarget)
}

class BoundFunction(proto: JsObject?, val target: JsFunction, val boundThis: Any?, val boundArgs: List<Any?>) : JsFunction(proto) {
    override val fname: String get() = "bound " + target.fname
    override fun call(it: Interp, thisV: Any?, args: List<Any?>): Any? = target.call(it, boundThis, boundArgs + args)
    override fun construct(it: Interp, args: List<Any?>, newTarget: JsFunction): Any? =
        target.construct(it, boundArgs + args, if (newTarget === this) target else newTarget)
}

class Closure(proto: JsObject?, val node: FuncNode, val scope: Scope) : JsFunction(proto) {
    var inferredName: String? = null
    var homeObject: JsObject? = null
    var isClassCtor = false
    var isDerived = false
    var isDefaultCtor = false
    var parentCtor: JsFunction? = null
    var fields: List<ClassMember> = emptyList()
    var fieldScope: Scope? = null
    var source: String = ""
    var file: String = ""
    override val fname: String get() = node.name ?: inferredName ?: ""
    override val arity: Int get() = node.params.count { it !is PRest && it !is PDefault }

    override fun call(it: Interp, thisV: Any?, args: List<Any?>): Any? {
        if (isClassCtor) throw it.typeError("Class constructor $fname cannot be invoked without 'new'")
        if (node.isGenerator) return it.makeGenerator(this, thisV, args)
        if (node.isAsync) return it.callAsync(this, thisV, args)
        return it.callClosure(this, thisV, args, null, null)
    }

    override fun construct(it: Interp, args: List<Any?>, newTarget: JsFunction): Any? {
        if (node.isArrow || node.isAsync) throw it.typeError("${fname.ifEmpty { "anonymous" }} is not a constructor")
        val protoObj = it.get(newTarget, "prototype") as? JsObject ?: it.objectProto
        if (!isClassCtor) {
            val obj = JsObject(protoObj)
            val r = it.callClosure(this, obj, args, newTarget, null)
            return if (r is JsObject) r else obj
        }
        val holder = arrayOfNulls<Scope>(1)
        if (!isDerived) {
            val obj = JsObject(protoObj)
            it.initFields(this, obj)
            val r = it.callClosure(this, obj, args, newTarget, holder)
            return if (r is JsObject) r else obj
        }
        if (isDefaultCtor) {
            val parent = parentCtor ?: throw it.typeError("Super constructor is not a constructor")
            val made = parent.construct(it, args, newTarget)
            if (made is JsObject) it.initFields(this, made)
            return made
        }
        val r = it.callClosure(this, Uninit, args, newTarget, holder)
        if (r is JsObject) return r
        val thisRef = holder[0]?.vars?.get("this")
        val v = thisRef?.value
        if (v === Uninit || v == null) throw it.referenceError("Must call super constructor in derived class before accessing 'this' or returning from derived constructor")
        return v
    }
}

class CoroutineKilled : RuntimeException(null, null, false, false)

/**
 * A suspended `async` function body. Each runs on its own thread, but control is handed off strictly
 * (exactly one thread executes interpreter code at any time), which gives real `await` semantics:
 * the caller continues as soon as the body reaches its first `await`.
 */
class JsGenerator(proto: JsObject?, val fn: Closure, val thisV: Any?, val args: List<Any?>) : JsObject(proto) {
    var co: Coroutine? = null
    var started = false
    var running = false
    var finished = false
    var yielded: Any? = Undefined
    var result: Any? = Undefined
    var error: Throwable? = null
    var mode = 0 // 0 next, 1 throw, 2 return
    init { className = "Generator" }
}

class GeneratorReturn(val value: Any?) : RuntimeException(null, null, false, false)

class Coroutine(private val interp: Interp) {
    var tag: Any? = null
    private val toCo = java.util.concurrent.Semaphore(0)
    private val toCaller = java.util.concurrent.Semaphore(0)
    @Volatile var done = false
    @Volatile var killed = false
    private var failure: Throwable? = null
    private var depth = 0
    private val myFrames = ArrayList<Interp.Frame>()
    private var callerFrames: ArrayList<Interp.Frame> = ArrayList()
    var resumeValue: Any? = Undefined
    var resumeThrows = false
    private var parent: Coroutine? = null
    private var callerDepth = 0
    private var callerFile = ""
    private var callerLine = 0

    fun start(body: () -> Unit) {
        val t = Thread(null, {
            toCo.acquireUninterruptibly()
            try { if (!killed) body() } catch (_: CoroutineKilled) { } catch (e: Throwable) { failure = e }
            done = true
            toCaller.release()
        }, "lunajs-async", 48L * 1024 * 1024)
        t.isDaemon = true
        interp.liveCos += this
        t.start()
        enter()
    }

    fun resume(value: Any?, throws: Boolean) { resumeValue = value; resumeThrows = throws; enter() }

    private fun enter() {
        parent = interp.currentCo; callerDepth = interp.depth; callerFile = interp.curFile; callerLine = interp.curLine
        callerFrames = interp.frames
        interp.currentCo = this; interp.depth = depth; interp.frames = myFrames
        toCo.release()
        toCaller.acquireUninterruptibly()
        interp.currentCo = parent; interp.depth = callerDepth; interp.curFile = callerFile; interp.curLine = callerLine; interp.frames = callerFrames
        if (done) {
            interp.liveCos.remove(this)
            val f = failure
            if (f != null) { failure = null; throw f }
        }
    }

    /** Called on the coroutine's own thread: suspend until [resume]. */
    fun yieldOut() {
        depth = interp.depth
        toCaller.release()
        toCo.acquireUninterruptibly()
        if (killed) throw CoroutineKilled()
    }

    fun kill() { killed = true; toCo.release() }
}

/** Built-in iterator object (Array/Map/Set `keys()`, `values()`, `entries()`), consumable with `next()` or `for...of`. */
class JsIter(proto: JsObject?, val source: Iterator<Any?>) : JsObject(proto) { init { className = "Iterator" } }

/** Asymmetric matcher (`expect.any(...)`, `expect.objectContaining(...)`, ...). */
class JsAsym(proto: JsObject?, val kind: String, val arg: Any?) : JsObject(proto) { init { className = "Asymmetric" } }
