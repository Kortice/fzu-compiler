package cn.edu.fzu.ccds.compilerprinciples.mandrill.compiler;

import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillBaseVisitor;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillParser;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker.SymbolTable;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker.MandrillType;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

public class CompilerImpl implements Compiler {

    @Override
    public String compile(InputStream inputStream) throws IOException {
        Compiler.CompileContext ctx = Compiler.frontend(inputStream);
        MandrillParser.ProgramContext root = ctx.tree();

        // 传入 SymbolTable 以便精准识别函数的返回类型
        Pass1VarDetector detector = new Pass1VarDetector(ctx.table());
        detector.visit(root);
        detector.setupStrSlots();

        AsmBuilder builder = new AsmBuilder(ctx.table(), detector.globalOffsets, detector.localOffsets, detector.funcFrameSizes,
                detector.savedStrings, detector.stringToId, detector.ptrVars);
        return builder.emitAsm(root);
    }

    private static class Pass1VarDetector extends MandrillBaseVisitor<Void> {
        private final SymbolTable table;
        final Map<String, Integer> globalOffsets = new HashMap<>();
        final Map<String, Map<String, Integer>> localOffsets = new HashMap<>();
        final Map<String, Integer> funcFrameSizes = new HashMap<>();
        final List<String> savedStrings = new ArrayList<>();
        final Map<String, Integer> stringToId = new HashMap<>();
        final Set<String> ptrVars = new HashSet<>();
        String activeFunc = null;

        public Pass1VarDetector(SymbolTable table) {
            this.table = table;
        }

        private Integer findLocalSlot(String name) {
            if (activeFunc != null) {
                Map<String, Integer> scope = localOffsets.get(activeFunc);
                if (scope != null && scope.containsKey(name)) {
                    Integer slot = scope.get(name);
                    return (slot == -1) ? null : slot;
                }
            }
            return null;
        }

        @Override
        public Void visitFunctionDef(MandrillParser.FunctionDefContext ctx) {
            String fName = ctx.Identifier().getText();
            activeFunc = fName;
            localOffsets.put(fName, new HashMap<>());

            int localCounter = 0;
            if (ctx.parameterList() != null) {
                for (MandrillParser.ParameterContext p : ctx.parameterList().parameter()) {
                    String pName = p.Identifier().getText();
                    int slot = localCounter++;
                    localOffsets.get(fName).put(pName, slot);

                    // 修复点 1：如果形参是数组类型，将其标记为指针变量
                    if (p.arraySuffix() != null) {
                        ptrVars.add(fName + ":" + slot);
                    }
                }
            }

            super.visitFunctionDef(ctx);

            int actualLocalSize = 0;
            for (Integer slot : localOffsets.get(fName).values()) {
                if (slot != -1) actualLocalSize++;
            }
            funcFrameSizes.put(fName, actualLocalSize);
            activeFunc = null;
            return null;
        }

        @Override
        public Void visitDeclarationStmt(MandrillParser.DeclarationStmtContext ctx) {
            String name = ctx.Identifier().getText();
            boolean isArray = ctx.arraySuffix() != null;
            if ("global".equals(ctx.scope.getText())) {
                if (!globalOffsets.containsKey(name)) globalOffsets.put(name, globalOffsets.size());
                if (activeFunc != null) {
                    localOffsets.get(activeFunc).put(name, -1);
                }
                if (isArray) {
                    ptrVars.add("g:" + name);
                }
            } else {
                if (activeFunc != null) {
                    Map<String, Integer> scope = localOffsets.get(activeFunc);
                    if (!scope.containsKey(name)) {
                        int maxSlot = 0;
                        for (int s : scope.values()) if (s > maxSlot) maxSlot = s;
                        if (!scope.isEmpty()) maxSlot++;
                        scope.put(name, maxSlot);
                    }
                    if (isArray) {
                        ptrVars.add(activeFunc + ":" + scope.get(name));
                    }
                }
            }
            return null;
        }

