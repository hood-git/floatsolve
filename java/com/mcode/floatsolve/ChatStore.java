package com.mcode.floatsolve;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** One ordered writer for history, independent network requests for separate conversations.
 * Sessions and their observers live on the main thread. No image is written to history. */
final class ChatStore extends SQLiteOpenHelper {
    private static ChatStore instance;
    static ChatStore get(Context context) {
        if (instance == null) instance = new ChatStore(context.getApplicationContext());
        return instance;
    }

    static final class Topic {
        final String id, title, latest;
        final int count;
        Topic(Cursor row) {
            id = row.getString(0);
            title = row.getString(1);
            latest = row.getString(2);
            count = row.getInt(3);
        }
    }

    static final class Exchange {
        final String question;
        String answer, error;
        List<ProgressStep> steps = java.util.Collections.emptyList();
        Exchange(String question, String answer, String error) {
            this.question = question;
            this.answer = answer;
            this.error = error;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final HashMap<String, Session> sessions = new HashMap<>();
    private final Context app;
    private final List<Runnable> changes = new ArrayList<>();

    private ChatStore(Context app) {
        super(app, "chats.db", null, 3);
        this.app = app;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY AUTOINCREMENT, topic TEXT NOT NULL," +
                " question TEXT NOT NULL, answer TEXT NOT NULL DEFAULT '', error TEXT NOT NULL, thought TEXT NOT NULL DEFAULT '', steps TEXT)");
        db.execSQL("CREATE INDEX topic_turns ON turns(topic, id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) db.execSQL("ALTER TABLE turns ADD COLUMN steps TEXT");
        if (oldVersion < 2) db.execSQL("ALTER TABLE turns ADD COLUMN thought TEXT NOT NULL DEFAULT ''");
    }

    void observe(Runnable observer) { changes.add(observer); }
    void unobserve(Runnable observer) { changes.remove(observer); }

    private void changed() {
        for (Runnable listener : new ArrayList<>(changes)) listener.run();
    }

    private void storageError() {
        main.post(() -> Toast.makeText(app, "无法读写对话记录，请检查存储空间", Toast.LENGTH_LONG).show());
    }

    void list(Consumer<List<Topic>> result) {
        disk.execute(() -> {
            List<Topic> topics = new ArrayList<>();
            try (Cursor rows = getReadableDatabase().rawQuery(
                    "SELECT t.topic, substr(a.question,1,100), substr(b.question,1,100), t.n " +
                    "FROM (SELECT topic, min(id) first_id, max(id) last_id, count(*) n FROM turns GROUP BY topic) t " +
                    "JOIN turns a ON a.id=t.first_id JOIN turns b ON b.id=t.last_id ORDER BY t.last_id DESC", null)) {
                while (rows.moveToNext()) topics.add(new Topic(rows));
                main.post(() -> result.accept(topics));
            } catch (RuntimeException e) { storageError(); }
        });
    }

    void delete(String id) {
        if (sessions.containsKey(id)) {
            Toast.makeText(app, "请先关闭该对话并等待回答结束", Toast.LENGTH_SHORT).show();
            return;
        }
        disk.execute(() -> {
            try {
                getWritableDatabase().delete("turns", "topic=?", new String[]{id});
                main.post(this::changed);
            } catch (RuntimeException e) { storageError(); }
        });
    }

    Session open(String id) {
        if (id != null && sessions.containsKey(id)) return sessions.get(id);
        Session session = new Session(id == null ? UUID.randomUUID().toString() : id);
        sessions.put(session.id, session);
        if (id != null) session.load();
        return session;
    }

    final class Session {
        final String id;
        final List<Exchange> turns = new ArrayList<>();
        boolean busy, loading;
        private final List<Runnable> observers = new ArrayList<>();

        Session(String id) { this.id = id; }

        void subscribe(Runnable observer) {
            observers.add(observer);
            observer.run();
        }

        void unsubscribe(Runnable observer) {
            observers.remove(observer);
            releaseIfIdle();
        }

        private void releaseIfIdle() {
            if (!busy && !loading && observers.isEmpty()) sessions.remove(id, this);
        }

        private void refresh() {
            for (Runnable listener : new ArrayList<>(observers)) listener.run();
            releaseIfIdle();
        }

        private void load() {
            loading = true;
            disk.execute(() -> {
                List<Exchange> saved = new ArrayList<>();
                try (Cursor rows = getReadableDatabase().rawQuery(
                        "SELECT question, answer, error, thought, steps FROM turns WHERE topic=? ORDER BY id", new String[]{id})) {
                    while (rows.moveToNext()) {
                        Exchange item = new Exchange(rows.getString(0), rows.getString(1), rows.getString(2));
                        item.steps = ProgressStep.decode(rows.getString(4), rows.getString(3));
                        saved.add(item);
                    }
                } catch (RuntimeException e) { storageError(); }
                main.post(() -> {
                    turns.addAll(saved);
                    loading = false;
                    refresh();
                });
            });
        }

        void send(String question, Bitmap image, Prefs.ModelConfig cfg) {
            if (busy || loading) return;
            busy = true;
            List<ModelClient.Turn> context = new ArrayList<>();
            for (Exchange turn : turns) {
                if (turn.answer.isEmpty()) continue;
                context.add(new ModelClient.Turn("user", turn.question, context.isEmpty() && image != null));
                context.add(new ModelClient.Turn("assistant", turn.answer, false));
            }
            context.add(new ModelClient.Turn("user", question, context.isEmpty() && image != null));
            if (!cfg.systemPrompt.contains(AppConfig.CORE_PROMPT)) {
                cfg.systemPrompt = AppConfig.CORE_PROMPT + "。\n" + cfg.systemPrompt;
            }
            cfg.systemPrompt += "\n数学公式用 LaTeX，行内用 \\(…\\)，独立公式用 \\[…\\]，不要把公式放在代码块中。";
            cfg.systemPrompt += "\n独立的代码示例即使只有一行也用标明语言的 Markdown 围栏代码块。正文和表格中的简短标识符使用行内代码。";
            Exchange current = new Exchange(question, "", "");
            turns.add(current);
            refresh();
            disk.execute(() -> {
                long row;
                try {
                    ContentValues values = new ContentValues();
                    values.put("topic", id);
                    values.put("question", question);
                    values.put("error", "上次回复中断");
                    row = getWritableDatabase().insertOrThrow("turns", null, values);
                    main.post(ChatStore.this::changed);
                } catch (RuntimeException e) {
                    storageError();
                    main.post(() -> {
                        current.error = "问题未保存，请重试";
                        busy = false;
                        refresh();
                    });
                    return;
                }
                network.execute(() -> request(row, current, context, image, cfg));
            });
        }

        private void request(long row, Exchange turn, List<ModelClient.Turn> context,
                             Bitmap image, Prefs.ModelConfig cfg) {
            StringBuilder partial = new StringBuilder();
            ProgressStep.Builder steps = new ProgressStep.Builder();
            long[] last = {0};
            try {
                String answer = ModelClient.solve(cfg, context, image, (kind, piece) -> {
                    boolean newRow;
                    if (kind == ModelClient.Kind.ANSWER) {
                        newRow = partial.length() == 0;
                        partial.append(piece);
                    } else {
                        newRow = steps.append(kind == ModelClient.Kind.TOOL, piece);
                    }
                    long now = SystemClock.uptimeMillis();
                    if (now - last[0] < 48 && !newRow) return;
                    last[0] = now;
                    String snapshot = partial.toString();
                    List<ProgressStep> progress = steps.snapshot();
                    main.post(() -> {
                        turn.steps = progress;
                        turn.answer = snapshot;
                        refresh();
                    });
                });
                finish(row, turn, answer, steps.snapshot(), "");
            } catch (Exception e) {
                String message = e instanceof ModelClient.ModelException ? e.getMessage() : "请求失败，请检查模型配置";
                finish(row, turn, partial.toString(), steps.snapshot(), message);
            }
        }

        private void finish(long row, Exchange turn, String answer, List<ProgressStep> steps, String error) {
            disk.execute(() -> {
                try {
                    ContentValues values = new ContentValues();
                    values.put("answer", answer);
                    values.put("steps", ProgressStep.encode(steps));
                    // Do not persist provider error bodies that may contain account details.
                    values.put("error", error.isEmpty() ? "" : "回复未完成");
                    getWritableDatabase().update("turns", values, "id=?", new String[]{Long.toString(row)});
                } catch (RuntimeException e) { storageError(); }
                main.post(() -> {
                    turn.steps = steps;
                    turn.answer = answer;
                    turn.error = error;
                    busy = false;
                    refresh();
                });
            });
        }
    }
}
