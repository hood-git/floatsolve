package com.mcode.floatsolve;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable values shared with the UI and the history writer. */
final class ProgressStep {
    final boolean tool;
    final String text;

    private ProgressStep(boolean tool, String text) {
        this.tool = tool;
        this.text = text;
    }

    // Only a distinct tool call ends the current thought. Whitespace stays inside it.
    static final class Builder {
        private final List<ProgressStep> completed = new ArrayList<>();
        private final StringBuilder thought = new StringBuilder();

        private List<ProgressStep> cached;

        boolean append(boolean tool, String text) {
            cached = null;
            if (tool) {
                if (thought.length() > 0) {
                    completed.add(new ProgressStep(false, thought.toString()));
                    thought.setLength(0);
                }
                completed.add(new ProgressStep(true, text));
                return true;
            }
            boolean first = thought.length() == 0;
            if (!first || !text.trim().isEmpty()) thought.append(text);
            return first;
        }

        List<ProgressStep> snapshot() {
            if (cached != null) return cached;
            List<ProgressStep> rows = new ArrayList<>(completed);
            if (thought.length() > 0) rows.add(new ProgressStep(false, thought.toString()));
            cached = Collections.unmodifiableList(rows);
            return cached;
        }
    }

    static String encode(List<ProgressStep> rows) {
        JSONArray data = new JSONArray();
        for (ProgressStep row : rows) data.put(new JSONArray().put(row.tool).put(row.text));
        return data.toString();
    }

    static List<ProgressStep> decode(String data, String legacyThought) {
        if (data != null) {
            try {
                JSONArray rows = new JSONArray(data);
                Builder builder = new Builder();
                for (int i = 0; i < rows.length(); i++) {
                    JSONArray row = rows.getJSONArray(i);
                    builder.append(row.getBoolean(0), row.getString(1));
                }
                return builder.snapshot();
            } catch (JSONException ignored) {
                // A damaged progress value must not hide the question or answer.
            }
        }
        if (legacyThought == null || legacyThought.trim().isEmpty()) return Collections.emptyList();
        return Collections.singletonList(new ProgressStep(false, legacyThought));
    }
}
