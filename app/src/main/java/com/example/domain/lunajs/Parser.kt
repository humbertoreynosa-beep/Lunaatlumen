package com.example.domain.lunajs

/** Recursive-descent parser for the LunaJs JavaScript subset (ES2015+ without generators, labels on blocks, or tagged templates). */
class Parser(private val toks: List<Token>) {
    private var p = 0
    private val t: Token get() = toks[p]

    companion object {
        private val ASSIGN_OPS = setOf("=", "+=", "-=", "*=", "/=", "%=", "**=", "<<=", ">>=", ">>>=", "&=", "|=", "^=", "&&=", "||=", "??=")
        private val BIN_PREC = mapOf(
            "??" to 1, "||" to 2, "&&" to 3, "|" to 4, "^" to 5, "&" to 6,
            "==" to 7, "!=" to 7, "===" to 7, "!==" to 7,
            "<" to 8, ">" to 8, "<=" to 8, ">=" to 8, "instanceof" to 8, "in" to 8,
            "<<" to 9, ">>" to 9, ">>>" to 9, "+" to 10, "-" to 10, "*" to 11, "/" to 11, "%" to 11, "**" to 12
        )

        fun parseProgram(src: String): List<Node> = Parser(Lexer.tokenize(src)).program()
    }

    // ---------- helpers ----------
    private fun fail(msg: String, tok: Token = t): Nothing = throw JsSyntaxError(msg, tok.line, tok.col)
    private fun describe(tok: Token) = when (tok.type) {
        TokType.EOF -> "end of input"
        TokType.STR -> "string"
        TokType.NUM -> "number '${tok.text}'"
        TokType.TEMPLATE -> "template literal"
        else -> "'${tok.text}'"
    }
    private fun isP(s: String) = t.type == TokType.PUNCT && t.text == s
    private fun isK(s: String) = t.type == TokType.KEYWORD && t.text == s
    private fun isIdent(s: String) = t.type == TokType.IDENT && t.text == s
    private fun eatP(s: String): Boolean { if (isP(s)) { p++; return true }; return false }
    private fun eatK(s: String): Boolean { if (isK(s)) { p++; return true }; return false }
    private fun expectP(s: String): Token {
        if (!isP(s)) fail("Unexpected ${describe(t)}, expected '$s'")
        return toks[p++]
    }
    private fun expectK(s: String) { if (!isK(s)) fail("Unexpected ${describe(t)}, expected '$s'"); p++ }
    private fun <T : Node> at(tok: Token, n: T): T { n.line = tok.line; return n }
    private fun peek(k: Int = 1): Token = toks[minOf(p + k, toks.size - 1)]

    private fun consumeSemi() {
        if (eatP(";")) return
        if (isP("}") || t.type == TokType.EOF || t.nl) return
        fail("Unexpected ${describe(t)}, expected ';'")
    }

    // ---------- program / statements ----------
    fun program(): List<Node> {
        val out = ArrayList<Node>()
        while (t.type != TokType.EOF) out += statement()
        return out
    }

    fun expressionOnly(): Node {
        val e = expression(false)
        if (t.type != TokType.EOF) fail("Unexpected ${describe(t)} in expression")
        return e
    }

    private fun block(): List<Node> {
        expectP("{")
        val out = ArrayList<Node>()
        while (!isP("}")) {
            if (t.type == TokType.EOF) fail("Unexpected end of input, expected '}'")
            out += statement()
        }
        expectP("}")
        return out
    }

