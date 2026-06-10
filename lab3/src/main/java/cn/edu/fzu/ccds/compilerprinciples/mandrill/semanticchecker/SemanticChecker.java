package cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker;

import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillBaseVisitor;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillParser;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.ArrayList;
import java.util.List;

public class SemanticChecker extends MandrillBaseVisitor<MandrillType> {

    private final SymbolTable table;

    // 状态追踪：当前函数期望的返回类型和循环嵌套层数
    private MandrillType expectedRetType = null;
    private int loopDepth = 0;

    public SemanticChecker(SymbolTable table) {
        this.table = table;
    }

    // 提取行列号并抛出异常
    private void semError(ParserRuleContext ctx, String msg) {
        int line = ctx.getStart().getLine();
        int col = ctx.getStart().getCharPositionInLine();
        throw new SemanticException(line, col, msg);
    }

    // 函数定义
    @Override
    public MandrillType visitFunctionDef(MandrillParser.FunctionDefContext ctx) {
        MandrillType oldRetType = this.expectedRetType;
        this.expectedRetType = ctx.arraySuffix() != null ? MandrillType.ARRAY : MandrillType.INT;

        table.enterScope();
        if (ctx.parameterList() != null) {
            for (MandrillParser.ParameterContext pCtx : ctx.parameterList().parameter()) {
                String paramName = pCtx.Identifier().getText();
                MandrillType paramType = pCtx.arraySuffix() != null ? MandrillType.ARRAY : MandrillType.INT;
                table.defineLocal(paramName, paramType);
            }
        }

        visit(ctx.stmtBlock());
        table.exitScope();

        this.expectedRetType = oldRetType;
        return MandrillType.VOID;
    }

    // 语句块 {}
    @Override
    public MandrillType visitStmtBlock(MandrillParser.StmtBlockContext ctx) {
        table.enterScope();
        super.visitStmtBlock(ctx);
        table.exitScope();
        return MandrillType.VOID;
    }

    // 变量声明语句 (local / global)
    @Override
    public MandrillType visitDeclarationStmt(MandrillParser.DeclarationStmtContext ctx) {
        String name = ctx.Identifier().getText();
        MandrillType type = ctx.arraySuffix() != null ? MandrillType.ARRAY : MandrillType.INT;
        String op = ctx.getChild(0).getText();

        if ("local".equals(op)) {
            if (table.isDeclaredLocally(name)) {
                semError(ctx, "变量重复声明: " + name);
            }
            table.defineLocal(name, type);
        } else {
            table.defineGlobal(name, type);
        }
        return MandrillType.VOID;
    }

