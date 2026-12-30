package com.mcode.floatsolve;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small Markdown-to-Spannable renderer for AI answers, with no third-party dependencies. */
public final class MarkdownRenderer {
    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`");
    private static final int BODY_SP = 14;

    private MarkdownRenderer() {
    }

    public static CharSequence render(String markdown) {
        if (markdown == null) {
            return "";
        }
        String text = markdown.replace("\r\n", "\n").replace('\r', '\n');
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = text.split("\n", -1);
        StringBuilder codeBlock = new StringBuilder();
        boolean inCode = false;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (inCode) {
                    flushCode(out, codeBlock);
                    codeBlock.setLength(0);
                    inCode = false;
                } else {
                    inCode = true;
                }
                continue;
            }
            if (inCode) {
                codeBlock.append(line).append('\n');
                continue;
            }
            if (trimmed.startsWith("#")) {
                int level = 0;
                while (level < trimmed.length() && trimmed.charAt(level) == '#') {
                    level++;
                }
                String heading = trimmed.substring(level).trim();
                if (!heading.isEmpty()) {
                    appendInline(out, heading, level <= 2 ? 17 : 15, true);
                }
                out.append('\n');
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                appendInline(out, "• " + trimmed.substring(2), BODY_SP, false);
                out.append('\n');
            } else {
                appendInline(out, line, BODY_SP, false);
                out.append('\n');
            }
        }
        if (inCode && codeBlock.length() > 0) {
            flushCode(out, codeBlock);
        }
        while (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
            out.delete(out.length() - 1, out.length());
        }
        return out;
    }

    private static void flushCode(SpannableStringBuilder out, StringBuilder code) {
        String block = code.toString();
        while (block.endsWith("\n") && block.length() > 1) {
            block = block.substring(0, block.length() - 1);
        }
        if (block.isEmpty()) {
            return;
        }
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
            out.append('\n');
        }
        int start = out.length();
        out.append(block);
        int end = out.length();
        out.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new AbsoluteSizeSpan(13, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new BackgroundColorSpan(0xFFF2F4F7), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.append('\n');
    }

    private static void appendInline(SpannableStringBuilder out, String line, int sizeSp, boolean forceBold) {
        Matcher matcher = INLINE.matcher(line);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) {
                appendPlain(out, line.substring(last, matcher.start()), sizeSp, forceBold);
            }
            if (matcher.group(1) != null || matcher.group(2) != null) {
                String boldText = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                int start = out.length();
                out.append(boldText);
                int end = out.length();
                out.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (sizeSp != BODY_SP) {
                    out.setSpan(new AbsoluteSizeSpan(sizeSp, true), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (matcher.group(3) != null) {
                String code = matcher.group(3);
                int start = out.length();
                out.append(code);
                int end = out.length();
                out.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(0xFFF2F4F7), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (sizeSp != BODY_SP) {
                    out.setSpan(new AbsoluteSizeSpan(sizeSp, true), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            last = matcher.end();
        }
        if (last < line.length()) {
            appendPlain(out, line.substring(last), sizeSp, forceBold);
        }
    }

    private static void appendPlain(SpannableStringBuilder out, String chunk, int sizeSp, boolean bold) {
        if (chunk.isEmpty()) {
            return;
        }
        int start = out.length();
        out.append(chunk);
        int end = out.length();
        if (bold) {
            out.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (sizeSp != BODY_SP) {
            out.setSpan(new AbsoluteSizeSpan(sizeSp, true), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}