    private fun statement(): Node {
        val tok = t
        when (tok.type) {
            TokType.PUNCT -> when (tok.text) {
                "{" -> return at(tok, BlockStmt(block()))
                ";" -> { p++; return at(tok, EmptyStmt()) }
            }
            TokType.KEYWORD -> when (tok.text) {
                "var", "const" -> { val d = varDecl(false); consumeSemi(); return d }
                "let" -> { val d = varDecl(false); consumeSemi(); return d }
                "function" -> return at(tok, FuncDecl(functionExpr(false, requireName = true)))
                "class" -> return at(tok, ClassDecl(classNode(requireName = true)))
                "if" -> return ifStmt()
                "for" -> return forStmt()
                "while" -> { p++; expectP("("); val c = expression(false); expectP(")"); return at(tok, WhileStmt(c, statement())) }
                "do" -> {
                    p++; val body = statement(); expectK("while"); expectP("("); val c = expression(false); expectP(")"); eatP(";")
                    return at(tok, DoWhile(body, c))
                }
                "return" -> {
                    p++
                    val arg = if (isP(";") || isP("}") || t.type == TokType.EOF || t.nl) null else expression(false)
                    consumeSemi(); return at(tok, ReturnStmt(arg))
                }
                "break", "continue" -> {
                    p++
                    val label = if (t.type == TokType.IDENT && !t.nl) toks[p++].text else null
                    consumeSemi()
                    return at(tok, if (tok.text == "break") BreakStmt(label) else ContinueStmt(label))
                }
                "throw" -> { p++; val e = expression(false); consumeSemi(); return at(tok, ThrowStmt(e)) }
                "try" -> return tryStmt()
                "switch" -> return switchStmt()
                "import" -> if (!(peek().type == TokType.PUNCT && (peek().text == "(" || peek().text == "."))) return importDecl()
                "export" -> return exportDecl()
            }
            TokType.IDENT -> {
                if (tok.text == "async" && peek().type == TokType.KEYWORD && peek().text == "function" && !peek().nl) {
                    p++
                    return at(tok, FuncDecl(functionExpr(true, requireName = true)))
                }
                if (peek().type == TokType.PUNCT && peek().text == ":" ) {
                    p += 2
                    return at(tok, LabeledStmt(tok.text, statement()))
                }
            }
            else -> {}
        }
        val e = expression(false)
        consumeSemi()
        return at(tok, ExprStmt(e))
    }

    private fun ifStmt(): Node {
        val tok = t; p++
        expectP("("); val c = expression(false); expectP(")")
        val a = statement()
        val b = if (eatK("else")) statement() else null
        return at(tok, IfStmt(c, a, b))
    }

    private fun tryStmt(): Node {
        val tok = t; p++
        val blk = block()
        var param: Pat? = null
        var handler: List<Node>? = null
        var fin: List<Node>? = null
        if (eatK("catch")) {
            if (eatP("(")) { param = bindingTarget(); expectP(")") }
            handler = block()
        }
        if (eatK("finally")) fin = block()
        if (handler == null && fin == null) fail("Missing catch or finally after try")
        return at(tok, TryStmt(blk, param, handler, fin))
    }

    private fun switchStmt(): Node {
        val tok = t; p++
        expectP("("); val d = expression(false); expectP(")"); expectP("{")
        val cases = ArrayList<SwitchCase>()
        while (!isP("}")) {
            val test: Node? = if (eatK("default")) null else { expectK("case"); expression(false) }
            expectP(":")
            val body = ArrayList<Node>()
            while (!isP("}") && !isK("case") && !isK("default")) {
                if (t.type == TokType.EOF) fail("Unexpected end of input in switch")
                body += statement()
            }
            cases += SwitchCase(test, body)
        }
        expectP("}")
        return at(tok, SwitchStmt(d, cases))
    }

    private fun forStmt(): Node {
        val tok = t; p++
        expectP("(")
        var init: Node? = null
        if (isP(";")) {
            // no init
        } else if (isK("var") || isK("let") || isK("const")) {
            val kind = toks[p].text
            val save = p
            p++
            val target = bindingTarget()
            if (isIdent("of") || isK("in")) {
                val isIn = isK("in"); p++
                val iter = if (isIn) expression(false) else assign(false)
                expectP(")")
                return at(tok, ForInOf(kind, target, iter, statement(), isIn))
            }
            p = save
            init = varDecl(true)
        } else {
            val e = expression(true)
            if (isIdent("of") || isK("in")) {
                val isIn = isK("in"); p++
                val iter = if (isIn) expression(false) else assign(false)
                expectP(")")
                return at(tok, ForInOf(null, toPattern(e), iter, statement(), isIn))
            }
            init = at(tok, ExprStmt(e))
        }
        expectP(";")
        val test = if (isP(";")) null else expression(false)
        expectP(";")
        val update = if (isP(")")) null else expression(false)
        expectP(")")
        return at(tok, ForStmt(init, test, update, statement()))
    }

