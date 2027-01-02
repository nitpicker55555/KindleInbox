package fun.puzhen.paper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;

public final class AiSettings {
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("highlight_ai", Context.MODE_PRIVATE);
    }

    public static String prompt(Context context) {
        return prefs(context).getString("prompt", context.getString(R.string.ai_system));
    }

    public static void show(Activity activity) {
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, 0);
        scroll.addView(content);
        TextView detail = new TextView(activity);
        detail.setTextColor(Color.BLACK);
        detail.setText(R.string.ai_note);
        detail.setTextSize(15);
        content.addView(detail);
        TextView label = new TextView(activity);
        label.setText(R.string.ai_prompt);
        label.setTextSize(17);
        label.setTextColor(Color.BLACK);
        label.setPadding(0, pad, 0, pad / 2);
        content.addView(label);
        EditText input = new EditText(activity);
        input.setTextColor(Color.BLACK);
        input.setGravity(Gravity.TOP);
        input.setMinLines(5);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4096)});
        input.setText(prompt(activity));
        content.addView(input, -1, -2);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.ai_settings).setView(scroll)
            .setNegativeButton(R.string.cancel, null).setNeutralButton(R.string.ai_default, null)
            .setPositiveButton(R.string.save, null).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> input.setText(R.string.ai_system));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (value.isEmpty()) {
                input.setError(activity.getString(R.string.ai_empty));
                return;
            }
            prefs(activity).edit().putString("prompt", value).apply();
            dialog.dismiss();
        });
    }
}
