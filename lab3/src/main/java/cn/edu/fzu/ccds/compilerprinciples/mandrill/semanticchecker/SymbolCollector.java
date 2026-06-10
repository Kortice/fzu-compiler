package cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker;

import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillBaseVisitor;
import cn.edu.fzu.ccds.compilerprinciples.mandrill.antlr.MandrillParser;
import java.util.ArrayList;
import java.util.List;

public class SymbolCollector extends MandrillBaseVisitor<Void> {
    private final SymbolTable table;

    public SymbolCollector(SymbolTable table) {
        this.table = table;
    }

    public static void collect(MandrillParser.ProgramContext tree, SymbolTable table) {
        new SymbolCollector(table).visit(tree);
    }

    @Override
    public Void visitFunctionDef(MandrillParser.FunctionDefContext ctx) {
        String name = ctx.Identifier().getText();
        MandrillType retType = ctx.arraySuffix() != null ? MandrillType.ARRAY : MandrillType.INT;

        List<MandrillType> params = new ArrayList<>();
        if (ctx.parameterList() != null) {
            for (MandrillParser.ParameterContext pCtx : ctx.parameterList().parameter()) {
                MandrillType pType = pCtx.arraySuffix() != null ? MandrillType.ARRAY : MandrillType.INT;
                params.add(pType);
            }
        }
        table.defineFunction(name, new SymbolTable.FunctionSymbol(name, retType, params));
        return null;
    }
}