    private fun varDecl(noIn: Boolean): VarDecl {
        val tok = t
        val kind = toks[p++].text
        val decls = ArrayList<Pair<Pat, Node?>>()
        do {
            val target = bindingTarget()
            val init = if (eatP("=")) assign(noIn) else null
            decls += target to init
        } while (eatP(","))
        return at(tok, VarDecl(kind, decls))
    }

    // ---------- modules ----------
    private fun importDecl(): Node {
        val tok = t; p++
        if (t.type == TokType.STR) { val s = toks[p++].text; consumeSemi(); return at(tok, ImportDecl(s, null, null, emptyList())) }
        var def: String? = null
        var ns: String? = null
        val named = ArrayList<Pair<String, String>>()
        if (t.type == TokType.IDENT) { def = toks[p++].text; if (!eatP(",")) { /* default only */ } }
        if (isP("*")) { p++; if (!isIdent("as")) fail("Expected 'as'"); p++; ns = toks[p++].text }
        else if (isP("{")) {
            p++
            while (!isP("}")) {
                val imported = toks[p++].text
                val local = if (isIdent("as")) { p++; toks[p++].text } else imported
                named += imported to local
                if (!eatP(",")) break
            }
            expectP("}")
        }
        if (!isIdent("from")) fail("Unexpected ${describe(t)}, expected 'from'")
        p++
        if (t.type != TokType.STR) fail("Expected module path string")
        val src = toks[p++].text
        consumeSemi()
        return at(tok, ImportDecl(src, def, ns, named))
    }

    private fun exportDecl(): Node {
        val tok = t; p++
        if (eatK("default")) {
            val inner: Node = when {
                isK("function") -> at(tok, FuncDecl(functionExpr(false, requireName = false)))
                isIdent("async") && peek().type == TokType.KEYWORD && peek().text == "function" -> { p++; at(tok, FuncDecl(functionExpr(true, requireName = false))) }
                isK("class") -> at(tok, ClassDecl(classNode(requireName = false)))
                else -> { val e = assign(false); consumeSemi(); e }
            }
            return at(tok, ExportDefault(inner))
        }
        if (isP("*")) {
            p++
            var asName: String? = null
            if (isIdent("as")) { p++; asName = toks[p++].text }
            if (!isIdent("from")) fail("Expected 'from'")
            p++
            val src = toks[p++].text; consumeSemi()
            return at(tok, ExportAll(src, asName))
        }
        if (isP("{")) {
            p++
            val specs = ArrayList<Pair<String, String>>()
            while (!isP("}")) {
                val local = toks[p++].text
                val exported = if (isIdent("as")) { p++; toks[p++].text } else local
                specs += local to exported
                if (!eatP(",")) break
            }
            expectP("}")
            var from: String? = null
            if (isIdent("from")) { p++; from = toks[p++].text }
            consumeSemi()
            return at(tok, ExportList(specs, from))
        }
        return at(tok, ExportNamed(statement()))
    }

    // ---------- patterns ----------
    private fun bindingTarget(): Pat {
        val tok = t
        return when {
            isP("[") -> {
                p++
                val elems = ArrayList<Pat?>()
                var rest: Pat? = null
                while (!isP("]")) {
                    if (isP(",")) { p++; elems += null; continue }
                    if (eatP("...")) { rest = bindingTarget(); break }
                    elems += bindingElement()
                    if (!isP("]")) expectP(",")
                }
                expectP("]")
                at(tok, PArray(elems, rest))
            }
            isP("{") -> {
                p++
                val props = ArrayList<PProp>()
                var rest: Pat? = null
                while (!isP("}")) {
                    if (eatP("...")) { rest = bindingTarget(); break }
                    val (key, computed) = propertyKey()
                    val value: Pat = if (eatP(":")) bindingElement() else {
                        val name = (key as Lit).v as String
                        val id = at(tok, PIdent(name))
                        if (eatP("=")) at(tok, PDefault(id, assign(false))) else id
                    }
                    props += PProp(key, computed, value)
                    if (!isP("}")) expectP(",")
                }
                expectP("}")
                at(tok, PObject(props, rest))
            }
            t.type == TokType.IDENT -> { p++; at(tok, PIdent(tok.text)) }
            else -> fail("Unexpected ${describe(t)}, expected identifier or pattern")
        }
    }