        @Override
        public Void visitAssignStatement(MandrillParser.AssignStatementContext ctx) {
            String vName = null;
            boolean isArrayInit = (ctx.arraySuffix() != null);
            if (isArrayInit) {
                vName = ctx.Identifier().getText();
            } else if (ctx.lvalue() instanceof MandrillParser.TargetVariableContext tv) {
                if (tv.LeftBracket() == null) {
                    vName = tv.Identifier().getText();
                }
            }

            if (vName != null) {
                resolveVar(vName);
                Integer slot = findLocalSlot(vName);
                String key = (slot != null) ? activeFunc + ":" + slot : "g:" + vName;

                if (isArrayInit) {
                    ptrVars.add(key);
                }

                MandrillParser.ExpressionContext rExpr = ctx.rvalue().expression();
                while (rExpr instanceof MandrillParser.SubgroupExpressionContext) {
                    rExpr = ((MandrillParser.SubgroupExpressionContext) rExpr).expression();
                }

                if (rExpr instanceof MandrillParser.StringLiteralContext) {
                    ptrVars.add(key);
                } else if (rExpr instanceof MandrillParser.SourceVariableContext sv) {
                    if (sv.LeftBracket() == null) {
                        String srcName = sv.Identifier().getText();
                        Integer srcSlot = findLocalSlot(srcName);
                        String srcKey = (srcSlot != null) ? activeFunc + ":" + srcSlot : "g:" + srcName;
                        if (ptrVars.contains(srcKey)) {
                            ptrVars.add(key);
                        }
                    }
                } else if (rExpr instanceof MandrillParser.FunctionCallContext fc) {
                    // 修复点 2：如果右值是返回数组指针的函数调用，传导指针标记
                    String funcName = fc.Identifier().getText();
                    SymbolTable.FunctionSymbol fs = table.lookupFunction(funcName);
                    if (fs != null && fs.returnType == MandrillType.ARRAY) {
                        ptrVars.add(key);
                    }
                }
            }
            return super.visitAssignStatement(ctx);
        }

        @Override
        public Void visitStringLiteral(MandrillParser.StringLiteralContext ctx) {
            String raw = ctx.StringConstant().getText();
            String val = raw.substring(1, raw.length() - 1);
            if (!stringToId.containsKey(val)) {
                stringToId.put(val, savedStrings.size());
                savedStrings.add(val);
            }
            return null;
        }

        @Override
        public Void visitTargetVariable(MandrillParser.TargetVariableContext ctx) {
            resolveVar(ctx.Identifier().getText());
            return super.visitTargetVariable(ctx);
        }

        @Override
        public Void visitSourceVariable(MandrillParser.SourceVariableContext ctx) {
            resolveVar(ctx.Identifier().getText());
            return super.visitSourceVariable(ctx);
        }

        private void resolveVar(String name) {
            if (findLocalSlot(name) != null) return;
            if (activeFunc != null) {
                Map<String, Integer> scope = localOffsets.get(activeFunc);
                if (scope != null && scope.containsKey(name) && scope.get(name) == -1) {
                    return;
                }
            }
            if (!globalOffsets.containsKey(name)) {
                globalOffsets.put(name, globalOffsets.size());
            }
        }

        public void setupStrSlots() {
            for (int i = 0; i < savedStrings.size(); i++) {
                globalOffsets.put("@st_lit_" + i, globalOffsets.size());
            }
        }
    }

    private static class AsmBuilder extends MandrillBaseVisitor<Void> {
        private final SymbolTable table;
        private final Map<String, Integer> globalOffsets;
        private final Map<String, Map<String, Integer>> localOffsets;
        private final Map<String, Integer> funcFrameSizes;
        private final List<String> savedStrings;
        private final Map<String, Integer> stringToId;
        private final Set<String> ptrVars;
        private final List<String> codes = new ArrayList<>();
        private final Map<String, Integer> labelPos = new HashMap<>();
        private int lblCount = 0;
        private String activeFunc = null;
        private final Deque<String> loopStarts = new ArrayDeque<>();
        private final Deque<String> loopEnds = new ArrayDeque<>();

        public AsmBuilder(SymbolTable table, Map<String, Integer> globalOffsets, Map<String, Map<String, Integer>> localOffsets, Map<String, Integer> funcFrameSizes,
                          List<String> savedStrings, Map<String, Integer> stringToId, Set<String> ptrVars) {
            this.table = table;
            this.globalOffsets = globalOffsets;
            this.localOffsets = localOffsets;
            this.funcFrameSizes = funcFrameSizes;
            this.savedStrings = savedStrings;
            this.stringToId = stringToId;
            this.ptrVars = ptrVars;
        }

