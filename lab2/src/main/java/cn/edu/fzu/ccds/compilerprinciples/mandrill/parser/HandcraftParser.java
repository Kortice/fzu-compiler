package cn.edu.fzu.ccds.compilerprinciples.mandrill.parser;

import cn.edu.fzu.ccds.compilerprinciples.mandrill.lexer.tokens.Token;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.lexer.tokens.TokenType;

import java.util.List;

public class HandcraftParser implements Parser {
    private final List<Token> tokens;
    private boolean hasError = false;

    // 指针，指向当前正在处理的 Token
    private int current = 0;

    public HandcraftParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    // 查看当前指针指向的 Token
    private Token peek() {
        return tokens.get(current);
    }

    // 查看上一个被消耗掉的 Token
    private Token previous() {
        return tokens.get(current - 1);
    }

    // 判断是否已经解析到了文件末尾
    private boolean isAtEnd() {
        return peek().type == TokenType.EOF;
    }

    // 消耗当前 Token（指针后移一位）, 并返回被消耗的 Token
    private Token advance() {
        if (!isAtEnd()) current++;
        return previous();
    }

    // 检查当前 Token 的类型是否是我们期望的类型（不消耗）
    private boolean check(TokenType type) {
        if (isAtEnd()) return false;
        return peek().type == type;
    }

    // 尝试匹配多个类型中的一个。如果匹配成功，消耗它并返回 true；否则返回 false
    private boolean match(TokenType... types) {
        for (TokenType type : types) {
            if (check(type)) {
                advance(); // 匹配成功，吃掉这个 Token
                return true;
            }
        }
        return false;
    }

    // 内部异常，用于在发生语法错误时立刻打断递归下降的过程
    private static class ParseException extends RuntimeException {
    }

    // 报错并标记解析失败
    private ParseException error(Token token, String message) {
        hasError = true;
//         System.err.println("Syntax Error at Ln " + token.line + ", Col " + token.column + " | " + message);
        return new ParseException();
    }

    // 强制断言：当前 Token 必须是某种类型，否则直接抛出语法错误异常！
    private Token consume(TokenType type, String message) {
        if (check(type)) {
            return advance();
        }
        throw error(peek(), message);
    }


    @Override
    public boolean parse() {
        current = 0;
        hasError = false;
        try {
            parseProgram();
        } catch (ParseException e) {
        }

        return !hasError;
    }

    // Program ::= { FunctionDef | Statement }
    private void parseProgram() {
        while (!isAtEnd()) {
            if (check(TokenType.FUNC)) {
                parseFunctionDef();
            } else {
                parseStatement();
            }
        }
    }

    // FunctionDef ::= "func" [ "[]" ] Identifier "(" [ ParameterList ] ")" Block
    private void parseFunctionDef() {
        consume(TokenType.FUNC, "预期 'func'");
        if (match(TokenType.LBRACKET)) {
            consume(TokenType.RBRACKET, "预期 ']'");
        }
        consume(TokenType.IDENTIFIER, "预期函数名");
        consume(TokenType.LPAREN, "预期 '('");
        if (!check(TokenType.RPAREN)) {
            parseParameterList();
        }
        consume(TokenType.RPAREN, "预期 ')'");
        parseBlock();
    }

    // ParameterList ::= Identifier { "," Identifier }
    //    private void parseParameterList() {
    //        consume(TokenType.IDENTIFIER, "预期参数名");
    //        while (match(TokenType.COMMA)) {
    //            consume(TokenType.IDENTIFIER, "预期参数名");
    //        }
    //    }

    private void parseParameterList() {
        consume(TokenType.IDENTIFIER, "预期参数名");
        if (match(TokenType.LBRACKET)) {    // 兼容首个参数带 []
            consume(TokenType.RBRACKET, "预期 ']'");
        }
        while (match(TokenType.COMMA)) {
            consume(TokenType.IDENTIFIER, "预期参数名");
            if (match(TokenType.LBRACKET)) { // 兼容后续参数带 []
                consume(TokenType.RBRACKET, "预期 ']'");
            }
        }
    }

    // Statement ::= AssignmentStmt | IfStmt | WhileStmt | JumpStmt | DeclarationStmt | Block | ";"
    private void parseStatement() {
        if (check(TokenType.IF)) {
            parseIfStmt();
        } else if (check(TokenType.WHILE)) {
            parseWhileStmt();
        } else if (match(TokenType.BREAK, TokenType.CONTINUE, TokenType.RETURN)) {
            parseJumpStmt(previous().type);
        } else if (match(TokenType.LOCAL, TokenType.GLOBAL)) {
            parseDeclarationStmt();
        } else if (check(TokenType.LBRACE)) {
            parseBlock();
        } else if (match(TokenType.SEMI)) {
            // 空语句，什么都不做
        } else {
            parseAssignmentStmt();
        }
    }

    // Block ::= "{" { Statement } "}"
    private void parseBlock() {
        consume(TokenType.LBRACE, "预期 '{'");
        while (!check(TokenType.RBRACE) && !isAtEnd()) {
            parseStatement();
        }
        consume(TokenType.RBRACE, "预期 '}'");
    }

