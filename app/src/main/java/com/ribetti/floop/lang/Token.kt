package com.ribetti.floop.lang

enum class TokenType {
    // Literals & identifiers
    NUMBER,
    IDENT,

    // Keywords (minimal fractal command set)
    KW_VIEW,
    KW_REPEAT,
    KW_IF,
    KW_ELSE,
    KW_MIRROR,
    KW_FOLD,
    KW_SCALE,
    KW_ROTATE,
    KW_ESCAPE,
    KW_DRAW,
    KW_COLOR,
    KW_PALETTE,
    KW_FN,
    KW_RETURN,
    KW_TRUE,
    KW_FALSE,

    // Delimiters
    LPAREN,
    RPAREN,
    LBRACE,
    RBRACE,
    COMMA,
    DOT,
    PIPE,
    NEWLINE,
    SEMICOLON,

    // Operators
    PLUS,
    MINUS,
    STAR,
    SLASH,
    CARET,
    ASSIGN,
    BANG,
    EQ_EQ,
    BANG_EQ,
    LT,
    LT_EQ,
    GT,
    GT_EQ,
    AND_AND,
    OR_OR,

    EOF,
}

data class Token(
    val type: TokenType,
    val lexeme: String,
    val span: SourceSpan,
)
