package fun.puzhen.paperinbox;

import fun.puzhen.paper.AiSettings;
import android.app.AlertDialog;
import android.content.Context;
import android.database.SQLException;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.*;

/** Keep human notes editable while an explanation is generated and saved independently. */
final class HighlightEditor extends AlertDialog {
    private static final ExecutorService network = Executors.newFixedThreadPool(2);
    private static final Handler main = new Handler(Looper.getMainLooper());
    // Only the main thread accesses this map. Reopening a highlight attaches to its pending call.
    private static final Map<Long, Pending> pending = new HashMap<>();

    private static final class Pending {
        final String question;
        String progress;
        WeakReference<HighlightEditor> editor;

        Pending(HighlightEditor editor, String question) {
            this.question = question;
            this.editor = new WeakReference<>(editor);
        }
    }
    private final Reader reader;
    private final InkStore store;
    private final Bitmap excerpt;
    private final EditText comment;
    private final CheckBox whole;
    private final Button explain, viewChat;
    private final TextView status;
    private Conversation chat;
    private boolean hasReply;
    private InkStore.Mark mark;
    private boolean saving;
    private enum Action { SAVE, EXPLAIN, DELETE }

    HighlightEditor(Reader reader, InkStore store, InkStore.Mark mark, Bitmap excerpt) {
        super(reader);
        this.reader = reader;
        this.store = store;
        this.mark = mark;
        this.excerpt = excerpt;
        int pad = Math.round(20 * reader.getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(reader);
        LinearLayout content = new LinearLayout(reader);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, pad);
        scroll.addView(content);
        if (excerpt == null) {
            TextView quote = line(content, 17, false);
            quote.setText(mark.quote);
            quote.setTextIsSelectable(true);
        } else {
            ImageView preview = new ImageView(reader);
            preview.setImageBitmap(excerpt);
            preview.setAdjustViewBounds(true);
            preview.setMaxHeight(reader.getResources().getDisplayMetrics().heightPixels / 4);
            content.addView(preview, -1, -2);
        }
        TextView note = line(content, 15, true);
        note.setPadding(0, pad / 2, 0, 0);
        note.setText(R.string.ai_user);
        comment = new EditText(reader);
        comment.setTextColor(Color.BLACK);
        comment.setMinLines(2);
        comment.setGravity(Gravity.TOP);
        comment.setHint(R.string.comment);
        comment.setText(mark.comment);
        comment.setSelection(comment.length());
        content.addView(comment, -1, -2);
        whole = new CheckBox(reader);
        whole.setText(reader.isPhoto() ? R.string.ai_whole_image : R.string.ai_whole);
        whole.setTextColor(Color.BLACK);
        whole.setChecked(Delivery.prefs(reader).getBoolean("ai_full_" + mark.document, false));
        whole.setOnCheckedChangeListener((v, value) -> Delivery.prefs(reader).edit()
            .putBoolean("ai_full_" + this.mark.document, value).apply());
        content.addView(whole, -1, -2);
        viewChat = new Button(reader);
        viewChat.setAllCaps(false);
        viewChat.setText(R.string.ai_chat);
        viewChat.setOnClickListener(v -> openChat());
        content.addView(viewChat, -1, -2);
        explain = new Button(reader);
        explain.setAllCaps(false);
        explain.setOnClickListener(v -> change(Action.EXPLAIN));
        content.addView(explain, -1, -2);
        status = line(content, 15, false);
        setTitle(reader.getString(mark.id == 0 ? R.string.new_mark : R.string.edit_mark, mark.page + 1));
        setView(scroll);
        setButton(BUTTON_POSITIVE, reader.getString(R.string.save), (OnClickListener) null);
        setButton(BUTTON_NEGATIVE, reader.getString(R.string.cancel), (OnClickListener) null);
        setButton(BUTTON_NEUTRAL, reader.getString(R.string.delete), (OnClickListener) null);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private TextView line(LinearLayout parent, int size, boolean bold) {
        TextView view = new TextView(reader);
        view.setTextSize(size);
        view.setTextColor(Color.BLACK);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(view, -1, -2);
        return view;
    }

    @Override protected void onStart() {
        super.onStart();
        getButton(BUTTON_POSITIVE).setOnClickListener(v -> change(Action.SAVE));
        getButton(BUTTON_NEUTRAL).setOnClickListener(v ->
            new AlertDialog.Builder(reader).setMessage(R.string.delete_mark).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, which) -> change(Action.DELETE)).show());
        Pending job = pending.get(mark.id);
        if (job != null) job.editor = new WeakReference<>(this);
        hasReply = mark.id != 0 && store.turnCount(mark.id) > 0;
        update(0);
    }

    private void openChat() {
        if (chat == null) chat = new Conversation(reader, store, mark.id, this);
        chat.show();
        update(0);
    }

    @Override protected void onStop() {
        if (chat != null) chat.dismiss();
        super.onStop();
    }

    void followUp(String text) {
        change(Action.EXPLAIN, text);
    }

    private void update(int failure) {
        Pending job = pending.get(mark.id);
        boolean running = job != null;
        setCancelable(!saving);
        comment.setEnabled(!saving);
        whole.setEnabled(!saving && !running);
        for (int button : new int[]{BUTTON_POSITIVE, BUTTON_NEUTRAL, BUTTON_NEGATIVE}) {
            getButton(button).setEnabled(!saving);
        }
        getButton(BUTTON_NEUTRAL).setVisibility(mark.id == 0 ? View.GONE : View.VISIBLE);
        getButton(BUTTON_NEGATIVE).setText(mark.id == 0 ? R.string.cancel : R.string.close);
        explain.setEnabled(!saving && !running);
        viewChat.setVisibility(hasReply ? View.VISIBLE : View.GONE);
        viewChat.setEnabled(!saving);
        int action = hasReply ? R.string.ai_again : R.string.ai_explain;
        explain.setText(failure != 0 && !hasReply ? R.string.ai_retry : action);
        status.setVisibility(running || failure != 0 ? View.VISIBLE : View.GONE);
        if (running) status.setText(job.progress == null ? reader.getString(R.string.ai_busy) : job.progress);
        else if (failure != 0) status.setText(failure);
        if (chat != null) chat.update(running || saving, running ? job.question : "", failure,
            running ? job.progress : null, whole.isChecked());
    }

    private void change(Action action) {
        change(action, "");
    }

    private void change(Action action, String followUp) {
        if (saving) return;
        boolean ask = action == Action.EXPLAIN;
        String note = comment.getText().toString().trim();
        if (ask && mark.id != 0 && note.equals(mark.comment)) {
            startExplanation(followUp);
            return;
        }
        saving = true;
        update(0);
        InkStore.worker.execute(() -> {
            try {
                InkStore.Mark saved;
                if (action == Action.DELETE) {
                    store.deleteMark(mark.id);
                    saved = null;
                } else {
                    byte[] data = null;
                    if (mark.id == 0 && excerpt != null) {
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                        if (!excerpt.compress(Bitmap.CompressFormat.JPEG, 90, buffer)) throw new IOException();
                        data = buffer.toByteArray();
                    }
                    saved = store.saveMark(mark, note, data);
                }
                main.post(() -> {
                    if (reader.isDestroyed()) return;
                    reader.replaceMark(mark, saved);
                    if (!ask) {
                        dismiss();
                        return;
                    }
                    mark = saved;
                    saving = false;
                    setTitle(reader.getString(R.string.edit_mark, mark.page + 1));
                    startExplanation(followUp);
                });
            } catch (IOException | SQLException failure) {
                main.post(() -> {
                    if (!isShowing()) return;
                    saving = false;
                    update(0);
                    Toast.makeText(reader, R.string.mark_failed, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void startExplanation(String followUp) {
        long id = mark.id;
        if (pending.containsKey(id)) return;
        pending.put(id, new Pending(this, followUp));
        update(0);
        Context app = reader.getApplicationContext();
        String prompt = AiSettings.prompt(app);
        String quote = mark.quote;
        int page = mark.page + 1;
        boolean full = whole.isChecked();
        File file = full ? Files.resolve(app, mark.document) : null;
        if (!full) {
            network.execute(() -> request(app, id, prompt, quote, followUp, page, null, null));
            return;
        }
        if (file == null) {
            complete(app, id, null, R.string.ai_document_error);
            return;
        }
        report(id, app.getString(R.string.ai_preparing));
        reader.documentText(text -> network.execute(() -> request(app, id, prompt, quote, followUp, page, file, text)));
    }

    private static void report(long id, String text) {
        Pending job = pending.get(id);
        if (job == null) return;
        job.progress = text;
        HighlightEditor editor = job.editor.get();
        if (editor != null && editor.isShowing()) editor.update(0);
    }

    private static void request(Context app, long id, String prompt, String quote, String followUp,
                                int page, File file, String webText) {
        // This store outlives the activity. Closing the editor cannot interrupt persistence.
        try (InkStore db = new InkStore(app)) {
            JSONObject payload = new JSONObject().put("prompt", prompt);
            if (quote.isEmpty()) {
                byte[] image = db.preview(id);
                if (image == null || image.length == 0) throw new IOException();
                payload.put("image", Base64.encodeToString(image, Base64.NO_WRAP));
            } else {
                payload.put("quote", quote);
            }
            if (!followUp.isEmpty()) {
                payload.put("question", followUp);
                payload.put("history", history(db, id));
            }
            Delivery relay = new Delivery(app);
            if (file != null) {
                String ident = relay.attach(file, webText, text -> main.post(() -> report(id, text)));
                payload.put("document", ident).put("page", page);
                main.post(() -> report(id, app.getString(R.string.ai_reading)));
            }
            String answer = relay.explain(payload);
            if (answer.trim().isEmpty()) throw new IOException();
            boolean saved = db.addTurn(id, followUp, answer);
            main.post(() -> complete(app, id, saved ? answer : null, 0));
        } catch (Delivery.Failure failure) {
            main.post(() -> complete(app, id, null, failure.message));
        } catch (SQLException failure) {
            main.post(() -> complete(app, id, null, R.string.ai_save_error));
        } catch (OutOfMemoryError pressure) {
            PdfPages.trim();
            main.post(() -> complete(app, id, null, R.string.ai_limit));
        } catch (Exception failure) {
            main.post(() -> complete(app, id, null, R.string.ai_error));
        }
    }

    private static JSONArray history(InkStore db, long id) throws Exception {
        InkStore.Turn first = db.lastExplanation(id);
        if (first == null) throw new IOException();
        JSONArray history = new JSONArray();
        history.put(new JSONObject().put("question", "").put("answer", first.answer));
        List<InkStore.Turn> recent = db.turns(id, 12, 0);
        int remaining = 49152;
        int count = 0;
        for (InkStore.Turn turn : recent) {
            remaining -= turn.question.length() + turn.answer.length();
            if (turn.question.isEmpty() || remaining < 0) break;
            count++;
        }
        for (int i = count - 1; i >= 0; i--) {
            InkStore.Turn turn = recent.get(i);
            history.put(new JSONObject().put("question", turn.question).put("answer", turn.answer));
        }
        return history;
    }

    private static void complete(Context app, long id, String answer, int failure) {
        if (answer != null) Inbox.refreshReplies();
        Pending job = pending.remove(id);
        HighlightEditor editor = job.editor.get();
        if (editor != null && editor.isShowing() && !editor.reader.isDestroyed()) {
            if (answer != null) {
                editor.hasReply = true;
                if (editor.chat != null) editor.chat.reload();
                if (job.question.isEmpty() && !editor.saving) editor.openChat();
            }
            editor.update(failure);
        } else if (answer != null || failure != 0) {
            Toast.makeText(app, failure == 0 ? R.string.ai_saved : failure, Toast.LENGTH_SHORT).show();
        }
    }
}
