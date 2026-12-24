package com.ribetti.floop.lang

class Parser(private val tokens: List<Token>) {
    private var current = 0
    private val errors = mutableListOf<FloopDiagnostic>()

    fun parse(): Pair<Program, List<FloopDiagnostic>> {
        val statements = mutableListOf<Stmt>()
        skipSeparators()
        while (!isAtEnd()) {
            try {
                statements.add(parseStatement())
            } catch (_: ParseAbort) {
                synchronize()
            }
            skipSeparators()
        }
        return Program(statements) to errors
    }

    private fun parseStatement(): Stmt {
        val token = peek()
        return when (token.type) {
            TokenType.KW_VIEW -> parseView()
            TokenType.KW_REPEAT -> parseRepeat()
            TokenType.KW_IF -> parseIf()
            TokenType.KW_MIRROR -> parseMirror()
            TokenType.KW_FOLD -> parseFold()
            TokenType.KW_SCALE -> parseScale()
            TokenType.KW_ROTATE -> parseRotate()
            TokenType.KW_ESCAPE -> parseEscape()
            TokenType.KW_DRAW -> parseDraw()
            TokenType.KW_COLOR -> parseColor()
            TokenType.KW_PALETTE -> parsePalette()
            TokenType.KW_FN -> parseFnDecl()
            TokenType.KW_RETURN -> parseReturn()
            TokenType.IDENT -> parseIdentStatement()
            else -> throw fail(token, "Expected a statement, found '${token.lexeme}'")
        }
    }

    private fun parseView(): Stmt.View {
        val kw = advance()
        val cx = parseSignedNumber("center X")
        match(TokenType.COMMA)
        val cy = parseSignedNumber("center Y")
        match(TokenType.COMMA)
        val spanY = parseSignedNumber("vertical span")
        expectStatementEnd()
        return Stmt.View(cx, cy, spanY, kw.span)
    }

    private fun parseSignedNumber(label: String): Double {
        var sign = 1.0
        if (match(TokenType.MINUS)) {
            sign = -1.0
        } else if (match(TokenType.PLUS)) {
            sign = 1.0
        }
        val numToken = consume(TokenType.NUMBER, "Expected number for $label")
        val value = numToken.lexeme.toDoubleOrNull()
            ?: throw fail(numToken, "Invalid number '${numToken.lexeme}'")
        return sign * value
    }

    private fun parseRepeat(): Stmt.Repeat {
        val kw = advance()
        val countExpr = parseAdditive()
        val count = if (countExpr is Expr.NumberLiteral) {
            val v = countExpr.value
            if (v != v.toInt().toDouble() || v.toInt() !in 1..MAX_REPEAT_COUNT) {
                throw fail(previous(), "Repeat count must be an integer between 1 and $MAX_REPEAT_COUNT")
            }
            v.toInt()
        } else {
            -1
        }
        skipNewlines()
        val body = parseBlock()
        return Stmt.Repeat(count, body, kw.span, countExpr = if (count < 0) countExpr else null)
    }

    private fun parseIf(): Stmt.If {
        val kw = advance()
        val condition = parseExpression()
        skipNewlines()
        val thenBranch = parseBlock()
        var elseBranch: List<Stmt>? = null
        val saved = current
        skipNewlines()
        if (match(TokenType.KW_ELSE)) {
            skipNewlines()
            elseBranch = if (check(TokenType.KW_IF)) {
                listOf(parseIf())
            } else {
                parseBlock()
            }
        } else {
            current = saved
        }
        return Stmt.If(condition, thenBranch, elseBranch, kw.span)
    }

    private fun parseBlock(): List<Stmt> {
        consume(TokenType.LBRACE, "Expected '{' to start block")
        val stmts = mutableListOf<Stmt>()
        skipSeparators()
        while (!check(TokenType.RBRACE) && !isAtEnd()) {
            try {
                stmts.add(parseStatement())
            } catch (_: ParseAbort) {
                synchronizeBlock()
            }
            skipSeparators()
        }
        consume(TokenType.RBRACE, "Expected '}' to close block")
        return stmts
    }

