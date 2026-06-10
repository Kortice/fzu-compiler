package cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker;

import java.util.*;

public class SymbolTable {
    // 内部类：存储函数签名
    public static class FunctionSymbol {
        public final String name;
        public final MandrillType returnType;
        public final List<MandrillType> paramTypes;

        public FunctionSymbol(String name, MandrillType returnType, List<MandrillType> paramTypes) {
            this.name = name;
            this.returnType = returnType;
            this.paramTypes = paramTypes;
        }
    }

    private final Map<String, FunctionSymbol> functions = new HashMap<>();
    private final Deque<Map<String, MandrillType>> scopes = new ArrayDeque<>();

    public SymbolTable() {
        scopes.push(new HashMap<>()); // 初始化全局作用域
    }

    public void enterScope() {
        scopes.push(new HashMap<>()); // 进入嵌套局部作用域
    }

    public void exitScope() {
        if (scopes.size() > 1) {
            scopes.pop(); // 退出当前局部作用域
        }
    }

    public void defineLocal(String name, MandrillType type) {
        scopes.peek().put(name, type);
    }

    public void defineGlobal(String name, MandrillType type) {
        // 全局变量永远放入底层的全局作用域中
        Iterator<Map<String, MandrillType>> it = scopes.descendingIterator();
        if (it.hasNext()) {
            it.next().put(name, type);
        }
    }

    public MandrillType lookupVar(String name) {
        for (Map<String, MandrillType> scope : scopes) {
            if (scope.containsKey(name)) {
                return scope.get(name);
            }
        }
        return null;
    }

    public boolean isDeclaredLocally(String name) {
        return scopes.peek().containsKey(name);
    }

    public void defineFunction(String name, FunctionSymbol func) {
        functions.put(name, func);
    }

    public FunctionSymbol lookupFunction(String name) {
        return functions.get(name);
    }
}
