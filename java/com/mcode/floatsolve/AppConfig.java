package com.mcode.floatsolve;

public final class AppConfig {
    public static final String VERSION_NAME = BuildVersion.NAME;
    public static final int VERSION_CODE = BuildVersion.CODE;
    public static final String UPDATE_REPO = "hood-git/floatsolve";

    public static final String DEFAULT_OPENAI_BASE = "https://api.openai.com/v1";
    public static final String DEFAULT_ANTHROPIC_BASE = "https://api.anthropic.com";

    public static final String DEFAULT_SYSTEM_PROMPT =
            "你是一名耐心、严谨的解题老师。请根据用户提供的截图或照片，先准确识别题干（看不清的地方直接说明），再给出答案和清晰的解题步骤。"
                    + "选择题请逐项分析；计算题写出关键公式与推导；公式用清晰的普通文本或 Markdown 表示。"
                    + "不要编造截图里没有的信息；如果图片与问题无关，请直接说明。";

    public static final String USER_AGENT = "FloatSolve-Android/" + VERSION_NAME;

    private AppConfig() {
    }
}
