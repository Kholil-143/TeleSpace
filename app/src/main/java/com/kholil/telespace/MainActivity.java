package com.kholil.telespace;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.content.res.Configuration;
import android.widget.TextView;
import android.widget.Toast;
import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.view.ViewGroup.LayoutParams;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * TeleSpace v1.4 — Telegram cloud storage.
 * Login is exactly like Telegram: country code + phone number, then the
 * Telegram login code, then the two-step verification password if set.
 * Files live in the user's own Saved Messages.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_FILES = 41;
    static int BLUE = Color.parseColor("#2AABEE");
    static final int BRAND_BLUE = Color.parseColor("#2AABEE");
    // v1.4 crisp palette: ACCENT is the deep, high-contrast blue used for
    // text and icons (brand #2AABEE alone is too pale on white and read as
    // "blurry"); BUTTON_BLUE keeps white button text clearly readable.
    static int ACCENT = Color.parseColor("#0A6EA8");
    static final int BUTTON_BLUE = Color.parseColor("#0D74B2");
    static int DARK = Color.BLACK;
    static int MUTED = Color.parseColor("#1A1A1A");
    static int BG = Color.WHITE;
    private static final int GREEN = Color.parseColor("#1FA84A");
    static int CARD = Color.WHITE;
    static int LINE = Color.parseColor("#B9CFE2");
    static boolean darkTheme = false;

    private Client client;
    private TdApi.AuthorizationState authState;
    private TdApi.User me;
    private long savedChatId = 0;
    private boolean homeShown = false;
    private boolean loadingFiles = false;
    private long oldestMessageId = 0;
    private String activeFilter = "All";
    private String searchQuery = "";

    private final List<DriveItem> allItems = new ArrayList<>();
    private final List<DriveItem> shownItems = new ArrayList<>();

    // Home views refreshed in place
    private TextView nameView;
    private TextView greetingView;
    private ImageView profileView;
    private TextView cloudStatsView;
    private TextView emptyView;
    private ListView fileList;
    private LinearLayout chipRow;
    private ProgressBar busyBar;

    private String selectedCountryCode = "+880";
    private String selectedCountryName = "Bangladesh";

    static final class DriveItem {
        long messageId;
        int date;
        String name;
        String kind;      // Photos / Videos / Audio / Documents / Files / Notes
        String mime;
        long size;
        int fileId;
        String caption;
        String folder;
        boolean sending;
        long chatId;
        boolean starred;
        boolean vault;
        boolean trash;
    }

    // ------------------------------------------------------------------ life

    // Edge-to-edge (targetSdk 35): pad every root view by the system-bar
    // insets so content never slides under the status/navigation bars
    // (v1.2 greeting overlapped the status-bar clock).
    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        final int pl = view.getPaddingLeft(), pt = view.getPaddingTop();
        final int pr = view.getPaddingRight(), pb = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(pl + insets.getSystemWindowInsetLeft(),
                    pt + insets.getSystemWindowInsetTop(),
                    pr + insets.getSystemWindowInsetRight(),
                    pb + insets.getSystemWindowInsetBottom());
            return insets;
        });
        view.requestApplyInsets();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyTheme();
        if (prefs().getBoolean("screenshot_block", false)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        collectShareIntent(getIntent());
        showSplash("Starting TeleSpace…");
        Client.setLogMessageHandler(1, (verbosity, message) -> { });
        client = Client.create(this::onUpdate, null, null);
    }

    @Override
    protected void onDestroy() {
        if (client != null) {
            try { client.send(new TdApi.Close(), null); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    private void onUpdate(TdApi.Object object) {
        if (object instanceof TdApi.UpdateAuthorizationState) {
            authState = ((TdApi.UpdateAuthorizationState) object).authorizationState;
            runOnUiThread(this::handleAuthState);
        } else if (object instanceof TdApi.UpdateNewMessage) {
            TdApi.Message m = ((TdApi.UpdateNewMessage) object).message;
            if (homeShown && m.chatId == savedChatId) {
                runOnUiThread(() -> { addItem(toItem(m), true); updateCloudStats(); });
            }
        } else if (object instanceof TdApi.UpdateMessageSendSucceeded) {
            TdApi.Message m = ((TdApi.UpdateMessageSendSucceeded) object).message;
            if (homeShown && m.chatId == savedChatId) {
                runOnUiThread(() -> { replaceItem(((TdApi.UpdateMessageSendSucceeded) object).oldMessageId, toItem(m)); updateCloudStats(); if (backAction == null) showTab(currentTab); toast("File uploaded ✓"); });
            }
        } else if (object instanceof TdApi.UpdateFile) {
            TdApi.File f = ((TdApi.UpdateFile) object).file;
            if (f != null && f.local != null) {
                fileProgress.put(f.id, f.local.downloadedSize);
            }
        } else if (object instanceof TdApi.UpdateMessageSendFailed) {
            TdApi.UpdateMessageSendFailed f = (TdApi.UpdateMessageSendFailed) object;
            runOnUiThread(() -> toast("Upload failed: " + (f.error != null ? f.error.message : "Unknown error")));
        }
    }

    private void send(TdApi.Function<?> fn, Client.ResultHandler handler) {
        client.send(fn, handler, e -> runOnUiThread(() -> toast("Error: " + e.getMessage())));
    }

    private boolean isError(TdApi.Object o) { return o instanceof TdApi.Error; }

    private String errText(TdApi.Object o) {
        return o instanceof TdApi.Error ? ((TdApi.Error) o).message : "Unknown error";
    }

    // ------------------------------------------------------------------ auth

    private void handleAuthState() {
        if (authState instanceof TdApi.AuthorizationStateWaitTdlibParameters) {
            TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
            p.useTestDc = false;
            File db = new File(getFilesDir(), "tdlib");
            File files = new File(getFilesDir(), "tdfiles");
            //noinspection ResultOfMethodCallIgnored
            db.mkdirs(); files.mkdirs();
            p.databaseDirectory = db.getAbsolutePath();
            p.filesDirectory = files.getAbsolutePath();
            p.useFileDatabase = true;
            p.useChatInfoDatabase = true;
            p.useMessageDatabase = true;
            p.useSecretChats = false;
            p.apiId = BuildConfig.TELEGRAM_API_ID;
            p.apiHash = BuildConfig.TELEGRAM_API_HASH;
            p.systemLanguageCode = "bn";
            p.deviceModel = Build.MANUFACTURER + " " + Build.MODEL;
            p.systemVersion = "Android " + Build.VERSION.RELEASE;
            p.applicationVersion = "1.4";
            send(p, o -> { if (isError(o)) runOnUiThread(() -> showFatal(errText(o))); });
        } else if (authState instanceof TdApi.AuthorizationStateWaitPhoneNumber) {
            homeShown = false;
            showPhoneScreen();
        } else if (authState instanceof TdApi.AuthorizationStateWaitCode) {
            TdApi.AuthenticationCodeInfo info = ((TdApi.AuthorizationStateWaitCode) authState).codeInfo;
            showCodeScreen(info != null ? info.phoneNumber : "");
        } else if (authState instanceof TdApi.AuthorizationStateWaitPassword) {
            String hint = ((TdApi.AuthorizationStateWaitPassword) authState).passwordHint;
            showPasswordScreen(hint);
        } else if (authState instanceof TdApi.AuthorizationStateWaitRegistration) {
            showRegisterScreen();
        } else if (authState instanceof TdApi.AuthorizationStateWaitEmailAddress) {
            showEmailScreen(false);
        } else if (authState instanceof TdApi.AuthorizationStateWaitEmailCode) {
            showEmailScreen(true);
        } else if (authState instanceof TdApi.AuthorizationStateWaitOtherDeviceConfirmation) {
            showSplash("Confirm login from another device…");
        } else if (authState instanceof TdApi.AuthorizationStateReady) {
            loadMeAndHome();
        } else if (authState instanceof TdApi.AuthorizationStateLoggingOut
                || authState instanceof TdApi.AuthorizationStateClosing) {
            showSplash("Logging out…");
        } else if (authState instanceof TdApi.AuthorizationStateClosed) {
            // Fresh client so the user can log in again with any number.
            client = Client.create(this::onUpdate, null, null);
        }
    }

    private void loadMeAndHome() {
        send(new TdApi.GetMe(), o -> {
            if (isError(o)) { runOnUiThread(() -> showFatal(errText(o))); return; }
            me = (TdApi.User) o;
            send(new TdApi.CreatePrivateChat(me.id, true), o2 -> {
                if (isError(o2)) { runOnUiThread(() -> showFatal(errText(o2))); return; }
                savedChatId = ((TdApi.Chat) o2).id;
                runOnUiThread(() -> {
                    showHome();
                    loadProfilePhoto();
                    loadFiles(true);
                    processShareQueue();
                    resumeTransferQueue();
                    scheduleAutoBackup();
                });
            });
        });
    }

    // ------------------------------------------------------------ UI helpers

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    /** Blend two colours; ratio is the share of the first colour (0..1). */
    private int blend(int c1, int c2, float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        return Color.rgb(
                (int) (Color.red(c1) * r + Color.red(c2) * (1 - r)),
                (int) (Color.green(c1) * r + Color.green(c2) * (1 - r)),
                (int) (Color.blue(c1) * r + Color.blue(c2) * (1 - r)));
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable roundStroke(int fill, int stroke, float strokeDp, int radiusDp) {
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(dp(strokeDp), stroke);
        return g;
    }


    /** Professional touch feedback: soft ripple over any tappable surface. */
    private void pressable(View v) {
        int ripple = darkTheme ? Color.parseColor("#2E5F86") : Color.parseColor("#8FD2F5");
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(ripple), null,
                round(Color.WHITE, 16)));
        v.setClickable(true);
    }

    private int chipColor() {
        return Color.parseColor(darkTheme ? "#1C3A54" : "#D9EEFC");
    }

    /**
     * One accent colour per icon category (v1.4): every chip is a solid
     * tint of its accent with the glyph drawn in the full-strength accent,
     * so icons stay crisp and colourful instead of pale blue on pale blue.
     */
    private int iconAccent(String kind) {
        if (kind == null) return ACCENT;
        switch (kind) {
            case "folder": return Color.parseColor(darkTheme ? "#FFC65C" : "#C77400");
            case "image": return Color.parseColor(darkTheme ? "#C39BFF" : "#7B3FD4");
            case "music": return Color.parseColor(darkTheme ? "#FF8FC7" : "#C2187A");
            case "video": return Color.parseColor(darkTheme ? "#FF9A8A" : "#D63A2A");
            case "pdf": return Color.parseColor(darkTheme ? "#FF9A8A" : "#C62828");
            case "zip": return Color.parseColor(darkTheme ? "#FFB26B" : "#C75B00");
            case "star": return Color.parseColor(darkTheme ? "#FFD54F" : "#B8860B");
            case "trash": case "ban": return Color.parseColor(darkTheme ? "#FF9A8A" : "#C62828");
            case "lock": case "shield": return Color.parseColor(darkTheme ? "#9FD8B4" : "#1E7B45");
            case "clean": case "recycle": case "repeat":
                return Color.parseColor(darkTheme ? "#7FE0C3" : "#0E7C66");
            case "chart": return Color.parseColor(darkTheme ? "#8FE3A8" : "#1E7B45");
            case "crown": return Color.parseColor(darkTheme ? "#FFD54F" : "#A66A00");
            case "people": case "user": return Color.parseColor(darkTheme ? "#8FE3A8" : "#1E7B45");
            case "mail": case "plane": case "cloud": case "download": case "upload":
                return ACCENT;
            case "gear": case "tools": case "disk": case "phone": case "backup":
                return Color.parseColor(darkTheme ? "#A9C6DE" : "#3D5A73");
            default: return ACCENT;
        }
    }

    /** Rounded icon chip with a clean drawn glyph (same style everywhere). */
    private FrameLayout iconChip(String icon, int sizeDp) {
        return iconChip(icon, sizeDp, chipColor(), ACCENT);
    }

    private FrameLayout iconChip(String icon, int sizeDp, int bg, int fg) {
        FrameLayout chip = new FrameLayout(this);
        String kind = glyphKind(icon);
        int fill = bg;
        int glyph = fg;
        if (bg == chipColor()) {
            // Default chip: solid tint of the category accent, crisp edge.
            int accent = iconAccent(kind);
            fill = darkTheme ? blend(accent, CARD, 0.30f) : blend(accent, Color.WHITE, 0.16f);
            glyph = accent;
            chip.setBackground(roundStroke(fill, blend(accent, CARD, 0.45f), 1, Math.max(10, sizeDp / 3)));
        } else {
            chip.setBackground(round(fill, Math.max(10, sizeDp / 3)));
        }
        chip.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        if (kind != null) {
            GlyphView gv = new GlyphView(this, kind, glyph);
            int inner = (int) (sizeDp * 0.68f);
            chip.addView(gv, new FrameLayout.LayoutParams(dp(inner), dp(inner),
                    Gravity.CENTER));
        } else {
            TextView tv = text(icon, Math.max(14, sizeDp / 2), glyph, false);
            tv.setGravity(Gravity.CENTER);
            chip.addView(tv, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        return chip;
    }

    /** Map the emoji used in menus to a drawn glyph kind (null = keep emoji). */
    private String glyphKind(String icon) {
        if (icon == null) return null;
        switch (icon.trim()) {
            case "🔒": case "🔐": return "lock";
            case "✨": return "sparkles";
            case "📌": return "pin";
            case "♻️": return "recycle";
            case "🔁": case "🔄": return "repeat";
            case "👤": return "user";
            case "👥": return "people";
            case "✉️": return "mail";
            case "🖼️": return "image";
            case "🎵": return "music";
            case "🎬": return "video";
            case "📝": return "note";
            case "📄": return "doc";
            case "📕": return "pdf";
            case "🗜️": return "zip";
            case "⭐": return "star";
            case "📲": return "backup";
            case "📱": return "phone";
            case "📊": case "📈": return "chart";
            case "🛡️": return "shield";
            case "🔗": return "link";
            case "📁": case "📂": case "🗂️": return "folder";
            case "🧹": return "clean";
            case "📜": case "🕘": return "history";
            case "☁️": return "cloud";
            case "🚪": return "logout";
            case "📋": return "clipboard";
            case "✈️": return "plane";
            case "🗑️": return "trash";
            case "📶": return "wifi";
            case "🔌": return "plug";
            case "🐘": return "expand";
            case "👯": return "copy";
            case "⬇️": return "download";
            case "⬆️": return "upload";
            case "🙈": case "👁️": return "eye";
            case "🚫": return "ban";
            case "💽": case "💾": return "disk";
            case "🎨": return "palette";
            case "🏷️": return "tag";
            case "❓": return "help";
            case "⚙️": return "gear";
            case "🔍": return "search";
            case "📚": return "library";
            case "👑": return "crown";
            case "🛠️": return "tools";
            case "ℹ️": return "info";
            case "🌙": return "moon";
            case "☀️": return "sun";
            case "🧰": return "tools";
            case "📣": return "megaphone";
            case "▶️": return "play";
            case "⏸️": return "pause";
            case "⏹️": return "stop";
            case "✏️": return "edit";
            case "👆": return "fingerprint";
            case "🔓": return "lock";
            case "🧩": return "puzzle";
            case "↩️": case "↪️": return "repeat";
            case "☆": return "star";
            default: return null;
        }
    }

    /** Clean line icons drawn on a 24-unit grid — one style for every section. */
    static final class GlyphView extends View {
        private final String kind;
        private final int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlyphView(android.content.Context ctx, String kind, int color) {
            super(ctx);
            this.kind = kind;
            this.color = color;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float u = Math.min(getWidth(), getHeight()) / 24f;
            float ox = (getWidth() - 24 * u) / 2f, oy = (getHeight() - 24 * u) / 2f;
            canvas.translate(ox, oy);
            paint.setColor(color);
            paint.setStrokeWidth(2.15f * u);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            android.graphics.Path p = new android.graphics.Path();
            switch (kind) {
                case "lock":
                    canvas.drawRoundRect(new RectF(5*u,10*u,19*u,21*u), 2*u, 2*u, paint);
                    p.moveTo(8*u,10*u); p.lineTo(8*u,7.5f*u);
                    p.cubicTo(8*u,4.8f*u,16*u,4.8f*u,16*u,7.5f*u); p.lineTo(16*u,10*u);
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12*u,15.5f*u,1.7f*u,paint);
                    break;
                case "sparkles":
                    p.moveTo(11*u,3*u); p.cubicTo(11.8f*u,7*u,13*u,8.2f*u,17*u,9*u);
                    p.cubicTo(13*u,9.8f*u,11.8f*u,11*u,11*u,15*u);
                    p.cubicTo(10.2f*u,11*u,9*u,9.8f*u,5*u,9*u);
                    p.cubicTo(9*u,8.2f*u,10.2f*u,7*u,11*u,3*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(18.5f*u,14*u); p.lineTo(18.5f*u,20*u);
                    p.moveTo(15.5f*u,17*u); p.lineTo(21.5f*u,17*u);
                    canvas.drawPath(p, paint);
                    break;
                case "pin":
                    p.moveTo(14*u,3*u); p.lineTo(21*u,10*u); p.lineTo(16.5f*u,11*u);
                    p.lineTo(13*u,14.5f*u); p.lineTo(13.5f*u,19*u); p.lineTo(11*u,16.5f*u);
                    p.lineTo(5*u,21*u); p.lineTo(9.5f*u,13*u); p.lineTo(7*u,10.5f*u);
                    p.lineTo(11.5f*u,11*u); p.close();
                    canvas.drawPath(p, paint);
                    break;
                case "recycle":
                    p.moveTo(12*u,4*u); p.lineTo(19*u,9*u); p.lineTo(15.5f*u,9*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(19.5f*u,13*u); p.cubicTo(19*u,18*u,15.5f*u,21*u,11*u,20.5f*u);
                    p.moveTo(5*u,15*u); p.lineTo(4.5f*u,11*u); p.lineTo(8*u,13*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(4.5f*u,11*u); p.cubicTo(5.5f*u,6.5f*u,9*u,4.5f*u,12*u,4.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "repeat":
                    p.moveTo(17*u,4*u); p.lineTo(21*u,8*u); p.lineTo(17*u,12*u);
                    p.moveTo(21*u,8*u); p.lineTo(8*u,8*u);
                    p.cubicTo(4.5f*u,8*u,3*u,10.5f*u,3*u,13*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(7*u,20*u); p.lineTo(3*u,16*u); p.lineTo(7*u,12*u);
                    p.moveTo(3*u,16*u); p.lineTo(16*u,16*u);
                    p.cubicTo(19.5f*u,16*u,21*u,13.5f*u,21*u,11*u);
                    canvas.drawPath(p, paint);
                    break;
                case "user":
                    canvas.drawCircle(12*u,8*u,4*u,paint);
                    p.moveTo(4.5f*u,21*u); p.cubicTo(5.5f*u,16.5f*u,18.5f*u,16.5f*u,19.5f*u,21*u);
                    canvas.drawPath(p, paint);
                    break;
                case "people":
                    canvas.drawCircle(9*u,8.5f*u,3.5f*u,paint);
                    p.moveTo(2.5f*u,20.5f*u); p.cubicTo(3.5f*u,16*u,14.5f*u,16*u,15.5f*u,20.5f*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(16*u,5.5f*u); p.cubicTo(19*u,6*u,20*u,9.5f*u,18*u,11.5f*u);
                    p.moveTo(17.5f*u,16.5f*u); p.cubicTo(20*u,17.5f*u,21.3f*u,19*u,21.5f*u,20.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "mail":
                    canvas.drawRoundRect(new RectF(3*u,5.5f*u,21*u,18.5f*u), 2*u, 2*u, paint);
                    p.moveTo(4*u,7*u); p.lineTo(12*u,13*u); p.lineTo(20*u,7*u);
                    canvas.drawPath(p, paint);
                    break;
                case "image":
                    canvas.drawRoundRect(new RectF(3*u,4*u,21*u,20*u), 2.5f*u, 2.5f*u, paint);
                    canvas.drawCircle(8.5f*u,9.5f*u,1.8f*u,paint);
                    p.moveTo(3.5f*u,18*u); p.lineTo(9*u,12.5f*u); p.lineTo(13*u,16*u);
                    p.lineTo(16*u,13.5f*u); p.lineTo(20.5f*u,18*u);
                    canvas.drawPath(p, paint);
                    break;
                case "music":
                    p.moveTo(9*u,18.5f*u); p.lineTo(9*u,5*u); p.lineTo(20*u,3*u);
                    p.lineTo(20*u,16.5f*u);
                    canvas.drawPath(p, paint);
                    canvas.drawCircle(6.2f*u,18.5f*u,2.8f*u,paint);
                    canvas.drawCircle(17.2f*u,16.5f*u,2.8f*u,paint);
                    break;
                case "video":
                    canvas.drawRoundRect(new RectF(2.5f*u,6*u,15.5f*u,18*u), 2.5f*u, 2.5f*u, paint);
                    p.moveTo(15.5f*u,10.5f*u); p.lineTo(21.5f*u,7*u); p.lineTo(21.5f*u,17*u);
                    p.lineTo(15.5f*u,13.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "note": case "doc": case "pdf":
                    p.moveTo(6*u,3*u); p.lineTo(15*u,3*u); p.lineTo(19*u,7*u);
                    p.lineTo(19*u,21*u); p.lineTo(6*u,21*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(15*u,3*u); p.lineTo(15*u,7*u); p.lineTo(19*u,7*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(9*u,12*u); p.lineTo(16*u,12*u);
                    p.moveTo(9*u,15.5f*u); p.lineTo(16*u,15.5f*u);
                    if (!"pdf".equals(kind)) { p.moveTo(9*u,19*u); p.lineTo(13.5f*u,19*u); }
                    canvas.drawPath(p, paint);
                    break;
                case "zip":
                    canvas.drawRoundRect(new RectF(6*u,3*u,18*u,21*u), 2*u, 2*u, paint);
                    p.moveTo(12*u,3*u); p.lineTo(12*u,8*u);
                    canvas.drawPath(p, paint);
                    canvas.drawRoundRect(new RectF(10*u,8*u,14*u,12.5f*u), 1*u, 1*u, paint);
                    break;
                case "star":
                    for (int i = 0; i < 10; i++) {
                        double a = -Math.PI / 2 + i * Math.PI / 5;
                        float r = (i % 2 == 0 ? 9f : 4f) * u;
                        float x = 12*u + (float) (r * Math.cos(a));
                        float y = 12*u + (float) (r * Math.sin(a));
                        if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                    }
                    p.close(); canvas.drawPath(p, paint);
                    break;
                case "backup": case "phone":
                    canvas.drawRoundRect(new RectF(7*u,2.5f*u,17*u,21.5f*u), 2.5f*u, 2.5f*u, paint);
                    p.moveTo(10.5f*u,18.8f*u); p.lineTo(13.5f*u,18.8f*u);
                    canvas.drawPath(p, paint);
                    if ("backup".equals(kind)) {
                        p.reset(); p.moveTo(12*u,14.5f*u); p.lineTo(12*u,7*u);
                        p.moveTo(8.8f*u,10*u); p.lineTo(12*u,6.8f*u); p.lineTo(15.2f*u,10*u);
                        canvas.drawPath(p, paint);
                    }
                    break;
                case "chart":
                    p.moveTo(4*u,4*u); p.lineTo(4*u,20*u); p.lineTo(21*u,20*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(8*u,16*u); p.lineTo(8*u,11*u);
                    p.moveTo(12.5f*u,16*u); p.lineTo(12.5f*u,7.5f*u);
                    p.moveTo(17*u,16*u); p.lineTo(17*u,13*u);
                    paint.setStrokeWidth(3f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "shield":
                    p.moveTo(12*u,3*u); p.lineTo(19*u,5.5f*u); p.lineTo(19*u,11*u);
                    p.cubicTo(19*u,16.5f*u,16*u,19.5f*u,12*u,21*u);
                    p.cubicTo(8*u,19.5f*u,5*u,16.5f*u,5*u,11*u);
                    p.lineTo(5*u,5.5f*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(8.8f*u,11.8f*u); p.lineTo(11.2f*u,14.2f*u);
                    p.lineTo(15.5f*u,9.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "link":
                    p.moveTo(10*u,14*u); p.lineTo(14*u,10*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(11.5f*u,6.5f*u); p.lineTo(13.5f*u,4.5f*u);
                    p.cubicTo(15.5f*u,2.8f*u,18.8f*u,3.2f*u,20.3f*u,5*u);
                    p.cubicTo(21.8f*u,6.8f*u,21.5f*u,10*u,19.8f*u,11.8f*u);
                    p.lineTo(17.8f*u,13.8f*u);
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(12.5f*u,17.5f*u); p.lineTo(10.5f*u,19.5f*u);
                    p.cubicTo(8.5f*u,21.2f*u,5.2f*u,20.8f*u,3.7f*u,19*u);
                    p.cubicTo(2.2f*u,17.2f*u,2.5f*u,14*u,4.2f*u,12.2f*u);
                    p.lineTo(6.2f*u,10.2f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "folder":
                    p.moveTo(3*u,7*u); p.lineTo(9*u,7*u); p.lineTo(11*u,9.5f*u);
                    p.lineTo(21*u,9.5f*u); p.lineTo(21*u,19*u); p.lineTo(3*u,19*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(3*u,12.5f*u); p.lineTo(21*u,12.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "clean":
                    p.moveTo(14*u,3*u); p.lineTo(18*u,7*u); p.lineTo(11*u,14*u);
                    p.lineTo(7*u,10*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset();
                    p.moveTo(7*u,10*u); p.cubicTo(4*u,14*u,3.5f*u,18*u,4*u,21*u);
                    p.lineTo(13*u,21*u); p.cubicTo(12.5f*u,17.5f*u,11*u,15.5f*u,11*u,14*u);
                    canvas.drawPath(p, paint);
                    break;
                case "history":
                    p.moveTo(4.5f*u,9*u); p.cubicTo(6*u,5*u,18*u,5*u,19.5f*u,10*u);
                    p.cubicTo(20.5f*u,15*u,17*u,20*u,12*u,20*u);
                    p.cubicTo(7.5f*u,20*u,4.5f*u,16.5f*u,4.8f*u,12*u);
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(4*u,5*u); p.lineTo(4.8f*u,9.5f*u); p.lineTo(9*u,8.5f*u);
                    p.moveTo(12*u,8*u); p.lineTo(12*u,12.5f*u); p.lineTo(15.5f*u,14.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "cloud":
                    p.moveTo(7*u,18.5f*u);
                    p.cubicTo(4*u,18.5f*u,2.5f*u,16.5f*u,2.5f*u,14.5f*u);
                    p.cubicTo(2.5f*u,12.3f*u,4.2f*u,10.8f*u,6.2f*u,10.4f*u);
                    p.cubicTo(7*u,7.6f*u,9.4f*u,5.5f*u,12.4f*u,5.5f*u);
                    p.cubicTo(15.6f*u,5.5f*u,18.2f*u,7.8f*u,18.6f*u,10.8f*u);
                    p.cubicTo(20.2f*u,11.4f*u,21.5f*u,12.8f*u,21.5f*u,14.7f*u);
                    p.cubicTo(21.5f*u,16.9f*u,19.8f*u,18.5f*u,17.6f*u,18.5f*u);
                    p.close(); canvas.drawPath(p, paint);
                    break;
                case "logout":
                    p.moveTo(14*u,4*u); p.lineTo(19*u,4*u); p.lineTo(19*u,20*u);
                    p.lineTo(14*u,20*u);
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(3*u,12*u); p.lineTo(15*u,12*u);
                    p.moveTo(11.5f*u,8*u); p.lineTo(15.5f*u,12*u); p.lineTo(11.5f*u,16*u);
                    canvas.drawPath(p, paint);
                    break;
                case "clipboard":
                    canvas.drawRoundRect(new RectF(5.5f*u,4.5f*u,18.5f*u,21*u), 2*u, 2*u, paint);
                    canvas.drawRoundRect(new RectF(9*u,2.5f*u,15*u,6.5f*u), 1.5f*u, 1.5f*u, paint);
                    p.moveTo(9*u,12*u); p.lineTo(15*u,12*u);
                    p.moveTo(9*u,16*u); p.lineTo(13.5f*u,16*u);
                    canvas.drawPath(p, paint);
                    break;
                case "plane":
                    p.moveTo(21.5f*u,3*u); p.lineTo(10.5f*u,14*u);
                    p.moveTo(21.5f*u,3*u); p.lineTo(14.5f*u,21*u); p.lineTo(10.5f*u,14*u);
                    p.lineTo(3.5f*u,10*u); p.close();
                    canvas.drawPath(p, paint);
                    break;
                case "trash":
                    p.moveTo(4*u,6.5f*u); p.lineTo(20*u,6.5f*u);
                    p.moveTo(9*u,6.5f*u); p.lineTo(9.5f*u,3.5f*u); p.lineTo(14.5f*u,3.5f*u);
                    p.lineTo(15*u,6.5f*u);
                    p.moveTo(6*u,6.5f*u); p.lineTo(7*u,20*u); p.lineTo(17*u,20*u);
                    p.lineTo(18*u,6.5f*u);
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(10*u,10.5f*u); p.lineTo(10.4f*u,16.5f*u);
                    p.moveTo(14*u,10.5f*u); p.lineTo(13.6f*u,16.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "wifi":
                    p.moveTo(2.5f*u,9*u); p.cubicTo(8*u,4*u,16*u,4*u,21.5f*u,9*u);
                    p.moveTo(5.5f*u,12.8f*u); p.cubicTo(9.5f*u,9.3f*u,14.5f*u,9.3f*u,18.5f*u,12.8f*u);
                    p.moveTo(8.6f*u,16.3f*u); p.cubicTo(10.8f*u,14.6f*u,13.2f*u,14.6f*u,15.4f*u,16.3f*u);
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12*u,19.3f*u,1.6f*u,paint);
                    break;
                case "plug":
                    p.moveTo(8*u,3*u); p.lineTo(8*u,8*u);
                    p.moveTo(16*u,3*u); p.lineTo(16*u,8*u);
                    p.moveTo(5.5f*u,8*u); p.lineTo(18.5f*u,8*u);
                    p.cubicTo(18.5f*u,13*u,15.5f*u,15.5f*u,12*u,15.5f*u);
                    p.cubicTo(8.5f*u,15.5f*u,5.5f*u,13*u,5.5f*u,8*u);
                    p.moveTo(12*u,15.5f*u); p.lineTo(12*u,21*u);
                    canvas.drawPath(p, paint);
                    break;
                case "expand":
                    p.moveTo(9*u,4*u); p.lineTo(4*u,4*u); p.lineTo(4*u,9*u);
                    p.moveTo(15*u,4*u); p.lineTo(20*u,4*u); p.lineTo(20*u,9*u);
                    p.moveTo(9*u,20*u); p.lineTo(4*u,20*u); p.lineTo(4*u,15*u);
                    p.moveTo(15*u,20*u); p.lineTo(20*u,20*u); p.lineTo(20*u,15*u);
                    canvas.drawPath(p, paint);
                    break;
                case "copy":
                    canvas.drawRoundRect(new RectF(8.5f*u,8.5f*u,20.5f*u,20.5f*u), 2*u, 2*u, paint);
                    p.moveTo(15.5f*u,8.5f*u); p.lineTo(15.5f*u,5.5f*u);
                    p.cubicTo(15.5f*u,4.2f*u,14.3f*u,3.5f*u,13*u,3.5f*u);
                    p.lineTo(6*u,3.5f*u); p.cubicTo(4.7f*u,3.5f*u,3.5f*u,4.7f*u,3.5f*u,6*u);
                    p.lineTo(3.5f*u,13*u); p.cubicTo(3.5f*u,14.3f*u,4.7f*u,15.5f*u,6*u,15.5f*u);
                    p.lineTo(8.5f*u,15.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "download": case "upload":
                    boolean down = "download".equals(kind);
                    p.moveTo(12*u, down ? 4*u : 15*u); p.lineTo(12*u, down ? 15*u : 4*u);
                    if (down) { p.moveTo(6.5f*u,10*u); p.lineTo(12*u,15.5f*u); p.lineTo(17.5f*u,10*u); }
                    else { p.moveTo(6.5f*u,9*u); p.lineTo(12*u,3.5f*u); p.lineTo(17.5f*u,9*u); }
                    p.moveTo(4*u,19*u); p.lineTo(4*u,21*u); p.lineTo(20*u,21*u); p.lineTo(20*u,19*u);
                    canvas.drawPath(p, paint);
                    break;
                case "eye":
                    p.moveTo(2.5f*u,12*u); p.cubicTo(6*u,5.5f*u,18*u,5.5f*u,21.5f*u,12*u);
                    p.cubicTo(18*u,18.5f*u,6*u,18.5f*u,2.5f*u,12*u); p.close();
                    canvas.drawPath(p, paint);
                    canvas.drawCircle(12*u,12*u,3.2f*u,paint);
                    break;
                case "ban":
                    canvas.drawCircle(12*u,12*u,9*u,paint);
                    p.moveTo(5.8f*u,5.8f*u); p.lineTo(18.2f*u,18.2f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "disk":
                    canvas.drawOval(new RectF(4*u,3.5f*u,20*u,9.5f*u), paint);
                    p.moveTo(4*u,6.5f*u); p.lineTo(4*u,17.5f*u);
                    p.cubicTo(4*u,20.5f*u,20*u,20.5f*u,20*u,17.5f*u); p.lineTo(20*u,6.5f*u);
                    p.moveTo(4*u,12*u); p.cubicTo(4*u,15*u,20*u,15*u,20*u,12*u);
                    canvas.drawPath(p, paint);
                    break;
                case "palette":
                    p.moveTo(12*u,3*u); p.cubicTo(6.5f*u,3*u,3*u,7.5f*u,3*u,12.5f*u);
                    p.cubicTo(3*u,17.5f*u,6*u,20.5f*u,9.5f*u,20.5f*u);
                    p.cubicTo(11.5f*u,20.5f*u,11.8f*u,18.8f*u,11.3f*u,17.3f*u);
                    p.cubicTo(10.8f*u,15.8f*u,12*u,14.5f*u,14*u,14.5f*u);
                    p.cubicTo(18*u,14.5f*u,21*u,11.8f*u,21*u,8.8f*u);
                    p.cubicTo(21*u,5.5f*u,17*u,3*u,12*u,3*u); p.close();
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(7.5f*u,9.5f*u,1.5f*u,paint);
                    canvas.drawCircle(11.5f*u,7.5f*u,1.5f*u,paint);
                    canvas.drawCircle(16*u,9*u,1.5f*u,paint);
                    break;
                case "tag":
                    p.moveTo(3.5f*u,3.5f*u); p.lineTo(12*u,3.5f*u); p.lineTo(20.5f*u,12*u);
                    p.lineTo(12*u,20.5f*u); p.lineTo(3.5f*u,12*u); p.close();
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(8*u,8*u,1.7f*u,paint);
                    break;
                case "help":
                    canvas.drawCircle(12*u,12*u,9*u,paint);
                    p.moveTo(9.5f*u,9.3f*u); p.cubicTo(9.8f*u,7*u,14.3f*u,7*u,14.5f*u,9.5f*u);
                    p.cubicTo(14.6f*u,11.8f*u,12*u,12.3f*u,12*u,14.5f*u);
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12*u,17.3f*u,1.5f*u,paint);
                    break;
                case "gear":
                    canvas.drawCircle(12*u,12*u,3.4f*u,paint);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        float x1 = 12*u + (float) (6.2*u * Math.cos(a));
                        float y1 = 12*u + (float) (6.2*u * Math.sin(a));
                        float x2 = 12*u + (float) (9*u * Math.cos(a));
                        float y2 = 12*u + (float) (9*u * Math.sin(a));
                        canvas.drawLine(x1, y1, x2, y2, paint);
                    }
                    canvas.drawCircle(12*u,12*u,6.2f*u,paint);
                    break;
                case "search":
                    canvas.drawCircle(10.5f*u,10.5f*u,6.5f*u,paint);
                    p.moveTo(15.5f*u,15.5f*u); p.lineTo(21*u,21*u);
                    canvas.drawPath(p, paint);
                    break;
                case "library":
                    p.moveTo(5*u,4*u); p.cubicTo(7.5f*u,3*u,10*u,3.5f*u,12*u,5*u);
                    p.cubicTo(14*u,3.5f*u,16.5f*u,3*u,19*u,4*u);
                    p.lineTo(19*u,19*u); p.cubicTo(16.5f*u,18*u,14*u,18.5f*u,12*u,20*u);
                    p.cubicTo(10*u,18.5f*u,7.5f*u,18*u,5*u,19*u); p.close();
                    p.moveTo(12*u,5*u); p.lineTo(12*u,20*u);
                    canvas.drawPath(p, paint);
                    break;
                case "crown":
                    p.moveTo(3.5f*u,18*u); p.lineTo(4.5f*u,8*u); p.lineTo(9*u,12.5f*u);
                    p.lineTo(12*u,6*u); p.lineTo(15*u,12.5f*u); p.lineTo(19.5f*u,8*u);
                    p.lineTo(20.5f*u,18*u); p.close();
                    p.moveTo(4.5f*u,21*u); p.lineTo(19.5f*u,21*u);
                    canvas.drawPath(p, paint);
                    break;
                case "tools":
                    p.moveTo(15.5f*u,4.5f*u);
                    p.cubicTo(13.8f*u,5.2f*u,12.8f*u,7*u,13.2f*u,8.8f*u);
                    p.lineTo(5.2f*u,16.8f*u);
                    p.cubicTo(4.2f*u,17.8f*u,4.2f*u,19.3f*u,5.2f*u,20.2f*u);
                    p.cubicTo(6.1f*u,21.1f*u,7.6f*u,21.1f*u,8.6f*u,20.1f*u);
                    p.lineTo(16.6f*u,12.1f*u);
                    p.cubicTo(18.4f*u,12.5f*u,20.2f*u,11.5f*u,20.9f*u,9.8f*u);
                    p.lineTo(17.4f*u,12.6f*u); p.lineTo(14.6f*u,11.2f*u);
                    p.lineTo(13.2f*u,8.4f*u); p.close();
                    canvas.drawPath(p, paint);
                    break;
                case "info":
                    canvas.drawCircle(12*u,12*u,9*u,paint);
                    p.moveTo(12*u,11*u); p.lineTo(12*u,16.5f*u);
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12*u,7.8f*u,1.5f*u,paint);
                    break;
                case "moon":
                    p.moveTo(20*u,15.5f*u);
                    p.cubicTo(16.5f*u,19.5f*u,10*u,20.5f*u,6.5f*u,17*u);
                    p.cubicTo(3.5f*u,14*u,3.8f*u,8.5f*u,7*u,5.5f*u);
                    p.cubicTo(8.5f*u,4.2f*u,10.5f*u,3.6f*u,12.5f*u,3.8f*u);
                    p.cubicTo(10*u,6.5f*u,10.2f*u,10.5f*u,12.8f*u,13.2f*u);
                    p.cubicTo(14.8f*u,15.3f*u,17.5f*u,15.8f*u,20*u,15.5f*u);
                    p.close(); canvas.drawPath(p, paint);
                    break;
                case "sun":
                    canvas.drawCircle(12*u,12*u,4.2f*u,paint);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        canvas.drawLine(
                                12*u + (float) (6.6*u * Math.cos(a)),
                                12*u + (float) (6.6*u * Math.sin(a)),
                                12*u + (float) (9.2*u * Math.cos(a)),
                                12*u + (float) (9.2*u * Math.sin(a)), paint);
                    }
                    break;
                case "megaphone":
                    p.moveTo(4*u,10*u); p.lineTo(4*u,15*u); p.lineTo(7*u,15*u);
                    p.lineTo(18*u,20*u); p.lineTo(18*u,5*u); p.lineTo(7*u,10*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(7*u,15*u); p.lineTo(8.5f*u,20.5f*u);
                    p.moveTo(20.5f*u,9*u); p.cubicTo(22*u,11*u,22*u,14*u,20.5f*u,16*u);
                    canvas.drawPath(p, paint);
                    break;
                case "play":
                    p.moveTo(7*u,4.5f*u); p.lineTo(19.5f*u,12*u); p.lineTo(7*u,19.5f*u); p.close();
                    canvas.drawPath(p, paint);
                    break;
                case "pause":
                    p.moveTo(7.5f*u,5*u); p.lineTo(7.5f*u,19*u);
                    p.moveTo(16.5f*u,5*u); p.lineTo(16.5f*u,19*u);
                    paint.setStrokeWidth(3.2f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "stop":
                    canvas.drawRoundRect(new RectF(6*u,6*u,18*u,18*u), 2*u, 2*u, paint);
                    break;
                case "edit":
                    p.moveTo(4*u,20*u); p.lineTo(5.2f*u,15.8f*u); p.lineTo(16.5f*u,4.5f*u);
                    p.cubicTo(17.8f*u,3.2f*u,20.8f*u,6.2f*u,19.5f*u,7.5f*u);
                    p.lineTo(8.2f*u,18.8f*u); p.close();
                    canvas.drawPath(p, paint);
                    p.reset(); p.moveTo(14.5f*u,6.5f*u); p.lineTo(17.5f*u,9.5f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "fingerprint":
                    p.moveTo(6*u,10*u); p.cubicTo(6.5f*u,6*u,17.5f*u,6*u,18*u,10.5f*u);
                    p.cubicTo(18.4f*u,14.5f*u,17.8f*u,18*u,16.8f*u,20.5f*u);
                    p.moveTo(9.2f*u,11*u); p.cubicTo(9.8f*u,8.5f*u,14.2f*u,8.5f*u,14.8f*u,11.5f*u);
                    p.cubicTo(15.2f*u,15*u,14.8f*u,18.5f*u,13.8f*u,21*u);
                    p.moveTo(12*u,12*u); p.cubicTo(12.6f*u,15*u,12.2f*u,18*u,11.4f*u,20.8f*u);
                    canvas.drawPath(p, paint);
                    break;
                case "puzzle":
                    p.moveTo(9*u,4*u); p.lineTo(13*u,4*u);
                    p.cubicTo(13*u,6.5f*u,15.5f*u,6.5f*u,15.5f*u,8.8f*u);
                    p.lineTo(20*u,8.8f*u); p.lineTo(20*u,20*u); p.lineTo(4*u,20*u);
                    p.lineTo(4*u,12.5f*u);
                    p.cubicTo(6.5f*u,12.5f*u,6.5f*u,9.8f*u,4.5f*u,9.2f*u);
                    p.cubicTo(6*u,7.5f*u,8*u,7.2f*u,9*u,8.5f*u); p.close();
                    canvas.drawPath(p, paint);
                    break;
                default:
                    canvas.drawCircle(12*u,12*u,7*u,paint);
                    break;
            }
        }
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.14f);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setLetterSpacing(0.01f);
        }
        return t;
    }

    /** Screen title row: crisp icon chip + big title (+ optional subtitle). */
    private LinearLayout titleRow(String icon, String title, String sub) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(iconChip(icon, 46));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(tidy(text(title, 24, DARK, true), 1));
        if (sub != null && !sub.isEmpty()) {
            TextView st = tidy(text(sub, 13.5f, MUTED, false), 1);
            st.setPadding(0, dp(2), 0, 0);
            texts.addView(st);
        }
        row.addView(texts);
        return row;
    }

    /** Dialog theme follows the app theme (white/black, crisp text). */
    private int dialogTheme() {
        return darkTheme ? R.style.Theme_TeleSpace_DialogDark
                : R.style.Theme_TeleSpace_Dialog;
    }

    /** Styled input for dialogs (same crisp field as the login screens). */
    private EditText dialogInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(DARK);
        e.setHintTextColor(MUTED);
        e.setBackground(roundStroke(CARD, LINE, 1.25f, 12));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setSingleLine(true);
        return e;
    }

    /** Keep long row text tidy: ellipsis instead of pushing/clipping. */
    private TextView tidy(TextView t, int maxLines) {
        t.setMaxLines(maxLines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private Button primaryButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(BUTTON_BLUE, 16));
        b.setLetterSpacing(0.02f);
        pressable(b);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        lp.topMargin = dp(18);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText input(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(17);
        e.setTextColor(DARK);
        e.setHintTextColor(MUTED);
        e.setInputType(inputType);
        e.setBackground(roundStroke(CARD, LINE, 1.25f, 14));
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        e.setMinHeight(dp(56));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        e.setLayoutParams(lp);
        return e;
    }

    private LinearLayout page() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(22), dp(28), dp(22), dp(22));
        return root;
    }

    private ImageView logoView(int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.mipmap.ic_launcher);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setBackground(roundStroke(Color.WHITE, Color.parseColor("#B9CFE2"), 1, Math.max(10, sizeDp / 4)));
        iv.setClipToOutline(true);
        iv.setElevation(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        iv.setLayoutParams(lp);
        return iv;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void showSplash(String msg) {
        LinearLayout root = page();
        root.setGravity(Gravity.CENTER);
        root.addView(logoView(110));
        TextView t = text("TeleSpace", 30, DARK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(16), 0, dp(6));
        root.addView(t);
        TextView m = text(msg, 15, MUTED, false);
        m.setGravity(Gravity.CENTER);
        root.addView(m);
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(22);
        pb.setLayoutParams(lp);
        root.addView(pb);
        TextView v = text("Version 1.4", 13, MUTED, false);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(18), 0, 0);
        root.addView(v);
        setContentView(root);
    }

    private void showFatal(String msg) {
        LinearLayout root = page();
        root.setGravity(Gravity.CENTER);
        root.addView(logoView(90));
        TextView t = text("TeleSpace", 26, DARK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(14), 0, dp(8));
        root.addView(t);
        TextView m = text(msg, 15, Color.parseColor("#C0392B"), false);
        m.setGravity(Gravity.CENTER);
        root.addView(m);
        setContentView(root);
    }

    // ---------------------------------------------------------- login screens

    private void showPhoneScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = page();
        scroll.addView(root);
        root.addView(logoView(96));
        TextView title = text("TeleSpace", 30, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(4));
        root.addView(title);
        TextView sub = text("Log in with your Telegram number", 15.5f, MUTED, true);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        if (BuildConfig.TELEGRAM_API_ID == 0 || BuildConfig.TELEGRAM_API_HASH.isEmpty()) {
            TextView warn = text("Login setup isn't complete yet. Please wait for a new version of the app.",
                    14, Color.parseColor("#C0392B"), false);
            warn.setGravity(Gravity.CENTER);
            warn.setPadding(0, dp(16), 0, 0);
            root.addView(warn);
        }

        // Country selector row
        LinearLayout countryRow = new LinearLayout(this);
        countryRow.setOrientation(LinearLayout.HORIZONTAL);
        countryRow.setGravity(Gravity.CENTER_VERTICAL);
        countryRow.setBackground(roundStroke(CARD, LINE, 1.25f, 14));
        countryRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crp.topMargin = dp(26);
        countryRow.setLayoutParams(crp);
        TextView countryLabel = text(selectedCountryName, 16, DARK, false);
        countryLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView codeLabel = text(selectedCountryCode + "  ▾", 16, ACCENT, true);
        countryRow.addView(countryLabel);
        countryRow.addView(codeLabel);
        countryRow.setOnClickListener(v -> showCountryPicker(countryLabel, codeLabel));
        root.addView(countryRow);

        EditText phone = input("Mobile number", InputType.TYPE_CLASS_PHONE);
        root.addView(phone);

        Button next = primaryButton("Next");
        next.setOnClickListener(v -> {
            String num = phone.getText().toString().replaceAll("[^0-9]", "");
            if (num.startsWith("0")) num = num.substring(1);
            if (num.length() < 6) { toast("Enter a valid mobile number"); return; }
            String full = selectedCountryCode + num;
            next.setEnabled(false);
            next.setText("Sending code…");
            TdApi.PhoneNumberAuthenticationSettings settings = new TdApi.PhoneNumberAuthenticationSettings();
            settings.allowFlashCall = false;
            settings.allowMissedCall = false;
            settings.allowSmsRetrieverApi = false;
            send(new TdApi.SetAuthenticationPhoneNumber(full, settings), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                next.setText("Next");
                if (isError(o)) toast("Login failed: " + errText(o));
            }));
        });
        root.addView(next);

        TextView note = text("A login code will be sent to your Telegram app.\nYour files stay in your own Telegram (Saved Messages).",
                13.5f, MUTED, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note);
        TextView v = text("TeleSpace  •  Version 1.4", 12.5f, MUTED, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(10), 0, 0);
        root.addView(v);
        setContentView(scroll);
    }

    private void showCountryPicker(TextView countryLabel, TextView codeLabel) {
        EditText search = dialogInput("Search country…");
        ListView list = new ListView(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,
                new ArrayList<>(java.util.Arrays.asList(Countries.LIST)));
        list.setAdapter(ad);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        box.addView(search);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));
        AlertDialog dialog = new AlertDialog.Builder(this, dialogTheme())
                .setTitle("Select country")
                .setView(box)
                .setNegativeButton("Close", null)
                .create();
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { ad.getFilter().filter(s); }
            public void afterTextChanged(android.text.Editable s) { }
        });
        list.setOnItemClickListener((parent, view, pos, id) -> {
            String item = ad.getItem(pos);
            if (item != null) {
                int i = item.lastIndexOf(' ');
                selectedCountryName = item.substring(0, i);
                selectedCountryCode = item.substring(i + 1);
                countryLabel.setText(selectedCountryName);
                codeLabel.setText(selectedCountryCode + "  ▾");
            }
            dialog.dismiss();
        });
        dialog.show();
    }

    private void showCodeScreen(String phoneNumber) {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text("Enter login code", 26, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text((phoneNumber == null || phoneNumber.isEmpty() ? "" : phoneNumber + " number ")
                + "Enter the code sent to Telegram", 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText code = input("Code", InputType.TYPE_CLASS_NUMBER);
        code.setGravity(Gravity.CENTER);
        code.setTextSize(24);
        root.addView(code);
        Button next = primaryButton("Log in");
        next.setOnClickListener(v -> {
            String c = code.getText().toString().trim();
            if (c.isEmpty()) { toast("Enter code"); return; }
            next.setEnabled(false);
            send(new TdApi.CheckAuthenticationCode(c), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                if (isError(o)) toast("Incorrect code: " + errText(o));
            }));
        });
        root.addView(next);
        Button resend = new Button(this);
        resend.setText("Resend code");
        resend.setTextColor(ACCENT);
        resend.setBackgroundColor(Color.TRANSPARENT);
        resend.setAllCaps(false);
        resend.setOnClickListener(v -> send(new TdApi.ResendAuthenticationCode(null),
                o -> runOnUiThread(() -> toast(isError(o) ? errText(o) : "Code resent"))));
        root.addView(resend);
        setContentView(root);
    }

    private void showPasswordScreen(String hint) {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text("Two-step password", 25, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text("Two-Step Verification is enabled on your Telegram account."
                + (hint != null && !hint.isEmpty() ? "\nHint: " + hint : ""), 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText pass = input("Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(pass);
        Button next = primaryButton("Log in");
        next.setOnClickListener(v -> {
            String p = pass.getText().toString();
            if (p.isEmpty()) { toast("Enter password"); return; }
            next.setEnabled(false);
            send(new TdApi.CheckAuthenticationPassword(p), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                if (isError(o)) toast("Incorrect password: " + errText(o));
            }));
        });
        root.addView(next);
        setContentView(root);
    }

    private void showRegisterScreen() {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text("New Telegram account", 24, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        EditText first = input("Name", InputType.TYPE_CLASS_TEXT);
        root.addView(first);
        EditText last = input("Last name (optional)", InputType.TYPE_CLASS_TEXT);
        root.addView(last);
        Button next = primaryButton("Create account");
        next.setOnClickListener(v -> {
            if (first.getText().toString().trim().isEmpty()) { toast("Enter name"); return; }
            send(new TdApi.RegisterUser(first.getText().toString().trim(),
                    last.getText().toString().trim(), false),
                    o -> runOnUiThread(() -> { if (isError(o)) toast(errText(o)); }));
        });
        root.addView(next);
        setContentView(root);
    }

    private void showEmailScreen(boolean codeStep) {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text(codeStep ? "Enter email code" : "Enter email", 25, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text("Telegram wants to verify your email", 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText field = input(codeStep ? "Code sent to email" : "Email address",
                codeStep ? InputType.TYPE_CLASS_NUMBER
                        : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        root.addView(field);
        Button next = primaryButton("Next");
        next.setOnClickListener(v -> {
            String val = field.getText().toString().trim();
            if (val.isEmpty()) { toast("Enter your details"); return; }
            TdApi.Function<?> fn = codeStep
                    ? new TdApi.CheckAuthenticationEmailCode(new TdApi.EmailAddressAuthenticationCode(val))
                    : new TdApi.SetAuthenticationEmailAddress(val);
            send(fn, o -> runOnUiThread(() -> { if (isError(o)) toast(errText(o)); }));
        });
        root.addView(next);
        setContentView(root);
    }

    // ------------------------------------------------------------------ home
    // TeleSpace full UI: Home / Internal Storage / Cloud / Tools + Premium.

    private static final int REQ_PERMS = 71;
    private static final int REQ_PICK_FOLDER_TREE = 72;
    private static final int REQ_VERSION_FILE = 73;
    private static final int REQ_ZIP_PICK = 74;
    private static final int REQ_EXTRACT_PICK = 75;

    private String currentTab = "home";
    private boolean settingsOpen = false;
    private boolean indexRebuilding = false;
    private FrameLayout contentBox;
    private LinearLayout navBar;
    private Runnable backAction = null;
    private boolean appUnlocked = false;
    private boolean vaultUnlocked = false;
    private String cloudFilter = "All";
    private String cloudSearch = "";
    private File localDir = null;
    private boolean showHidden = false;
    private DriveItem versionTarget = null;
    private volatile boolean backupRunning = false;
    private volatile boolean backupCancel = false;
    private final Map<Integer, Long> fileProgress = new HashMap<>();
    private final List<DriveItem> folderItems = new ArrayList<>();
    private Folder openFolder = null;

    static final class Folder {
        String name; int color; long chatId; String chatTitle = ""; String type = "folder";
        Folder(String n, int c) { name = n; color = c; }
    }

    private SharedPreferences prefs() { return getSharedPreferences("telespace", MODE_PRIVATE); }

    private void applyTheme() {
        String mode = prefs().getString("theme_mode",
                prefs().getBoolean("dark", false) ? "dark" : "light");
        if ("system".equals(mode)) {
            darkTheme = (getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        } else {
            darkTheme = "dark".equals(mode);
        }
        // Dynamic Colors: Android 12+ system accent when the user turns it on.
        BLUE = BRAND_BLUE;
        if (prefs().getBoolean("dynamic_colors", false) && Build.VERSION.SDK_INT >= 31) {
            try { BLUE = getColor(android.R.color.system_accent1_500); }
            catch (Exception ignored) { BLUE = BRAND_BLUE; }
        }
        if (darkTheme) {
            BG = Color.BLACK; CARD = Color.parseColor("#12161B");
            DARK = Color.parseColor("#FFFFFF"); MUTED = Color.parseColor("#D9E2EC");
            LINE = Color.parseColor("#33424F");
            ACCENT = Color.parseColor("#63C7F7");
        } else {
            BG = Color.WHITE; CARD = Color.WHITE;
            DARK = Color.BLACK; MUTED = Color.parseColor("#1A1A1A");
            LINE = Color.parseColor("#B9CFE2");
            ACCENT = Color.parseColor("#0A6EA8");
        }
        if (prefs().getBoolean("dynamic_colors", false) && Build.VERSION.SDK_INT >= 31) {
            ACCENT = BLUE;
        }
        try {
            getWindow().setStatusBarColor(BUTTON_BLUE);
            getWindow().setNavigationBarColor(BG);
        } catch (Exception ignored) { }
    }

    private boolean animationsOn() { return prefs().getBoolean("animations", true); }

    private void animateIn(View v) {
        if (v == null || !animationsOn()) return;
        v.setTranslationY(dp(10));
        v.animate().translationY(0f).setDuration(180).start();
    }

    /** File name as shown in lists — honours Show File Extensions. */
    private String displayName(String name) {
        if (name == null) return "";
        if (prefs().getBoolean("show_extensions", true)) return name;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private boolean confirmDeleteOn() {
        return prefs().getBoolean("confirm_delete", true);
    }

    private boolean useRecycleBin() {
        return prefs().getBoolean("use_recycle_bin", true);
    }

    private boolean onWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) {
            return false;
        }
    }

    private String greeting() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 5) return "Good Night";
        if (h < 12) return "Good Morning";
        if (h < 17) return "Good Afternoon";
        if (h < 20) return "Good Evening";
        return "Good Night";
    }

    private String myName() {
        if (me == null) return "TeleSpace";
        String n = ((me.firstName == null ? "" : me.firstName) + " "
                + (me.lastName == null ? "" : me.lastName)).trim();
        return n.isEmpty() ? "TeleSpace" : n;
    }

    private void showHome() {
        homeShown = true;
        applyTheme();
        if (prefs().getBoolean("applock", false) && !appUnlocked) { showAppLock(); return; }
        buildShell();
        loadProfilePhoto();
        loadFiles(true);
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        contentBox = new FrameLayout(this);
        contentBox.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(contentBox);
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackground(roundStroke(CARD, LINE, 1.25f, 0));
        navBar.setPadding(dp(6), dp(6), dp(6), dp(8));
        root.addView(navBar);
        setContentView(root);
        buildNav();
        showTab(currentTab);
    }

    private void buildNav() {
        if (navBar == null) return;
        navBar.removeAllViews();
        navBar.setBackground(roundStroke(CARD, LINE, 1, 0));
        navBar.setElevation(0);
        String[][] tabs = {{"home", "Home"}, {"internal", "Internal"},
                {"cloud", "Cloud"}, {"tools", "Tools"}};
        for (String[] t : tabs) {
            boolean active = t[0].equals(currentTab);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(dp(4), dp(2), dp(4), dp(2));
            cell.setLayoutParams(clp);
            cell.setPadding(0, dp(7), 0, dp(6));
            if (active) {
                cell.setBackground(round(BUTTON_BLUE, 20));
                cell.setElevation(0);
            } else {
                cell.setBackground(round(Color.TRANSPARENT, 20));
            }
            pressable(cell);
            NavIconView icon = new NavIconView(this, t[0],
                    active ? Color.WHITE : MUTED, active);
            icon.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
            cell.addView(icon);
            TextView label = text(t[1], 12.5f, active ? Color.WHITE : MUTED, true);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(3), 0, 0);
            cell.addView(label);
            cell.setOnClickListener(v -> {
                if (animationsOn()) {
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90)
                            .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(140).start()).start();
                }
                currentTab = t[0];
                backAction = null;
                openFolder = null;
                settingsOpen = false;
                buildNav();
                showTab(currentTab);
            });
            navBar.addView(cell);
            if (active && animationsOn()) {
                cell.setScaleX(0.94f); cell.setScaleY(0.94f);
                cell.animate().scaleX(1f).scaleY(1f).setDuration(200).start();
            }
        }
    }

    /** Hand-drawn bottom-tab icons (home / storage / cloud / tools). */
    static final class NavIconView extends View {
        private final String kind;
        private final int color;
        private final boolean filled;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        NavIconView(android.content.Context ctx, String kind, int color, boolean filled) {
            super(ctx);
            this.kind = kind;
            this.color = color;
            this.filled = filled;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float u = Math.min(w, h) / 24f;
            paint.setColor(color);
            paint.setStrokeWidth(2.15f * u);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(filled ? Paint.Style.FILL : Paint.Style.STROKE);
            android.graphics.Path path = new android.graphics.Path();
            switch (kind) {
                case "internal": // storage / folder-drive
                    path.moveTo(3 * u, 7 * u);
                    path.lineTo(9 * u, 7 * u);
                    path.lineTo(11 * u, 9.5f * u);
                    path.lineTo(21 * u, 9.5f * u);
                    path.lineTo(21 * u, 19 * u);
                    path.lineTo(3 * u, 19 * u);
                    path.close();
                    canvas.drawPath(path, paint);
                    if (!filled) canvas.drawLine(3 * u, 12.5f * u, 21 * u, 12.5f * u, paint);
                    break;
                case "cloud":
                    path.moveTo(7 * u, 18.5f * u);
                    path.cubicTo(4 * u, 18.5f * u, 2.5f * u, 16.5f * u, 2.5f * u, 14.5f * u);
                    path.cubicTo(2.5f * u, 12.3f * u, 4.2f * u, 10.8f * u, 6.2f * u, 10.4f * u);
                    path.cubicTo(7 * u, 7.6f * u, 9.4f * u, 5.5f * u, 12.4f * u, 5.5f * u);
                    path.cubicTo(15.6f * u, 5.5f * u, 18.2f * u, 7.8f * u, 18.6f * u, 10.8f * u);
                    path.cubicTo(20.2f * u, 11.4f * u, 21.5f * u, 12.8f * u, 21.5f * u, 14.7f * u);
                    path.cubicTo(21.5f * u, 16.9f * u, 19.8f * u, 18.5f * u, 17.6f * u, 18.5f * u);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case "tools": // wrench
                    path.moveTo(15.5f * u, 4.5f * u);
                    path.cubicTo(13.8f * u, 5.2f * u, 12.8f * u, 7 * u, 13.2f * u, 8.8f * u);
                    path.lineTo(5.2f * u, 16.8f * u);
                    path.cubicTo(4.2f * u, 17.8f * u, 4.2f * u, 19.3f * u, 5.2f * u, 20.2f * u);
                    path.cubicTo(6.1f * u, 21.1f * u, 7.6f * u, 21.1f * u, 8.6f * u, 20.1f * u);
                    path.lineTo(16.6f * u, 12.1f * u);
                    path.cubicTo(18.4f * u, 12.5f * u, 20.2f * u, 11.5f * u, 20.9f * u, 9.8f * u);
                    path.lineTo(17.4f * u, 12.6f * u);
                    path.lineTo(14.6f * u, 11.2f * u);
                    path.lineTo(13.2f * u, 8.4f * u);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                default: // home
                    path.moveTo(12 * u, 3.5f * u);
                    path.lineTo(21 * u, 11 * u);
                    path.lineTo(18.6f * u, 11 * u);
                    path.lineTo(18.6f * u, 20.5f * u);
                    path.lineTo(14.6f * u, 20.5f * u);
                    path.lineTo(14.6f * u, 14.8f * u);
                    path.lineTo(9.4f * u, 14.8f * u);
                    path.lineTo(9.4f * u, 20.5f * u);
                    path.lineTo(5.4f * u, 20.5f * u);
                    path.lineTo(5.4f * u, 11 * u);
                    path.lineTo(3 * u, 11 * u);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
            }
        }
    }

    private void showTab(String tab) {
        if (contentBox == null) return;
        contentBox.removeAllViews();
        View v;
        switch (tab) {
            case "internal": v = buildInternal(); break;
            case "cloud": v = buildCloud(); break;
            case "tools": v = buildTools(); break;
            default: v = buildHomeTab(); break;
        }
        contentBox.addView(v);
        animateIn(v);
    }

    private void showSubScreen(View v, Runnable back) {
        backAction = back;
        contentBox.removeAllViews();
        contentBox.addView(v);
        animateIn(v);
    }

    private ScrollView scrollPage(LinearLayout col) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(16), dp(18), dp(24));
        sv.addView(col);
        return sv;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundStroke(CARD, LINE, 1.25f, 20));
        c.setElevation(0);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout sectionHeader(String title, String action, Runnable onAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(22);
        row.setLayoutParams(lp);
        String shown = title;
        int sp = title.indexOf(' ');
        if (sp > 0 && glyphKind(title.substring(0, sp)) != null) {
            row.addView(iconChip(title.substring(0, sp), 34));
            shown = title.substring(sp + 1);
        }
        TextView t = tidy(text(shown, 18.5f, DARK, true), 1);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(10);
        t.setLayoutParams(tlp);
        row.addView(t);
        if (action != null) {
            TextView a = tidy(text(action, 14.5f, ACCENT, true), 1);
            a.setPadding(dp(10), dp(6), dp(4), dp(6));
            if (onAction != null) a.setOnClickListener(v -> onAction.run());
            row.addView(a);
        }
        return row;
    }

    // One item per full-width row/line — never two or more per line, no grid
    // (Khalilur's rule for Library, Internal Storage and menu lists).
    // Cloud folders may stay folder-shaped/grid.
    private LinearLayout menuRow(String icon, String title, String sub, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(11), dp(4), dp(11));
        row.addView(iconChip(icon, 48));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(tidy(text(title, 16, DARK, true), 1));
        if (sub != null && !sub.isEmpty()) {
            TextView st = tidy(text(sub, 13.5f, MUTED, false), 2);
            st.setPadding(0, dp(2), 0, 0);
            texts.addView(st);
        }
        row.addView(texts);
        if (onClick != null) {
            row.addView(text("›", 24, ACCENT, true));
            pressable(row);
            row.setOnClickListener(v -> onClick.run());
        }
        return row;
    }

    // Compact row for Tools list — smaller text, still readable (Khalilur)
    private LinearLayout compactMenuRow(String icon, String title, String sub, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        row.addView(iconChip(icon, 40));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(10);
        texts.setLayoutParams(tp);
        texts.addView(tidy(text(title, 14.5f, DARK, true), 1));
        if (sub != null && !sub.isEmpty()) {
            TextView st = tidy(text(sub, 12.5f, MUTED, false), 2);
            st.setPadding(0, dp(2), 0, 0);
            texts.addView(st);
        }
        row.addView(texts);
        if (onClick != null) {
            row.addView(text("›", 20, ACCENT, true));
            pressable(row);
            row.setOnClickListener(v -> onClick.run());
        }
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1.25f)));
        return v;
    }

    // ------------------------------------------------------------- Home tab

    private View buildHomeTab() {
        LinearLayout col = new LinearLayout(this);

        // Header: greeting + name on the left, profile picture at the far
        // right, fully inside the screen (Khalilur, 2026-12-22). The page
        // column's 18dp side padding gives the avatar a small even gap from
        // the right edge; no negative margin (that pushed half the avatar
        // off-screen in v1.2). Tapping it opens Settings.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        greetingView = text(greeting(), 15, MUTED, true);
        titles.addView(greetingView);
        nameView = text(myName(), 24, DARK, true);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(nameView);
        header.addView(titles);
        FrameLayout avatarBox = new FrameLayout(this);
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(dp(64), dp(64));
        abp.leftMargin = dp(10);
        abp.rightMargin = 0;
        avatarBox.setLayoutParams(abp);
        // Designed frame around the profile picture (Khalilur, 2026-12-26):
        // a clean blue gradient ring flush around the avatar with a thin
        // white separation line. Frame only — no settings gear/badge
        // peeking out behind or below the avatar. Tapping the framed
        // profile still opens Settings.
        View avatarFrame = new View(this);
        GradientDrawable ring = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#0D74B2"), BRAND_BLUE,
                        Color.parseColor("#7ED3F7")});
        ring.setShape(GradientDrawable.OVAL);
        avatarFrame.setBackground(ring);
        avatarBox.addView(avatarFrame, new FrameLayout.LayoutParams(
                dp(62), dp(62), Gravity.CENTER));
        profileView = new ImageView(this);
        profileView.setImageResource(R.mipmap.ic_launcher);
        profileView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        profileView.setBackground(roundStroke(Color.WHITE, Color.WHITE, 2.5f, 28));
        profileView.setClipToOutline(true);
        profileView.setElevation(0);
        // avatar centred inside its frame, fully inside the screen edge
        avatarBox.addView(profileView, new FrameLayout.LayoutParams(
                dp(55), dp(55), Gravity.CENTER));
        View dot = new View(this);
        dot.setBackground(roundStroke(GREEN, Color.WHITE, 2, 7));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                dp(15), dp(15), Gravity.TOP | Gravity.END);
        dlp.topMargin = dp(2);
        dlp.rightMargin = dp(2);
        avatarBox.addView(dot, dlp);
                avatarBox.setContentDescription("Settings");
        pressable(avatarBox);
        avatarBox.setOnClickListener(v -> {
            if (animationsOn()) {
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(140).start()).start();
            }
            openSettings();
        });
        header.addView(avatarBox);
        col.addView(header);
        loadProfilePhoto();

        // Search files / photos / people / anything
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundStroke(CARD, LINE, 1.25f, 18));
        searchBox.setPadding(dp(16), dp(4), dp(6), dp(4));
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sbp.topMargin = dp(16);
        searchBox.setLayoutParams(sbp);
        GlyphView searchIcon = new GlyphView(this, "search", ACCENT);
        searchBox.addView(searchIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        EditText search = new EditText(this);
        search.setHint("Search files, photos…");
        search.setTextSize(15.5f);
        search.setTextColor(DARK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setSingleLine(true);
        search.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(search);
        Button searchBtn = smallButton("Search");
        searchBtn.setOnClickListener(v -> globalSearch(search.getText().toString().trim()));
        searchBox.addView(searchBtn);
        col.addView(searchBox);

        // Big oval Telegram Cloud card (Muslim Path running-time style border).
        // Theme rule (Khalilur, settled 2026-12-26 after seeing the mockups):
        // the Telegram Cloud card is the OPPOSITE of the theme — in the
        // white theme the middle card is BLACK with white text ("হোয়াইট
        // থিমে মাঝখানের টেলিগ্রাম ক্লাউডের জায়গাটা ব্ল্যাক থাকবে"), and in
        // the black theme that area stays WHITE with black text ("না ব্ল্যাক
        // থিমে ওই জায়গাটা সাদা থাকবে"). Blue border in both themes.
        LinearLayout cloud = new LinearLayout(this);
        cloud.setOrientation(LinearLayout.VERTICAL);
        cloud.setGravity(Gravity.CENTER);
        GradientDrawable oval = roundStroke(
                darkTheme ? Color.WHITE : Color.BLACK, BUTTON_BLUE, 2, 36);
        cloud.setBackground(oval);
        cloud.setPadding(dp(24), dp(22), dp(24), dp(20));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(18);
        cloud.setLayoutParams(cp);
        cloud.addView(logoView(64));
        TextView cloudTitle = text("Telegram Cloud", 25,
                darkTheme ? Color.BLACK : Color.WHITE, true);
        cloudTitle.setGravity(Gravity.CENTER);
        cloudTitle.setPadding(0, dp(8), 0, dp(2));
        cloud.addView(cloudTitle);
        cloudStatsView = text(cloudStatsText(), 14.5f,
                Color.parseColor(darkTheme ? "#1A1A1A" : "#E8EEF4"), true);
        cloudStatsView.setGravity(Gravity.CENTER);
        cloud.addView(cloudStatsView);
        TextView folderSummary = text(folderSummaryText(), 13.5f,
                Color.parseColor(darkTheme ? "#1A1A1A" : "#D9E2EC"), false);
        folderSummary.setGravity(Gravity.CENTER);
        folderSummary.setPadding(0, dp(4), 0, 0);
        cloud.addView(folderSummary);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(16);
        actions.setLayoutParams(ap);
        actions.addView(cloudAction("⬆️", "Upload", v -> pickFiles(null)));
        actions.addView(cloudAction("📁", "Folder", v -> { currentTab = "cloud"; buildNav(); showTab("cloud"); }));
        actions.addView(cloudAction("🔄", "Sync", v -> { toast("Syncing…"); loadFiles(true); }));
        cloud.addView(actions);
        col.addView(cloud);

        // Folders (unlimited, coloured)
        col.addView(sectionHeader("📁 Folders", "＋ New Folder", this::createFolderDialog));
        LinearLayout folderCard = card();
        folderCard.setPadding(dp(10), dp(6), dp(10), dp(6));
        List<Folder> fs = folders();
        if (fs.isEmpty()) {
            TextView e = text("No folders yet — create as many folders as you like, each with its own color.", 14, MUTED, false);
            e.setPadding(dp(8), dp(12), dp(8), dp(12));
            folderCard.addView(e);
        }
        for (int i = 0; i < fs.size(); i++) {
            if (i > 0) folderCard.addView(divider());
            folderCard.addView(folderRow(fs.get(i)));
        }
        col.addView(folderCard);

        // Private Vault
        col.addView(sectionHeader("🔐 Private Vault", null, null));
        LinearLayout vaultCard = card();
        vaultCard.setPadding(dp(10), dp(6), dp(10), dp(6));
        vaultCard.addView(menuRow("🔒", "Private Vault",
                prefs().contains("vault_pin") ? "Unlock with PIN — your private files are here" : "Set PIN for the first time",
                this::openVault));
        col.addView(vaultCard);

        // Library — each option on its own separate full-width row/line,
        // never two or more per line (Khalilur's rule)
        col.addView(sectionHeader("📚 Library", null, null));
        LinearLayout lib = card();
        lib.setPadding(dp(10), dp(6), dp(10), dp(6));
        int mediaCount = 0, musicCount = 0, starredCount = 0;
        for (DriveItem it : allItems) {
            if (it.vault || it.trash) continue;
            if ("Photos".equals(it.kind) || "Videos".equals(it.kind)) mediaCount++;
            if ("Audio".equals(it.kind)) musicCount++;
            if (it.starred) starredCount++;
        }
        lib.addView(menuRow("🖼️", "Photos & Videos",
                "Cloud photos & videos  •  " + mediaCount + " items", () -> openLibrary("media")));
        lib.addView(divider());
        lib.addView(menuRow("🎵", "Music",
                "Cloud audio and music  •  " + musicCount + " items", () -> openLibrary("music")));
        lib.addView(divider());
        lib.addView(menuRow("👥", "People", "People from your Telegram chats and their media", this::openPeople));
        lib.addView(divider());
        lib.addView(menuRow("⭐", "Starred",
                "Starred files  •  " + starredCount + " items", () -> openLibrary("starred")));
        lib.addView(divider());
        lib.addView(menuRow("✨", "Smart Albums", "Auto albums by date and type", this::openSmartAlbums));
        lib.addView(divider());
        lib.addView(menuRow("📌", "Offline Pins", "Opens without internet", this::openPins));
        col.addView(lib);

        // On this device
        col.addView(sectionHeader("📱 On this device", null, null));
        LinearLayout dev = card();
        TextView devStats = text("Counting…", 14, MUTED, false);
        dev.addView(devStats);
        col.addView(dev);
        scanDeviceCounts(devStats);

        // Phone storage
        col.addView(sectionHeader("💾 Phone Storage", null, null));
        LinearLayout storage = card();
        storage.addView(storageBarView());
        col.addView(storage);

        // Premium
        col.addView(sectionHeader("👑 TeleSpace Premium", null, null));
        LinearLayout prem = card();
        prem.setPadding(dp(10), dp(6), dp(10), dp(6));
        prem.addView(menuRow("📲", "Backup your entire phone",
                "Back up your whole phone, including WhatsApp, to Telegram cloud", this::openFullBackup));
        prem.addView(divider());
        prem.addView(menuRow("♻️", "Auto Backup",
                "Selected folders back up automatically", this::openAutoBackup));
        prem.addView(divider());
        prem.addView(menuRow("📊", "Storage Insights", "What's using your storage", this::openInsights));
        prem.addView(divider());
        prem.addView(menuRow("🔁", "Transfer Queue", "Upload/download status", this::openTransfers));
        col.addView(prem);

        TextView footer = text("TeleSpace Cloud  •  Version 1.4", 12.5f, MUTED, true);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(22), 0, 0);
        col.addView(footer);
        return scrollPage(col);
    }

    private LinearLayout cloudAction(String icon, String label, View.OnClickListener click) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        cell.addView(iconChip(icon, 54, BUTTON_BLUE, Color.WHITE));
        // Label sits on the Telegram Cloud card, whose colour is the
        // opposite of the theme — so is the label.
        TextView lb = text(label, 14,
                darkTheme ? Color.BLACK : Color.WHITE, true);
        lb.setGravity(Gravity.CENTER);
        lb.setPadding(0, dp(6), 0, 0);
        cell.addView(lb);
        pressable(cell);
        cell.setOnClickListener(click);
        return cell;
    }

    private Button smallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14.5f);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(BUTTON_BLUE, 12));
        b.setLetterSpacing(0.02f);
        pressable(b);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setMinWidth(dp(84));
        b.setAllCaps(false);
        b.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42)));
        return b;
    }

    private String cloudStatsText() {
        long total = 0; int count = 0;
        for (DriveItem it : allItems) if (!it.vault && !it.trash) { total += Math.max(0, it.size); count++; }
        String limit = me != null && me.isPremium ? "Up to 4 GB per file (Premium)"
                : "Up to 2 GB per file";
        return count + " files  •  Total " + humanSize(total) + "\n" + limit + "  •  Saved in Saved Messages";
    }

    private String folderSummaryText() {
        List<Folder> fs = folders();
        if (fs.isEmpty()) return "Folder: none yet";
        StringBuilder sb = new StringBuilder();
        for (Folder f : fs) {
            int n = 0;
            for (DriveItem it : allItems) if (f.name.equals(it.folder) && !it.trash && !it.vault) n++;
            if (sb.length() > 0) sb.append("  •  ");
            sb.append(f.name).append(" (").append(n).append(")");
            if (sb.length() > 90) { sb.append(" …"); break; }
        }
        return sb.toString();
    }

    private void updateCloudStats() {
        if (cloudStatsView != null) cloudStatsView.setText(cloudStatsText());
    }

    // ------------------------------------------------------------- folders

    private static final int[] FOLDER_COLORS = {
            0xFF2AABEE, 0xFF31C453, 0xFFFF9500, 0xFFFF3B30, 0xFFAF52DE,
            0xFFFF2D92, 0xFF00C7BE, 0xFFFFCC00, 0xFF5856D6, 0xFF8E8E93};

    private List<Folder> folders() {
        List<Folder> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs().getString("folders_json", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Folder f = new Folder(o.optString("name"), o.optInt("color", FOLDER_COLORS[0]));
                f.chatId = o.optLong("chatId", 0);
                f.chatTitle = o.optString("chatTitle", "");
                f.type = o.optString("type", "folder");
                if (!f.name.isEmpty()) list.add(f);
            }
        } catch (Exception ignored) { }
        // migrate old plain folder names
        if (list.isEmpty()) {
            Set<String> old = prefs().getStringSet("folders", new LinkedHashSet<>());
            int i = 0;
            for (String n : old) list.add(new Folder(n, FOLDER_COLORS[i++ % FOLDER_COLORS.length]));
            if (!list.isEmpty()) saveFolders(list);
        }
        return list;
    }

    private void saveFolders(List<Folder> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Folder f : list) {
                JSONObject o = new JSONObject();
                o.put("name", f.name); o.put("color", f.color);
                o.put("chatId", f.chatId); o.put("chatTitle", f.chatTitle); o.put("type", f.type);
                arr.put(o);
            }
            prefs().edit().putString("folders_json", arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private Folder folderByName(String name) {
        for (Folder f : folders()) if (f.name.equals(name)) return f;
        return null;
    }

    private LinearLayout folderRow(Folder f) {
        int n = 0; long size = 0;
        for (DriveItem it : allItems) if (f.name.equals(it.folder)) { n++; size += Math.max(0, it.size); }
        String sub = f.chatId != 0
                ? ("group".equals(f.type) ? "Group: " : "Channel: ") + f.chatTitle
                : n + " files  •  " + humanSize(size);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(11), dp(6), dp(11));
        row.addView(iconChip("📁", 50, f.color, Color.WHITE));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(tidy(text(f.name, 16, DARK, true), 1));
        TextView fsub = tidy(text(sub, 13.5f, MUTED, false), 1);
        fsub.setPadding(0, dp(2), 0, 0);
        texts.addView(fsub);
        row.addView(texts);
        TextView more = text("⋯", 22, ACCENT, true);
        more.setPadding(dp(12), dp(8), dp(6), dp(8));
        more.setOnClickListener(v -> folderOptions(f));
        row.addView(more);
        pressable(row);
        row.setOnClickListener(v -> openFolderView(f));
        return row;
    }

    private void folderOptions(Folder f) {
        String[] opts = {"Open", "Change color", "Rename", "Upload to folder", "Delete folder"};
        new AlertDialog.Builder(this, dialogTheme()).setTitle(f.name)
                .setItems(opts, (d, w) -> {
                    if (w == 0) openFolderView(f);
                    else if (w == 1) pickFolderColor(f, null);
                    else if (w == 2) renameFolder(f);
                    else if (w == 3) pickFiles(f);
                    else deleteFolder(f);
                }).show();
    }

    private void pickFolderColor(Folder f, Runnable after) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(20), dp(14), dp(20), dp(10));
        AlertDialog[] holder = new AlertDialog[1];
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            for (int c = 0; c < 5; c++) {
                int color = FOLDER_COLORS[r * 5 + c];
                View sw = new View(this);
                sw.setBackground(roundStroke(color, color == f.color ? DARK : color, color == f.color ? 3 : 1, 24));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                sw.setLayoutParams(lp);
                sw.setOnClickListener(v -> {
                    f.color = color;
                    List<Folder> list = folders();
                    for (Folder x : list) if (x.name.equals(f.name)) x.color = color;
                    saveFolders(list);
                    if (holder[0] != null) holder[0].dismiss();
                    if (after != null) after.run(); else showTab(currentTab);
                });
                row.addView(sw);
            }
            grid.addView(row);
        }
        holder[0] = new AlertDialog.Builder(this, dialogTheme()).setTitle("Choose folder color")
                .setView(grid).setNegativeButton("Cancel", null).create();
        holder[0].show();
    }

    private void renameFolder(Folder f) {
        EditText name = dialogInput("");
        name.setText(f.name);
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Rename folder").setView(name)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty() || n.equals(f.name)) return;
                    if (folderByName(n) != null) { toast("A folder with this name already exists"); return; }
                    List<Folder> list = folders();
                    for (Folder x : list) if (x.name.equals(f.name)) x.name = n;
                    saveFolders(list);
                    for (DriveItem it : allItems) if (f.name.equals(it.folder)) {
                        it.folder = n;
                        editCaption(it);
                    }
                    toast("Renamed");
                    showTab(currentTab);
                }).setNegativeButton("Cancel", null).show();
    }

    private void deleteFolder(Folder f) {
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Delete folder?")
                .setMessage("“" + f.name + "” folder will be removed from the list, but the files inside will stay in the cloud.")
                .setPositiveButton("Delete", (d, w) -> {
                    List<Folder> list = folders();
                    list.removeIf(x -> x.name.equals(f.name));
                    saveFolders(list);
                    showTab(currentTab);
                }).setNegativeButton("Cancel", null).show();
    }

    private void createFolderDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        EditText name = dialogInput("Folder name");
        box.addView(name);
        TextView note = text("Create as many folders as you like. Give each one its own color.\nYou can also link a folder to a Telegram group or channel — files will then go to and come from that group/channel.",
                13, MUTED, false);
        note.setPadding(0, dp(10), 0, 0);
        box.addView(note);
        new AlertDialog.Builder(this, dialogTheme()).setTitle("New folder").setView(box)
                .setPositiveButton("General folder", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (!validNewFolder(n)) return;
                    Folder f = new Folder(n, FOLDER_COLORS[folders().size() % FOLDER_COLORS.length]);
                    List<Folder> list = folders(); list.add(f); saveFolders(list);
                    pickFolderColor(f, () -> { toast("Folder created: " + n); showTab(currentTab); });
                })
                .setNeutralButton("Linked to group", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (validNewFolder(n)) pickLinkChat(n, "group");
                })
                .setNegativeButton("Linked to channel", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (validNewFolder(n)) pickLinkChat(n, "channel");
                }).show();
    }

    private boolean validNewFolder(String n) {
        if (n.isEmpty()) { toast("Enter folder name"); return false; }
        if (folderByName(n) != null) { toast("A folder with this name already exists"); return false; }
        return true;
    }

    private void pickLinkChat(String folderName, String type) {
        toast("Loading chat list…");
        send(new TdApi.GetChats(new TdApi.ChatListMain(), 200), o -> {
            if (isError(o)) { runOnUiThread(() -> toast(errText(o))); return; }
            long[] ids = ((TdApi.Chats) o).chatIds;
            List<Folder> found = new ArrayList<>();
            if (ids == null || ids.length == 0) {
                runOnUiThread(() -> toast("No chats found"));
                return;
            }
            int[] remaining = {ids.length};
            for (long id : ids) {
                send(new TdApi.GetChat(id), o2 -> {
                    synchronized (found) {
                        if (o2 instanceof TdApi.Chat) {
                            TdApi.Chat chat = (TdApi.Chat) o2;
                            boolean isChannel = chat.type instanceof TdApi.ChatTypeSupergroup
                                    && ((TdApi.ChatTypeSupergroup) chat.type).isChannel;
                            boolean isGroup = chat.type instanceof TdApi.ChatTypeBasicGroup
                                    || (chat.type instanceof TdApi.ChatTypeSupergroup && !isChannel);
                            if (("channel".equals(type) && isChannel) || ("group".equals(type) && isGroup)) {
                                Folder f = new Folder(chat.title == null ? "Chat" : chat.title, BLUE);
                                f.chatId = chat.id; f.chatTitle = f.name; f.type = type;
                                found.add(f);
                            }
                        }
                        if (--remaining[0] == 0) {
                            runOnUiThread(() -> showLinkChatPicker(folderName, type, found));
                        }
                    }
                });
            }
        });
    }

    private void showLinkChatPicker(String folderName, String type, List<Folder> chats) {
        if (chats.isEmpty()) {
            toast("channel".equals(type) ? "No channels found" : "No groups found");
            return;
        }
        String[] names = new String[chats.size()];
        for (int i = 0; i < chats.size(); i++) names[i] = ("channel".equals(type) ? "Channel: " : "Group: ") + chats.get(i).chatTitle;
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("channel".equals(type) ? "Choose a channel" : "Choose a group")
                .setItems(names, (d, w) -> {
                    Folder f = new Folder(folderName, FOLDER_COLORS[folders().size() % FOLDER_COLORS.length]);
                    f.chatId = chats.get(w).chatId;
                    f.chatTitle = chats.get(w).chatTitle;
                    f.type = type;
                    List<Folder> list = folders(); list.add(f); saveFolders(list);
                    pickFolderColor(f, () -> { toast("Folder added: " + f.chatTitle); showTab(currentTab); });
                }).setNegativeButton("Cancel", null).show();
    }

    private void openFolderView(Folder f) {
        openFolder = f;
        LinearLayout col = new LinearLayout(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("←", 26, ACCENT, true);
        back.setPadding(0, dp(4), dp(14), dp(4));
        back.setOnClickListener(v -> { openFolder = null; showTab(currentTab); });
        head.addView(back);
        head.addView(iconChip("📁", 50, f.color, Color.WHITE));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(text(f.name, 21, DARK, true));
        texts.addView(text(f.chatId != 0
                ? ("group".equals(f.type) ? "Group: " : "Channel: ") + f.chatTitle
                : "Telegram Cloud folder", 13, MUTED, false));
        head.addView(texts);
        col.addView(head);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(16);
        btns.setLayoutParams(bp);
        Button up = smallButton("Upload");
        up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(46), 1f));
        up.setOnClickListener(v -> pickFiles(f));
        btns.addView(up);
        Button sync = smallButton("Sync");
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        sp.leftMargin = dp(10);
        sync.setLayoutParams(sp);
        sync.setOnClickListener(v -> openFolderView(f));
        btns.addView(sync);
        col.addView(btns);

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);
        showSubScreen(scrollPage(col), () -> { openFolder = null; showTab(currentTab); });

        if (f.chatId != 0) {
            listBox.addView(loadingText());
            loadChatItems(f.chatId, items -> {
                folderItems.clear(); folderItems.addAll(items);
                fillItemList(listBox, items, "No files in this folder yet.");
            });
        } else {
            List<DriveItem> items = new ArrayList<>();
            for (DriveItem it : allItems) if (f.name.equals(it.folder) && !it.vault && !it.trash) items.add(it);
            fillItemList(listBox, items, "No files in this folder yet. Upload above.");
        }
    }

    private TextView loadingText() {
        TextView t = text("Loading…", 15.5f, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(30), 0, dp(10));
        return t;
    }

    private void loadChatItems(long chatId, java.util.function.Consumer<List<DriveItem>> done) {
        send(new TdApi.GetChatHistory(chatId, 0, 0, 80, false), o -> runOnUiThread(() -> {
            List<DriveItem> items = new ArrayList<>();
            if (o instanceof TdApi.Messages) {
                TdApi.Messages msgs = (TdApi.Messages) o;
                if (msgs.messages != null) for (TdApi.Message m : msgs.messages) {
                    DriveItem it = toItem(m);
                    if (it != null) { it.chatId = chatId; items.add(it); }
                }
            } else if (isError(o)) toast(errText(o));
            done.accept(items);
        }));
    }

    // ------------------------------------------------------------- Cloud tab

    private View buildCloud() {
        LinearLayout col = new LinearLayout(this);
        col.addView(titleRow("☁️", "Cloud", myName() + "  •  Telegram Cloud"));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(16);
        btns.setLayoutParams(bp);
        Button up = smallButton("Upload");
        up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(48), 1f));
        up.setOnClickListener(v -> pickFiles(null));
        btns.addView(up);
        Button nf = smallButton("New Folder");
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, dp(48), 1f);
        np.leftMargin = dp(10);
        nf.setLayoutParams(np);
        nf.setOnClickListener(v -> createFolderDialog());
        btns.addView(nf);
        col.addView(btns);

        col.addView(sectionHeader("📁 Folders", "＋ New Folder", this::createFolderDialog));
        LinearLayout folderCard = card();
        folderCard.setPadding(dp(10), dp(6), dp(10), dp(6));
        List<Folder> fs = folders();
        if (fs.isEmpty()) {
            TextView e = text("No folders yet.", 14, MUTED, false);
            e.setPadding(dp(8), dp(12), dp(8), dp(12));
            folderCard.addView(e);
        }
        for (int i = 0; i < fs.size(); i++) {
            if (i > 0) folderCard.addView(divider());
            folderCard.addView(folderRow(fs.get(i)));
        }
        col.addView(folderCard);

        col.addView(sectionHeader("🔍 Search", null, null));
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundStroke(CARD, LINE, 1.25f, 18));
        searchBox.setPadding(dp(16), dp(4), dp(6), dp(4));
        searchBox.addView(new GlyphView(this, "search", ACCENT),
                new LinearLayout.LayoutParams(dp(22), dp(22)));
        EditText search = new EditText(this);
        search.setHint("Search cloud…");
        search.setText(cloudSearch);
        search.setTextSize(15.5f);
        search.setTextColor(DARK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setSingleLine(true);
        search.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(search);
        Button sb = smallButton("Search");
        sb.setOnClickListener(v -> { cloudSearch = search.getText().toString().trim(); showTab("cloud"); });
        searchBox.addView(sb);
        col.addView(searchBox);

        // Filters: All Images Videos Audios Documents Apps Archives Folders
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRowLocal = new LinearLayout(this);
        chipRowLocal.setOrientation(LinearLayout.HORIZONTAL);
        chipRowLocal.setPadding(0, dp(14), 0, dp(4));
        String[] filters = {"All", "Photos", "Videos", "Audio", "Documents", "Apps", "Archive", "Folders"};
        for (String flt : filters) {
            TextView c = text(flt, 14.5f, flt.equals(cloudFilter) ? Color.WHITE : DARK, true);
            c.setBackground(flt.equals(cloudFilter) ? round(BUTTON_BLUE, 20) : roundStroke(CARD, LINE, 1.25f, 20));
            c.setPadding(dp(16), dp(9), dp(16), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> { cloudFilter = flt; showTab("cloud"); });
            chipRowLocal.addView(c);
        }
        chipScroll.addView(chipRowLocal);
        col.addView(chipScroll);

        LinearLayout viewTools = new LinearLayout(this);
        viewTools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vtp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        vtp.topMargin = dp(12);
        viewTools.setLayoutParams(vtp);
        Button gridBtn = smallButton(gridMode ? "List view" : "Grid view");
        gridBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        gridBtn.setOnClickListener(v -> { gridMode = !gridMode; showTab("cloud"); });
        viewTools.addView(gridBtn);
        Button sortBtn = smallButton("Sort: " + sortMode);
        LinearLayout.LayoutParams sobp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        sobp.leftMargin = dp(8);
        sortBtn.setLayoutParams(sobp);
        sortBtn.setOnClickListener(v -> {
            String[] modes = {"Date", "Name", "Size"};
            new AlertDialog.Builder(this, dialogTheme()).setTitle("Sort")
                    .setItems(modes, (d, w) -> { sortMode = modes[w]; showTab("cloud"); }).show();
        });
        viewTools.addView(sortBtn);
        col.addView(viewTools);
        if (!selectedIds.isEmpty()) col.addView(selectionBar());

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);

        if ("Folders".equals(cloudFilter)) {
            if (fs.isEmpty()) listBox.addView(emptyText("No folders."));
            for (Folder f : fs) {
                if (cloudSearch.isEmpty() || f.name.toLowerCase(Locale.US)
                        .contains(cloudSearch.toLowerCase(Locale.US))) {
                    LinearLayout wrap = card();
                    wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                    wrap.addView(folderRow(f));
                    listBox.addView(wrap);
                }
            }
        } else {
            List<DriveItem> items = new ArrayList<>();
            String q = cloudSearch.toLowerCase(Locale.US);
            for (DriveItem it : allItems) {
                if (it.vault || it.trash) continue;
                if (!matchesFilter(it, cloudFilter)) continue;
                if (!q.isEmpty() && !(it.name.toLowerCase(Locale.US).contains(q)
                        || (it.caption != null && it.caption.toLowerCase(Locale.US).contains(q)))) continue;
                items.add(it);
            }
            sortItems(items);
            if (gridMode) fillGrid(listBox, items, "No files in this category.");
            else fillItemList(listBox, items, "No files in this category.");
            if (!cloudSearch.isEmpty()) {
                Button deep = smallButton("Deep search in Telegram");
                LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT, dp(46));
                dp2.topMargin = dp(14);
                deep.setLayoutParams(dp2);
                deep.setOnClickListener(v -> searchInTelegram(cloudSearch, listBox));
                col.addView(deep);
            }
            Button more = smallButton("Load older files");
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, dp(46));
            mp.topMargin = dp(10);
            more.setLayoutParams(mp);
            more.setOnClickListener(v -> loadFiles(false));
            col.addView(more);
        }
        return scrollPage(col);
    }

    private boolean matchesFilter(DriveItem it, String filter) {
        String n = it.name == null ? "" : it.name.toLowerCase(Locale.US);
        switch (filter) {
            case "All": return true;
            case "Photos": return "Photos".equals(it.kind);
            case "Videos": return "Videos".equals(it.kind);
            case "Audio": return "Audio".equals(it.kind);
            case "Documents": return "Documents".equals(it.kind) || "Notes".equals(it.kind);
            case "Apps": return n.endsWith(".apk");
            case "Archive": return n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")
                    || n.endsWith(".tar") || n.endsWith(".gz");
            default: return true;
        }
    }

    private TextView emptyText(String s) {
        TextView t = text(s, 15.5f, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(20), dp(30), dp(20), dp(10));
        return t;
    }

    private void fillItemList(LinearLayout box, List<DriveItem> items, String emptyMsg) {
        box.removeAllViews();
        if (items.isEmpty()) { box.addView(emptyText(emptyMsg)); return; }
        for (DriveItem it : items) box.addView(itemRow(it));
    }

    private LinearLayout itemRow(DriveItem it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundStroke(CARD, LINE, 1.25f, 16));
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(9);
        row.setLayoutParams(rp);
        row.addView(iconChip(iconFor(it), 52));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        TextView name = text((it.starred ? "★ " : "") + displayName(it.name), 15.5f, DARK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        String date = new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(new Date(it.date * 1000L));
        String meta = it.kind + (it.size > 0 ? "  •  " + humanSize(it.size) : "")
                + (it.folder != null && !it.folder.isEmpty() ? "  •  " + it.folder : "")
                + "\n" + date + (it.sending ? "  •  Uploading…" : "");
        TextView metaView = text(meta, 12.5f, MUTED, false);
        metaView.setPadding(0, dp(2), 0, 0);
        texts.addView(metaView);
        row.addView(texts);
        row.addView(text("⋯", 22, ACCENT, true));
        if (selectedIds.contains(it.messageId)) {
            row.setBackground(roundStroke(Color.parseColor(darkTheme ? "#1D3A52" : "#D8F0FE"), ACCENT, 2, 16));
        }
        pressable(row);
        row.setOnClickListener(v -> {
            if (!selectedIds.isEmpty()) {
                if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
                refreshCurrent();
            } else showItemActions(it);
        });
        row.setOnLongClickListener(v -> {
            if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
            toast(selectedIds.size() + " selected");
            refreshCurrent();
            return true;
        });
        return row;
    }

    private String iconFor(DriveItem it) {
        if ("Photos".equals(it.kind)) return "🖼️";
        if ("Videos".equals(it.kind)) return "🎬";
        if ("Audio".equals(it.kind)) return "🎵";
        if ("Notes".equals(it.kind)) return "📝";
        String n = it.name == null ? "" : it.name.toLowerCase(Locale.US);
        if (n.endsWith(".pdf")) return "📕";
        if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")) return "🗜️";
        if (n.endsWith(".apk")) return "📱";
        return "📄";
    }

    // ------------------------------------------------------------- search

    private void globalSearch(String query) {
        if (query.isEmpty()) { toast("Type what to search for"); return; }
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔍 “" + query + "”", () -> showTab("home")));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("home"));

        String q = query.toLowerCase(Locale.US);
        List<DriveItem> local = new ArrayList<>();
        for (DriveItem it : allItems) {
            if (it.vault || it.trash) continue;
            if (it.name.toLowerCase(Locale.US).contains(q)
                    || (it.caption != null && it.caption.toLowerCase(Locale.US).contains(q))) local.add(it);
        }
        box.addView(sectionHeader("☁️ Cloud files", null, null));
        LinearLayout cloudBox = new LinearLayout(this);
        cloudBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(cloudBox);
        fillItemList(cloudBox, local, "No matches found in the cloud.");

        box.addView(sectionHeader("👥 People", null, null));
        LinearLayout peopleBox = new LinearLayout(this);
        peopleBox.setOrientation(LinearLayout.VERTICAL);
        peopleBox.addView(loadingText());
        box.addView(peopleBox);
        loadChats("private", chats -> {
            peopleBox.removeAllViews();
            int shown = 0;
            for (Folder c : chats) {
                if (c.chatTitle.toLowerCase(Locale.US).contains(q)) {
                    LinearLayout wrap = card();
                    wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                    wrap.addView(menuRow("👤", c.chatTitle, "View chat media", () -> openChatMedia(c)));
                    peopleBox.addView(wrap);
                    shown++;
                }
            }
            if (shown == 0) peopleBox.addView(emptyText("No one found with this name."));
        });

        Button deep = smallButton("Deep search in Telegram");
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        dp2.topMargin = dp(16);
        deep.setLayoutParams(dp2);
        deep.setOnClickListener(v -> searchInTelegram(query, cloudBox));
        col.addView(deep);
    }

    private LinearLayout subHeader(String title, Runnable back) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView b = text("←", 24, ACCENT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(chipColor(), 14));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        pressable(b);
        b.setOnClickListener(v -> back.run());
        head.addView(b);
        String shown = title;
        int sp = title.indexOf(' ');
        if (sp > 0 && glyphKind(title.substring(0, sp)) != null) {
            FrameLayout chip = iconChip(title.substring(0, sp), 38);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(38), dp(38));
            clp.leftMargin = dp(10);
            chip.setLayoutParams(clp);
            head.addView(chip);
            shown = title.substring(sp + 1);
        }
        TextView t = text(shown, 21, DARK, true);
        t.setPadding(dp(10), 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t);
        return head;
    }

    private void searchInTelegram(String query, LinearLayout box) {
        box.removeAllViews();
        box.addView(loadingText());
        TdApi.SearchChatMessages fn = new TdApi.SearchChatMessages();
        fn.chatId = savedChatId;
        fn.query = query;
        fn.fromMessageId = 0;
        fn.offset = 0;
        fn.limit = 60;
        send(fn, o -> runOnUiThread(() -> {
            if (isError(o)) { toast("Search failed: " + errText(o)); return; }
            TdApi.FoundChatMessages found = (TdApi.FoundChatMessages) o;
            List<DriveItem> items = new ArrayList<>();
            if (found.messages != null) for (TdApi.Message m : found.messages) {
                DriveItem it = toItem(m);
                if (it != null) items.add(it);
            }
            fillItemList(box, items, "“" + query + "” no results found.");
        }));
    }

    // ------------------------------------------------------- item actions

    private void showItemActions(DriveItem it) {
        if (it == null) return;
        List<String> options = new ArrayList<>();
        if (it.fileId != 0) options.add("Download");
        if (it.fileId != 0) options.add("Download and open");
        options.add(it.starred ? "Remove star" : "Star");
        options.add("Offline Pin");
        options.add("Rename");
        options.add("Move to folder");
        options.add(it.vault ? "Remove from Vault" : "Move to Private Vault");
        options.add("Upload a new version (Version)");
        options.add("Version history");
        options.add("Send to another chat (Share)");
        options.add("Create Share Link");
        options.add("View preview");
        if (it.name.contains(".part")) options.add("Join parts and download");
        if (it.name.endsWith(".tsenc")) options.add("Decrypt and download");
        options.add("Copy name");
        options.add(it.trash ? "Delete permanently"
                : useRecycleBin() ? "Move to Recycle Bin" : "Delete");
        if (it.trash) options.add("Restore from Recycle Bin");
        new AlertDialog.Builder(this, dialogTheme()).setTitle(it.name)
                .setItems(options.toArray(new String[0]), (d, w) -> {
                    String c = options.get(w);
                    if (c.contains("Download and open")) downloadItem(it, true);
                    else if (c.contains("Download")) downloadItem(it, false);
                    else if (c.contains("Star")) { it.starred = !it.starred; editCaption(it); refreshCurrent(); }
                    else if (c.contains("Offline Pin")) pinItem(it);
                    else if (c.contains("Rename")) renameItem(it);
                    else if (c.contains("Move to folder")) moveItem(it);
                    else if (c.contains("Vault")) { it.vault = !it.vault; editCaption(it); toast(it.vault ? "Moved to Vault" : "Removed from Vault"); refreshCurrent(); }
                    else if (c.contains("new version")) { versionTarget = it; pickVersionFile(); }
                    else if (c.contains("History")) showVersions(it);
                    else if (c.contains("Share Link")) shareLink(it);
                    else if (c.contains("(Share)")) shareItem(it);
                    else if (c.contains("Restore")) { it.trash = false; editCaption(it); toast("Restored"); refreshCurrent(); }
                    else if (c.contains("preview")) previewItem(it);
                    else if (c.contains("Join")) downloadParts(it);
                    else if (c.contains("Decrypt")) decryptDownload(it);
                    else if (c.contains("Copy")) copyText(it.name);
                    else if (c.contains("Delete")) confirmDelete(it);
                }).show();
    }

    private void refreshCurrent() {
        if (openFolder != null) openFolderView(openFolder);
        else showTab(currentTab);
    }

    private String buildCaption(DriveItem it) {
        StringBuilder sb = new StringBuilder(it.name);
        if (it.folder != null && !it.folder.isEmpty())
            sb.append("\n#TeleSpace_").append(it.folder.replace(' ', '_'));
        if (it.starred) sb.append(" #TeleSpaceStar");
        if (it.vault) sb.append(" #TeleSpaceVault");
        if (it.trash) sb.append(" #TeleSpaceTrash");
        return sb.toString();
    }

    private void editCaption(DriveItem it) {
        if ("Notes".equals(it.kind)) return;
        long chatId = it.chatId != 0 ? it.chatId : savedChatId;
        TdApi.EditMessageCaption fn = new TdApi.EditMessageCaption();
        fn.chatId = chatId;
        fn.messageId = it.messageId;
        fn.caption = new TdApi.FormattedText(buildCaption(it), new TdApi.TextEntity[0]);
        fn.showCaptionAboveMedia = false;
        send(fn, o -> runOnUiThread(() -> {
            if (isError(o)) toast("Save failed: " + errText(o));
        }));
    }

    private void renameItem(DriveItem it) {
        EditText name = dialogInput("");
        name.setText(it.name);
        new AlertDialog.Builder(this, dialogTheme()).setTitle("New name").setView(name)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    it.name = n;
                    editCaption(it);
                    refreshCurrent();
                }).setNegativeButton("Cancel", null).show();
    }

    private void moveItem(DriveItem it) {
        List<Folder> fs = folders();
        List<String> names = new ArrayList<>();
        names.add("No folder (General)");
        for (Folder f : fs) if (f.chatId == 0) names.add("" + f.name);
        names.add("New folder");
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Move to which folder?")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    String c = names.get(w);
                    if (c.contains("New")) { createFolderDialog(); return; }
                    it.folder = c.startsWith("No folder") ? "" : c;
                    editCaption(it);
                    toast("Moved");
                    refreshCurrent();
                }).show();
    }

    private void pinItem(DriveItem it) {
        if (it.fileId == 0) { toast("This file can't be pinned"); return; }
        toast("Pinning for offline use…");
        send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, true), o -> {
            if (isError(o)) { runOnUiThread(() -> toast(errText(o))); return; }
            TdApi.File f = (TdApi.File) o;
            new Thread(() -> {
                try {
                    File dir = new File(getFilesDir(), "pinned");
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    File dst = new File(dir, it.messageId + "-" + sanitize(it.name));
                    copyFile(new File(f.local.path), dst);
                    Set<String> pins = new LinkedHashSet<>(prefs().getStringSet("pins", new LinkedHashSet<>()));
                    pins.add(it.messageId + "|" + it.name + "|" + dst.getAbsolutePath());
                    prefs().edit().putStringSet("pins", pins).apply();
                    runOnUiThread(() -> toast("Pinned offline"));
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Pin failed: " + e.getMessage()));
                }
            }).start();
        });
    }

    private void showVersions(DriveItem it) {
        List<DriveItem> versions = new ArrayList<>();
        for (DriveItem x : allItems) if (x.name.equals(it.name)) versions.add(x);
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🕘 Version: " + it.name, () -> showTab(currentTab)));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        fillItemList(box, versions, "There's only one version.");
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private void shareItem(DriveItem it) {
        toast("Loading chat list…");
        loadChats("all", chats -> {
            if (chats.isEmpty()) { toast("No chats found"); return; }
            String[] names = new String[chats.size()];
            for (int i = 0; i < chats.size(); i++) names[i] = chats.get(i).chatTitle;
            new AlertDialog.Builder(this, dialogTheme()).setTitle("Where to send?")
                    .setItems(names, (d, w) -> {
                        TdApi.ForwardMessages fn = new TdApi.ForwardMessages();
                        fn.chatId = chats.get(w).chatId;
                        fn.fromChatId = it.chatId != 0 ? it.chatId : savedChatId;
                        fn.messageIds = new long[]{it.messageId};
                        fn.sendCopy = false;
                        fn.removeCaption = false;
                        send(fn, o -> runOnUiThread(() ->
                                toast(isError(o) ? "Could not send: " + errText(o)
                                        : "Sent: " + chats.get(w).chatTitle)));
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    private void loadChats(String kind, java.util.function.Consumer<List<Folder>> done) {
        send(new TdApi.GetChats(new TdApi.ChatListMain(), 200), o -> {
            if (isError(o)) { runOnUiThread(() -> done.accept(new ArrayList<>())); return; }
            long[] ids = ((TdApi.Chats) o).chatIds;
            List<Folder> found = new ArrayList<>();
            if (ids == null || ids.length == 0) { runOnUiThread(() -> done.accept(found)); return; }
            int[] remaining = {ids.length};
            for (long id : ids) {
                send(new TdApi.GetChat(id), o2 -> {
                    synchronized (found) {
                        if (o2 instanceof TdApi.Chat) {
                            TdApi.Chat chat = (TdApi.Chat) o2;
                            boolean priv = chat.type instanceof TdApi.ChatTypePrivate;
                            if ("all".equals(kind) || ("private".equals(kind) && priv && chat.id != savedChatId)) {
                                Folder f = new Folder(chat.title == null ? "Chat" : chat.title, BLUE);
                                f.chatId = chat.id; f.chatTitle = f.name;
                                found.add(f);
                            }
                        }
                        if (--remaining[0] == 0) runOnUiThread(() -> done.accept(found));
                    }
                });
            }
        });
    }

    private void copyText(String s) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("TeleSpace", s));
            toast("Copied");
        }
    }

    private void confirmDelete(DriveItem it) {
        if (!it.trash && useRecycleBin()) {
            Runnable move = () -> {
                it.trash = true;
                editCaption(it);
                toast("Moved to Recycle Bin");
                refreshCurrent();
            };
            if (!confirmDeleteOn()) { move.run(); return; }
            new AlertDialog.Builder(this, dialogTheme()).setTitle("Move to Recycle Bin?")
                    .setMessage("“" + it.name + "” will go to Recycle Bin — you can restore it later if you want.")
                    .setPositiveButton("Send", (d, w) -> move.run())
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        Runnable delete = () -> {
            TdApi.DeleteMessages fn = new TdApi.DeleteMessages();
            fn.chatId = it.chatId != 0 ? it.chatId : savedChatId;
            fn.messageIds = new long[]{it.messageId};
            fn.revoke = true;
            send(fn, o -> runOnUiThread(() -> {
                if (isError(o)) toast("Delete failed: " + errText(o));
                else {
                    allItems.remove(it); folderItems.remove(it);
                    toast("Deleted");
                    refreshCurrent();
                }
            }));
        };
        if (!confirmDeleteOn()) { delete.run(); return; }
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Delete?")
                .setMessage("“" + it.name + "” will also be permanently deleted from Telegram.")
                .setPositiveButton("Delete", (d, w) -> delete.run())
                .setNegativeButton("Cancel", null).show();
    }

    /** Real Telegram message link for a file, copied + offered to share. */
    private void shareLink(DriveItem it) {
        toast("Creating Share Link…");
        TdApi.GetMessageLink fn = new TdApi.GetMessageLink();
        fn.chatId = it.chatId != 0 ? it.chatId : savedChatId;
        fn.messageId = it.messageId;
        fn.mediaTimestamp = 0;
        fn.forAlbum = false;
        fn.inMessageThread = false;
        send(fn, o -> runOnUiThread(() -> {
            if (o instanceof TdApi.MessageLink) {
                String link = ((TdApi.MessageLink) o).link;
                copyText(link);
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, it.name + "\n" + link);
                try {
                    startActivity(Intent.createChooser(share, "Send Share Link"));
                } catch (Exception e) {
                    toast("Link copied: " + link);
                }
            } else {
                toast("Couldn't create link: " + errText(o)
                        + " — put the file in a channel/group folder to get a link for everyone.");
            }
        }));
    }

    /** Share Link from Settings: pick a cloud file, get its link. */
    private void openShareLinkPicker() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔗 Share Link", this::openSettings));
        col.addView(text("Tap the file you want to create a link for. The link will be copied "
                + "and share options will appear. Anyone can open links to files in channel/group folders; "
                + "A link to your own Saved Messages will only open in your account.", 13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<DriveItem> items = new ArrayList<>();
        for (DriveItem it : allItems) if (!it.vault && !it.trash && it.fileId != 0) items.add(it);
        if (items.isEmpty()) {
            box.addView(emptyText("No files in the cloud yet."));
        } else {
            for (DriveItem it : items) {
                LinearLayout wrap = card();
                wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                wrap.addView(menuRow(iconFor(it), displayName(it.name),
                        it.kind + (it.size > 0 ? "  •  " + humanSize(it.size) : ""),
                        () -> shareLink(it)));
                box.addView(wrap);
            }
        }
        showSubScreen(scrollPage(col), this::openSettings);
    }

    private void downloadItem(DriveItem it, boolean openAfter) {
        toast("Downloading: " + it.name);
        send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, true), o -> {
            if (isError(o)) { runOnUiThread(() -> toast("Download failed: " + errText(o))); return; }
            TdApi.File f = (TdApi.File) o;
            new Thread(() -> {
                try {
                    if (f.local == null || f.local.path == null) throw new IllegalStateException("File not found");
                    Uri saved = saveToDownloads(new File(f.local.path), sanitize(it.name), it.mime);
                    runOnUiThread(() -> {
                        toast("Downloaded: Downloads/TeleSpace/" + it.name);
                        if (openAfter && saved != null) openUri(saved, it.mime);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Save failed: " + e.getMessage()));
                }
            }).start();
        });
    }

    private Uri saveToDownloads(File src, String name, String mime) throws Exception {
        String type = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(MediaStore.Downloads.MIME_TYPE, type);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TeleSpace");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("Couldn't save to Downloads");
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("Couldn't save to Downloads");
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return uri;
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "TeleSpace");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dst = new File(dir, name);
        copyFile(src, dst);
        return Uri.fromFile(dst);
    }

    private void copyFile(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void openUri(Uri uri, String mime) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime == null || mime.isEmpty() ? "*/*" : mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) { toast("No app found to open this"); }
    }

    private void openLocalFile(File f) {
        String mime = mimeOf(f.getName());
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".files", f);
            openUri(uri, mime);
        } catch (Exception e) {
            toast("Couldn't open: " + e.getMessage());
        }
    }

    private String mimeOf(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".ogg")) return "audio/ogg";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".txt")) return "text/plain";
        return "*/*";
    }

    // ---------------------------------------------------------------- upload

    private Folder uploadFolder = null;

    private void pickFiles(Folder folder) {
        uploadFolder = folder;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(intent, REQ_PICK_FILES); }
        catch (Exception e) { toast("Could not select file"); }
    }

    private void pickVersionFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try { startActivityForResult(intent, REQ_VERSION_FILE); }
        catch (Exception e) { toast("Could not select file"); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_PICK_FILES) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) uris.add(data.getData());
            if (uris.isEmpty()) return;
            Folder folder = uploadFolder;
            toast(uris.size() + " files uploading…");
            new Thread(() -> { for (Uri uri : uris) uploadUri(uri, folder, null); }).start();
        } else if (requestCode == REQ_VERSION_FILE && data.getData() != null) {
            DriveItem target = versionTarget;
            toast("Uploading new version…");
            new Thread(() -> uploadUri(data.getData(),
                    target != null && target.folder != null && !target.folder.isEmpty()
                            ? folderByName(target.folder) : null,
                    target != null ? target.name : null)).start();
        } else if (requestCode == REQ_PICK_FOLDER_TREE && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            prefs().edit().putString("autobackup_tree", tree.toString()).apply();
            toast("Auto backup folder set ✓");
            scheduleAutoBackup();
            openAutoBackup();
        } else if (requestCode == REQ_ZIP_PICK && data.getData() != null) {
            compressUri(data.getData());
        } else if (requestCode == REQ_EXTRACT_PICK && data.getData() != null) {
            extractUri(data.getData());
        }
    }

    private void uploadUri(Uri uri, Folder folder, String forceName) {
        try {
            String name = forceName != null ? forceName : queryName(uri);
            String mime = getContentResolver().getType(uri);
            if (mime == null) mime = mimeOf(name);
            File dir = new File(getCacheDir(), "uploads");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File tmp = new File(dir, System.currentTimeMillis() + "-" + sanitize(name));
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                if (in == null) throw new IllegalStateException("Could not read file");
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            uploadLocalFile(tmp, name, mime, folder, false);
        } catch (Exception e) {
            runOnUiThread(() -> toast("Upload failed: " + e.getMessage()));
        }
    }

    private boolean uploadLocalFile(File file, String name, String mime, Folder folder, boolean quiet) {
        if (prefs().getBoolean("wifi_only_upload", false) && !onWifi()) {
            if (!quiet) runOnUiThread(() -> toast(
                    "Upload on WiFi Only is on — uploads will start when connected to Wi-Fi"));
            return false;
        }
        long limit = me != null && me.isPremium ? 4_000_000_000L : 2_000_000_000L;
        // Duplicate prevention: identical bytes (SHA-256) never upload twice.
        try {
            String hash = sha256(file);
            Set<String> hashes = new LinkedHashSet<>(
                    prefs().getStringSet("uploaded_hashes", new LinkedHashSet<>()));
            if (hashes.contains(hash)) {
                if (!quiet) runOnUiThread(() -> toast("This file is already in the cloud — it wasn't uploaded again ✓"));
                return false;
            }
            hashes.add(hash);
            prefs().edit().putStringSet("uploaded_hashes", hashes).apply();
        } catch (Exception ignored) { }
        if (file.length() > limit) {
            // Split into parts under the Telegram cap; reassembled on download.
            return splitAndUpload(file, name, folder, limit, quiet);
        }
        DriveItem tag = new DriveItem();
        tag.name = name;
        tag.folder = folder != null && folder.chatId == 0 ? folder.name : "";
        String caption = buildCaption(tag);
        TdApi.FormattedText ft = new TdApi.FormattedText(caption, new TdApi.TextEntity[0]);
        TdApi.InputFileLocal local = new TdApi.InputFileLocal(file.getAbsolutePath());
        TdApi.InputMessageContent content;
        if (mime.startsWith("image/")) {
            TdApi.InputPhoto photo = new TdApi.InputPhoto();
            photo.photo = local;
            photo.addedStickerFileIds = new int[0];
            content = new TdApi.InputMessagePhoto(photo, ft, false, null, false);
        } else if (mime.startsWith("video/")) {
            TdApi.InputVideo video = new TdApi.InputVideo();
            video.video = local;
            video.addedStickerFileIds = new int[0];
            video.supportsStreaming = true;
            content = new TdApi.InputMessageVideo(video, ft, false, null, false);
        } else if (mime.startsWith("audio/")) {
            TdApi.InputAudio audio = new TdApi.InputAudio();
            audio.audio = local;
            audio.title = name;
            audio.performer = "";
            content = new TdApi.InputMessageAudio(audio, ft);
        } else {
            TdApi.InputDocument doc = new TdApi.InputDocument();
            doc.document = local;
            doc.disableContentTypeDetection = false;
            content = new TdApi.InputMessageDocument(doc, ft);
        }
        TdApi.SendMessage fn = new TdApi.SendMessage();
        fn.chatId = folder != null && folder.chatId != 0 ? folder.chatId : savedChatId;
        fn.inputMessageContent = content;
        send(fn, o -> {
            if (isError(o) && !quiet) runOnUiThread(() -> {
                String err = errText(o);
                toast(err.contains("FLOOD") || err.contains("Too Many")
                        ? "Telegram asked to wait a bit — will try again shortly"
                        : "Upload failed: " + err);
            });
        });
        return true;
    }

    private String queryName(Uri uri) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = c.getString(i);
            }
        } catch (Exception ignored) { }
        return name == null || name.isEmpty() ? "file-" + System.currentTimeMillis() : name;
    }

    private String sanitize(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    // ------------------------------------------------------------------ files

    private DriveItem toItem(TdApi.Message m) {
        DriveItem it = new DriveItem();
        it.messageId = m.id;
        it.date = m.date;
        it.chatId = m.chatId;
        it.sending = m.sendingState instanceof TdApi.MessageSendingStatePending;
        it.name = "File";
        it.kind = "File";
        it.mime = "";
        TdApi.MessageContent c = m.content;
        if (c instanceof TdApi.MessageDocument) {
            TdApi.Document d = ((TdApi.MessageDocument) c).document;
            it.name = d.fileName == null || d.fileName.isEmpty() ? "Documents" : d.fileName;
            it.mime = d.mimeType == null ? "" : d.mimeType;
            it.kind = kindOf(it.mime, it.name);
            if (d.document != null) { it.fileId = d.document.id; it.size = fileSize(d.document); }
            it.caption = captionText(((TdApi.MessageDocument) c).caption);
        } else if (c instanceof TdApi.MessagePhoto) {
            TdApi.Photo p = ((TdApi.MessagePhoto) c).photo;
            it.kind = "Photos";
            it.mime = "image/jpeg";
            it.caption = captionText(((TdApi.MessagePhoto) c).caption);
            it.name = nameFromCaption(it.caption, "photo-" + m.id + ".jpg");
            if (p.sizes != null && p.sizes.length > 0) {
                TdApi.PhotoSize best = p.sizes[p.sizes.length - 1];
                if (best.photo != null) { it.fileId = best.photo.id; it.size = fileSize(best.photo); }
            }
        } else if (c instanceof TdApi.MessageVideo) {
            TdApi.Video v = ((TdApi.MessageVideo) c).video;
            it.kind = "Videos";
            it.name = v.fileName == null || v.fileName.isEmpty() ? "Video-" + m.id + ".mp4" : v.fileName;
            it.mime = v.mimeType == null ? "video/mp4" : v.mimeType;
            it.caption = captionText(((TdApi.MessageVideo) c).caption);
            if (v.video != null) { it.fileId = v.video.id; it.size = fileSize(v.video); }
        } else if (c instanceof TdApi.MessageAudio) {
            TdApi.Audio a = ((TdApi.MessageAudio) c).audio;
            it.kind = "Audio";
            it.name = a.fileName == null || a.fileName.isEmpty()
                    ? (a.title == null || a.title.isEmpty() ? "Audio-" + m.id : a.title) : a.fileName;
            it.mime = a.mimeType == null ? "audio/mpeg" : a.mimeType;
            it.caption = captionText(((TdApi.MessageAudio) c).caption);
            if (a.audio != null) { it.fileId = a.audio.id; it.size = fileSize(a.audio); }
        } else if (c instanceof TdApi.MessageVoiceNote) {
            it.kind = "Audio";
            it.name = "Voice note-" + m.id + ".ogg";
            it.mime = "audio/ogg";
            TdApi.VoiceNote vn = ((TdApi.MessageVoiceNote) c).voiceNote;
            if (vn != null && vn.voice != null) { it.fileId = vn.voice.id; it.size = fileSize(vn.voice); }
        } else if (c instanceof TdApi.MessageText) {
            it.kind = "Notes";
            String t = captionText(((TdApi.MessageText) c).text);
            it.caption = t;
            it.name = t == null || t.isEmpty() ? "Notes" : t;
        } else {
            return null;
        }
        it.folder = folderFromCaption(it.caption);
        it.starred = it.caption != null && it.caption.contains("#TeleSpaceStar");
        it.vault = it.caption != null && it.caption.contains("#TeleSpaceVault");
        it.trash = it.caption != null && it.caption.contains("#TeleSpaceTrash");
        return it;
    }

    private long fileSize(TdApi.File f) { return f.size > 0 ? f.size : f.expectedSize; }

    private String captionText(TdApi.FormattedText ft) {
        return ft == null || ft.text == null ? "" : ft.text;
    }

    private String nameFromCaption(String caption, String fallback) {
        if (caption != null) {
            for (String line : caption.split("\n")) {
                String s = line.trim();
                if (!s.isEmpty() && !s.startsWith("#")) return s;
            }
        }
        return fallback;
    }

    private String folderFromCaption(String caption) {
        if (caption == null) return "";
        for (String token : caption.split("\\s+")) {
            if (token.startsWith("#TeleSpace_")) {
                return token.substring("#TeleSpace_".length()).replace('_', ' ');
            }
        }
        return "";
    }

    private String kindOf(String mime, String name) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (m.startsWith("image/") || n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".webp")) return "Photos";
        if (m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv")) return "Videos";
        if (m.startsWith("audio/") || n.endsWith(".mp3") || n.endsWith(".ogg")) return "Audio";
        return "Documents";
    }

    private void addItem(DriveItem it, boolean front) {
        if (it == null) return;
        for (DriveItem old : allItems) if (old.messageId == it.messageId) return;
        if (front) allItems.add(0, it); else allItems.add(it);
    }

    private void replaceItem(long oldId, DriveItem it) {
        if (it == null) return;
        for (int i = 0; i < allItems.size(); i++) {
            if (allItems.get(i).messageId == oldId) { allItems.set(i, it); return; }
        }
        addItem(it, true);
    }

    private void loadFiles(boolean first) {
        if (loadingFiles || savedChatId == 0) return;
        loadingFiles = true;
        long from = first ? 0 : oldestMessageId;
        send(new TdApi.GetChatHistory(savedChatId, from, 0, 60, false), o -> runOnUiThread(() -> {
            loadingFiles = false;
            if (isError(o)) { toast("Couldn't load file: " + errText(o)); return; }
            TdApi.Messages msgs = (TdApi.Messages) o;
            if (first) { allItems.clear(); oldestMessageId = 0; }
            if (msgs.messages != null) {
                for (TdApi.Message m : msgs.messages) {
                    oldestMessageId = m.id;
                    addItem(toItem(m), false);
                }
            }
            updateCloudStats();
            if (indexRebuilding && first) {
                indexRebuilding = false;
                int n = 0;
                for (DriveItem it : allItems) if (!it.trash) n++;
                toast("File Index created ✓ " + n + " files");
            }
            if (homeShown && backAction == null) showTab(currentTab);
        }));
    }

    private String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int i = -1;
        while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
        return String.format(Locale.US, "%.1f %s", v, units[i]);
    }

    private void loadProfilePhoto() {
        if (me == null || me.profilePhoto == null) return;
        // Big profile photo (sharp) instead of the small thumbnail, which
        // looked blurry stretched over the framed avatar.
        TdApi.File photoFile = me.profilePhoto.big != null
                ? me.profilePhoto.big : me.profilePhoto.small;
        if (photoFile == null) return;
        int fileId = photoFile.id;
        send(new TdApi.DownloadFile(fileId, 1, 0, 0, true), o -> {
            if (o instanceof TdApi.File) {
                TdApi.File f = (TdApi.File) o;
                if (f.local != null && f.local.isDownloadingCompleted && f.local.path != null) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.local.path);
                    if (bmp != null) runOnUiThread(() -> {
                        if (profileView != null) profileView.setImageBitmap(bmp);
                    });
                }
            }
        });
    }

    // ------------------------------------------------------------- Settings
    // Tapping the profile photo opens Settings (Khalilur, 2026-12-22).
    // No developer/profile information here — only working settings.

    private LinearLayout settingsCard() {
        LinearLayout c = card();
        c.setPadding(dp(10), dp(6), dp(10), dp(6));
        return c;
    }

    private LinearLayout toggleRow(String icon, String title, String sub,
                                   String prefKey, boolean def,
                                   java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        row.setPadding(dp(4), dp(11), dp(4), dp(11));
        row.addView(iconChip(icon, 48));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(tidy(text(title, 16, DARK, true), 1));
        if (sub != null && !sub.isEmpty()) {
            TextView st = tidy(text(sub, 13.5f, MUTED, false), 2);
            st.setPadding(0, dp(2), 0, 0);
            texts.addView(st);
        }
        row.addView(texts);
        Switch sw = new Switch(this);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Color.WHITE, darkTheme ? Color.parseColor("#B9CBDC") : Color.WHITE}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{BUTTON_BLUE, darkTheme ? Color.parseColor("#38536E") : Color.parseColor("#B9CFE2")}));
        sw.setChecked(prefs().getBoolean(prefKey, def));
        sw.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(prefKey, checked).apply();
            if (onChange != null) onChange.accept(checked);
        });
        row.addView(sw);
        pressable(row);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        return row;
    }

    private String themeModeLabel() {
        String mode = prefs().getString("theme_mode",
                prefs().getBoolean("dark", false) ? "dark" : "light");
        if ("dark".equals(mode)) return "Dark";
        if ("system".equals(mode)) return "System";
        return "Light";
    }

    private void openSettings() {
        settingsOpen = true;
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("⚙️ Settings", () -> {
            settingsOpen = false;
            showTab("home");
        }));

        // Header card: logo + name + version (no profile/developer info)
        LinearLayout head = card();
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(logoView(58));
        LinearLayout headTexts = new LinearLayout(this);
        headTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f);
        htp.leftMargin = dp(14);
        headTexts.setLayoutParams(htp);
        headTexts.addView(text("TeleSpace Cloud", 20, DARK, true));
        headTexts.addView(text("Version 1.4  •  TeleSpace Cloud",
                13, MUTED, false));
        head.addView(headTexts);
        col.addView(head);

        // Appearance
        col.addView(sectionHeader("🎨 Appearance", null, null));
        LinearLayout appearance = settingsCard();
        appearance.addView(menuRow(darkTheme ? "🌙" : "☀️", "Theme",
                themeModeLabel() + " — Light / Dark / System", () -> {
                    String[] modes = {"Light", "Dark", "System"};
                    String[] values = {"light", "dark", "system"};
                    new AlertDialog.Builder(this, dialogTheme()).setTitle("Choose theme")
                            .setItems(modes, (d, w) -> {
                                prefs().edit().putString("theme_mode", values[w])
                                        .putBoolean("dark", "dark".equals(values[w])).apply();
                                applyTheme();
                                buildShell();
                                openSettings();
                            }).show();
                }));
        appearance.addView(divider());
        appearance.addView(toggleRow("🎨", "Dynamic Colors",
                Build.VERSION.SDK_INT >= 31
                        ? "Use your phone's wallpaper colors in the app"
                        : "This phone needs Android 12+",
                "dynamic_colors", false, checked -> {
                    applyTheme();
                    buildShell();
                    openSettings();
                }));
        appearance.addView(divider());
        appearance.addView(toggleRow("✨", "Animations",
                "Smooth animations for screen changes and tabs",
                "animations", true, checked ->
                        toast(checked ? "Animations on" : "Animations off")));
        col.addView(appearance);

        // File Management
        col.addView(sectionHeader("🗂️ File Management", null, null));
        LinearLayout files = settingsCard();
        files.addView(toggleRow("👁️", "Show Hidden Files",
                "Hidden files will show in Internal Storage",
                "show_hidden_files", false, checked -> showHidden = checked));
        files.addView(divider());
        files.addView(toggleRow("🏷️", "Show File Extensions",
                "Show .jpg, .pdf, etc. at the end of file names",
                "show_extensions", true, null));
        files.addView(divider());
        files.addView(toggleRow("🗑️", "Use Recycle Bin",
                "Deleted files go to the Recycle Bin first and can be restored",
                "use_recycle_bin", true, null));
        files.addView(divider());
        files.addView(toggleRow("❓", "Confirm Before Deleting",
                "Ask before deleting",
                "confirm_delete", true, null));
        files.addView(divider());
        files.addView(menuRow("♻️", "Recycle Bin", "View and restore deleted files",
                this::openRecycleBin));
        col.addView(files);

        // Security
        col.addView(sectionHeader("🔐 Security", null, null));
        LinearLayout security = settingsCard();
        security.addView(menuRow("🔒", "App Lock",
                prefs().getBoolean("applock", false)
                        ? "On — PIN/fingerprint" : "Lock the app with a PIN",
                this::toggleAppLock));
        security.addView(divider());
        security.addView(menuRow("🛡️", "Private Vault",
                prefs().contains("vault_pin")
                        ? "Unlock with PIN — your private files are here" : "Set PIN for the first time",
                this::openVault));
        security.addView(divider());
        security.addView(toggleRow("🚫", "Screenshot Block",
                "Screenshots are blocked in the app",
                "screenshot_block", false, checked -> {
                    if (checked) getWindow().addFlags(
                            android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    else getWindow().clearFlags(
                            android.view.WindowManager.LayoutParams.FLAG_SECURE);
                }));
        col.addView(security);

        // Sharing
        col.addView(sectionHeader("🔗 Sharing", null, null));
        LinearLayout sharing = settingsCard();
        sharing.addView(menuRow("🔗", "Share Link",
                "Create and share a Telegram link for a cloud file",
                this::openShareLinkPicker));
        col.addView(sharing);

        // Transfer
        col.addView(sectionHeader("📶 Transfer", null, null));
        LinearLayout transfer = settingsCard();
        transfer.addView(toggleRow("📶", "Upload on WiFi Only",
                "Uploads only on Wi-Fi, saving mobile data",
                "wifi_only_upload", false, checked -> {
                    prefs().edit().putBoolean("autobackup_wifi", checked).apply();
                    scheduleAutoBackup();
                }));
        transfer.addView(divider());
        transfer.addView(menuRow("🔁", "Transfer Queue", "Upload/download status",
                this::openTransfers));
        col.addView(transfer);

        // Folder Sync
        col.addView(sectionHeader("♻️ Folder Sync", null, null));
        LinearLayout sync = settingsCard();
        String tree = prefs().getString("autobackup_tree", "");
        sync.addView(menuRow("📁", "Sync a Folder / Folders to Sync",
                tree.isEmpty() ? "Choose a folder — new files will go to the cloud automatically"
                        : "Folder is set ✓ Syncs every ~6 hours",
                this::openAutoBackup));
        col.addView(sync);

        // Storage
        col.addView(sectionHeader("💾 Storage", null, null));
        LinearLayout storage = settingsCard();
        storage.addView(menuRow("🧹", "Clear Download Cache",
                "Download cache is now " + humanSize(downloadCacheSize())
                        + " — won't delete cloud files",
                this::confirmClearDownloadCache));
        col.addView(storage);

        // Advanced
        col.addView(sectionHeader("🛠️ Advanced", null, null));
        LinearLayout advanced = settingsCard();
        advanced.addView(menuRow("🔄", "Rebuild File Index",
                "Rebuild the cloud file list",
                this::rebuildFileIndex));
        col.addView(advanced);

        // About / support
        col.addView(sectionHeader("ℹ️ About", null, null));
        LinearLayout about = settingsCard();
        about.addView(menuRow("📜", "Privacy Policy", "How your data is handled",
                this::openPrivacyPolicy));
        about.addView(divider());
        about.addView(menuRow("✉️", "Contact Support", "mdkholil500a@gmail.com",
                this::openContactSupport));
        about.addView(divider());
        about.addView(menuRow("☁️", "About TeleSpace Cloud", "Version 1.4",
                this::openAbout));
        col.addView(about);

        // Account
        col.addView(sectionHeader("👤 Account", null, null));
        LinearLayout account = settingsCard();
        account.addView(menuRow("🚪", "Log Out",
                "Your files will stay in Telegram; just log in again to get them back",
                this::confirmLogout));
        col.addView(account);

        TextView footer = text("TeleSpace Cloud  •  Version 1.4", 12.5f, MUTED, true);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(22), 0, 0);
        col.addView(footer);

        showSubScreen(scrollPage(col), () -> {
            settingsOpen = false;
            showTab("home");
        });
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (dir.isFile()) return dir.length();
        long total = 0;
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) total += dirSize(k);
        return total;
    }

    private long downloadCacheSize() {
        return dirSize(getCacheDir()) + dirSize(getExternalCacheDir());
    }

    private void confirmClearDownloadCache() {
        long size = downloadCacheSize();
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Clear Download Cache?")
                .setMessage(humanSize(size) + " cache will be cleared. Cloud files and "
                        + "Files saved to Downloads won't be deleted.")
                .setPositiveButton("Clear", (d, w) -> new Thread(() -> {
                    long freed = downloadCacheSize();
                    deleteChildren(getCacheDir());
                    deleteChildren(getExternalCacheDir());
                    runOnUiThread(() -> {
                        toast("Cache cleared ✓ " + humanSize(freed) + " space free");
                        openSettings();
                    });
                }).start())
                .setNegativeButton("Cancel", null).show();
    }

    private void deleteChildren(File dir) {
        if (dir == null) return;
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
    }

    private void rebuildFileIndex() {
        if (savedChatId == 0) { toast("Complete login first"); return; }
        indexRebuilding = true;
        loadingFiles = false;
        allItems.clear();
        oldestMessageId = 0;
        toast("Rebuilding File Index…");
        loadFiles(true);
    }

    private void openInfoScreen(String title, String body) {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader(title, this::openSettings));
        LinearLayout c = card();
        TextView t = text(body, 15, DARK, false);
        t.setLineSpacing(dp(4), 1.15f);
        c.addView(t);
        col.addView(c);
        showSubScreen(scrollPage(col), this::openSettings);
    }

    private void openPrivacyPolicy() {
        openInfoScreen("📜 Privacy Policy",
                "TeleSpace Cloud — Privacy Policy\n\n"
                + "• All your files stay in your own Telegram account (Saved Messages, "
                + "or in your chosen group/channel folder). TeleSpace's "
                + "Files are not uploaded to any of our own servers.\n\n"
                + "• Login happens directly with Telegram — your phone number with country code and "
                + "with the code sent to Telegram. Your password or code outside the app "
                + "is not sent anywhere.\n\n"
                + "• Storage permission is only for browsing, backing up, and uploading phone files "
                + "is requested. Without permission, those features won't work, but the rest of the app will.\n\n"
                + "• Private Vault and App Lock PINs stay only on this phone.\n\n"
                + "• No ads or tracking.\n\n"
                + "Questions: mdkholil500a@gmail.com");
    }

    private void openContactSupport() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("✉️ Contact Support", this::openSettings));
        LinearLayout c = settingsCard();
        c.addView(menuRow("✉️", "Email us", "mdkholil500a@gmail.com", () -> {
            Intent mail = new Intent(Intent.ACTION_SENDTO,
                    Uri.parse("mailto:mdkholil500a@gmail.com"));
            mail.putExtra(Intent.EXTRA_SUBJECT, "TeleSpace Cloud — Need help");
            try { startActivity(mail); }
            catch (Exception e) { copyText("mdkholil500a@gmail.com"); }
        }));
        c.addView(divider());
        c.addView(menuRow("📋", "Copy email", "mdkholil500a@gmail.com",
                () -> copyText("mdkholil500a@gmail.com")));
        c.addView(divider());
        c.addView(menuRow("✈️", "Telegram", "@Kholil1430", () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://t.me/Kholil1430")));
            } catch (Exception e) { copyText("@Kholil1430"); }
        }));
        col.addView(c);
        showSubScreen(scrollPage(col), this::openSettings);
    }

    private void openAbout() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("☁️ About TeleSpace Cloud", this::openSettings));
        LinearLayout c = card();
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(logoView(92));
        TextView name = text("TeleSpace Cloud", 24, DARK, true);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(14), 0, dp(4));
        c.addView(name);
        TextView ver = text("Version 1.4", 14, MUTED, false);
        ver.setGravity(Gravity.CENTER);
        c.addView(ver);
        TextView body = text("\nTurn your Telegram account into cloud storage. "
                + "Log in with your phone number, just like Telegram, then photos, videos, "
                + "documents — keep all your files safely in your own Telegram.\n\n"
                + "• Unlimited colored folders, group/channel drives\n"
                + "• Private Vault (PIN), App Lock, Screenshot Block\n"
                + "• Folder Sync and full phone backup (including WhatsApp)\n"
                + "• Large files uploaded in parts, duplicates prevented\n"
                + "• AES-256 encryption, Share Link, Recycle Bin\n\n"
                + "Contact: mdkholil500a@gmail.com", 15, DARK, false);
        body.setLineSpacing(dp(4), 1.15f);
        c.addView(body);
        col.addView(c);
        showSubScreen(scrollPage(col), this::openSettings);
    }

    /** Sync the chosen folder right now (Folder Sync screen button). */
    private void syncFolderNow() {
        String tree = prefs().getString("autobackup_tree", "");
        if (tree.isEmpty()) { toast("Choose a sync folder first"); return; }
        if (prefs().getBoolean("wifi_only_upload", false) && !onWifi()) {
            toast("Upload on WiFi Only is on — will sync when connected to Wi-Fi");
            return;
        }
        toast("Folder Sync in progress…");
        new Thread(() -> {
            try {
                Uri treeUri = Uri.parse(tree);
                String rootId = DocumentsContract.getTreeDocumentId(treeUri);
                List<Uri> docs = new ArrayList<>();
                collectTreeDocs(treeUri, rootId, docs, 500);
                Set<String> done = new LinkedHashSet<>(
                        prefs().getStringSet("autobackup_done", new LinkedHashSet<>()));
                int fresh = 0;
                for (Uri u : docs) {
                    if (done.contains(u.toString())) continue;
                    uploadUri(u, null, null);
                    done.add(u.toString());
                    fresh++;
                    Thread.sleep(400);
                }
                prefs().edit().putStringSet("autobackup_done", done).apply();
                int n = fresh;
                runOnUiThread(() -> toast(n == 0
                        ? "All files are already synced ✓"
                        : n + " new files sent for sync ✓"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Sync failed: " + e.getMessage()));
            }
        }).start();
    }

    private void collectTreeDocs(Uri treeUri, String parentId, List<Uri> out, int limit) {
        if (out.size() >= limit) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
        try (Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE},
                null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && out.size() < limit) {
                String id = c.getString(0);
                String mime = c.getString(1);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collectTreeDocs(treeUri, id, out, limit);
                } else {
                    out.add(DocumentsContract.buildDocumentUriUsingTree(treeUri, id));
                }
            }
        } catch (Exception ignored) { }
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Log out?")
                .setMessage("Your files will stay in Telegram. Log in again with your number to get them back.")
                .setPositiveButton("Log out", (d, w) -> {
                    homeShown = false;
                    appUnlocked = false;
                    vaultUnlocked = false;
                    allItems.clear();
                    me = null;
                    savedChatId = 0;
                    send(new TdApi.LogOut(), o -> { });
                }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------- library / vault / lock

    private void openLibrary(String kind) {
        String title = "media".equals(kind) ? "🖼️ Photos & Videos"
                : "music".equals(kind) ? "🎵 Music" : "⭐ Starred";
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader(title, () -> showTab("home")));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<DriveItem> items = new ArrayList<>();
        for (DriveItem it : allItems) {
            if (it.vault || it.trash) continue;
            if ("media".equals(kind) && ("Photos".equals(it.kind) || "Videos".equals(it.kind))) items.add(it);
            else if ("music".equals(kind) && "Audio".equals(it.kind)) items.add(it);
            else if ("starred".equals(kind) && it.starred) items.add(it);
        }
        fillItemList(box, items, "Nothing here yet.");
        showSubScreen(scrollPage(col), () -> showTab("home"));
    }

    private void openPeople() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("👥 People", () -> showTab("home")));
        col.addView(text("People from your Telegram chats — tap to see that chat's photos/videos/files.",
                13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("home"));
        loadChats("private", chats -> {
            box.removeAllViews();
            if (chats.isEmpty()) { box.addView(emptyText("No chats found.")); return; }
            for (Folder c : chats) {
                LinearLayout wrap = card();
                wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                wrap.addView(menuRow("👤", c.chatTitle, "Media and files", () -> openChatMedia(c)));
                box.addView(wrap);
            }
        });
    }

    private void openChatMedia(Folder chat) {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("👤 " + chat.chatTitle, this::openPeople));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), this::openPeople);
        loadChatItems(chat.chatId, items -> {
            List<DriveItem> media = new ArrayList<>();
            for (DriveItem it : items) if (it.fileId != 0) media.add(it);
            fillItemList(box, media, "No media/files in this chat.");
        });
    }

    private void openSmartAlbums() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("✨ Smart Albums", () -> showTab("home")));
        Map<String, List<DriveItem>> albums = new java.util.TreeMap<>(java.util.Collections.reverseOrder());
        SimpleDateFormat fmt = new SimpleDateFormat("MMMM yyyy", Locale.US);
        for (DriveItem it : allItems) {
            if (it.vault || it.trash) continue;
            String key = fmt.format(new Date(it.date * 1000L)) + " • " + it.kind;
            albums.computeIfAbsent(key, k -> new ArrayList<>()).add(it);
        }
        if (albums.isEmpty()) col.addView(emptyText("No files to make an album from."));
        for (Map.Entry<String, List<DriveItem>> e : albums.entrySet()) {
            LinearLayout wrap = card();
            wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
            List<DriveItem> items = e.getValue();
            wrap.addView(menuRow("✨", e.getKey(), items.size() + " files", () -> {
                LinearLayout c2 = new LinearLayout(this);
                c2.addView(subHeader("✨ " + e.getKey(), this::openSmartAlbums));
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                c2.addView(box);
                fillItemList(box, items, "Empty.");
                showSubScreen(scrollPage(c2), this::openSmartAlbums);
            }));
            col.addView(wrap);
        }
        showSubScreen(scrollPage(col), () -> showTab("home"));
    }

    private void openPins() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("📌 Offline Pins", () -> showTab("home")));
        Set<String> pins = prefs().getStringSet("pins", new LinkedHashSet<>());
        if (pins.isEmpty()) col.addView(emptyText("No pinned files. Use Offline Pin from a file's ⋯ menu."));
        for (String pin : pins) {
            String[] parts = pin.split("\\|", 3);
            if (parts.length < 3) continue;
            File f = new File(parts[2]);
            LinearLayout wrap = card();
            wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
            wrap.addView(menuRow("📌", parts[1],
                    f.exists() ? humanSize(f.length()) + " • Available offline" : "File not found",
                    () -> { if (f.exists()) openLocalFile(f); else toast("File not found"); }));
            col.addView(wrap);
        }
        showSubScreen(scrollPage(col), () -> showTab("home"));
    }

    private void openVault() {
        if (!prefs().contains("vault_pin")) {
            setPinDialog("Set your Private Vault PIN", pin -> {
                prefs().edit().putString("vault_pin", pin).apply();
                vaultUnlocked = true;
                toast("Vault PIN set");
                showVaultFiles();
            });
            return;
        }
        if (vaultUnlocked) { showVaultFiles(); return; }
        enterPinDialog("Enter Private Vault PIN", pin -> {
            if (pin.equals(prefs().getString("vault_pin", ""))) {
                vaultUnlocked = true;
                showVaultFiles();
            } else toast("Incorrect PIN");
        });
    }

    private void showVaultFiles() {
        Runnable back = settingsOpen ? this::openSettings
                : () -> { vaultUnlocked = false; showTab("home"); };
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔐 Private Vault", back));
        col.addView(text("These files don't appear in the regular list. You can move files in and out of the Vault from the ⋯ menu.",
                13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<DriveItem> items = new ArrayList<>();
        for (DriveItem it : allItems) if (it.vault) items.add(it);
        fillItemList(box, items, "Vault is empty. From any file's ⋯ menu, choose “Keep in Private Vault”.");
        showSubScreen(scrollPage(col), back);
    }

    private void setPinDialog(String title, java.util.function.Consumer<String> done) {
        EditText pin = dialogInput("4-8 digit PIN");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this, dialogTheme()).setTitle(title).setView(pin)
                .setPositiveButton("Set", (d, w) -> {
                    String p = pin.getText().toString().trim();
                    if (p.length() < 4) { toast("Enter a PIN of at least 4 digits"); return; }
                    done.accept(p);
                }).setNegativeButton("Cancel", null).show();
    }

    private void enterPinDialog(String title, java.util.function.Consumer<String> done) {
        EditText pin = dialogInput("PIN");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this, dialogTheme()).setTitle(title).setView(pin)
                .setPositiveButton("Open", (d, w) -> done.accept(pin.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    private void showAppLock() {
        LinearLayout root = page();
        root.setGravity(Gravity.CENTER);
        root.addView(logoView(96));
        TextView t = text("TeleSpace is locked", 24, DARK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(16), 0, dp(6));
        root.addView(t);
        EditText pin = input("Enter PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        root.addView(pin);
        Button unlock = primaryButton("Open");
        unlock.setOnClickListener(v -> {
            if (pin.getText().toString().trim().equals(prefs().getString("applock_pin", ""))) {
                appUnlocked = true;
                buildShell();
                loadProfilePhoto();
                loadFiles(true);
            } else toast("Incorrect PIN");
        });
        root.addView(unlock);
        if (Build.VERSION.SDK_INT >= 28) {
            Button bio = new Button(this);
            bio.setText("Unlock with fingerprint");
            bio.setTextColor(ACCENT);
            bio.setBackgroundColor(Color.TRANSPARENT);
            bio.setAllCaps(false);
            bio.setOnClickListener(v -> biometricUnlock());
            root.addView(bio);
        }
        setContentView(root);
    }

    private void biometricUnlock() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            android.hardware.biometrics.BiometricPrompt prompt =
                    new android.hardware.biometrics.BiometricPrompt.Builder(this)
                            .setTitle("Open TeleSpace")
                            .setSubtitle("Place your fingerprint")
                            .setNegativeButton("Cancel", getMainExecutor(), (d, w) -> { })
                            .build();
            prompt.authenticate(new android.os.CancellationSignal(), getMainExecutor(),
                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                            appUnlocked = true;
                            buildShell();
                            loadProfilePhoto();
                            loadFiles(true);
                        }
                        @Override
                        public void onAuthenticationError(int code, CharSequence msg) {
                            toast("Fingerprint failed: " + msg);
                        }
                    });
        } catch (Exception e) {
            toast("Fingerprint unavailable, enter PIN");
        }
    }

    private void openTransfers() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔁 Transfer Queue", () -> showTab(currentTab)));
        List<DriveItem> sending = new ArrayList<>();
        for (DriveItem it : allItems) if (it.sending) sending.add(it);
        if (sending.isEmpty() && fileProgress.isEmpty()) {
            col.addView(emptyText("No uploads or downloads in progress."));
        }
        for (DriveItem it : sending) {
            LinearLayout wrap = card();
            wrap.addView(text("⬆️ " + it.name, 15, DARK, true));
            Long done = fileProgress.get(it.fileId);
            wrap.addView(text(it.size > 0 && done != null
                    ? humanSize(done) + " / " + humanSize(it.size) : "Uploading…", 13, MUTED, false));
            Button cancel = smallButton("Cancel");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42));
            lp.topMargin = dp(10);
            cancel.setLayoutParams(lp);
            cancel.setOnClickListener(v -> confirmDelete(it));
            wrap.addView(cancel);
            col.addView(wrap);
        }
        Set<String> queued = prefs().getStringSet("transfer_queue", new LinkedHashSet<>());
        if (!queued.isEmpty()) {
            col.addView(emptyText("In queue: " + queued.size() + " files (they'll remain even if the app is closed)."));
        }
        Button pause = smallButton(queuePaused ? "Start Queue" : "Pause Queue");
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        pp.topMargin = dp(16);
        pause.setLayoutParams(pp);
        pause.setOnClickListener(v -> {
            queuePaused = !queuePaused;
            if (!queuePaused) resumeTransferQueue();
            openTransfers();
        });
        col.addView(pause);
        Button refresh = smallButton("Check Again");
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        rp.topMargin = dp(16);
        refresh.setLayoutParams(rp);
        refresh.setOnClickListener(v -> openTransfers());
        col.addView(refresh);
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private void openInsights() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("📊 Storage Insights", () -> showTab(currentTab)));
        Map<String, Long> byKind = new HashMap<>();
        Map<String, Integer> countKind = new HashMap<>();
        for (DriveItem it : allItems) {
            if (it.vault || it.trash) continue;
            byKind.put(it.kind, byKind.getOrDefault(it.kind, 0L) + Math.max(0, it.size));
            countKind.put(it.kind, countKind.getOrDefault(it.kind, 0) + 1);
        }
        LinearLayout chartCard = card();
        chartCard.addView(new InsightsView(this, byKind));
        col.addView(chartCard);
        LinearLayout list = card();
        list.setPadding(dp(10), dp(6), dp(10), dp(6));
        String[] kinds = {"Photos", "Videos", "Audio", "Documents", "Notes", "File"};
        boolean first = true;
        for (String k : kinds) {
            if (!byKind.containsKey(k)) continue;
            if (!first) list.addView(divider());
            first = false;
            list.addView(menuRow(iconForKind(k), k,
                    countKind.get(k) + " items • " + humanSize(byKind.get(k)), null));
        }
        if (first) list.addView(emptyText("No files in the cloud yet."));
        col.addView(list);
        LinearLayout phone = card();
        phone.addView(text("Phone Storage", 16, DARK, true));
        phone.addView(storageBarView());
        col.addView(phone);
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private String iconForKind(String k) {
        if ("Photos".equals(k)) return "🖼️";
        if ("Videos".equals(k)) return "🎬";
        if ("Audio".equals(k)) return "🎵";
        if ("Notes".equals(k)) return "📝";
        return "📄";
    }

    final class InsightsView extends View {
        private final Map<String, Long> data;
        InsightsView(android.content.Context ctx, Map<String, Long> data) {
            super(ctx);
            this.data = data;
            setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(190)));
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long total = 0;
            for (long v : data.values()) total += v;
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (total == 0) {
                paint.setColor(MUTED); paint.setTextSize(dp(15.5f));
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("No information", getWidth() / 2f, getHeight() / 2f, paint);
                return;
            }
            int[] colors = {0xFF2AABEE, 0xFF31C453, 0xFFFF9500, 0xFFAF52DE, 0xFFFF2D92, 0xFF00C7BE};
            float cx = getWidth() / 2f, cy = dp(88), r = dp(72);
            RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
            float start = -90f;
            int i = 0;
            for (Map.Entry<String, Long> e : data.entrySet()) {
                float sweep = 360f * e.getValue() / total;
                paint.setColor(colors[i++ % colors.length]);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(30));
                canvas.drawArc(oval, start, Math.max(sweep - 2, 1), false, paint);
                start += sweep;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(DARK);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(18));
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            canvas.drawText(humanSize(total), cx, cy + dp(6), paint);
        }
    }

    // ------------------------------------------------- device / internal

    private boolean hasMediaPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestMediaPermissions(Runnable after) {
        if (hasMediaPermission()) { if (after != null) after.run(); return; }
        String[] perms = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        requestPermissions(perms, REQ_PERMS);
        toast("Allow access to phone files, then reopen");
    }

    private boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                toast("Turn on “All files access” and come back");
            } catch (Exception e) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ignored) { toast("Couldn't open Settings"); }
            }
        }
    }

    private void scanDeviceCounts(TextView target) {
        if (!hasMediaPermission()) {
            target.setText("Permission is needed to count photos/videos on your phone.");
            target.setOnClickListener(v -> requestMediaPermissions(null));
            return;
        }
        new Thread(() -> {
            long photos = countMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            long videos = countMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI);
            long audios = countMedia(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI);
            long docs = 0, apps = 0, archives = 0;
            File root = Environment.getExternalStorageDirectory();
            List<File> files = new ArrayList<>();
            collectFiles(root, files, 4000, 2);
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.endsWith(".apk")) apps++;
                else if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")) archives++;
                else if (n.endsWith(".pdf") || n.endsWith(".doc") || n.endsWith(".docx")
                        || n.endsWith(".xls") || n.endsWith(".xlsx") || n.endsWith(".ppt")
                        || n.endsWith(".pptx") || n.endsWith(".txt")) docs++;
            }
            String s = "Photos " + photos + "   •   Videos " + videos + "   •   Audio " + audios
                    + "\nDocuments " + docs + "   •   Apps (APK) " + apps + "   •   Archives " + archives;
            runOnUiThread(() -> target.setText(s));
        }).start();
    }

    private long countMedia(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{MediaStore.MediaColumns._ID},
                null, null, null)) {
            return c == null ? 0 : c.getCount();
        } catch (Exception e) { return 0; }
    }

    private void collectFiles(File dir, List<File> out, int limit, int depth) {
        if (dir == null || depth < 0 || out.size() >= limit) return;
        File[] kids;
        try { kids = dir.listFiles(); } catch (Exception e) { return; }
        if (kids == null) return;
        for (File f : kids) {
            if (out.size() >= limit) return;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) collectFiles(f, out, limit, depth - 1);
            } else out.add(f);
        }
    }

    private LinearLayout storageBarView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            long used = total - free;
            box.addView(text("Used " + humanSize(used) + "  •  Free " + humanSize(free)
                    + "  •  Total " + humanSize(total), 14.5f, DARK, true));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackground(round(blend(LINE, CARD, 0.55f), 8));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(14));
            bp.topMargin = dp(10);
            bar.setLayoutParams(bp);
            View usedView = new View(this);
            usedView.setBackground(round(BUTTON_BLUE, 8));
            float frac = total > 0 ? (float) used / total : 0;
            usedView.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Math.max(frac, 0.01f)));
            bar.addView(usedView);
            View freeView = new View(this);
            freeView.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Math.max(1 - frac, 0.01f)));
            bar.addView(freeView);
            box.addView(bar);
        } catch (Exception e) {
            box.addView(text("Storage information unavailable", 14, MUTED, false));
        }
        return box;
    }

    private View buildInternal() {
        showHidden = prefs().getBoolean("show_hidden_files", false);
        if (localDir == null) localDir = Environment.getExternalStorageDirectory();
        LinearLayout col = new LinearLayout(this);
        col.addView(titleRow("📱", "Internal Storage", localDir.getAbsolutePath()));

        if (!hasAllFilesAccess()) {
            LinearLayout warn = card();
            warn.addView(text("To see files across your whole phone, “All files access” permission is needed. "
                    + "This is only for browsing/backing up your files.", 14, DARK, false));
            Button grant = smallButton("Allow");
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(44));
            gp.topMargin = dp(12);
            grant.setLayoutParams(gp);
            grant.setOnClickListener(v -> requestAllFilesAccess());
            warn.addView(grant);
            col.addView(warn);
        }
        requestMediaPermissions(null);

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(14);
        tools.setLayoutParams(tp);
        if (localDir.getParentFile() != null
                && !localDir.equals(Environment.getExternalStorageDirectory())) {
            Button up = smallButton("Up");
            up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1f));
            up.setOnClickListener(v -> { localDir = localDir.getParentFile(); showTab("internal"); });
            tools.addView(up);
        }
        Button hidden = smallButton(showHidden ? "Hide Hidden" : "Show Hidden");
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        hp.leftMargin = dp(8);
        hidden.setLayoutParams(hp);
        hidden.setOnClickListener(v -> {
            showHidden = !showHidden;
            prefs().edit().putBoolean("show_hidden_files", showHidden).apply();
            showTab("internal");
        });
        tools.addView(hidden);
        Button newFolder = smallButton("New Folder");
        LinearLayout.LayoutParams nfp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        nfp.leftMargin = dp(8);
        newFolder.setLayoutParams(nfp);
        newFolder.setOnClickListener(v -> createLocalFolder());
        tools.addView(newFolder);
        col.addView(tools);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        File[] kids = null;
        try { kids = localDir.listFiles(); } catch (Exception ignored) { }
        if (kids == null || kids.length == 0) {
            box.addView(emptyText("This folder is empty, or can't be read without permission."));
        } else {
            List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
            for (File f : kids) {
                if (!showHidden && f.getName().startsWith(".")) continue;
                if (f.isDirectory()) dirs.add(f); else files.add(f);
            }
            java.util.Collections.sort(dirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            java.util.Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            // Internal Storage: each item on its own separate full-width
            // row/line, never two or more per line (Khalilur's rule)
            for (File f : dirs) box.addView(localRow(f));
            for (File f : files) box.addView(localRow(f));
        }
        return scrollPage(col);
    }

    private LinearLayout localRow(File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundStroke(CARD, LINE, 1.25f, 16));
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(9);
        row.setLayoutParams(rp);
        row.addView(iconChip(f.isDirectory() ? "📁" : localIcon(f.getName()), 52));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        TextView name = text(f.isDirectory() ? f.getName() : displayName(f.getName()), 15.5f, DARK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        TextView lsub = text(f.isDirectory() ? "Folder" : humanSize(f.length()), 12.5f, MUTED, false);
        lsub.setPadding(0, dp(2), 0, 0);
        texts.addView(lsub);
        row.addView(texts);
        row.addView(text("⋯", 22, ACCENT, true));
        pressable(row);
        row.setOnClickListener(v -> {
            if (f.isDirectory()) { localDir = f; showTab("internal"); }
            else localFileActions(f);
        });
        row.setOnLongClickListener(v -> { localFileActions(f); return true; });
        return row;
    }

    private String localIcon(String name) {
        String mime = mimeOf(name);
        if (mime.startsWith("image/")) return "🖼️";
        if (mime.startsWith("video/")) return "🎬";
        if (mime.startsWith("audio/")) return "🎵";
        if (name.toLowerCase(Locale.US).endsWith(".pdf")) return "📕";
        if (name.toLowerCase(Locale.US).endsWith(".zip")) return "🗜️";
        if (name.toLowerCase(Locale.US).endsWith(".apk")) return "📱";
        return "📄";
    }

    private void createLocalFolder() {
        EditText name = dialogInput("Folder name");
        new AlertDialog.Builder(this, dialogTheme()).setTitle("New folder").setView(name)
                .setPositiveButton("Create", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    File f = new File(localDir, n);
                    if (f.mkdirs() || f.exists()) { toast("Folder created"); showTab("internal"); }
                    else toast("Folder not created — permission may be required");
                }).setNegativeButton("Cancel", null).show();
    }

    private void localFileActions(File f) {
        List<String> opts = new ArrayList<>();
        if (!f.isDirectory()) opts.add("▶️ Open");
        opts.add("Upload to cloud");
        if (!f.isDirectory()) opts.add("Encrypt and upload (AES-256)");
        if (!f.isDirectory()) opts.add("Compress (ZIP)");
        if (f.getName().toLowerCase(Locale.US).endsWith(".zip")) opts.add("Extract");
        opts.add("Rename");
        opts.add("Copy path");
        opts.add(useRecycleBin() ? "Move to Recycle Bin" : "Delete permanently");
        new AlertDialog.Builder(this, dialogTheme()).setTitle(f.getName())
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    String c = opts.get(w);
                    if (c.contains("Open")) openLocalFile(f);
                    else if (c.contains("Upload")) {
                        toast("Uploading: " + f.getName());
                        new Thread(() -> {
                            if (f.isDirectory()) {
                                List<File> files = new ArrayList<>();
                                collectFiles(f, files, 500, 5);
                                for (File x : files) uploadLocalFile(x, x.getName(), mimeOf(x.getName()), null, true);
                                runOnUiThread(() -> toast(files.size() + " files sent for upload"));
                            } else {
                                uploadLocalFile(f, f.getName(), mimeOf(f.getName()), null, false);
                            }
                        }).start();
                    }
                    else if (c.contains("Encrypt")) encryptUpload(f);
                    else if (c.contains("Compress")) compressFile(f);
                    else if (c.contains("Extract")) extractFile(f);
                    else if (c.contains("Rename")) renameLocal(f);
                    else if (c.contains("Copy")) copyText(f.getAbsolutePath());
                    else if (c.contains("Recycle") || c.contains("Delete")) {
                        if (useRecycleBin()) {
                            if (confirmDeleteOn()) {
                                new AlertDialog.Builder(this, dialogTheme()).setTitle("Move to Recycle Bin?")
                                        .setMessage(f.getName())
                                        .setPositiveButton("Send", (d2, w2) -> recycleLocal(f))
                                        .setNegativeButton("Cancel", null).show();
                            } else recycleLocal(f);
                        } else {
                            Runnable del = () -> new Thread(() -> {
                                deleteRecursive(f);
                                runOnUiThread(() -> { toast("Deleted"); showTab(currentTab); });
                            }).start();
                            if (confirmDeleteOn()) {
                                new AlertDialog.Builder(this, dialogTheme()).setTitle("Delete permanently?")
                                        .setMessage(f.getName())
                                        .setPositiveButton("Delete", (d2, w2) -> del.run())
                                        .setNegativeButton("Cancel", null).show();
                            } else del.run();
                        }
                    }
                }).show();
    }

    private void renameLocal(File f) {
        EditText name = dialogInput("");
        name.setText(f.getName());
        new AlertDialog.Builder(this, dialogTheme()).setTitle("New name").setView(name)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    File dst = new File(f.getParentFile(), n);
                    if (f.renameTo(dst)) { toast("Renamed"); showTab(currentTab); }
                    else toast("Couldn't rename");
                }).setNegativeButton("Cancel", null).show();
    }

    private File recycleDir() {
        File dir = new File(getExternalFilesDir(null), "RecycleBin");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private void recycleLocal(File f) {
        new Thread(() -> {
            try {
                File dst = new File(recycleDir(), System.currentTimeMillis() + "-" + f.getName());
                if (!f.renameTo(dst)) {
                    if (f.isDirectory()) throw new IllegalStateException("Couldn't move folder");
                    copyFile(f, dst);
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
                runOnUiThread(() -> { toast("Moved to Recycle Bin"); showTab(currentTab); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Could not send: " + e.getMessage()));
            }
        }).start();
    }

    // ------------------------------------------------------------- Tools tab

    private View buildTools() {
        LinearLayout col = new LinearLayout(this);
        col.addView(titleRow("🧰", "Tools", "Cleanup, files and premium tools"));

        col.addView(sectionHeader("📊 Storage Analyzer", null, null));
        LinearLayout analyzer = card();
        analyzer.addView(storageBarView());
        analyzer.addView(compactMenuRow("📈", "Storage Insights", "How much space each file type uses in the cloud",
                this::openInsights));
        col.addView(analyzer);

        col.addView(sectionHeader("🧹 Cleanup", null, null));
        LinearLayout cleanup = card();
        cleanup.setPadding(dp(10), dp(6), dp(10), dp(6));
        cleanup.addView(compactMenuRow("🐘", "Large Files", "Find large files and free up space", this::openLargeFiles));
        cleanup.addView(divider());
        cleanup.addView(compactMenuRow("👯", "Duplicates", "Delete extra copies of the same file", this::openDuplicates));
        cleanup.addView(divider());
        cleanup.addView(compactMenuRow("🗑️", "Recycle Bin", "Restore deleted files or delete them permanently", this::openRecycleBin));
        col.addView(cleanup);

        col.addView(sectionHeader("📂 Files", null, null));
        LinearLayout files = card();
        files.setPadding(dp(10), dp(6), dp(10), dp(6));
        files.addView(compactMenuRow("⬇️", "Downloads", "Downloaded files", () -> {
            localDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            currentTab = "internal"; buildNav(); showTab("internal");
        }));
        files.addView(divider());
        files.addView(compactMenuRow("🙈", "Hidden Files", "Show hidden files", () -> {
            showHidden = true;
            prefs().edit().putBoolean("show_hidden_files", true).apply();
            localDir = Environment.getExternalStorageDirectory();
            currentTab = "internal"; buildNav(); showTab("internal");
        }));
        files.addView(divider());
        files.addView(compactMenuRow("🗜️", "Compress", "ZIP this file", () -> pickForZip(false)));
        files.addView(divider());
        files.addView(compactMenuRow("📂", "Extract", "Open ZIP file", () -> pickForZip(true)));
        files.addView(divider());
        files.addView(compactMenuRow("📱", "Apps", "Apps on this phone", this::openApps));
        col.addView(files);

        col.addView(sectionHeader("👑 Premium", null, null));
        LinearLayout prem = card();
        prem.setPadding(dp(10), dp(6), dp(10), dp(6));
        prem.addView(compactMenuRow("📲", "Backup your entire phone",
                "Full phone backup including WhatsApp", this::openFullBackup));
        prem.addView(divider());
        prem.addView(compactMenuRow("♻️", "Auto Backup", "Folder will back up automatically", this::openAutoBackup));
        prem.addView(divider());
        prem.addView(compactMenuRow("🔁", "Transfer Queue", "Upload/download status", this::openTransfers));
        prem.addView(divider());
        prem.addView(compactMenuRow("🔐", "App Lock",
                prefs().getBoolean("applock", false) ? "On — PIN/fingerprint" : "Lock the app with a PIN",
                this::toggleAppLock));
        prem.addView(divider());
        prem.addView(compactMenuRow("🚫", "Screenshot Block",
                prefs().getBoolean("screenshot_block", false) ? "On — screenshots are blocked" : "Close",
                () -> {
                    boolean on = !prefs().getBoolean("screenshot_block", false);
                    prefs().edit().putBoolean("screenshot_block", on).apply();
                    if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    toast(on ? "Screenshot Block on" : "Screenshot Block turned off");
                    showTab("tools");
                }));
        prem.addView(divider());
        prem.addView(compactMenuRow("💽", "Multiple Drives",
                "Separate channel/group = separate drive (Personal/Work/Photos)", () -> {
                    String[] kinds = {"Channel Drive", "Group Drive"};
                    new AlertDialog.Builder(this, dialogTheme()).setTitle("New Drive")
                            .setItems(kinds, (d, w) -> {
                                EditText name = dialogInput("");
                                name.setHint("Drive name (e.g. Work)");
                                new AlertDialog.Builder(this, dialogTheme()).setTitle(kinds[w]).setView(name)
                                        .setPositiveButton("Next", (d2, w2) -> {
                                            String n = name.getText().toString().trim();
                                            if (validNewFolder(n)) pickLinkChat(n, w == 0 ? "channel" : "group");
                                        }).setNegativeButton("Cancel", null).show();
                            }).show();
                }));
        prem.addView(divider());
        prem.addView(compactMenuRow(darkTheme ? "☀️" : "🌙", darkTheme ? "Light Theme" : "Dark Theme",
                "Change theme", () -> {
                    prefs().edit().putString("theme_mode", darkTheme ? "light" : "dark")
                            .putBoolean("dark", !darkTheme).apply();
                    applyTheme(); buildShell();
                }));
        col.addView(prem);

        TextView footer = text("TeleSpace  •  Version 1.4", 12.5f, MUTED, true);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(22), 0, 0);
        col.addView(footer);
        return scrollPage(col);
    }

    private void toggleAppLock() {
        if (prefs().getBoolean("applock", false)) {
            enterPinDialog("Enter PIN to turn off App Lock", pin -> {
                if (pin.equals(prefs().getString("applock_pin", ""))) {
                    prefs().edit().putBoolean("applock", false).apply();
                    toast("App Lock turned off");
                    if (settingsOpen) openSettings(); else showTab("tools");
                } else toast("Incorrect PIN");
            });
        } else {
            setPinDialog("Set App Lock PIN", pin -> {
                prefs().edit().putString("applock_pin", pin).putBoolean("applock", true).apply();
                appUnlocked = true;
                toast("App Lock enabled");
                if (settingsOpen) openSettings(); else showTab("tools");
            });
        }
    }

    private List<File> scanPhoneFiles(int limit) {
        List<File> files = new ArrayList<>();
        collectFiles(Environment.getExternalStorageDirectory(), files, limit, 4);
        return files;
    }

    private void openLargeFiles() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🐘 Large Files", () -> showTab("tools")));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("tools"));
        requestMediaPermissions(null);
        new Thread(() -> {
            List<File> files = scanPhoneFiles(6000);
            files.removeIf(f -> f.length() < 50L * 1024 * 1024);
            java.util.Collections.sort(files, (a, b) -> Long.compare(b.length(), a.length()));
            List<File> top = files.subList(0, Math.min(files.size(), 60));
            runOnUiThread(() -> {
                box.removeAllViews();
                if (top.isEmpty()) box.addView(emptyText("No files larger than 50 MB found."));
                for (File f : top) box.addView(localRow(f));
            });
        }).start();
    }

    private void openDuplicates() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("👯 Duplicates", () -> showTab("tools")));
        col.addView(text("Files with the same name and size — searched on both your phone and the cloud.",
                13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("tools"));
        requestMediaPermissions(null);
        new Thread(() -> {
            Map<String, List<File>> groups = new HashMap<>();
            for (File f : scanPhoneFiles(6000)) {
                if (f.length() == 0) continue;
                String key = f.getName().toLowerCase(Locale.US) + "|" + f.length();
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
            }
            // cloud duplicates by name+size
            Map<String, List<DriveItem>> cloudGroups = new HashMap<>();
            for (DriveItem it : allItems) {
                if (it.size == 0 || it.vault || it.trash) continue;
                String key = it.name.toLowerCase(Locale.US) + "|" + it.size;
                cloudGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(it);
            }
            runOnUiThread(() -> {
                box.removeAllViews();
                boolean any = false;
                for (List<File> g : groups.values()) {
                    if (g.size() < 2) continue;
                    any = true;
                    box.addView(sectionHeader("📱 " + g.get(0).getName() + " × " + g.size(), null, null));
                    for (File f : g) box.addView(localRow(f));
                }
                for (List<DriveItem> g : cloudGroups.values()) {
                    if (g.size() < 2) continue;
                    any = true;
                    box.addView(sectionHeader("☁️ " + g.get(0).name + " × " + g.size(), null, null));
                    for (DriveItem it : g) box.addView(itemRow(it));
                }
                if (!any) box.addView(emptyText("No duplicate files found."));
            });
        }).start();
    }

    private void openRecycleBin() {
        Runnable back = settingsOpen ? this::openSettings : () -> showTab("tools");
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🗑️ Recycle Bin", back));
        List<DriveItem> cloudTrash = new ArrayList<>();
        for (DriveItem it : allItems) if (it.trash) cloudTrash.add(it);
        if (!cloudTrash.isEmpty()) {
            col.addView(sectionHeader("☁️ Cloud files", null, null));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            col.addView(box);
            fillItemList(box, cloudTrash, "");
        }
        File[] kids = recycleDir().listFiles();
        if (kids != null && kids.length > 0) {
            col.addView(sectionHeader("📱 Phone files", null, null));
            for (File f : kids) {
                LinearLayout wrap = card();
                wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                wrap.addView(menuRow("🗑️", displayName(f.getName().replaceFirst("^\\d+-", "")),
                        humanSize(f.length()) + " • Tap to restore/delete",
                        () -> recycleActions(f)));
                col.addView(wrap);
            }
            Button empty = smallButton("Empty Recycle Bin");
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
            ep.topMargin = dp(16);
            empty.setLayoutParams(ep);
            empty.setOnClickListener(v -> {
                Runnable act = () -> new Thread(() -> {
                    File[] all = recycleDir().listFiles();
                    if (all != null) for (File f : all) deleteRecursive(f);
                    runOnUiThread(this::openRecycleBin);
                }).start();
                if (!confirmDeleteOn()) { act.run(); return; }
                new AlertDialog.Builder(this, dialogTheme())
                        .setTitle("Permanently delete everything?")
                        .setPositiveButton("Delete", (d, w) -> act.run())
                        .setNegativeButton("Cancel", null).show();
            });
            col.addView(empty);
        }
        if (cloudTrash.isEmpty() && (kids == null || kids.length == 0)) {
            col.addView(emptyText("Recycle Bin is empty."));
        }
        showSubScreen(scrollPage(col), back);
    }

    private void recycleActions(File f) {
        String[] opts = {"↩️ Restore to Downloads", "Delete permanently"};
        new AlertDialog.Builder(this, dialogTheme()).setTitle(f.getName().replaceFirst("^\\d+-", ""))
                .setItems(opts, (d, w) -> new Thread(() -> {
                    try {
                        if (w == 0) {
                            File dstDir = Environment.getExternalStoragePublicDirectory(
                                    Environment.DIRECTORY_DOWNLOADS);
                            //noinspection ResultOfMethodCallIgnored
                            dstDir.mkdirs();
                            File dst = new File(dstDir, f.getName().replaceFirst("^\\d+-", ""));
                            if (!f.renameTo(dst)) { copyFile(f, dst); //noinspection ResultOfMethodCallIgnored
                                f.delete(); }
                            runOnUiThread(() -> toast("Restored: Downloads"));
                        } else {
                            deleteRecursive(f);
                            runOnUiThread(() -> toast("Permanently deleted"));
                        }
                        runOnUiThread(this::openRecycleBin);
                    } catch (Exception e) {
                        runOnUiThread(() -> toast("Failed: " + e.getMessage()));
                    }
                }).start()).show();
    }

    private void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private void pickForZip(boolean extract) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(extract ? "application/zip" : "*/*");
        try { startActivityForResult(intent, extract ? REQ_EXTRACT_PICK : REQ_ZIP_PICK); }
        catch (Exception e) { toast("Could not select file"); }
    }

    private void compressUri(Uri uri) {
        new Thread(() -> {
            try {
                String name = queryName(uri);
                File dir = new File(getCacheDir(), "uploads");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File tmp = new File(dir, sanitize(name));
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IllegalStateException("Could not read file");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                compressFile(tmp);
            } catch (Exception e) {
                runOnUiThread(() -> toast("Compress failed: " + e.getMessage()));
            }
        }).start();
    }

    private void compressFile(File f) {
        new Thread(() -> {
            try {
                File outDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                //noinspection ResultOfMethodCallIgnored
                outDir.mkdirs();
                File zip = new File(outDir, f.getName() + ".zip");
                try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip))) {
                    addToZip(zos, f, f.getName());
                }
                runOnUiThread(() -> toast("ZIP created: Downloads/" + zip.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Compress failed: " + e.getMessage()));
            }
        }).start();
    }

    private void addToZip(ZipOutputStream zos, File f, String entryName) throws Exception {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) addToZip(zos, k, entryName + "/" + k.getName());
            return;
        }
        zos.putNextEntry(new ZipEntry(entryName));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        }
        zos.closeEntry();
    }

    private void extractUri(Uri uri) {
        new Thread(() -> {
            try {
                String name = queryName(uri);
                File tmp = new File(getCacheDir(), sanitize(name));
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IllegalStateException("Could not read file");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                extractFile(tmp);
            } catch (Exception e) {
                runOnUiThread(() -> toast("Extract failed: " + e.getMessage()));
            }
        }).start();
    }

    private void extractFile(File zip) {
        new Thread(() -> {
            try {
                File outDir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS),
                        zip.getName().replaceAll("(?i)\\.zip$", "") + "-extracted");
                //noinspection ResultOfMethodCallIgnored
                outDir.mkdirs();
                int count = 0;
                try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zip))) {
                    ZipEntry entry;
                    byte[] buf = new byte[65536];
                    while ((entry = zis.getNextEntry()) != null) {
                        File dst = new File(outDir, entry.getName());
                        // zip-slip guard
                        if (!dst.getCanonicalPath().startsWith(outDir.getCanonicalPath())) continue;
                        if (entry.isDirectory()) {
                            //noinspection ResultOfMethodCallIgnored
                            dst.mkdirs();
                        } else {
                            //noinspection ResultOfMethodCallIgnored
                            dst.getParentFile().mkdirs();
                            try (OutputStream out = new FileOutputStream(dst)) {
                                int n;
                                while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                            }
                            count++;
                        }
                        zis.closeEntry();
                    }
                }
                int c = count;
                runOnUiThread(() -> toast(c + " files extracted to: Downloads/" + outDir.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Extract failed: " + e.getMessage()));
            }
        }).start();
    }

    private void openApps() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("📱 Apps", () -> showTab("tools")));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("tools"));
        new Thread(() -> {
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<android.content.pm.ResolveInfo> apps =
                    getPackageManager().queryIntentActivities(main, 0);
            java.util.Collections.sort(apps, (a, b) -> a.loadLabel(getPackageManager()).toString()
                    .compareToIgnoreCase(b.loadLabel(getPackageManager()).toString()));
            runOnUiThread(() -> {
                box.removeAllViews();
                box.addView(text(apps.size() + " apps", 14, MUTED, false));
                for (android.content.pm.ResolveInfo ri : apps) {
                    String label = ri.loadLabel(getPackageManager()).toString();
                    String pkg = ri.activityInfo.packageName;
                    LinearLayout wrap = card();
                    wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                    wrap.addView(menuRow("📱", label, pkg, () -> {
                        String[] opts = {"▶️ Open app", "App settings", "Copy package name"};
                        new AlertDialog.Builder(this, dialogTheme()).setTitle(label)
                                .setItems(opts, (d, w) -> {
                                    if (w == 0) {
                                        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                                        if (launch != null) startActivity(launch);
                                        else toast("Couldn't open");
                                    } else if (w == 1) {
                                        startActivity(new Intent(
                                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:" + pkg)));
                                    } else copyText(pkg);
                                }).show();
                    }));
                    box.addView(wrap);
                }
            });
        }).start();
    }

    // ------------------------------------------------------------- backup

    private void openFullBackup() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("📲 Backup your entire phone", () -> showTab(currentTab)));
        LinearLayout info = card();
        info.addView(text("Back up your whole phone to your Telegram cloud with one tap — "
                + "Photos, videos, documents, Downloads, including WhatsApp media and database folders "
                + "Everything readable. Files already backed up won't be sent again (they'll be skipped), "
                + "If you stop midway, resuming later will continue from where it left off.", 14, DARK, false));
        TextView limit = text("⚠️ Under Android rules, private data inside other apps "
                + "(for example, a WhatsApp chat database not in a folder) can't be read without root. "
                + "Media and backup files in WhatsApp's Android/media/com.whatsapp folder will be included. "
                + "Grant “All files access” permission for full access.", 13, MUTED, false);
        limit.setPadding(0, dp(10), 0, 0);
        info.addView(limit);
        col.addView(info);

        TextView status = text(prefs().getString("fullbackup_status", "No backup has been run yet."),
                14, MUTED, false);
        status.setPadding(0, dp(16), 0, 0);
        col.addView(status);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(BUTTON_BLUE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(10));
        bp.topMargin = dp(12);
        bar.setLayoutParams(bp);
        col.addView(bar);

        Button start = primaryButton(backupRunning ? "Backup in progress…" : "Back Up Full Phone Now");
        start.setOnClickListener(v -> {
            if (backupRunning) { toast("Backup already in progress"); return; }
            if (!hasAllFilesAccess()) requestAllFilesAccess();
            requestMediaPermissions(null);
            runFullBackup(status, bar, start);
        });
        col.addView(start);
        Button stop = smallButton("Stop Backup");
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        sp.topMargin = dp(10);
        stop.setLayoutParams(sp);
        stop.setOnClickListener(v -> { backupCancel = true; toast("Stopping…"); });
        col.addView(stop);
        Button versionMode = smallButton(prefs().getBoolean("backup_replace", false)
                ? "Changed files: old versions will be deleted"
                : "Changed files: all versions will be kept");
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        vp.topMargin = dp(10);
        versionMode.setLayoutParams(vp);
        versionMode.setOnClickListener(v -> {
            prefs().edit().putBoolean("backup_replace",
                    !prefs().getBoolean("backup_replace", false)).apply();
            openFullBackup();
        });
        col.addView(versionMode);
        Button restore = smallButton("View Backup Files / Restore");
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        rp.topMargin = dp(10);
        restore.setLayoutParams(rp);
        restore.setOnClickListener(v -> {
            Folder f = folderByName("Phone Backup");
            if (f == null) {
                f = new Folder("Phone Backup", FOLDER_COLORS[1]);
                List<Folder> list = folders(); list.add(f); saveFolders(list);
            }
            openFolderView(f);
        });
        col.addView(restore);
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private void runFullBackup(TextView status, ProgressBar bar, Button start) {
        backupRunning = true;
        backupCancel = false;
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        start.setText("Backup in progress…");
        new Thread(() -> {
            try {
                Folder backupFolder = folderByName("Phone Backup");
                if (backupFolder == null) {
                    backupFolder = new Folder("Phone Backup", FOLDER_COLORS[1]);
                    List<Folder> list = folders(); list.add(backupFolder); saveFolders(list);
                }
                File root = Environment.getExternalStorageDirectory();
                List<File> candidates = new ArrayList<>();
                // WhatsApp first (media + databases folders where readable)
                String[] whatsPaths = {
                        "Android/media/com.whatsapp/WhatsApp",
                        "Android/media/com.whatsapp.w4b/WhatsApp Business",
                        "WhatsApp", "WhatsApp Business"};
                for (String p : whatsPaths) {
                    File wa = new File(root, p);
                    if (wa.exists()) collectFiles(wa, candidates, 20000, 6);
                }
                String[] mainPaths = {"DCIM", "Pictures", "Movies", "Music", "Download",
                        "Documents", "Recordings", "Telegram"};
                for (String p : mainPaths) {
                    File d = new File(root, p);
                    if (d.exists()) collectFiles(d, candidates, 30000, 5);
                }
                // de-duplicate by path, drop tiny/empty and TeleSpace's own recycle
                Map<String, File> unique = new HashMap<>();
                for (File f : candidates) {
                    if (f.length() == 0) continue;
                    if (f.getAbsolutePath().contains("RecycleBin")) continue;
                    unique.put(f.getAbsolutePath(), f);
                }
                List<File> files = new ArrayList<>(unique.values());
                Set<String> done = new LinkedHashSet<>(
                        prefs().getStringSet("backed_up", new LinkedHashSet<>()));
                int total = files.size(), sent = 0, skipped = 0, failed = 0;
                for (int i = 0; i < files.size(); i++) {
                    if (backupCancel) break;
                    File f = files.get(i);
                    String key = f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified();
                    if (done.contains(key)) { skipped++; }
                    else if (uploadLocalFile(f, f.getName(), mimeOf(f.getName()), backupFolder, true)) {
                        if (prefs().getBoolean("backup_replace", false)) {
                            for (DriveItem old : new ArrayList<>(allItems)) {
                                if (old.name.equals(f.getName())
                                        && backupFolder.name.equals(old.folder)) {
                                    TdApi.DeleteMessages del = new TdApi.DeleteMessages();
                                    del.chatId = savedChatId;
                                    del.messageIds = new long[]{old.messageId};
                                    del.revoke = true;
                                    send(del, o -> { });
                                    allItems.remove(old);
                                }
                            }
                        }
                        done.add(key);
                        sent++;
                        if (sent % 20 == 0) prefs().edit().putStringSet("backed_up", done).apply();
                        // gentle pacing so Telegram does not flood-limit
                        Thread.sleep(350);
                    } else failed++;
                    int pct = total == 0 ? 100 : (int) ((i + 1) * 100L / total);
                    String msg = "Backup: " + (i + 1) + "/" + total + " • Sent " + sent
                            + " • skip " + skipped + (failed > 0 ? " • Failed " + failed : "")
                            + "\n" + f.getName();
                    runOnUiThread(() -> { bar.setProgress(pct); status.setText(msg); });
                }
                prefs().edit().putStringSet("backed_up", done).apply();
                String summary = (backupCancel ? "Backup stopped. " : "Backup complete ✓ ")
                        + "Total " + total + " files, sent " + sent
                        + ", already existed " + skipped + (failed > 0 ? ", failed " + failed : "")
                        + ".\nLast: " + new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(new Date());
                prefs().edit().putString("fullbackup_status", summary).apply();
                runOnUiThread(() -> {
                    status.setText(summary);
                    bar.setProgress(100);
                    start.setText("Back Up Again");
                    toast(backupCancel ? "Backup stopped" : "Full phone backup complete ✓");
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Backup error: " + e.getMessage()));
            } finally {
                backupRunning = false;
            }
        }).start();
    }

    private void openAutoBackup() {
        Runnable back = settingsOpen ? this::openSettings : () -> showTab(currentTab);
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("♻️ Folder Sync", back));
        LinearLayout info = card();
        String tree = prefs().getString("autobackup_tree", "");
        info.addView(text(tree.isEmpty()
                ? "Choose a folder — new files in that folder will automatically back up to the Telegram cloud."
                : "Auto backup folder is set ✓\nNew files will go to the cloud automatically.", 14, DARK, false));
        TextView opt = text("Condition: " + (prefs().getBoolean("autobackup_wifi", true) ? "Wi-Fi only" : "Any network")
                + " • " + (prefs().getBoolean("autobackup_charging", false) ? "Only while charging" : "Run even when not charging")
                + " • Checks every ~6 hours", 13, MUTED, false);
        opt.setPadding(0, dp(8), 0, 0);
        info.addView(opt);
        col.addView(info);

        Button pick = primaryButton("Sync a Folder — Choose a Folder");
        pick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try { startActivityForResult(intent, REQ_PICK_FOLDER_TREE); }
            catch (Exception e) { toast("Couldn't select folder"); }
        });
        col.addView(pick);

        Button syncNow = primaryButton("Sync Now");
        syncNow.setOnClickListener(v -> syncFolderNow());
        col.addView(syncNow);

        LinearLayout toggles = card();
        toggles.setPadding(dp(10), dp(6), dp(10), dp(6));
        toggles.addView(menuRow("📶", "Back up on Wi-Fi only",
                prefs().getBoolean("autobackup_wifi", true) ? "On" : "Close", () -> {
                    boolean wifi = !prefs().getBoolean("autobackup_wifi", true);
                    prefs().edit().putBoolean("autobackup_wifi", wifi)
                            .putBoolean("wifi_only_upload", wifi).apply();
                    scheduleAutoBackup();
                    openAutoBackup();
                }));
        toggles.addView(divider());
        toggles.addView(menuRow("🔌", "Only while charging",
                prefs().getBoolean("autobackup_charging", false) ? "On" : "Close", () -> {
                    prefs().edit().putBoolean("autobackup_charging",
                            !prefs().getBoolean("autobackup_charging", false)).apply();
                    scheduleAutoBackup();
                    openAutoBackup();
                }));
        col.addView(toggles);
        showSubScreen(scrollPage(col), back);
    }

    private void scheduleAutoBackup() {
        try {
            JobScheduler scheduler = (JobScheduler) getSystemService(JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            if (prefs().getString("autobackup_tree", "").isEmpty()) {
                scheduler.cancel(BackupJobService.JOB_ID);
                return;
            }
            JobInfo.Builder builder = new JobInfo.Builder(BackupJobService.JOB_ID,
                    new ComponentName(this, BackupJobService.class))
                    .setPeriodic(6 * 60 * 60 * 1000L)
                    .setPersisted(true);
            builder.setRequiredNetworkType(prefs().getBoolean("autobackup_wifi", true)
                    ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY);
            if (prefs().getBoolean("autobackup_charging", false)) builder.setRequiresCharging(true);
            scheduler.schedule(builder.build());
        } catch (Exception ignored) { }
    }

    @Override
    public void onBackPressed() {
        if (backAction != null) {
            Runnable back = backAction;
            backAction = null;
            back.run();
            return;
        }
        if (homeShown && !"home".equals(currentTab)) {
            currentTab = "home";
            buildNav();
            showTab("home");
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------- premium extras

    private final Set<Long> selectedIds = new LinkedHashSet<>();
    private boolean gridMode = false;
    private String sortMode = "Date";
    private final List<Uri> shareQueue = new ArrayList<>();
    private volatile boolean queuePaused = false;

    private void sortItems(List<DriveItem> items) {
        if ("Name".equals(sortMode)) {
            java.util.Collections.sort(items, (a, b) -> a.name.compareToIgnoreCase(b.name));
        } else if ("Size".equals(sortMode)) {
            java.util.Collections.sort(items, (a, b) -> Long.compare(b.size, a.size));
        } else {
            java.util.Collections.sort(items, (a, b) -> Integer.compare(b.date, a.date));
        }
    }

    private void fillGrid(LinearLayout box, List<DriveItem> items, String emptyMsg) {
        box.removeAllViews();
        if (items.isEmpty()) { box.addView(emptyText(emptyMsg)); return; }
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 2, items.size()); j++) {
                DriveItem it = items.get(j);
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setBackground(roundStroke(
                        selectedIds.contains(it.messageId)
                                ? Color.parseColor(darkTheme ? "#1D3A52" : "#D8F0FE") : CARD,
                        selectedIds.contains(it.messageId) ? ACCENT : LINE, 1.25f, 18));
                cell.setPadding(dp(10), dp(16), dp(10), dp(14));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(5), dp(9), dp(5), 0);
                cell.setLayoutParams(lp);
                cell.addView(iconChip(iconFor(it), 74));
                TextView name = text(displayName(it.name), 13.5f, DARK, true);
                name.setGravity(Gravity.CENTER);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                name.setPadding(0, dp(8), 0, dp(2));
                cell.addView(name);
                TextView meta = text(it.kind + (it.size > 0 ? " • " + humanSize(it.size) : ""), 12.5f, MUTED, true);
                meta.setGravity(Gravity.CENTER);
                cell.addView(meta);
                cell.setOnClickListener(v -> {
                    if (!selectedIds.isEmpty()) {
                        if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
                        refreshCurrent();
                    } else showItemActions(it);
                });
                cell.setOnLongClickListener(v -> {
                    if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
                    refreshCurrent();
                    return true;
                });
                row.addView(cell);
            }
            box.addView(row);
        }
    }

    private LinearLayout selectionBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(round(BUTTON_BLUE, 16));
        bar.setPadding(dp(14), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        bar.setLayoutParams(lp);
        TextView count = text(selectedIds.size() + " selected", 15, Color.WHITE, true);
        count.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(count);
        bar.addView(selectionButton("Download", v -> {
            for (DriveItem it : allItems)
                if (selectedIds.contains(it.messageId) && it.fileId != 0) downloadItem(it, false);
            selectedIds.clear();
            showTab("cloud");
        }));
        bar.addView(selectionButton("Move", v -> {
            List<Folder> fs = folders();
            List<String> names = new ArrayList<>();
            names.add("No folder");
            for (Folder f : fs) if (f.chatId == 0) names.add("" + f.name);
            new AlertDialog.Builder(this, dialogTheme()).setTitle("Move to which folder?")
                    .setItems(names.toArray(new String[0]), (d, w) -> {
                        String target = names.get(w).startsWith("No folder") ? "" : names.get(w);
                        for (DriveItem it : allItems) if (selectedIds.contains(it.messageId)) {
                            it.folder = target;
                            editCaption(it);
                        }
                        selectedIds.clear();
                        toast("Moved");
                        showTab("cloud");
                    }).show();
        }));
        bar.addView(selectionButton("Delete", v -> {
            Runnable act = () -> {
                List<DriveItem> targets = new ArrayList<>();
                for (DriveItem it : allItems) if (selectedIds.contains(it.messageId)) targets.add(it);
                for (DriveItem it : targets) {
                    if (!it.trash && useRecycleBin()) {
                        it.trash = true;
                        editCaption(it);
                    } else {
                        TdApi.DeleteMessages fn = new TdApi.DeleteMessages();
                        fn.chatId = it.chatId != 0 ? it.chatId : savedChatId;
                        fn.messageIds = new long[]{it.messageId};
                        fn.revoke = true;
                        send(fn, o -> { });
                        allItems.remove(it);
                    }
                }
                selectedIds.clear();
                toast(useRecycleBin() ? "Moved to Recycle Bin" : "Deleted");
                showTab("cloud");
            };
            if (!confirmDeleteOn()) { act.run(); return; }
            new AlertDialog.Builder(this, dialogTheme())
                    .setTitle(selectedIds.size() + " files "
                            + (useRecycleBin() ? "Move to Recycle Bin?" : "Delete?"))
                    .setPositiveButton(useRecycleBin() ? "Send" : "Delete",
                            (d, w) -> act.run())
                    .setNegativeButton("Cancel", null).show();
        }));
        bar.addView(selectionButton("✕", v -> { selectedIds.clear(); showTab("cloud"); }));
        return bar;
    }

    private Button selectionButton(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13.5f);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(44)));
        b.setOnClickListener(click);
        return b;
    }

    // ---- share-sheet target + persistent transfer queue

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        collectShareIntent(intent);
        if (homeShown && savedChatId != 0) processShareQueue();
    }

    private void collectShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) shareQueue.add(uri);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null) shareQueue.addAll(uris);
        }
    }

    private void processShareQueue() {
        if (shareQueue.isEmpty()) return;
        List<Uri> uris = new ArrayList<>(shareQueue);
        shareQueue.clear();
        // Persist into the transfer queue so it survives restart/reboot.
        Set<String> queue = new LinkedHashSet<>(
                prefs().getStringSet("transfer_queue", new LinkedHashSet<>()));
        for (Uri u : uris) {
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            queue.add(u.toString());
        }
        prefs().edit().putStringSet("transfer_queue", queue).apply();
        toast(uris.size() + " files uploading to TeleSpace…");
        resumeTransferQueue();
    }

    private void resumeTransferQueue() {
        if (queuePaused || savedChatId == 0) return;
        Set<String> queue = new LinkedHashSet<>(
                prefs().getStringSet("transfer_queue", new LinkedHashSet<>()));
        if (queue.isEmpty()) return;
        new Thread(() -> {
            for (String s : new ArrayList<>(queue)) {
                if (queuePaused) break;
                uploadUri(Uri.parse(s), null, null);
                queue.remove(s);
                prefs().edit().putStringSet("transfer_queue", queue).apply();
                try { Thread.sleep(400); } catch (InterruptedException ignored) { }
            }
        }).start();
    }

    // ---- hash duplicate prevention

    private String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    // ---- split large files / reassemble

    private boolean splitAndUpload(File file, String name, Folder folder, long limit, boolean quiet) {
        try {
            long partSize = limit - 10_000_000L;
            int parts = (int) Math.ceil((double) file.length() / partSize);
            if (!quiet) runOnUiThread(() -> toast("Large file — " + parts
                    + " parts — uploading in chunks (no size limit)"));
            File dir = new File(getCacheDir(), "parts");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            try (InputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[65536];
                for (int i = 1; i <= parts; i++) {
                    File part = new File(dir, name + String.format(Locale.US, ".part%03d", i));
                    long remaining = partSize;
                    try (OutputStream out = new FileOutputStream(part)) {
                        int n;
                        while (remaining > 0 && (n = in.read(buf, 0,
                                (int) Math.min(buf.length, remaining))) > 0) {
                            out.write(buf, 0, n);
                            remaining -= n;
                        }
                    }
                    // bypass hash dedupe for parts by uploading directly
                    uploadPartDirect(part, part.getName(), folder);
                    Thread.sleep(400);
                }
            }
            return true;
        } catch (Exception e) {
            if (!quiet) runOnUiThread(() -> toast("Split upload failed: " + e.getMessage()));
            return false;
        }
    }

    private void uploadPartDirect(File part, String name, Folder folder) {
        DriveItem tag = new DriveItem();
        tag.name = name;
        tag.folder = folder != null && folder.chatId == 0 ? folder.name : "";
        TdApi.FormattedText ft = new TdApi.FormattedText(buildCaption(tag), new TdApi.TextEntity[0]);
        TdApi.InputDocument doc = new TdApi.InputDocument();
        doc.document = new TdApi.InputFileLocal(part.getAbsolutePath());
        doc.disableContentTypeDetection = true;
        TdApi.SendMessage fn = new TdApi.SendMessage();
        fn.chatId = folder != null && folder.chatId != 0 ? folder.chatId : savedChatId;
        fn.inputMessageContent = new TdApi.InputMessageDocument(doc, ft);
        send(fn, o -> { });
    }

    private void downloadParts(DriveItem first) {
        String base = first.name.replaceAll("\\.part\\d+$", "");
        List<DriveItem> parts = new ArrayList<>();
        for (DriveItem it : allItems) if (it.name.startsWith(base + ".part")) parts.add(it);
        java.util.Collections.sort(parts, (a, b) -> a.name.compareTo(b.name));
        if (parts.isEmpty()) { toast("Parts not found"); return; }
        toast(parts.size() + " parts downloading and merging…");
        new Thread(() -> {
            try {
                File outDir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                //noinspection ResultOfMethodCallIgnored
                outDir.mkdirs();
                File out = new File(outDir, sanitize(base));
                try (OutputStream os = new FileOutputStream(out)) {
                    for (DriveItem part : parts) {
                        File downloaded = downloadSync(part);
                        try (InputStream in = new FileInputStream(downloaded)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        }
                    }
                }
                runOnUiThread(() -> toast("Merged: Downloads/" + base));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Couldn't join parts: " + e.getMessage()));
            }
        }).start();
    }

    private File downloadSync(DriveItem it) throws Exception {
        final Object lock = new Object();
        final File[] result = new File[1];
        final String[] error = new String[1];
        send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, true), o -> {
            synchronized (lock) {
                if (o instanceof TdApi.File && ((TdApi.File) o).local != null) {
                    result[0] = new File(((TdApi.File) o).local.path);
                } else error[0] = errText(o);
                lock.notifyAll();
            }
        });
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + 30 * 60 * 1000L;
            while (result[0] == null && error[0] == null
                    && System.currentTimeMillis() < deadline) lock.wait(5000);
        }
        if (result[0] == null) throw new IllegalStateException(
                error[0] == null ? "Download didn't finish" : error[0]);
        return result[0];
    }

    // ---- client-side encryption (AES-256-GCM)

    private SecretKeySpec deriveKey(String passphrase, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, 120000, 256);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        return new SecretKeySpec(key, "AES");
    }

    private void encryptUpload(File f) {
        EditText pass = dialogInput("");
        pass.setHint("Secret passphrase (remember it!)");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Encrypt and upload")
                .setMessage("Encrypted on your phone with AES-256-GCM. If you forget the passphrase, the file can't be opened again.")
                .setView(pass)
                .setPositiveButton("Encrypt and upload", (d, w) -> {
                    String p = pass.getText().toString();
                    if (p.length() < 4) { toast("Enter a passphrase of at least 4 characters"); return; }
                    new Thread(() -> {
                        try {
                            byte[] salt = new byte[16];
                            byte[] iv = new byte[12];
                            SecureRandom rnd = new SecureRandom();
                            rnd.nextBytes(salt); rnd.nextBytes(iv);
                            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(p, salt),
                                    new GCMParameterSpec(128, iv));
                            File dir = new File(getCacheDir(), "uploads");
                            //noinspection ResultOfMethodCallIgnored
                            dir.mkdirs();
                            File enc = new File(dir, f.getName() + ".tsenc");
                            try (OutputStream out = new FileOutputStream(enc);
                                 InputStream in = new FileInputStream(f)) {
                                out.write(salt); out.write(iv);
                                byte[] buf = new byte[65536]; int n;
                                while ((n = in.read(buf)) > 0) {
                                    byte[] chunk = cipher.update(buf, 0, n);
                                    if (chunk != null) out.write(chunk);
                                }
                                out.write(cipher.doFinal());
                            }
                            uploadLocalFile(enc, enc.getName(),
                                    "application/octet-stream", null, false);
                            runOnUiThread(() -> toast("Encrypting and uploading…"));
                        } catch (Exception e) {
                            runOnUiThread(() -> toast("Encryption failed: " + e.getMessage()));
                        }
                    }).start();
                }).setNegativeButton("Cancel", null).show();
    }

    private void decryptDownload(DriveItem it) {
        EditText pass = dialogInput("");
        pass.setHint("Passphrase");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this, dialogTheme()).setTitle("Decrypt").setView(pass)
                .setPositiveButton("Decrypt and download", (d, w) -> {
                    String p = pass.getText().toString();
                    new Thread(() -> {
                        try {
                            File enc = downloadSync(it);
                            String outName = it.name.replaceAll("\\.tsenc$", "");
                            File outDir = Environment.getExternalStoragePublicDirectory(
                                    Environment.DIRECTORY_DOWNLOADS);
                            //noinspection ResultOfMethodCallIgnored
                            outDir.mkdirs();
                            File out = new File(outDir, sanitize(outName));
                            try (InputStream in = new FileInputStream(enc);
                                 OutputStream os = new FileOutputStream(out)) {
                                byte[] salt = new byte[16];
                                byte[] iv = new byte[12];
                                if (in.read(salt) != 16 || in.read(iv) != 12)
                                    throw new IllegalStateException("The file is invalid");
                                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                                cipher.init(Cipher.DECRYPT_MODE, deriveKey(p, salt),
                                        new GCMParameterSpec(128, iv));
                                byte[] buf = new byte[65536]; int n;
                                while ((n = in.read(buf)) > 0) {
                                    byte[] chunk = cipher.update(buf, 0, n);
                                    if (chunk != null) os.write(chunk);
                                }
                                os.write(cipher.doFinal());
                            }
                            runOnUiThread(() -> toast("Decrypted: Downloads/" + outName));
                        } catch (Exception e) {
                            runOnUiThread(() -> toast("Decryption failed — the passphrase may be wrong"));
                        }
                    }).start();
                }).setNegativeButton("Cancel", null).show();
    }

    // ---- inline preview + streaming

    private void previewItem(DriveItem it) {
        if (it.fileId == 0) { toast("No preview"); return; }
        toast("Loading preview…");
        new Thread(() -> {
            try {
                File f = downloadSync(it);
                String n = it.name.toLowerCase(Locale.US);
                if ("Photos".equals(it.kind)) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    runOnUiThread(() -> {
                        ImageView iv = new ImageView(this);
                        iv.setImageBitmap(bmp);
                        iv.setAdjustViewBounds(true);
                        new AlertDialog.Builder(this, dialogTheme()).setTitle(it.name).setView(iv)
                                .setPositiveButton("Close", null).show();
                    });
                } else if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".log")) {
                    byte[] data = new byte[(int) Math.min(f.length(), 8192)];
                    try (InputStream in = new FileInputStream(f)) {
                        int read = in.read(data);
                        String text = new String(data, 0, Math.max(read, 0), "UTF-8");
                        runOnUiThread(() -> new AlertDialog.Builder(this, dialogTheme()).setTitle(it.name)
                                .setMessage(text).setPositiveButton("Close", null).show());
                    }
                } else if (n.endsWith(".zip")) {
                    StringBuilder sb = new StringBuilder();
                    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f)) {
                        java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                        int count = 0;
                        while (entries.hasMoreElements() && count < 100) {
                            ZipEntry e = entries.nextElement();
                            sb.append(e.isDirectory() ? "Folder: " : "File: ").append(e.getName())
                                    .append("  ").append(humanSize(e.getSize())).append("\n");
                            count++;
                        }
                    }
                    runOnUiThread(() -> new AlertDialog.Builder(this, dialogTheme()).setTitle(it.name)
                            .setMessage(sb.toString()).setPositiveButton("Close", null).show());
                } else if ("Videos".equals(it.kind) || "Audio".equals(it.kind)) {
                    // Streaming: hand the (partially) downloaded file to a player;
                    // TDLib keeps downloading in the background, player can seek
                    // within the downloaded range and further as it arrives.
                    send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, false), o -> { });
                    runOnUiThread(() -> {
                        try {
                            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                                    this, getPackageName() + ".files", f);
                            openUri(uri, it.mime);
                        } catch (Exception e) { toast("Couldn't open"); }
                    });
                } else {
                    runOnUiThread(() -> downloadItem(it, true));
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("Preview failed: " + e.getMessage()));
            }
        }).start();
    }
}