    private fun parseMirror(): Stmt.Mirror {
        val kw = advance()
        val axisToken = consume(TokenType.IDENT, "Expected axis ('x', 'y', or 'xy') after 'mirror'")
        val axis = when (axisToken.lexeme.lowercase()) {
            "x" -> MirrorAxis.X
            "y" -> MirrorAxis.Y
            "xy", "yx" -> MirrorAxis.XY
            else -> throw fail(axisToken, "Unknown mirror axis '${axisToken.lexeme}'. Expected 'x', 'y', or 'xy'")
        }
        expectStatementEnd()
        return Stmt.Mirror(axis, kw.span)
    }

    private fun parseFold(): Stmt.Fold {
        val kw = advance()
        val angle = parseExpression()
        expectStatementEnd()
        return Stmt.Fold(angle, kw.span)
    }

    private fun parseScale(): Stmt.Scale {
        val kw = advance()
        val factor = parseExpression()
        expectStatementEnd()
        return Stmt.Scale(factor, kw.span)
    }

    private fun parseRotate(): Stmt.Rotate {
        val kw = advance()
        val angle = parseExpression()
        expectStatementEnd()
        return Stmt.Rotate(angle, kw.span)
    }

    private fun parseEscape(): Stmt.Escape {
        val kw = advance()
        val cond = parseExpression()
        expectStatementEnd()
        return Stmt.Escape(cond, kw.span)
    }

    private fun parseDraw(): Stmt.Draw {
        val kw = advance()
        val kindToken = consume(
            TokenType.IDENT,
            "Expected draw primitive ('segment', 'disk', 'box', or 'solid') after 'draw'"
        )
        val kind = when (kindToken.lexeme.lowercase()) {
            "segment", "line" -> DrawKind.SEGMENT
            "disk", "circle" -> DrawKind.DISK
            "box", "square" -> DrawKind.BOX
            "solid", "fill" -> DrawKind.SOLID
            else -> throw fail(
                kindToken,
                "Unknown draw primitive '${kindToken.lexeme}'. Expected 'segment', 'disk', 'box', or 'solid'"
            )
        }
        val size = if (kind == DrawKind.SOLID) null else parseExpression()
        expectStatementEnd()
        return Stmt.Draw(kind, size, kw.span)
    }

    private fun parseColor(): Stmt.Color {
        val kw = advance()
        val expr = parseExpression()
        expectStatementEnd()
        return Stmt.Color(expr, kw.span)
    }

    private fun parsePalette(): Stmt.Palette {
        val kw = advance()
        val nameToken = consume(TokenType.IDENT, "Expected palette name after 'palette'")
        val palette = PaletteKind.fromId(nameToken.lexeme)
            ?: throw fail(
                nameToken,
                "Unknown palette '${nameToken.lexeme}'. Available: ${PaletteKind.entries.joinToString { it.id }}"
            )
        expectStatementEnd()
        return Stmt.Palette(palette, kw.span)
    }

    private fun parseFnDecl(): Stmt.FnDecl {
        val kw = advance()
        val nameToken = consume(TokenType.IDENT, "Expected function name after 'fn'")
        consume(TokenType.LPAREN, "Expected '(' after function name '${nameToken.lexeme}'")
        val params = mutableListOf<FnParam>()
        skipNewlines()
        if (!check(TokenType.RPAREN)) {
            do {
                skipNewlines()
                val paramToken = consume(TokenType.IDENT, "Expected parameter name")
                var defaultExpr: Expr? = null
                if (match(TokenType.ASSIGN)) {
                    defaultExpr = parseExpression()
                }
                params.add(FnParam(paramToken.lexeme, defaultExpr, paramToken.span))
                skipNewlines()
            } while (match(TokenType.COMMA))
        }
        consume(TokenType.RPAREN, "Expected ')' after parameter list")
        skipNewlines()
        val body = if (match(TokenType.ASSIGN)) {
            val expr = parseExpression()
            expectStatementEnd()
            listOf(Stmt.Return(expr, expr.span))
        } else {
            parseBlock()
        }
        return Stmt.FnDecl(nameToken.lexeme, params, body, kw.span)
    }

    private fun parseReturn(): Stmt.Return {
        val kw = advance()
        val value = if (isAtEnd() || check(TokenType.NEWLINE) || check(TokenType.SEMICOLON) || check(TokenType.RBRACE)) {
            null
        } else {
            parseExpression()
        }
        expectStatementEnd()
        return Stmt.Return(value, kw.span)
    }

