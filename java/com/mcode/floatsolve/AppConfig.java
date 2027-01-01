package com.mcode.floatsolve;

public final class AppConfig {
    static final int MIN_OUTPUT_TOKENS = 128;
    static final int MAX_OUTPUT_TOKENS = 1_000_000;
    static final int DEFAULT_OUTPUT_TOKENS = 2048;
    public static final String VERSION_NAME = BuildVersion.NAME;
    public static final int VERSION_CODE = BuildVersion.CODE;
    public static final String UPDATE_REPO = "hood-git/floatsolve";

    public static final String DEFAULT_OPENAI_BASE = "https://api.openai.com/v1";
    public static final String DEFAULT_ANTHROPIC_BASE = "https://api.anthropic.com";

    static final String CORE_PROMPT = "抓住用户问题的核心，如果是简单问题则进行简要回答，如果问题复杂需要阐述则围绕用户问题的核心进行阐述";
    public static final String DEFAULT_SYSTEM_PROMPT = CORE_PROMPT + "。看不清的内容请直接说明，不要编造。";

    static final String LEGACY_PROMPT =
            "你是一名耐心、严谨的解题老师。请根据用户提供的截图或照片，先准确识别题干（看不清的地方直接说明），再给出答案和清晰的解题步骤。"
                    + "选择题请逐项分析；计算题写出关键公式与推导；公式用清晰的普通文本或 Markdown 表示。"
                    + "不要编造截图里没有的信息；如果图片与问题无关，请直接说明。";

    public static final String USER_AGENT = "FloatSolve-Android/" + VERSION_NAME;

    private AppConfig() {
    }
}