    private fun bindingElement(): Pat {
        val tok = t
        val target = bindingTarget()
        return if (eatP("=")) at(tok, PDefault(target, assign(false))) else target
    }

    private fun toPattern(e: Node): Pat = when (e) {
        is Ident -> at(toks[p - 1], PIdent(e.name)).also { it.line = e.line }
        is Member, is Index -> PMember(e).also { it.line = e.line }
        is Pat -> e
        is ArrayLit -> {
            val elems = ArrayList<Pat?>(); var rest: Pat? = null
            for ((i, el) in e.elems.withIndex()) {
                when {
                    el == null -> elems += null
                    el is Spread && i == e.elems.lastIndex -> rest = toPattern(el.arg)
                    else -> elems += toPattern(el)
                }
            }
            PArray(elems, rest).also { it.line = e.line }
        }
        is ObjectLit -> {
            val props = ArrayList<PProp>(); var rest: Pat? = null
            for (pr in e.props) {
                if (pr.kind == "spread") rest = toPattern(pr.value!!)
                else props += PProp(pr.key!!, pr.computed, toPattern(pr.value!!))
            }
            PObject(props, rest).also { it.line = e.line }
        }
        is Assign -> if (e.op == "=") PDefault(e.target as? Pat ?: toPattern(e.target), e.value).also { it.line = e.line } else fail("Invalid assignment target")
        else -> throw JsSyntaxError("Invalid assignment target", e.line, 1)
    }

    // ---------- expressions ----------
    fun expression(noIn: Boolean): Node {
        val tok = t
        val first = assign(noIn)
        if (!isP(",")) return first
        val list = arrayListOf(first)
        while (eatP(",")) list += assign(noIn)
        return at(tok, Seq(list))
    }

    private fun matchingParen(start: Int): Int {
        var depth = 0
        var i = start
        while (i < toks.size) {
            val tk = toks[i]
            if (tk.type == TokType.PUNCT) {
                when (tk.text) { "(", "[", "{" -> depth++; ")", "]", "}" -> { depth--; if (depth == 0) return i } }
            } else if (tk.type == TokType.EOF) return -1
            i++
        }
        return -1
    }

    private fun isArrowAhead(): Boolean {
        if (t.type == TokType.IDENT && peek().type == TokType.PUNCT && peek().text == "=>") return true
        if (isP("(")) {
            val close = matchingParen(p)
            return close >= 0 && toks[minOf(close + 1, toks.size - 1)].let { it.type == TokType.PUNCT && it.text == "=>" && !it.nl }
        }
        return false
    }

    private fun arrowFunction(isAsync: Boolean): Node {
        val tok = t
        val params = ArrayList<Pat>()
        if (t.type == TokType.IDENT) { params += at(t, PIdent(toks[p++].text)) } else params += paramList()
        expectP("=>")
        return if (isP("{")) {
            val body = block()
            at(tok, FuncNode(null, params, body, null, true, isAsync))
        } else {
            val e = assign(false)
            at(tok, FuncNode(null, params, null, e, true, isAsync))
        }
    }

    private fun paramList(): List<Pat> {
        expectP("(")
        val params = ArrayList<Pat>()
        while (!isP(")")) {
            if (isP("...")) { val tok = t; p++; params += at(tok, PRest(bindingTarget())); break }
            params += bindingElement()
            if (!isP(")")) expectP(",")
        }
        expectP(")")
        return params
    }

