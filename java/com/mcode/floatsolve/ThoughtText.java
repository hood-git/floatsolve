package com.mcode.floatsolve;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain text for the activity rows only. Keep the original reply and history intact. */
final class ThoughtText {
    private static final Pattern PREFIX = Pattern.compile("^(?:>\\s*)*(?:#{1,6}(?:\\s+|$))?(?:[-*+]\\s+)?");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\[\\]]+)\\]\\([^)]*\\)");
    private static final Pattern MARKS = Pattern.compile(
            "\\*{2,}|~~|(?<![a-zA-Z0-9_])_{1,3}(?=\\S)|(?<=\\S)_{1,3}(?![a-zA-Z0-9_])"
            + "|(?<![a-zA-Z0-9])\\*(?=[^\\s0-9])|(?<=[^\\s0-9])\\*(?![a-zA-Z0-9])");
    private static final Pattern CODE = Pattern.compile("`([^`]*)`?");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private ThoughtText() {}

    static String clean(String raw) {
        StringBuilder out = new StringBuilder();
        boolean fenced = false;
        for (String line : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String text = line.trim();
            if (text.startsWith("```") || text.startsWith("~~~")) {
                fenced = !fenced;
                continue;
            }
            if (fenced) {
                out.append(line);
            } else {
                if (text.equals("---") || text.equals("***") || text.equals("___")) continue;
                text = PREFIX.matcher(text).replaceFirst("");
                Matcher code = CODE.matcher(text);
                int pos = 0;
                while (code.find()) {
                    out.append(plain(text.substring(pos, code.start()))).append(code.group(1));
                    pos = code.end();
                }
                out.append(plain(text.substring(pos)));
            }
            out.append('\n');
        }
        return out.toString().trim();
    }

    private static String plain(String text) {
        return MARKS.matcher(LINK.matcher(text).replaceAll("$1")).replaceAll("");
    }

    static String preview(String text) {
        return SPACE.matcher(text).replaceAll(" ");
    }
}