    private fun parseIdentStatement(): Stmt {
        val nameToken = advance()
        if (match(TokenType.LPAREN)) {
            val args = mutableListOf<Expr>()
            skipNewlines()
            if (!check(TokenType.RPAREN)) {
                do {
                    skipNewlines()
                    args.add(parseExpression())
                    skipNewlines()
                } while (match(TokenType.COMMA))
            }
            consume(TokenType.RPAREN, "Expected ')' after arguments to '${nameToken.lexeme}'")
            expectStatementEnd()
            return Stmt.CallStmt(nameToken.lexeme, args, nameToken.span)
        }
        consume(TokenType.ASSIGN, "Expected '=' or '(' after '${nameToken.lexeme}'")
        val value = parseExpression()
        expectStatementEnd()
        return Stmt.Assign(nameToken.lexeme, value, nameToken.span)
    }

    // Expressions by precedence (lowest to highest)

    private fun parseExpression(): Expr = parseOr()

    private fun parseOr(): Expr {
        var expr = parseAnd()
        while (match(TokenType.OR_OR)) {
            val opToken = previous()
            val right = parseAnd()
            expr = Expr.Binary(expr, BinaryOp.OR, right, opToken.span)
        }
        return expr
    }

    private fun parseAnd(): Expr {
        var expr = parseComparison()
        while (match(TokenType.AND_AND)) {
            val opToken = previous()
            val right = parseComparison()
            expr = Expr.Binary(expr, BinaryOp.AND, right, opToken.span)
        }
        return expr
    }

    private fun parseComparison(): Expr {
        var expr = parseAdditive()
        while (true) {
            val op = when {
                match(TokenType.EQ_EQ) -> BinaryOp.EQ
                match(TokenType.BANG_EQ) -> BinaryOp.NEQ
                match(TokenType.LT) -> BinaryOp.LT
                match(TokenType.LT_EQ) -> BinaryOp.LTE
                match(TokenType.GT) -> BinaryOp.GT
                match(TokenType.GT_EQ) -> BinaryOp.GTE
                else -> break
            }
            val opToken = previous()
            val right = parseAdditive()
            expr = Expr.Binary(expr, op, right, opToken.span)
        }
        return expr
    }

    private fun parseAdditive(): Expr {
        var expr = parseMultiplicative()
        while (true) {
            val op = when {
                match(TokenType.PLUS) -> BinaryOp.ADD
                match(TokenType.MINUS) -> BinaryOp.SUB
                else -> break
            }
            val opToken = previous()
            val right = parseMultiplicative()
            expr = Expr.Binary(expr, op, right, opToken.span)
        }
        return expr
    }

    private fun parseMultiplicative(): Expr {
        var expr = parseUnary()
        while (true) {
            val op = when {
                match(TokenType.STAR) -> BinaryOp.MUL
                match(TokenType.SLASH) -> BinaryOp.DIV
                else -> break
            }
            val opToken = previous()
            val right = parseUnary()
            expr = Expr.Binary(expr, op, right, opToken.span)
        }
        return expr
    }

    private fun parseUnary(): Expr {
        if (match(TokenType.MINUS)) {
            val opToken = previous()
            return Expr.Unary(UnaryOp.NEG, parseUnary(), opToken.span)
        }
        if (match(TokenType.BANG)) {
            val opToken = previous()
            return Expr.Unary(UnaryOp.NOT, parseUnary(), opToken.span)
        }
        if (match(TokenType.PLUS)) {
            return parseUnary()
        }
        return parsePower()
    }

    private fun parsePower(): Expr {
        val base = parsePostfix()
        if (match(TokenType.CARET)) {
            val opToken = previous()
            // Right-associative and allows negative exponents like z^-2
            val exponent = parseUnary()
            return Expr.Binary(base, BinaryOp.POW, exponent, opToken.span)
        }
        return base
    }

    private fun parsePostfix(): Expr {
        var expr = parsePrimary()
        while (match(TokenType.DOT)) {
            val propToken = consume(TokenType.IDENT, "Expected component name ('x', 'y', 're', or 'im') after '.'")
            expr = Expr.Member(expr, propToken.lexeme, propToken.span)
        }
        return expr
    }

