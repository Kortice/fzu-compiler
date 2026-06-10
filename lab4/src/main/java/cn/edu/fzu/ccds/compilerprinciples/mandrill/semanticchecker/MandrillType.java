package cn.edu.fzu.ccds.compilerprinciples.mandrill.semanticchecker;

public enum MandrillType {
    INT,        // 32位整型
    ARRAY,      // 数组（指针/字符串）
    VOID,       // 无返回值/语句块
    ANY_READ    // 动态读入占位符（可隐式转换为 INT 或 ARRAY）
}