        public String emitAsm(MandrillParser.ProgramContext tree) {
            visit(tree);

            StringBuilder result = new StringBuilder();
            for (String raw : codes) {
                String[] tokens = raw.trim().split("\\s+");
                if (tokens.length == 2 && labelPos.containsKey(tokens[1])) {
                    result.append(tokens[0]).append(" ").append(labelPos.get(tokens[1])).append("\n");
                } else {
                    result.append(raw).append("\n");
                }
            }
            return result.toString();
        }

        private String getLabel(String tag) {
            return "lbl_" + tag + "_" + (lblCount++);
        }

        private void markLabel(String labelName) {
            labelPos.put(labelName, codes.size() * 8);
        }

        private Integer findLocalSlot(String name) {
            if (activeFunc != null) {
                Map<String, Integer> scope = localOffsets.get(activeFunc);
                if (scope != null && scope.containsKey(name)) {
                    Integer slot = scope.get(name);
                    return (slot == -1) ? null : slot;
                }
            }
            return null;
        }

        private boolean isPointer(MandrillParser.ExpressionContext expr) {
            while (expr instanceof MandrillParser.SubgroupExpressionContext) {
                expr = ((MandrillParser.SubgroupExpressionContext) expr).expression();
            }
            if (expr instanceof MandrillParser.StringLiteralContext) return true;
            if (expr instanceof MandrillParser.SourceVariableContext sv) {
                if (sv.LeftBracket() != null) return false;
                String name = sv.Identifier().getText();
                Integer slot = findLocalSlot(name);
                String key = (slot != null) ? activeFunc + ":" + slot : "g:" + name;
                return ptrVars.contains(key);
            }
            // 修复点 3：让 isPointer 能够正确识别返回值为数组指针的函数调用
            if (expr instanceof MandrillParser.FunctionCallContext fc) {
                String funcName = fc.Identifier().getText();
                SymbolTable.FunctionSymbol fs = table.lookupFunction(funcName);
                return fs != null && fs.returnType == MandrillType.ARRAY;
            }
            return false;
        }

        @Override
        public Void visitProgram(MandrillParser.ProgramContext ctx) {
            String bootLabel = getLabel("boot");
            codes.add("jump " + bootLabel);

            for (MandrillParser.FunctionDefContext f : ctx.functionDef()) {
                visitFunctionDef(f);
            }

            markLabel(bootLabel);

            for (int i = 0; i < savedStrings.size(); i++) {
                String rawStr = savedStrings.get(i);
                int globalSlot = globalOffsets.get("@st_lit_" + i);

                List<Integer> unicodePoints = convertEscapes(rawStr);
                int sizeInBytes = (unicodePoints.size() + 1) * 4;

                codes.add("dstore " + sizeInBytes);
                codes.add("malloc 0");
                codes.add("dwrite " + globalSlot);

                for (int j = 0; j < unicodePoints.size(); j++) {
                    codes.add("dstore " + unicodePoints.get(j));
                    codes.add("dload " + globalSlot);
                    codes.add("dstore " + (j * 4));
                    codes.add("eval 65537");
                    codes.add("dawrite 0");
                }
                codes.add("dstore 0");
                codes.add("dload " + globalSlot);
                codes.add("dstore " + (unicodePoints.size() * 4));
                codes.add("eval 65537");
                codes.add("dawrite 0");
            }

            for (MandrillParser.StatementContext s : ctx.statement()) {
                visitStatement(s);
            }

            codes.add("jump 4294967295");
            return null;
        }

        private List<Integer> convertEscapes(String src) {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < src.length(); i++) {
                char c = src.charAt(i);
                if (c == '\\' && i + 1 < src.length()) {
                    char next = src.charAt(i + 1);
                    int code = switch (next) {
                        case 'n' -> 10; case 't' -> 9; case 'r' -> 13; case 'b' -> 8;
                        case 'f' -> 12; case '\\' -> '\\'; case '\'' -> '\''; case '"' -> '"';
                        default -> next;
                    };
                    out.add(code);
                    i++;
                } else {
                    out.add((int) c);
                }
            }
            return out;
        }

        @Override
        public Void visitFunctionDef(MandrillParser.FunctionDefContext ctx) {
            String name = ctx.Identifier().getText();
            activeFunc = name;
            markLabel(name);

            if (ctx.parameterList() != null) {
                for (MandrillParser.ParameterContext p : ctx.parameterList().parameter()) {
                    int slot = localOffsets.get(name).get(p.Identifier().getText());
                    codes.add("dlwrite " + slot);
                }
            }

            visit(ctx.stmtBlock());

            codes.add("dstore 0");
            codes.add("ret 0");

            activeFunc = null;
            return null;
        }