    // 赋值语句
    @Override
    public MandrillType visitAssignStatement(MandrillParser.AssignStatementContext ctx) {
        MandrillType rType = visit(ctx.rvalue());

        // 情况1: a[] = expr; 数组声明初始化
        if (ctx.arraySuffix() != null) {
            String name = ctx.Identifier().getText();
            MandrillType existing = table.lookupVar(name);

            if (existing == null) {
                table.defineGlobal(name, MandrillType.ARRAY);
            } else if (existing != MandrillType.ARRAY) {
                semError(ctx, name + " 已被定义为 INT，无法声明为数组");
            }

            if (rType == MandrillType.ANY_READ) {
                return MandrillType.VOID;
            }
            if (rType != MandrillType.INT && rType != MandrillType.ARRAY) {
                semError(ctx, "数组大小必须是整数或者字符串字面量");
            }
        }
        // 情况2: lvalue = rvalue; 普通赋值或输出通道
        else {
            MandrillParser.LvalueContext lvalue = ctx.lvalue();

            if (lvalue instanceof MandrillParser.PrintIntegerContext) { // write = expr
                if (rType == MandrillType.ANY_READ) return MandrillType.VOID;
                if (rType != MandrillType.INT && rType != MandrillType.ARRAY) {
                    semError(ctx, "write 只支持整数或数组");
                }
            }
            else if (lvalue instanceof MandrillParser.PrintCharContext) { // put = expr
                if (rType == MandrillType.ANY_READ) return MandrillType.VOID;
                if (rType != MandrillType.INT) {
                    semError(ctx, "put 只支持整数(ASCII码)");
                }
            }
            else if (lvalue instanceof MandrillParser.TargetVariableContext) {
                MandrillParser.TargetVariableContext target = (MandrillParser.TargetVariableContext) lvalue;
                String name = target.Identifier().getText();
                MandrillType existing = table.lookupVar(name);

                if (target.expression() != null) { // a[expr] = rvalue 数组元素赋值
                    MandrillType idxType = visit(target.expression());
                    if (idxType == MandrillType.ANY_READ) idxType = MandrillType.INT;
                    if (idxType != MandrillType.INT) {
                        semError(target.expression(), "数组下标必须是整数");
                    }

                    if (existing == null) {
                        table.defineGlobal(name, MandrillType.ARRAY);
                    } else if (existing != MandrillType.ARRAY) {
                        semError(target, name + " 不是数组，无法使用下标");
                    }

                    if (rType == MandrillType.ANY_READ) rType = MandrillType.INT;
                    // 对应错误用例12：数组成员格子里只能塞入INT，不能直接塞另一个数组
                    if (rType != MandrillType.INT) {
                        semError(ctx, "类型不匹配：不能把数组赋给数组成员");
                    }
                }
                else { // a = rvalue 普通标识符赋值
                    if (existing == null) {
                        if (rType == MandrillType.ANY_READ) {
                            rType = MandrillType.INT;
                        }
                        table.defineGlobal(name, rType);
                    } else {
                        if (rType != MandrillType.ANY_READ && existing != rType) {
                            semError(ctx, "类型不匹配: 无法将 " + rType + " 赋值给 " + existing);
                        }
                    }
                }
            }
        }
        return MandrillType.VOID;
    }

    @Override
    public MandrillType visitRvalue(MandrillParser.RvalueContext ctx) {
        return visit(ctx.expression());
    }

    @Override
    public MandrillType visitIntLiteral(MandrillParser.IntLiteralContext ctx) {
        return MandrillType.INT;
    }

    @Override
    public MandrillType visitCharLiteral(MandrillParser.CharLiteralContext ctx) {
        return MandrillType.INT;
    }

    @Override
    public MandrillType visitStringLiteral(MandrillParser.StringLiteralContext ctx) {
        return MandrillType.ARRAY;
    }

    // 右值变量引用
    @Override
    public MandrillType visitSourceVariable(MandrillParser.SourceVariableContext ctx) {
        String name = ctx.Identifier().getText();
        MandrillType existing = table.lookupVar(name);

        if (existing == null) {
            if (ctx.expression() != null) {
                table.defineGlobal(name, MandrillType.ARRAY);
                existing = MandrillType.ARRAY;
            } else {
                table.defineGlobal(name, MandrillType.INT);
                existing = MandrillType.INT;
            }
        }

        if (ctx.expression() != null) { // 读取数组成员: b[expr]
            if (existing != MandrillType.ARRAY) {
                semError(ctx, name + " 不是数组类型");
            }
            MandrillType idxType = visit(ctx.expression());
            if (idxType == MandrillType.ANY_READ) idxType = MandrillType.INT;
            if (idxType != MandrillType.INT) {
                semError(ctx.expression(), "数组下标必须是整数");
            }
            return MandrillType.INT;
        }
        return existing;
    }

