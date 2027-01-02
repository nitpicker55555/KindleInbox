package fun.puzhen.paper;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.util.Base64;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.cert.CertificateFactory;
import java.security.interfaces.*;
import java.security.spec.PKCS8EncodedKeySpec;
import org.json.*;

/** Both APKs start empty. Only the locally generated profile authorizes transport. */
public final class Pairing extends Activity {
    private JSONObject profile;
    private TextView status;
    private EditText server;
    private boolean reader;
    private String filename;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("pairing", MODE_PRIVATE);
    }

    public static JSONObject current(Context context) {
        try { return new JSONObject(prefs(context).getString("profile", "{}")); }
        catch (JSONException invalid) { return new JSONObject(); }
    }

    public static boolean configured(Context context) { return prefs(context).contains("profile"); }

    public static boolean relay(Context context) { return !current(context).optString("server").isEmpty(); }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView text(LinearLayout root, String value, int size) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(Color.BLACK);
        label.setPadding(0, dp(16), 0, dp(8));
        root.addView(label, -1, -2);
        return label;
    }

    private void button(LinearLayout root, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        root.addView(button, -1, -2);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        reader = getPackageName().endsWith(".paperinbox");
        filename = reader ? "kindle-inbox.json" : "kindle-share.json";
        profile = current(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(16), dp(24), dp(24));
        root.setBackgroundColor(Color.WHITE);
        scroll.addView(root);
        text(root, reader ? getString(R.string.pair_title) : getString(R.string.share_title), 25);
        text(root, getString(R.string.pair_instructions, filename), 16);
        button(root, getString(R.string.choose_file), () -> {
            Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try { startActivityForResult(open, 1); }
            catch (ActivityNotFoundException unavailable) { status.setText(getString(R.string.no_picker)); }
        });
        if (reader && Build.VERSION.SDK_INT <= 28) {
            button(root, getString(R.string.import_download), () -> {
                File folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                try { read(new FileInputStream(new File(folder, filename))); }
                catch (Exception failure) { status.setText(getString(R.string.check_download, filename)); }
            });
        }
        text(root, getString(R.string.relay_optional), 18);
        server = new EditText(this);
        server.setSingleLine();
        server.setHint("https://relay.example.com");
        server.setText(profile.optString("server"));
        server.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(server, -1, -2);
        text(root, getString(R.string.relay_hint), 15);
        button(root, getString(R.string.use_lan), () -> server.setText(""));
        status = text(root, configured(this) ? getString(relay(this) ? R.string.paired_relay : R.string.paired_lan) : getString(R.string.pair_waiting), 16);
        if (reader) button(root, getString(R.string.ai_settings), () -> AiSettings.show(this));
        button(root, getString(R.string.save_settings), this::save);
        button(root, getString(R.string.cancel), this::finish);
        setContentView(scroll);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != 1 || result != RESULT_OK || data == null || data.getData() == null) return;
        try { read(getContentResolver().openInputStream(data.getData())); }
        catch (Exception failure) { status.setText(getString(R.string.check_pair, filename)); }
    }

    private static RSAPublicKey publicKey(String pem) throws Exception {
        byte[] bytes = pem.getBytes(StandardCharsets.US_ASCII);
        return (RSAPublicKey) CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(bytes)).getPublicKey();
    }

    private void read(InputStream source) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = source) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (bytes.size() + n > 32768) throw new IOException();
                bytes.write(buffer, 0, n);
            }
        }
        JSONObject data = new JSONObject(bytes.toString("UTF-8"));
        if (!(reader ? "reader" : "sender").equals(data.getString("role")) ||
                !data.getString(reader ? "pair" : "sender").matches("[a-f0-9]{64}")) throw new IOException();
        if (reader) {
            publicKey(data.getString("lan"));
            publicKey(data.getString("android"));
            if (Base64.decode(data.getString("key"), Base64.DEFAULT).length != 32) throw new IOException();
        } else {
            byte[] der = Base64.decode(data.getString("privateKey"), Base64.DEFAULT);
            RSAPrivateKey key = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!key.getModulus().equals(publicKey(data.getString("certificate")).getModulus())) throw new IOException();
        }
        profile = data;
        server.setText(data.optString("server"));
        status.setText(getString(R.string.pair_loaded));
    }

    private void save() {
        if (!profile.has("role")) { status.setText(getString(R.string.pair_first, filename)); return; }
        String address = server.getText().toString().trim();
        try {
            if (!address.isEmpty()) {
                URI uri = new URI(address);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                    || !uri.getPath().matches("(/v1)?/?")) throw new IOException();
                address = "https://" + uri.getRawAuthority() + "/v1";
            }
            profile.put("server", address);
        } catch (Exception invalid) { status.setText(getString(R.string.invalid_server)); return; }
        if (!prefs(this).edit().putString("profile", profile.toString()).commit()) {
            status.setText(getString(R.string.save_failed));
            return;
        }
        Toast.makeText(this, address.isEmpty() ? getString(R.string.saved_lan) : getString(R.string.saved_relay), Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }
}