    fun assign(noIn: Boolean): Node {
        val tok = t
        if (isK("yield")) {
            p++
            val delegate = !t.nl && eatP("*")
            val noArg = t.nl || t.type == TokType.EOF || (t.type == TokType.PUNCT && t.text in setOf(")", "]", "}", ",", ";", ":"))
            return at(tok, YieldExpr(if (noArg) null else assign(noIn), delegate))
        }
        if (isIdent("async") && !peek().nl) {
            val nx = peek()
            if (nx.type == TokType.IDENT && peek(2).type == TokType.PUNCT && peek(2).text == "=>") { p++; return arrowFunction(true) }
            if (nx.type == TokType.PUNCT && nx.text == "(") {
                val save = p
                p++
                if (isArrowAhead()) return arrowFunction(true)
                p = save
            }
        }
        if (isArrowAhead()) return arrowFunction(false)
        val left = conditional(noIn)
        if (t.type == TokType.PUNCT && t.text in ASSIGN_OPS) {
            val op = toks[p++].text
            val target: Node = if (op == "=") toPattern(left) else {
                if (left !is Ident && left !is Member && left !is Index) fail("Invalid left-hand side in assignment", tok)
                left
            }
            val right = assign(noIn)
            return at(tok, Assign(op, target, right))
        }
        return left
    }

    private fun conditional(noIn: Boolean): Node {
        val tok = t
        val c = binary(0, noIn)
        if (eatP("?")) {
            val a = assign(false)
            expectP(":")
            val b = assign(noIn)
            return at(tok, Cond(c, a, b))
        }
        return c
    }

    private fun binary(minPrec: Int, noIn: Boolean): Node {
        var left = unary()
        while (true) {
            val tk = t
            val op = when {
                tk.type == TokType.PUNCT && tk.text in BIN_PREC -> tk.text
                tk.type == TokType.KEYWORD && tk.text == "instanceof" -> "instanceof"
                tk.type == TokType.KEYWORD && tk.text == "in" && !noIn -> "in"
                else -> return left
            }
            val prec = BIN_PREC[op]!!
            if (prec < minPrec) return left
            p++
            val right = if (op == "**") binary(prec, noIn) else binary(prec + 1, noIn)
            left = if (op == "&&" || op == "||" || op == "??") at(tk, Logical(op, left, right)) else at(tk, Binary(op, left, right))
        }
    }

    private fun startsExpression(tk: Token): Boolean = when (tk.type) {
        TokType.NUM, TokType.STR, TokType.TEMPLATE, TokType.IDENT, TokType.REGEX -> true
        TokType.KEYWORD -> tk.text in setOf("this", "null", "true", "false", "function", "class", "new", "typeof", "void", "delete", "super")
        TokType.PUNCT -> tk.text in setOf("(", "[", "{", "!", "-", "+", "~", "++", "--")
        else -> false
    }

    private fun unary(): Node {
        val tok = t
        if (tok.type == TokType.PUNCT) when (tok.text) {
            "!", "-", "+", "~" -> { p++; return at(tok, Unary(tok.text, unary())) }
            "++", "--" -> { p++; return at(tok, Update(tok.text, true, unary())) }
        }
        if (tok.type == TokType.KEYWORD && (tok.text == "typeof" || tok.text == "void" || tok.text == "delete")) {
            p++; return at(tok, Unary(tok.text, unary()))
        }
        if (tok.type == TokType.IDENT && tok.text == "await" && !peek().nl && startsExpression(peek())) {
            p++; return at(tok, AwaitExpr(unary()))
        }
        return postfix()
    }

    private fun postfix(): Node {
        val tok = t
        val e = leftHandSide()
        if (t.type == TokType.PUNCT && (t.text == "++" || t.text == "--") && !t.nl) {
            val op = toks[p++].text
            return at(tok, Update(op, false, e))
        }
        return e
    }

    private fun arguments(): List<Node> {
        expectP("(")
        val args = ArrayList<Node>()
        while (!isP(")")) {
            if (isP("...")) { val tok = t; p++; args += at(tok, Spread(assign(false))) } else args += assign(false)
            if (!isP(")")) expectP(",")
        }
        expectP(")")
        return args
    }

    private fun memberName(): String {
        if (t.type == TokType.IDENT || t.type == TokType.KEYWORD) return toks[p++].text
        fail("Unexpected ${describe(t)}, expected property name")
    }