    // 函数调用
    @Override
    public MandrillType visitFunctionCall(MandrillParser.FunctionCallContext ctx) {
        String name = ctx.Identifier().getText();
        SymbolTable.FunctionSymbol spec = table.lookupFunction(name);
        if (spec == null) {
            semError(ctx, "调用的函数未定义: " + name);
        }

        List<MandrillType> args = new ArrayList<>();
        if (ctx.argumentList() != null) {
            for (MandrillParser.ExpressionContext eCtx : ctx.argumentList().expression()) {
                MandrillType t = visit(eCtx);
                args.add(t == MandrillType.ANY_READ ? MandrillType.INT : t);
            }
        }

        if (args.size() != spec.paramTypes.size()) {
            semError(ctx, "函数参数个数不匹配: " + name);
        }
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i) != spec.paramTypes.get(i)) {
                semError(ctx, "函数第 " + (i + 1) + " 个参数类型不匹配");
            }
        }
        return spec.returnType;
    }

    @Override
    public MandrillType visitInputInt(MandrillParser.InputIntContext ctx) {
        return MandrillType.ANY_READ;
    }

    @Override
    public MandrillType visitInputChat(MandrillParser.InputChatContext ctx) {
        return MandrillType.INT;
    }

    @Override
    public MandrillType visitSubgroupExpression(MandrillParser.SubgroupExpressionContext ctx) {
        return visit(ctx.expression());
    }

    // 二元运算类型检查辅助方法
    private MandrillType checkBinary(MandrillParser.ExpressionContext left, MandrillParser.ExpressionContext right, String op) {
        MandrillType t1 = visit(left);
        MandrillType t2 = visit(right);
        if (t1 == MandrillType.ANY_READ) t1 = MandrillType.INT;
        if (t2 == MandrillType.ANY_READ) t2 = MandrillType.INT;

        if (t1 != MandrillType.INT || t2 != MandrillType.INT) {
            int line = left.getStart().getLine();
            int col = left.getStart().getCharPositionInLine();
            throw new SemanticException(line, col, op + " 运算操作数必须都是整数");
        }
        return MandrillType.INT;
    }

    @Override
    public MandrillType visitMulDivModExpression(MandrillParser.MulDivModExpressionContext ctx) {
        return checkBinary(ctx.expression(0), ctx.expression(1), "乘除模");
    }

    @Override
    public MandrillType visitAddSubExpression(MandrillParser.AddSubExpressionContext ctx) {
        return checkBinary(ctx.expression(0), ctx.expression(1), "加减");
    }

    @Override
    public MandrillType visitComparingExpression(MandrillParser.ComparingExpressionContext ctx) {
        return checkBinary(ctx.expression(0), ctx.expression(1), "关系比较");
    }

    @Override
    public MandrillType visitEqualityExpression(MandrillParser.EqualityExpressionContext ctx) {
        MandrillType t1 = visit(ctx.expression(0));
        MandrillType t2 = visit(ctx.expression(1));
        if (t1 == MandrillType.ANY_READ) t1 = MandrillType.INT;
        if (t2 == MandrillType.ANY_READ) t2 = MandrillType.INT;
        if (t1 != t2) {
            semError(ctx, "== 或 != 两边类型不一致");
        }
        return MandrillType.INT;
    }

    // while 循环
    @Override
    public MandrillType visitLoopStatement(MandrillParser.LoopStatementContext ctx) {
        MandrillType cond = visit(ctx.expr);
        if (cond == MandrillType.ANY_READ) cond = MandrillType.INT;

        if (cond != MandrillType.INT) {
            semError(ctx, "while 条件表达式必须是整数");
        }

        this.loopDepth++;
        visit(ctx.stmtBlock());
        this.loopDepth--;

        return MandrillType.VOID;
    }

    // if 分支
    @Override
    public MandrillType visitConditionStatement(MandrillParser.ConditionStatementContext ctx) {
        MandrillType cond = visit(ctx.expr);
        if (cond == MandrillType.ANY_READ) cond = MandrillType.INT;
        if (cond != MandrillType.INT) {
            semError(ctx, "if 条件表达式必须是整数");
        }
        visit(ctx.thenStatement);
        if (ctx.elseStatement != null) {
            visit(ctx.elseStatement);
        }
        return MandrillType.VOID;
    }

    // 跳转语句 (break, continue, return)
    @Override
    public MandrillType visitJumpStmt(MandrillParser.JumpStmtContext ctx) {
        String text = ctx.getText();

        if (text.startsWith("break") || text.startsWith("continue")) {
            if (this.loopDepth == 0) {
                semError(ctx, "break 或 continue 必须在循环体内部使用");
            }
        }
        else if (text.startsWith("return")) {
            if (this.expectedRetType == null) {
                semError(ctx, "return 语句不能在函数外部使用");
            }

            if (ctx.expression() != null) {
                MandrillType retType = visit(ctx.expression());
                if (retType == MandrillType.ANY_READ) {
                    retType = this.expectedRetType;
                }

                if (retType != this.expectedRetType) {
                    semError(ctx, "返回值类型与函数定义的返回类型不匹配");
                }
            }
        }
        return MandrillType.VOID;
    }
}