package com.ribetti.floop.lang

class Lexer(private val source: String) {
    private var index = 0
    private var line = 1
    private var column = 1
    private val tokens = mutableListOf<Token>()
    private val errors = mutableListOf<FloopDiagnostic>()

    fun tokenize(): Pair<List<Token>, List<FloopDiagnostic>> {
        while (!isAtEnd()) {
            scanToken()
        }
        tokens.add(Token(TokenType.EOF, "", SourceSpan(line, column, 0)))
        return tokens to errors
    }

    private fun scanToken() {
        val startLine = line
        val startCol = column
        val startIdx = index
        val ch = advance()

        when (ch) {
            ' ', '\t', '\r' -> Unit
            '\n' -> {
                tokens.add(Token(TokenType.NEWLINE, "\n", SourceSpan(startLine, startCol, 1)))
            }
            '#' -> skipLineComment()
            '/' -> {
                if (peek() == '/') {
                    skipLineComment()
                } else {
                    addToken(TokenType.SLASH, "/", startLine, startCol)
                }
            }
            '(' -> addToken(TokenType.LPAREN, "(", startLine, startCol)
            ')' -> addToken(TokenType.RPAREN, ")", startLine, startCol)
            '{' -> addToken(TokenType.LBRACE, "{", startLine, startCol)
            '}' -> addToken(TokenType.RBRACE, "}", startLine, startCol)
            ',' -> addToken(TokenType.COMMA, ",", startLine, startCol)
            ';' -> addToken(TokenType.SEMICOLON, ";", startLine, startCol)
            '+' -> addToken(TokenType.PLUS, "+", startLine, startCol)
            '-' -> addToken(TokenType.MINUS, "-", startLine, startCol)
            '*' -> {
                if (match('*')) {
                    addToken(TokenType.CARET, "**", startLine, startCol)
                } else {
                    addToken(TokenType.STAR, "*", startLine, startCol)
                }
            }
            '^' -> addToken(TokenType.CARET, "^", startLine, startCol)
            '=' -> {
                if (match('=')) {
                    addToken(TokenType.EQ_EQ, "==", startLine, startCol)
                } else {
                    addToken(TokenType.ASSIGN, "=", startLine, startCol)
                }
            }
            '!' -> {
                if (match('=')) {
                    addToken(TokenType.BANG_EQ, "!=", startLine, startCol)
                } else {
                    addToken(TokenType.BANG, "!", startLine, startCol)
                }
            }
            '<' -> {
                if (match('=')) {
                    addToken(TokenType.LT_EQ, "<=", startLine, startCol)
                } else {
                    addToken(TokenType.LT, "<", startLine, startCol)
                }
            }
            '>' -> {
                if (match('=')) {
                    addToken(TokenType.GT_EQ, ">=", startLine, startCol)
                } else {
                    addToken(TokenType.GT, ">", startLine, startCol)
                }
            }
            '&' -> {
                if (match('&')) {
                    addToken(TokenType.AND_AND, "&&", startLine, startCol)
                } else {
                    errors.add(
                        FloopDiagnostic(
                            FloopDiagnostic.Phase.LEXER,
                            "Unexpected '&'. Did you mean '&&'?",
                            SourceSpan(startLine, startCol, 1),
                        )
                    )
                }
            }
            '|' -> {
                if (match('|')) {
                    addToken(TokenType.OR_OR, "||", startLine, startCol)
                } else {
                    addToken(TokenType.PIPE, "|", startLine, startCol)
                }
            }
            '.' -> {
                if (peek().isDigit()) {
                    scanNumber(startIdx, startLine, startCol, hasLeadingDot = true)
                } else {
                    addToken(TokenType.DOT, ".", startLine, startCol)
                }
            }
            else -> {
                when {
                    ch.isDigit() -> scanNumber(startIdx, startLine, startCol, hasLeadingDot = false)
                    ch.isLetter() || ch == '_' -> scanIdentifier(startIdx, startLine, startCol)
                    else -> errors.add(
                        FloopDiagnostic(
                            FloopDiagnostic.Phase.LEXER,
                            "Unexpected character '$ch'",
                            SourceSpan(startLine, startCol, 1),
                        )
                    )
                }
            }
        }
    }

    private fun scanNumber(startIdx: Int, startLine: Int, startCol: Int, hasLeadingDot: Boolean) {
        while (!isAtEnd() && peek().isDigit()) {
            advance()
        }
        if (!hasLeadingDot && peek() == '.' && peekNext().isDigit()) {
            advance()
            while (!isAtEnd() && peek().isDigit()) {
                advance()
            }
        }
        if (peek() == 'e' || peek() == 'E') {
            val savedIdx = index
            val savedCol = column
            advance()
            if (peek() == '+' || peek() == '-') advance()
            if (peek().isDigit()) {
                while (!isAtEnd() && peek().isDigit()) advance()
            } else {
                index = savedIdx
                column = savedCol
            }
        }
        val text = source.substring(startIdx, index)
        tokens.add(Token(TokenType.NUMBER, text, SourceSpan(startLine, startCol, text.length)))
    }

    private fun scanIdentifier(startIdx: Int, startLine: Int, startCol: Int) {
        while (!isAtEnd() && (peek().isLetterOrDigit() || peek() == '_')) {
            advance()
        }
        val text = source.substring(startIdx, index)
        val type = KEYWORDS[text] ?: TokenType.IDENT
        tokens.add(Token(type, text, SourceSpan(startLine, startCol, text.length)))
    }

    private fun skipLineComment() {
        while (!isAtEnd() && peek() != '\n') {
            advance()
        }
    }

    private fun addToken(type: TokenType, lexeme: String, startLine: Int, startCol: Int) {
        tokens.add(Token(type, lexeme, SourceSpan(startLine, startCol, lexeme.length)))
    }

    private fun isAtEnd(): Boolean = index >= source.length

    private fun peek(): Char = if (isAtEnd()) '\u0000' else source[index]

    private fun peekNext(): Char = if (index + 1 >= source.length) '\u0000' else source[index + 1]

    private fun match(expected: Char): Boolean {
        if (isAtEnd() || source[index] != expected) return false
        advance()
        return true
    }

    private fun advance(): Char {
        val c = source[index++]
        if (c == '\n') {
            line++
            column = 1
        } else {
            column++
        }
        return c
    }

    companion object {
        private val KEYWORDS = mapOf(
            "view" to TokenType.KW_VIEW,
            "repeat" to TokenType.KW_REPEAT,
            "if" to TokenType.KW_IF,
            "else" to TokenType.KW_ELSE,
            "mirror" to TokenType.KW_MIRROR,
            "fold" to TokenType.KW_FOLD,
            "scale" to TokenType.KW_SCALE,
            "rotate" to TokenType.KW_ROTATE,
            "escape" to TokenType.KW_ESCAPE,
            "draw" to TokenType.KW_DRAW,
            "color" to TokenType.KW_COLOR,
            "palette" to TokenType.KW_PALETTE,
            "fn" to TokenType.KW_FN,
            "return" to TokenType.KW_RETURN,
            "true" to TokenType.KW_TRUE,
            "false" to TokenType.KW_FALSE,
        )
    }
}