    private fun leftHandSide(): Node {
        val tok = t
        var e: Node = if (isK("new")) newExpr() else primary()
        var hasOpt = false
        while (true) {
            val tk = t
            when {
                isP(".") -> { p++; e = at(tk, Member(e, memberName(), false)) }
                isP("?.") -> {
                    p++; hasOpt = true
                    e = when {
                        isP("(") -> at(tk, Call(e, arguments(), true))
                        isP("[") -> { p++; val ix = expression(false); expectP("]"); at(tk, Index(e, ix, true)) }
                        else -> at(tk, Member(e, memberName(), true))
                    }
                }
                isP("[") -> { p++; val ix = expression(false); expectP("]"); e = at(tk, Index(e, ix, false)) }
                isP("(") -> e = at(tk, Call(e, arguments(), false))
                tk.type == TokType.TEMPLATE -> fail("Tagged template literals are not supported by LunaJs")
                else -> break
            }
        }
        return if (hasOpt) at(tok, OptChain(e)) else e
    }

    private fun newExpr(): Node {
        val tok = t
        expectK("new")
        if (isP(".")) fail("new.target is not supported by LunaJs")
        var callee: Node = if (isK("new")) newExpr() else primary()
        while (true) {
            val tk = t
            when {
                isP(".") -> { p++; callee = at(tk, Member(callee, memberName(), false)) }
                isP("[") -> { p++; val ix = expression(false); expectP("]"); callee = at(tk, Index(callee, ix, false)) }
                else -> break
            }
        }
        val args = if (isP("(")) arguments() else emptyList()
        return at(tok, NewExpr(callee, args))
    }

    private fun propertyKey(): Pair<Node, Boolean> {
        val tok = t
        return when {
            isP("[") -> { p++; val e = assign(false); expectP("]"); e to true }
            t.type == TokType.STR -> { p++; at(tok, Lit(tok.text)) to false }
            t.type == TokType.NUM -> { p++; at(tok, Lit(numKey(tok.num))) to false }
            t.type == TokType.IDENT || t.type == TokType.KEYWORD -> { p++; at(tok, Lit(tok.text)) to false }
            else -> fail("Unexpected ${describe(t)}, expected property name")
        }
    }

    private fun numKey(d: Double): String = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    private fun primary(): Node {
        val tok = t
        when (tok.type) {
            TokType.NUM -> { p++; return at(tok, Lit(tok.num)) }
            TokType.STR -> { p++; return at(tok, Lit(tok.text)) }
            TokType.REGEX -> { p++; return at(tok, RegexLit(tok.text, tok.flags)) }
            TokType.TEMPLATE -> {
                p++
                val exprs = tok.exprs.mapIndexed { i, s ->
                    val sub = Parser(Lexer.tokenize(s, tok.exprLines[i]))
                    sub.expressionOnly()
                }
                return at(tok, TemplateLit(tok.parts, exprs))
            }
            TokType.IDENT -> {
                if (tok.text == "async" && peek().type == TokType.KEYWORD && peek().text == "function" && !peek().nl) {
                    p++; return functionExpr(true, requireName = false)
                }
                p++; return at(tok, Ident(tok.text))
            }
            TokType.KEYWORD -> when (tok.text) {
                "this" -> { p++; return at(tok, ThisExpr()) }
                "super" -> { p++; return at(tok, SuperRef()) }
                "null" -> { p++; return at(tok, Lit(null)) }
                "true" -> { p++; return at(tok, Lit(true)) }
                "false" -> { p++; return at(tok, Lit(false)) }
                "function" -> return functionExpr(false, requireName = false)
                "class" -> return at(tok, classNode(requireName = false))
            }
            TokType.PUNCT -> when (tok.text) {
                "(" -> { p++; val e = expression(false); expectP(")"); return e }
                "[" -> return arrayLiteral()
                "{" -> return objectLiteral()
            }
            else -> {}
        }
        fail("Unexpected ${describe(tok)}")
    }

    private fun arrayLiteral(): Node {
        val tok = t; expectP("[")
        val elems = ArrayList<Node?>()
        while (!isP("]")) {
            if (isP(",")) { p++; elems += null; continue }
            if (isP("...")) { val st = t; p++; elems += at(st, Spread(assign(false))) } else elems += assign(false)
            if (!isP("]")) expectP(",")
        }
        expectP("]")
        return at(tok, ArrayLit(elems))
    }