        @Override
        public Void visitAssignStatement(MandrillParser.AssignStatementContext ctx) {
            if (ctx.arraySuffix() != null) {
                String vName = ctx.Identifier().getText();
                visit(ctx.rvalue());
                if (!isPointer(ctx.rvalue().expression())) {
                    codes.add("dstore 4");
                    codes.add("eval 65539");
                    codes.add("malloc 0");
                }
                Integer slot = findLocalSlot(vName);
                if (slot != null) {
                    codes.add("dlwrite " + slot);
                } else {
                    codes.add("dwrite " + globalOffsets.get(vName));
                }
                return null;
            }

            if (ctx.lvalue() == null) return null;
            MandrillParser.LvalueContext lv = ctx.lvalue();

            if (lv instanceof MandrillParser.PrintIntegerContext) {
                visit(ctx.rvalue());
                if (isPointer(ctx.rvalue().expression())) {
                    codes.add("puts 0");
                } else {
                    codes.add("puti 0");
                }
            } else if (lv instanceof MandrillParser.PrintCharContext) {
                visit(ctx.rvalue());
                codes.add("putc 0");
            } else if (lv instanceof MandrillParser.TargetVariableContext tv) {
                String vName = tv.Identifier().getText();
                Integer slot = findLocalSlot(vName);
                if (tv.LeftBracket() != null) {
                    visit(ctx.rvalue());
                    if (slot != null) {
                        codes.add("dlload " + slot);
                    } else {
                        codes.add("dload " + globalOffsets.get(vName));
                    }
                    visit(tv.expression());
                    codes.add("dstore 4");
                    codes.add("eval 65539");
                    codes.add("eval 65537");
                    codes.add("dawrite 0");
                } else {
                    visit(ctx.rvalue());
                    if (slot != null) {
                        codes.add("dlwrite " + slot);
                    } else {
                        codes.add("dwrite " + globalOffsets.get(vName));
                    }
                }
            }
            return null;
        }

        @Override
        public Void visitStringLiteral(MandrillParser.StringLiteralContext ctx) {
            String raw = ctx.StringConstant().getText();
            String inner = raw.substring(1, raw.length() - 1);
            int idx = stringToId.get(inner);
            int globalSlot = globalOffsets.get("@st_lit_" + idx);
            codes.add("dload " + globalSlot);
            return null;
        }

        @Override
        public Void visitIntLiteral(MandrillParser.IntLiteralContext ctx) {
            codes.add("dstore " + ctx.IntegerConstant().getText());
            return null;
        }

        @Override
        public Void visitCharLiteral(MandrillParser.CharLiteralContext ctx) {
            String s = ctx.CharacterConstant().getText();
            String content = s.substring(1, s.length() - 1);
            long ascii = content.codePointAt(0);
            if (content.startsWith("\\")) {
                char next = content.charAt(1);
                ascii = switch (next) {
                    case 'n' -> 10; case 't' -> 9; case 'r' -> 13; case 'b' -> 8;
                    case 'f' -> 12; case '\\' -> '\\'; case '\'' -> '\''; case '"' -> '"';
                    default -> next;
                };
            }
            codes.add("dstore " + ascii);
            return null;
        }

        @Override
        public Void visitSourceVariable(MandrillParser.SourceVariableContext ctx) {
            String vName = ctx.Identifier().getText();
            Integer slot = findLocalSlot(vName);
            if (ctx.LeftBracket() != null) {
                if (slot != null) {
                    codes.add("dlload " + slot);
                } else {
                    codes.add("dload " + globalOffsets.get(vName));
                }
                visit(ctx.expression());
                codes.add("dstore 4");
                codes.add("eval 65539");
                codes.add("eval 65537");
                codes.add("daload 0");
            } else {
                if (slot != null) {
                    codes.add("dlload " + slot);
                } else {
                    codes.add("dload " + globalOffsets.get(vName));
                }
            }
            return null;
        }