    private fun parsePrimary(): Expr {
        val token = peek()
        return when (token.type) {
            TokenType.NUMBER -> {
                advance()
                val value = token.lexeme.toDoubleOrNull()
                    ?: throw fail(token, "Invalid numeric literal '${token.lexeme}'")
                Expr.NumberLiteral(value, token.span)
            }
            TokenType.KW_TRUE -> {
                advance()
                Expr.BoolLiteral(true, token.span)
            }
            TokenType.KW_FALSE -> {
                advance()
                Expr.BoolLiteral(false, token.span)
            }
            TokenType.IDENT -> {
                advance()
                if (match(TokenType.LPAREN)) {
                    val args = mutableListOf<Expr>()
                    skipNewlines()
                    if (!check(TokenType.RPAREN)) {
                        do {
                            skipNewlines()
                            args.add(parseExpression())
                            skipNewlines()
                        } while (match(TokenType.COMMA))
                    }
                    consume(TokenType.RPAREN, "Expected ')' after arguments to '${token.lexeme}'")
                    Expr.Call(token.lexeme, args, token.span)
                } else {
                    Expr.Var(token.lexeme, token.span)
                }
            }
            TokenType.LPAREN -> {
                val start = advance()
                skipNewlines()
                val first = parseExpression()
                skipNewlines()
                if (match(TokenType.COMMA)) {
                    skipNewlines()
                    val second = parseExpression()
                    skipNewlines()
                    consume(TokenType.RPAREN, "Expected ')' to close complex literal '(real, imag)'")
                    Expr.ComplexLiteral(first, second, start.span)
                } else {
                    consume(TokenType.RPAREN, "Expected ')' to close parenthesized expression")
                    first
                }
            }
            TokenType.PIPE -> {
                val start = advance()
                // Parse additive (arithmetic) expression inside |...| so |a| > 0 || |b| > 0 is unambiguous
                val inner = parseAdditive()
                consume(TokenType.PIPE, "Expected closing '|' for magnitude expression")
                Expr.Magnitude(inner, start.span)
            }
            else -> throw fail(token, "Expected expression, found '${token.lexeme}'")
        }
    }

    private fun expectStatementEnd() {
        if (isAtEnd() || check(TokenType.NEWLINE) || check(TokenType.SEMICOLON) || check(TokenType.RBRACE)) {
            return
        }
        val unexpected = peek()
        throw fail(unexpected, "Unexpected token '${unexpected.lexeme}' at end of statement")
    }

    private fun skipSeparators() {
        while (match(TokenType.NEWLINE) || match(TokenType.SEMICOLON)) {
            // skip
        }
    }

    private fun skipNewlines() {
        while (match(TokenType.NEWLINE)) {
            // skip
        }
    }

    private fun synchronize() {
        while (!isAtEnd()) {
            if (match(TokenType.NEWLINE) || match(TokenType.SEMICOLON) || match(TokenType.RBRACE)) return
            advance()
        }
    }

    private fun synchronizeBlock() {
        while (!isAtEnd()) {
            if (check(TokenType.RBRACE)) return
            if (match(TokenType.NEWLINE) || match(TokenType.SEMICOLON)) return
            advance()
        }
    }

    private fun consume(type: TokenType, message: String): Token {
        if (check(type)) return advance()
        throw fail(peek(), message)
    }

    private fun match(type: TokenType): Boolean {
        if (!check(type)) return false
        advance()
        return true
    }

    private fun check(type: TokenType): Boolean = !isAtEnd() && peek().type == type

    private fun advance(): Token {
        if (!isAtEnd()) current++
        return previous()
    }

    private fun isAtEnd(): Boolean = peek().type == TokenType.EOF

    private fun peek(): Token = tokens[current]

    private fun previous(): Token = tokens[current - 1]

    private fun fail(token: Token, message: String): ParseAbort {
        errors.add(FloopDiagnostic(FloopDiagnostic.Phase.PARSER, message, token.span))
        return ParseAbort()
    }

    private class ParseAbort : RuntimeException()

    companion object {
        const val MAX_REPEAT_COUNT = 2048
    }
}
