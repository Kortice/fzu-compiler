package cn.edu.fzu.ccds.compilerprinciples.mandrill.lexer;

import cn.edu.fzu.ccds.compilerprinciples.mandrill.lexer.tokens.Token;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.lexer.tokens.TokenType;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class HandcraftLexer {
    // 核心 IO 组件
    private final PushbackReader reader;

    // 状态追踪
    // private final List<Token> tokens = new ArrayList<>();

    // 行号
    private int line = 1;
    // 列号
    private int col = 1;
    // 设置关键字映射表(keywords hashmap)
    private static final Map<String, TokenType> KEYWORDS = new HashMap<>();

    static {
        KEYWORDS.put("if", TokenType.IF);
        KEYWORDS.put("else", TokenType.ELSE);
        KEYWORDS.put("while", TokenType.WHILE);
        KEYWORDS.put("read", TokenType.READ);
        KEYWORDS.put("put", TokenType.PUT);
        KEYWORDS.put("write", TokenType.WRITE);
        KEYWORDS.put("get", TokenType.GET);
        KEYWORDS.put("func", TokenType.FUNC);
        KEYWORDS.put("global", TokenType.GLOBAL);
        KEYWORDS.put("local", TokenType.LOCAL);
        KEYWORDS.put("return", TokenType.RETURN);
        KEYWORDS.put("break", TokenType.BREAK);
        KEYWORDS.put("continue", TokenType.CONTINUE);
    }

    private int readChar() throws IOException {
        int c = reader.read();
        if (c == '\n') {
            line++;
            col = 1;
        } else if (c != -1) {
            col++;
        }
        return c;
    }

    private void unreadChar(int c) throws IOException {
        if (c != -1) {
            reader.unread(c);
            if (c == '\n') {
                line--;
            } else {
                col--;
            }
        }
    }

    private Token nextToken() throws IOException {
        int c;
        // 1. 跳过所有空白字符
        do {
            c = readChar();
        } while (c == ' ' || c == '\t' || c == '\n' || c == '\r');

        int startLine = line;
        int startCol = c == -1 ? col : col - 1;

        // 2. 处理文件结束
        if (c == -1) {
            return new Token(TokenType.EOF, "<EOF>", startLine, startCol);
        }

        // 3. 处理单/双字符运算符和界符
        switch (c) {
            case '(':
                return new Token(TokenType.LPAREN, "(", startLine, startCol);
            case ')':
                return new Token(TokenType.RPAREN, ")", startLine, startCol);
            case '[':
                return new Token(TokenType.LBRACKET, "[", startLine, startCol);
            case ']':
                return new Token(TokenType.RBRACKET, "]", startLine, startCol);
            case '{':
                return new Token(TokenType.LBRACE, "{", startLine, startCol);
            case '}':
                return new Token(TokenType.RBRACE, "}", startLine, startCol);
            case ',':
                return new Token(TokenType.COMMA, ",", startLine, startCol);
            case ';':
                return new Token(TokenType.SEMI, ";", startLine, startCol);
            case '+':
                return new Token(TokenType.PLUS, "+", startLine, startCol);
            case '-':
                return new Token(TokenType.MINUS, "-", startLine, startCol);
            case '*':
                return new Token(TokenType.STAR, "*", startLine, startCol);
            case '%':
                return new Token(TokenType.MOD, "%", startLine, startCol);
            case '/':
                return new Token(TokenType.SLASH, "/", startLine, startCol);

            // 需要向前看的运算符 ( =, ==, !, !=, <, <=, >, >= )
            case '=':
                return matchNext('=', TokenType.EQ, TokenType.ASSIGN, "=", startLine, startCol);
            case '!':
                return matchNext('=', TokenType.NEQ, TokenType.ERROR, "!", startLine, startCol);
            case '<':
                return matchNext('=', TokenType.LTE, TokenType.LT, "<", startLine, startCol);
            case '>':
                return matchNext('=', TokenType.GTE, TokenType.GT, ">", startLine, startCol);

            // 4. 处理字符串字面量
            case '"':
                return scanString(startLine, startCol);

            // 5. 处理字符字面量
            case '\'':
                return scanChar(startLine, startCol);
        }

        // 6. 处理数字常量
        if (Character.isDigit(c)) {
            return scanNumber((char) c, startLine, startCol);
        }

        // 7. 处理标识符或关键字
        if (Character.isLetter(c) || c == '_') {
            return scanIdentifier((char) c, startLine, startCol);
        }

        // 8. 无法识别的非法字符
        return new Token(TokenType.ERROR, String.valueOf((char) c), startLine, startCol);
    }

    private Token matchNext(char expected, TokenType typeIfMatch, TokenType typeIfNoMatch, String baseLexeme, int line, int col) throws IOException {
        int next = readChar();
        if (next == expected) {
            return new Token(typeIfMatch, baseLexeme + expected, line, col);
        } else {
            unreadChar(next);
            return new Token(typeIfNoMatch, baseLexeme, line, col);
        }
    }

    // 扫描字符串 "..."
    private Token scanString(int line, int col) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = readChar()) != -1) {
            if (c == '"') {
                break;
            } else if (c == '\\') {
                sb.append((char) c);
                int next = readChar();
                if (next != -1) {
                    sb.append((char) next);
                } else {
                    break;
                }
            } else {
                sb.append((char) c);
            }
        }
        return new Token(TokenType.STRING_CONST, sb.toString(), line, col);
    }

    // 扫描字符 '...'
    private Token scanChar(int line, int col) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = readChar()) != -1) {
            if (c == '\'') {
                break;
            } else if (c == '\\') {
                sb.append((char) c);
                int next = readChar();
                if (next != -1) {
                    sb.append((char) next);
                } else {
                    break;
                }
            } else {
                sb.append((char) c);
            }
        }
        return new Token(TokenType.CHAR_CONST, sb.toString(), line, col);
    }

    // 扫描数字
    private Token scanNumber(char firstDigit, int line, int col) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(firstDigit);
        int c;
        while (true) {
            c = readChar();
            if (Character.isDigit(c)) {
                sb.append((char) c);
            } else {
                unreadChar(c);
                break;
            }
        }
        return new Token(TokenType.INT_CONST, sb.toString(), line, col);
    }

    // 扫描标识符或关键字
    private Token scanIdentifier(char firstChar, int line, int col) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(firstChar);
        int c;
        while (true) {
            c = readChar();
            if (Character.isLetterOrDigit(c) || c == '_') {
                sb.append((char) c);
            } else {
                unreadChar(c); // 标识符结束，退回
                break;
            }
        }
        String lexeme = sb.toString();
        // 关键字 or 标识符(default)
        TokenType type = KEYWORDS.getOrDefault(lexeme, TokenType.IDENTIFIER);
        return new Token(type, lexeme, line, col);
    }

    public List<Token> scanTokens() {
        // 需要实现的核心函数
        List<Token> tokens = new ArrayList<>();
        try {
            while (true) {
                Token token = nextToken();
                tokens.add(token);
                if (token.type == TokenType.EOF) {
                    break;
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }

        return tokens;
    }

    public HandcraftLexer(InputStream is) {
        this.reader = new PushbackReader(new InputStreamReader(is, StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws IOException {
        InputStream inputStream = args.length > 0 && !args[0].equals("-") ? new FileInputStream(args[0]) : System.in;
        PrintStream printStream = args.length > 1 && !args[1].equals("-") ? new PrintStream(args[1]) : System.out;
        try (inputStream; printStream) {
            HandcraftLexer lexer = new HandcraftLexer(inputStream);
            List<Token> tokens = lexer.scanTokens();

            for (Token token : tokens) {
                printStream.println(token);
            }
        }
    }
}