        @Override
        public Void visitFunctionCall(MandrillParser.FunctionCallContext ctx) {
            String name = ctx.Identifier().getText();
            if (ctx.argumentList() != null) {
                List<MandrillParser.ExpressionContext> args = ctx.argumentList().expression();
                for (int i = args.size() - 1; i >= 0; i--) {
                    visit(args.get(i));
                }
            }
            int byteSpace = funcFrameSizes.getOrDefault(name, 0) * 4;
            codes.add("dstore " + byteSpace);
            codes.add("jal " + name);
            return null;
        }

        @Override
        public Void visitInputInt(MandrillParser.InputIntContext ctx) {
            codes.add("geti 0");
            return null;
        }

        @Override
        public Void visitInputChat(MandrillParser.InputChatContext ctx) {
            codes.add("getc 0");
            return null;
        }

        @Override
        public Void visitSubgroupExpression(MandrillParser.SubgroupExpressionContext ctx) {
            visit(ctx.expression());
            return null;
        }

        private void handleEval(MandrillParser.ExpressionContext left, MandrillParser.ExpressionContext right, int id) {
            visit(left);
            visit(right);
            codes.add("eval " + id);
        }

        @Override
        public Void visitMulDivModExpression(MandrillParser.MulDivModExpressionContext ctx) {
            String token = ctx.op.getText();
            int opId = "*".equals(token) ? 65539 : ("/".equals(token) ? 65540 : 65541);
            handleEval(ctx.expression(0), ctx.expression(1), opId);
            return null;
        }

        @Override
        public Void visitAddSubExpression(MandrillParser.AddSubExpressionContext ctx) {
            int opId = "+".equals(ctx.op.getText()) ? 65537 : 65538;
            handleEval(ctx.expression(0), ctx.expression(1), opId);
            return null;
        }

        @Override
        public Void visitComparingExpression(MandrillParser.ComparingExpressionContext ctx) {
            int opId = switch (ctx.op.getText()) {
                case ">" -> 65542; case "<" -> 65543; case ">=" -> 65544; case "<=" -> 65545;
                default -> 0;
            };
            handleEval(ctx.expression(0), ctx.expression(1), opId);
            return null;
        }

        @Override
        public Void visitEqualityExpression(MandrillParser.EqualityExpressionContext ctx) {
            int opId = "==".equals(ctx.op.getText()) ? 65546 : 65547;
            handleEval(ctx.expression(0), ctx.expression(1), opId);
            return null;
        }

        @Override
        public Void visitLoopStatement(MandrillParser.LoopStatementContext ctx) {
            String chk = getLabel("w_chk");
            String body = getLabel("w_body");
            String end = getLabel("w_end");

            loopStarts.push(chk);
            loopEnds.push(end);

            markLabel(chk);
            codes.add("dstore " + end);
            codes.add("dstore " + body);
            visit(ctx.expr);
            codes.add("eval 65548");

            markLabel(body);
            visit(ctx.stmtBlock());
            codes.add("jump " + chk);

            markLabel(end);
            loopStarts.pop();
            loopEnds.pop();
            return null;
        }

        @Override
        public Void visitConditionStatement(MandrillParser.ConditionStatementContext ctx) {
            String yes = getLabel("if_yes");
            String exit = getLabel("if_exit");

            if (ctx.elseStatement != null) {
                String no = getLabel("if_no");
                codes.add("dstore " + no);
                codes.add("dstore " + yes);
                visit(ctx.expr);
                codes.add("eval 65548");

                markLabel(yes);
                visit(ctx.thenStatement);
                codes.add("jump " + exit);

                markLabel(no);
                visit(ctx.elseStatement);
            } else {
                codes.add("dstore " + exit);
                codes.add("dstore " + yes);
                visit(ctx.expr);
                codes.add("eval 65548");

                markLabel(yes);
                visit(ctx.thenStatement);
            }

            markLabel(exit);
            return null;
        }

        @Override
        public Void visitJumpStmt(MandrillParser.JumpStmtContext ctx) {
            String cmd = ctx.start.getText();
            if ("return".equals(cmd)) {
                if (ctx.expression() != null) {
                    visit(ctx.expression());
                } else {
                    codes.add("dstore 0");
                }
                codes.add("ret 0");
            } else if ("break".equals(cmd)) {
                if (!loopEnds.isEmpty()) codes.add("jump " + loopEnds.peek());
            } else if ("continue".equals(cmd)) {
                if (!loopStarts.isEmpty()) codes.add("jump " + loopStarts.peek());
            }
            return null;
        }
    }
}