    // IfStmt ::= "if" "(" Expression ")" Block "else" Block
    private void parseIfStmt() {
        consume(TokenType.IF, "预期 'if'");
        consume(TokenType.LPAREN, "预期 '('");
        parseExpression();
        consume(TokenType.RPAREN, "预期 ')'");
        parseBlock();
        if (match(TokenType.ELSE)) {
            parseBlock();
        }
    }

    // WhileStmt ::= "while" "(" Expression ")" Block
    private void parseWhileStmt() {
        consume(TokenType.WHILE, "预期 'while'");
        consume(TokenType.LPAREN, "预期 '('");
        parseExpression();
        consume(TokenType.RPAREN, "预期 ')'");
        parseBlock();
    }

    // AssignmentStmt ::= LValue "=" Expression ";" | Identifier "[]" "=" Expression ";"
    private void parseAssignmentStmt() {
        if (!match(TokenType.WRITE, TokenType.PUT)) {
            consume(TokenType.IDENTIFIER, "赋值语句预期标识符");
            if (match(TokenType.LPAREN)) {
                if (!check(TokenType.RPAREN)) {
                    parseArgumentList();
                }
                consume(TokenType.RPAREN, "预期 ')'");
                consume(TokenType.SEMI, "预期 ';'");
                return; // 发现是函数调用，直接返回
            }
            if (match(TokenType.LBRACKET)) {
                if (!match(TokenType.RBRACKET)) {
                    parseExpression();
                    consume(TokenType.RBRACKET, "预期 ']'");
                }
            }
        }
        consume(TokenType.ASSIGN, "预期 '='");
        parseExpression();
        consume(TokenType.SEMI, "预期 ';'");
    }

    // JumpStmt ::= "break" ";" | "continue" ";" | "return" Expression ";"
    private void parseJumpStmt(TokenType keyword) {
        if (keyword == TokenType.RETURN) {
            parseExpression();
        }
        consume(TokenType.SEMI, "预期 ';'");
    }

    // DeclarationStmt ::= ( "local" | "global" ) Identifier [ "[]" ] ";"
    private void parseDeclarationStmt() {
        consume(TokenType.IDENTIFIER, "预期标识符");
        if (match(TokenType.LBRACKET)) {
            consume(TokenType.RBRACKET, "预期 ']'");
        }
        consume(TokenType.SEMI, "预期 ';'");
    }

    // Expression ::= LogicalExp
    private void parseExpression() {
        parseLogicalExp();
    }

    // LogicalExp ::= RelationalExp { ("==" | "!=") RelationalExp }
    private void parseLogicalExp() {
        parseRelationalExp();
        while (match(TokenType.EQ, TokenType.NEQ)) {
            parseRelationalExp();
        }
    }

    // RelationalExp ::= AdditiveExp { ("<" | "<=" | ">" | ">=") AdditiveExp }
    private void parseRelationalExp() {
        parseAdditiveExp();
        while (match(TokenType.LT, TokenType.LTE, TokenType.GT, TokenType.GTE)) {
            parseAdditiveExp();
        }
    }

    // AdditiveExp ::= MultiplicativeExp { ("+" | "-") MultiplicativeExp }
    private void parseAdditiveExp() {
        parseMultiplicativeExp();
        while (match(TokenType.PLUS, TokenType.MINUS)) {
            parseMultiplicativeExp();
        }
    }

    // MultiplicativeExp ::= Primary { ("*" | "/" | "%") Primary }
    private void parseMultiplicativeExp() {
        parsePrimary();
        while (match(TokenType.STAR, TokenType.SLASH, TokenType.MOD)) {
            parsePrimary();
        }
    }

    // Primary ::= Integer | CharConstant | StringConstant | Identifier "(" [ ArgumentList ] ")"
    //           | LValue | "read" | "get" | "(" Expression ")"
    private void parsePrimary() {
        if (match(TokenType.INT_CONST, TokenType.CHAR_CONST, TokenType.STRING_CONST,
                TokenType.READ, TokenType.GET, TokenType.WRITE, TokenType.PUT)) {
        }
        else if (match(TokenType.LPAREN)) {
            parseExpression();
            consume(TokenType.RPAREN, "预期 ')'");
        } else if (match(TokenType.IDENTIFIER)) {
            if (match(TokenType.LPAREN)) {
                if (!check(TokenType.RPAREN)) {
                    parseArgumentList();
                }
                consume(TokenType.RPAREN, "预期 ')'");
            } else if (match(TokenType.LBRACKET)) {
                parseExpression();
                consume(TokenType.RBRACKET, "预期 ']'");
            }
        } else {
            throw error(peek(), "无效的表达式内容");
        }
    }

    // ArgumentList ::= Expression { "," Expression }
    private void parseArgumentList() {
        parseExpression();
        while (match(TokenType.COMMA)) {
            parseExpression();
        }
    }
}