    private fun objectLiteral(): Node {
        val tok = t; expectP("{")
        val props = ArrayList<Prop>()
        while (!isP("}")) {
            val st = t
            if (eatP("...")) { props += Prop("spread", null, false, assign(false)); if (!isP("}")) expectP(","); continue }
            var isAsync = false
            var kind = "init"
            if (isIdent("async") && !(peek().type == TokType.PUNCT && peek().text in setOf(",", ":", "(", "}"))) { isAsync = true; p++ }
            val isGen = eatP("*")
            if (isGen && isAsync) fail("Async generators are not supported by LunaJs")
            if ((isIdent("get") || isIdent("set")) && !(peek().type == TokType.PUNCT && peek().text in setOf(",", ":", "(", "}"))) {
                kind = toks[p++].text
            }
            val (key, computed) = propertyKey()
            when {
                kind == "get" || kind == "set" -> {
                    val fn = methodFunction(null, false, st)
                    props += Prop(kind, key, computed, fn)
                }
                isP("(") -> props += Prop("init", key, computed, methodFunction((key as? Lit)?.v as? String, isAsync, st).also { it.isGenerator = isGen })
                eatP(":") -> props += Prop("init", key, computed, assign(false))
                else -> {
                    if (computed || key !is Lit) fail("Unexpected ${describe(t)} in object literal")
                    val name = key.v as String
                    if (isP("=")) fail("Shorthand default values are only valid in patterns")
                    props += Prop("init", key, false, at(st, Ident(name)), shorthand = true)
                }
            }
            if (!isP("}")) expectP(",")
        }
        expectP("}")
        return at(tok, ObjectLit(props))
    }

    private fun methodFunction(name: String?, isAsync: Boolean, st: Token): FuncNode {
        val params = paramList()
        val body = block()
        return at(st, FuncNode(name, params, body, null, false, isAsync))
    }

    private fun functionExpr(isAsync: Boolean, requireName: Boolean): FuncNode {
        val tok = t
        expectK("function")
        val gen = eatP("*")
        if (gen && isAsync) fail("Async generators are not supported by LunaJs")
        var name: String? = null
        if (t.type == TokType.IDENT) name = toks[p++].text
        else if (requireName) fail("Function statements require a name")
        val params = paramList()
        val body = block()
        return at(tok, FuncNode(name, params, body, null, false, isAsync).also { it.isGenerator = gen })
    }

    private fun classNode(requireName: Boolean): ClassNode {
        val tok = t
        expectK("class")
        var name: String? = null
        if (t.type == TokType.IDENT) name = toks[p++].text else if (requireName) fail("Class declarations require a name")
        val sup = if (eatK("extends")) leftHandSide() else null
        expectP("{")
        val members = ArrayList<ClassMember>()
        while (!isP("}")) {
            if (eatP(";")) continue
            if (t.type == TokType.EOF) fail("Unexpected end of input in class body")
            val st = t
            var isStatic = false
            var isAsync = false
            var kind = "method"
            fun nextIsKey() = !(peek().type == TokType.PUNCT && peek().text in setOf("(", "=", ";", "}"))
            if (isIdent("static") && nextIsKey()) { isStatic = true; p++ }
            if (isP("{") && isStatic) fail("Static blocks are not supported by LunaJs")
            if (isIdent("async") && nextIsKey() && !peek().nl) { isAsync = true; p++ }
            val isGen = eatP("*")
            if (isGen && isAsync) fail("Async generators are not supported by LunaJs")
            if ((isIdent("get") || isIdent("set")) && nextIsKey()) kind = toks[p++].text
            val (key, computed) = propertyKey()
            if (isP("(")) {
                val keyName = (key as? Lit)?.v as? String
                val fn = methodFunction(keyName, isAsync, st).also { it.isGenerator = isGen }
                val k = if (kind == "method" && !isStatic && !computed && keyName == "constructor") "constructor" else kind
                members += ClassMember(k, key, computed, isStatic, fn)
            } else {
                val init = if (eatP("=")) assign(false) else null
                consumeSemi()
                members += ClassMember("field", key, computed, isStatic, init)
            }
        }
        expectP("}")
        return at(tok, ClassNode(name, sup, members))
    }
}
