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
 * TeleSpace v1.1 — Telegram cloud storage.
 * Login is exactly like Telegram: country code + phone number, then the
 * Telegram login code, then the two-step verification password if set.
 * Files live in the user's own Saved Messages.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_FILES = 41;
    static int BLUE = Color.parseColor("#2AABEE");
    static final int BRAND_BLUE = Color.parseColor("#2AABEE");
    static int DARK = Color.parseColor("#17212B");
    static int MUTED = Color.parseColor("#708499");
    static int BG = Color.parseColor("#F2F7FC");
    private static final int GREEN = Color.parseColor("#31C453");
    static int CARD = Color.WHITE;
    static int LINE = Color.parseColor("#D6E4F0");
    static boolean darkTheme = false;

    private Client client;
    private TdApi.AuthorizationState authState;
    private TdApi.User me;
    private long savedChatId = 0;
    private boolean homeShown = false;
    private boolean loadingFiles = false;
    private long oldestMessageId = 0;
    private String activeFilter = "সব";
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
        String kind;      // ছবি / ভিডিও / অডিও / ডকুমেন্ট / ফাইল / নোট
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyTheme();
        if (prefs().getBoolean("screenshot_block", false)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        collectShareIntent(getIntent());
        showSplash("TeleSpace চালু হচ্ছে…");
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
                runOnUiThread(() -> { replaceItem(((TdApi.UpdateMessageSendSucceeded) object).oldMessageId, toItem(m)); updateCloudStats(); if (backAction == null) showTab(currentTab); toast("ফাইল আপলোড হয়েছে ✓"); });
            }
        } else if (object instanceof TdApi.UpdateFile) {
            TdApi.File f = ((TdApi.UpdateFile) object).file;
            if (f != null && f.local != null) {
                fileProgress.put(f.id, f.local.downloadedSize);
            }
        } else if (object instanceof TdApi.UpdateMessageSendFailed) {
            TdApi.UpdateMessageSendFailed f = (TdApi.UpdateMessageSendFailed) object;
            runOnUiThread(() -> toast("আপলোড ব্যর্থ: " + (f.error != null ? f.error.message : "অজানা সমস্যা")));
        }
    }

    private void send(TdApi.Function<?> fn, Client.ResultHandler handler) {
        client.send(fn, handler, e -> runOnUiThread(() -> toast("সমস্যা: " + e.getMessage())));
    }

    private boolean isError(TdApi.Object o) { return o instanceof TdApi.Error; }

    private String errText(TdApi.Object o) {
        return o instanceof TdApi.Error ? ((TdApi.Error) o).message : "অজানা সমস্যা";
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
            p.applicationVersion = "1.1";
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
            showSplash("অন্য ডিভাইস থেকে লগইন নিশ্চিত করুন…");
        } else if (authState instanceof TdApi.AuthorizationStateReady) {
            loadMeAndHome();
        } else if (authState instanceof TdApi.AuthorizationStateLoggingOut
                || authState instanceof TdApi.AuthorizationStateClosing) {
            showSplash("লগআউট হচ্ছে…");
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

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable roundStroke(int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button primaryButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(BLUE, 16));
        b.setElevation(dp(3));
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
        e.setBackground(roundStroke(Color.WHITE, Color.parseColor("#D6E4F0"), 1, 14));
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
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
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(round(CARD, Math.max(10, sizeDp / 4)));
        iv.setClipToOutline(true);
        iv.setElevation(dp(3));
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(22);
        pb.setLayoutParams(lp);
        root.addView(pb);
        TextView v = text("Version 1.1", 13, MUTED, false);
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
        TextView sub = text("আপনার টেলিগ্রাম নাম্বার দিয়ে লগইন করুন", 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        if (BuildConfig.TELEGRAM_API_ID == 0 || BuildConfig.TELEGRAM_API_HASH.isEmpty()) {
            TextView warn = text("লগইন সেটআপ এখনো সম্পূর্ণ হয়নি। অ্যাপের নতুন সংস্করণের জন্য অপেক্ষা করুন।",
                    14, Color.parseColor("#C0392B"), false);
            warn.setGravity(Gravity.CENTER);
            warn.setPadding(0, dp(16), 0, 0);
            root.addView(warn);
        }

        // Country selector row
        LinearLayout countryRow = new LinearLayout(this);
        countryRow.setOrientation(LinearLayout.HORIZONTAL);
        countryRow.setGravity(Gravity.CENTER_VERTICAL);
        countryRow.setBackground(roundStroke(Color.WHITE, Color.parseColor("#D6E4F0"), 1, 14));
        countryRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crp.topMargin = dp(26);
        countryRow.setLayoutParams(crp);
        TextView countryLabel = text(selectedCountryName, 16, DARK, false);
        countryLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView codeLabel = text(selectedCountryCode + "  ▾", 16, BLUE, true);
        countryRow.addView(countryLabel);
        countryRow.addView(codeLabel);
        countryRow.setOnClickListener(v -> showCountryPicker(countryLabel, codeLabel));
        root.addView(countryRow);

        EditText phone = input("মোবাইল নাম্বার", InputType.TYPE_CLASS_PHONE);
        root.addView(phone);

        Button next = primaryButton("পরবর্তী");
        next.setOnClickListener(v -> {
            String num = phone.getText().toString().replaceAll("[^0-9]", "");
            if (num.startsWith("0")) num = num.substring(1);
            if (num.length() < 6) { toast("সঠিক মোবাইল নাম্বার দিন"); return; }
            String full = selectedCountryCode + num;
            next.setEnabled(false);
            next.setText("কোড পাঠানো হচ্ছে…");
            TdApi.PhoneNumberAuthenticationSettings settings = new TdApi.PhoneNumberAuthenticationSettings();
            settings.allowFlashCall = false;
            settings.allowMissedCall = false;
            settings.allowSmsRetrieverApi = false;
            send(new TdApi.SetAuthenticationPhoneNumber(full, settings), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                next.setText("পরবর্তী");
                if (isError(o)) toast("লগইন ব্যর্থ: " + errText(o));
            }));
        });
        root.addView(next);

        TextView note = text("টেলিগ্রাম অ্যাপে একটি লগইন কোড যাবে।\nআপনার ফাইল থাকবে আপনার নিজের টেলিগ্রামেই (Saved Messages)।",
                13, MUTED, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note);
        TextView v = text("TeleSpace  •  Version 1.1", 12, MUTED, false);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(10), 0, 0);
        root.addView(v);
        setContentView(scroll);
    }

    private void showCountryPicker(TextView countryLabel, TextView codeLabel) {
        EditText search = new EditText(this);
        search.setHint("দেশ খুঁজুন…");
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
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("দেশ নির্বাচন করুন")
                .setView(box)
                .setNegativeButton("বন্ধ করুন", null)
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
        TextView title = text("লগইন কোড দিন", 26, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text((phoneNumber == null || phoneNumber.isEmpty() ? "" : phoneNumber + " নাম্বারে ")
                + "টেলিগ্রামে পাঠানো কোডটি বসান", 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText code = input("কোড", InputType.TYPE_CLASS_NUMBER);
        code.setGravity(Gravity.CENTER);
        code.setTextSize(24);
        root.addView(code);
        Button next = primaryButton("লগইন করুন");
        next.setOnClickListener(v -> {
            String c = code.getText().toString().trim();
            if (c.isEmpty()) { toast("কোড দিন"); return; }
            next.setEnabled(false);
            send(new TdApi.CheckAuthenticationCode(c), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                if (isError(o)) toast("কোড ভুল: " + errText(o));
            }));
        });
        root.addView(next);
        Button resend = new Button(this);
        resend.setText("কোড আবার পাঠান");
        resend.setTextColor(BLUE);
        resend.setBackgroundColor(Color.TRANSPARENT);
        resend.setAllCaps(false);
        resend.setOnClickListener(v -> send(new TdApi.ResendAuthenticationCode(null),
                o -> runOnUiThread(() -> toast(isError(o) ? errText(o) : "কোড আবার পাঠানো হয়েছে"))));
        root.addView(resend);
        setContentView(root);
    }

    private void showPasswordScreen(String hint) {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text("দুই ধাপের পাসওয়ার্ড", 25, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text("আপনার টেলিগ্রাম অ্যাকাউন্টে Two-Step Verification চালু আছে।"
                + (hint != null && !hint.isEmpty() ? "\nইঙ্গিত: " + hint : ""), 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText pass = input("পাসওয়ার্ড", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(pass);
        Button next = primaryButton("লগইন করুন");
        next.setOnClickListener(v -> {
            String p = pass.getText().toString();
            if (p.isEmpty()) { toast("পাসওয়ার্ড দিন"); return; }
            next.setEnabled(false);
            send(new TdApi.CheckAuthenticationPassword(p), o -> runOnUiThread(() -> {
                next.setEnabled(true);
                if (isError(o)) toast("পাসওয়ার্ড ভুল: " + errText(o));
            }));
        });
        root.addView(next);
        setContentView(root);
    }

    private void showRegisterScreen() {
        LinearLayout root = page();
        root.addView(logoView(84));
        TextView title = text("নতুন টেলিগ্রাম অ্যাকাউন্ট", 24, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        EditText first = input("নাম", InputType.TYPE_CLASS_TEXT);
        root.addView(first);
        EditText last = input("পদবি (ঐচ্ছিক)", InputType.TYPE_CLASS_TEXT);
        root.addView(last);
        Button next = primaryButton("অ্যাকাউন্ট তৈরি করুন");
        next.setOnClickListener(v -> {
            if (first.getText().toString().trim().isEmpty()) { toast("নাম দিন"); return; }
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
        TextView title = text(codeStep ? "ইমেইল কোড দিন" : "ইমেইল দিন", 25, DARK, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, dp(6));
        root.addView(title);
        TextView sub = text("টেলিগ্রাম আপনার ইমেইল যাচাই করতে চাইছে", 15, MUTED, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);
        EditText field = input(codeStep ? "ইমেইলে পাঠানো কোড" : "ইমেইল ঠিকানা",
                codeStep ? InputType.TYPE_CLASS_NUMBER
                        : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        root.addView(field);
        Button next = primaryButton("পরবর্তী");
        next.setOnClickListener(v -> {
            String val = field.getText().toString().trim();
            if (val.isEmpty()) { toast("তথ্য দিন"); return; }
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
    private String cloudFilter = "সব";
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
            BG = Color.parseColor("#0E1621"); CARD = Color.parseColor("#17212B");
            DARK = Color.parseColor("#FFFFFF"); MUTED = Color.parseColor("#8A9BAE");
            LINE = Color.parseColor("#2B3A4A");
        } else {
            BG = Color.parseColor("#F2F7FC"); CARD = Color.WHITE;
            DARK = Color.parseColor("#17212B"); MUTED = Color.parseColor("#708499");
            LINE = Color.parseColor("#D6E4F0");
        }
        try {
            getWindow().setStatusBarColor(BLUE);
            getWindow().setNavigationBarColor(BG);
        } catch (Exception ignored) { }
    }

    private boolean animationsOn() { return prefs().getBoolean("animations", true); }

    private void animateIn(View v) {
        if (v == null || !animationsOn()) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(16));
        v.animate().alpha(1f).translationY(0f).setDuration(240).start();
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
        navBar.setBackground(roundStroke(CARD, LINE, 1, 0));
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
        navBar.setElevation(dp(10));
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
                GradientDrawable pill = new GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{BLUE, Color.parseColor(darkTheme ? "#1D6FA8" : "#54C3F5")});
                pill.setCornerRadius(dp(20));
                cell.setBackground(pill);
                cell.setElevation(dp(4));
            }
            NavIconView icon = new NavIconView(this, t[0],
                    active ? Color.WHITE : MUTED, active);
            icon.setLayoutParams(new LinearLayout.LayoutParams(dp(27), dp(27)));
            cell.addView(icon);
            TextView label = text(t[1], 12, active ? Color.WHITE : MUTED, active);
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
            paint.setStrokeWidth(1.9f * u);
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
        c.setBackground(roundStroke(CARD, LINE, 1, 22));
        c.setElevation(dp(2));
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
        TextView t = text(title, 18, DARK, true);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);
        if (action != null) {
            TextView a = text(action, 14, BLUE, true);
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
        TextView ic = text(icon, 22, BLUE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(Color.parseColor(darkTheme ? "#1D3A52" : "#E8F5FE"), 14));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(text(title, 16, DARK, true));
        if (sub != null && !sub.isEmpty()) texts.addView(text(sub, 13, MUTED, false));
        row.addView(texts);
        if (onClick != null) {
            row.addView(text("›", 24, MUTED, false));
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
        TextView ic = text(icon, 18, BLUE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(Color.parseColor(darkTheme ? "#1D3A52" : "#E8F5FE"), 12));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(10);
        texts.setLayoutParams(tp);
        texts.addView(text(title, 14, DARK, true));
        if (sub != null && !sub.isEmpty()) texts.addView(text(sub, 12, MUTED, false));
        row.addView(texts);
        if (onClick != null) {
            row.addView(text("›", 20, MUTED, false));
            row.setOnClickListener(v -> onClick.run());
        }
        return row;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    // ------------------------------------------------------------- Home tab

    private View buildHomeTab() {
        LinearLayout col = new LinearLayout(this);

        // Header: greeting + name on the left, profile at the FAR RIGHT.
        // Tapping the profile opens Settings (Khalilur, 2026-12-22).
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        greetingView = text(greeting() + " 👋", 15, MUTED, false);
        titles.addView(greetingView);
        nameView = text(myName(), 23, DARK, true);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(nameView);
        header.addView(titles);
        FrameLayout avatarBox = new FrameLayout(this);
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(dp(62), dp(62));
        abp.leftMargin = dp(10);
        abp.rightMargin = -dp(12); // flush with the screen's right edge
        avatarBox.setLayoutParams(abp);
        profileView = new ImageView(this);
        profileView.setImageResource(R.mipmap.ic_launcher);
        profileView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        profileView.setBackground(roundStroke(CARD, BLUE, 2, 30));
        profileView.setClipToOutline(true);
        profileView.setElevation(dp(4));
        avatarBox.addView(profileView, new FrameLayout.LayoutParams(
                dp(56), dp(56), Gravity.CENTER_VERTICAL | Gravity.END));
        View dot = new View(this);
        dot.setBackground(roundStroke(GREEN, CARD, 2, 7));
        avatarBox.addView(dot, new FrameLayout.LayoutParams(
                dp(15), dp(15), Gravity.TOP | Gravity.END));
        TextView gear = text("⚙️", 11, Color.WHITE, false);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(round(BLUE, 11));
        gear.setElevation(dp(4));
        avatarBox.addView(gear, new FrameLayout.LayoutParams(
                dp(22), dp(22), Gravity.BOTTOM | Gravity.START));
        avatarBox.setContentDescription("Settings");
        avatarBox.setOnClickListener(v -> openSettings());
        header.addView(avatarBox);
        col.addView(header);
        loadProfilePhoto();

        // Search files / photos / people / anything
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundStroke(CARD, LINE, 1, 18));
        searchBox.setPadding(dp(16), dp(4), dp(6), dp(4));
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sbp.topMargin = dp(16);
        searchBox.setLayoutParams(sbp);
        searchBox.addView(text("🔍", 17, MUTED, false));
        EditText search = new EditText(this);
        search.setHint("ফাইল, ছবি, মানুষ — সব খুঁজুন");
        search.setTextSize(15);
        search.setTextColor(DARK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setSingleLine(true);
        search.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(search);
        Button searchBtn = smallButton("খুঁজুন");
        searchBtn.setOnClickListener(v -> globalSearch(search.getText().toString().trim()));
        searchBox.addView(searchBtn);
        col.addView(searchBox);

        // Big oval Telegram Cloud card (Muslim Path running-time style border)
        LinearLayout cloud = new LinearLayout(this);
        cloud.setOrientation(LinearLayout.VERTICAL);
        cloud.setGravity(Gravity.CENTER);
        GradientDrawable oval = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor(darkTheme ? "#12324A" : "#EAF6FE"),
                        Color.parseColor(darkTheme ? "#17212B" : "#FFFFFF")});
        oval.setCornerRadius(dp(56));
        oval.setStroke(dp(2), BLUE);
        cloud.setBackground(oval);
        cloud.setPadding(dp(24), dp(22), dp(24), dp(20));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(18);
        cloud.setLayoutParams(cp);
        cloud.addView(logoView(56));
        TextView cloudTitle = text("Telegram Cloud", 25, DARK, true);
        cloudTitle.setGravity(Gravity.CENTER);
        cloudTitle.setPadding(0, dp(8), 0, dp(2));
        cloud.addView(cloudTitle);
        cloudStatsView = text(cloudStatsText(), 14, MUTED, false);
        cloudStatsView.setGravity(Gravity.CENTER);
        cloud.addView(cloudStatsView);
        TextView folderSummary = text(folderSummaryText(), 13, MUTED, false);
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
        actions.addView(cloudAction("🔄", "Sync", v -> { toast("সিঙ্ক হচ্ছে…"); loadFiles(true); }));
        cloud.addView(actions);
        col.addView(cloud);

        // Folders (unlimited, coloured)
        col.addView(sectionHeader("📁 Folders", "＋ New Folder", this::createFolderDialog));
        LinearLayout folderCard = card();
        folderCard.setPadding(dp(10), dp(6), dp(10), dp(6));
        List<Folder> fs = folders();
        if (fs.isEmpty()) {
            TextView e = text("এখনো ফোল্ডার নেই — যত খুশি ফোল্ডার বানাতে পারবেন, প্রতিটার আলাদা রঙসহ।", 14, MUTED, false);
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
                prefs().contains("vault_pin") ? "PIN দিয়ে খুলুন — গোপন ফাইল এখানে" : "প্রথমবার PIN সেট করুন",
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
            if ("ছবি".equals(it.kind) || "ভিডিও".equals(it.kind)) mediaCount++;
            if ("অডিও".equals(it.kind)) musicCount++;
            if (it.starred) starredCount++;
        }
        lib.addView(menuRow("🖼️", "Photos & Videos",
                "ক্লাউডের ছবি ও ভিডিও  •  " + mediaCount + "টি", () -> openLibrary("media")));
        lib.addView(divider());
        lib.addView(menuRow("🎵", "Music",
                "ক্লাউডের অডিও ও গান  •  " + musicCount + "টি", () -> openLibrary("music")));
        lib.addView(divider());
        lib.addView(menuRow("👥", "People", "টেলিগ্রাম চ্যাটের মানুষ ও তাদের মিডিয়া", this::openPeople));
        lib.addView(divider());
        lib.addView(menuRow("⭐", "Starred",
                "তারকা দেওয়া ফাইল  •  " + starredCount + "টি", () -> openLibrary("starred")));
        lib.addView(divider());
        lib.addView(menuRow("✨", "Smart Albums", "তারিখ ও ধরন অনুযায়ী অটো অ্যালবাম", this::openSmartAlbums));
        lib.addView(divider());
        lib.addView(menuRow("📌", "Offline Pins", "ইন্টারনেট ছাড়াই খোলা যাবে", this::openPins));
        col.addView(lib);

        // On this device
        col.addView(sectionHeader("📱 On this device", null, null));
        LinearLayout dev = card();
        TextView devStats = text("গণনা হচ্ছে…", 14, MUTED, false);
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
                "WhatsApp-সহ পুরো ফোনের ব্যাকআপ টেলিগ্রাম ক্লাউডে", this::openFullBackup));
        prem.addView(divider());
        prem.addView(menuRow("♻️", "Auto Backup",
                "নির্বাচিত ফোল্ডার নিজে নিজে ব্যাকআপ হবে", this::openAutoBackup));
        prem.addView(divider());
        prem.addView(menuRow("📊", "Storage Insights", "কোথায় কত জায়গা যাচ্ছে", this::openInsights));
        prem.addView(divider());
        prem.addView(menuRow("🔁", "Transfer Queue", "আপলোড/ডাউনলোডের অবস্থা", this::openTransfers));
        col.addView(prem);

        TextView footer = text("TeleSpace Cloud  •  Version 1.1", 12, MUTED, false);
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
        TextView ic = text(icon, 24, BLUE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(BLUE, 26));
        ic.setTextColor(Color.WHITE);
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        cell.addView(ic);
        TextView lb = text(label, 14, DARK, true);
        lb.setGravity(Gravity.CENTER);
        lb.setPadding(0, dp(6), 0, 0);
        cell.addView(lb);
        cell.setOnClickListener(click);
        return cell;
    }

    private Button smallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(BLUE, 12));
        b.setAllCaps(false);
        b.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42)));
        return b;
    }

    private String cloudStatsText() {
        long total = 0; int count = 0;
        for (DriveItem it : allItems) if (!it.vault && !it.trash) { total += Math.max(0, it.size); count++; }
        String limit = me != null && me.isPremium ? "প্রতি ফাইল সর্বোচ্চ 4 GB (Premium)"
                : "প্রতি ফাইল সর্বোচ্চ 2 GB";
        return count + "টি ফাইল  •  মোট " + humanSize(total) + "\n" + limit + "  •  Saved Messages-এ সংরক্ষিত";
    }

    private String folderSummaryText() {
        List<Folder> fs = folders();
        if (fs.isEmpty()) return "ফোল্ডার: এখনো নেই";
        StringBuilder sb = new StringBuilder();
        for (Folder f : fs) {
            int n = 0;
            for (DriveItem it : allItems) if (f.name.equals(it.folder) && !it.trash && !it.vault) n++;
            if (sb.length() > 0) sb.append("  •  ");
            sb.append("📁 ").append(f.name).append(" (").append(n).append(")");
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
                ? ("group".equals(f.type) ? "👥 গ্রুপ: " : "📣 চ্যানেল: ") + f.chatTitle
                : n + "টি ফাইল  •  " + humanSize(size);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(11), dp(6), dp(11));
        TextView ic = text("📁", 24, Color.WHITE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(f.color, 14));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(50), dp(50)));
        row.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(text(f.name, 16, DARK, true));
        texts.addView(text(sub, 13, MUTED, false));
        row.addView(texts);
        TextView more = text("⋯", 22, MUTED, true);
        more.setPadding(dp(12), dp(8), dp(6), dp(8));
        more.setOnClickListener(v -> folderOptions(f));
        row.addView(more);
        row.setOnClickListener(v -> openFolderView(f));
        return row;
    }

    private void folderOptions(Folder f) {
        String[] opts = {"খুলুন", "রঙ বদলান", "নাম বদলান", "ফোল্ডারে আপলোড করুন", "ফোল্ডার মুছে ফেলুন"};
        new AlertDialog.Builder(this).setTitle("📁 " + f.name)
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
        holder[0] = new AlertDialog.Builder(this).setTitle("ফোল্ডারের রঙ বেছে নিন")
                .setView(grid).setNegativeButton("বাতিল", null).create();
        holder[0].show();
    }

    private void renameFolder(Folder f) {
        EditText name = new EditText(this);
        name.setText(f.name);
        new AlertDialog.Builder(this).setTitle("ফোল্ডারের নাম বদলান").setView(name)
                .setPositiveButton("সংরক্ষণ", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty() || n.equals(f.name)) return;
                    if (folderByName(n) != null) { toast("এই নামে ফোল্ডার আছে"); return; }
                    List<Folder> list = folders();
                    for (Folder x : list) if (x.name.equals(f.name)) x.name = n;
                    saveFolders(list);
                    for (DriveItem it : allItems) if (f.name.equals(it.folder)) {
                        it.folder = n;
                        editCaption(it);
                    }
                    toast("নাম বদলানো হয়েছে");
                    showTab(currentTab);
                }).setNegativeButton("বাতিল", null).show();
    }

    private void deleteFolder(Folder f) {
        new AlertDialog.Builder(this).setTitle("ফোল্ডার মুছে ফেলবেন?")
                .setMessage("“" + f.name + "” ফোল্ডারটি তালিকা থেকে যাবে, কিন্তু ভেতরের ফাইল ক্লাউডেই থাকবে।")
                .setPositiveButton("মুছে ফেলুন", (d, w) -> {
                    List<Folder> list = folders();
                    list.removeIf(x -> x.name.equals(f.name));
                    saveFolders(list);
                    showTab(currentTab);
                }).setNegativeButton("বাতিল", null).show();
    }

    private void createFolderDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        EditText name = new EditText(this);
        name.setHint("ফোল্ডারের নাম");
        box.addView(name);
        TextView note = text("যত খুশি ফোল্ডার বানাতে পারবেন। প্রতিটার আলাদা রঙ দিতে পারবেন।\nচাইলে ফোল্ডারটি টেলিগ্রাম গ্রুপ বা চ্যানেলের সাথে যুক্ত করতে পারবেন — তখন ফাইল ওই গ্রুপ/চ্যানেলেই যাবে ও আসবে।",
                13, MUTED, false);
        note.setPadding(0, dp(10), 0, 0);
        box.addView(note);
        new AlertDialog.Builder(this).setTitle("নতুন ফোল্ডার").setView(box)
                .setPositiveButton("সাধারণ ফোল্ডার", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (!validNewFolder(n)) return;
                    Folder f = new Folder(n, FOLDER_COLORS[folders().size() % FOLDER_COLORS.length]);
                    List<Folder> list = folders(); list.add(f); saveFolders(list);
                    pickFolderColor(f, () -> { toast("ফোল্ডার তৈরি: " + n); showTab(currentTab); });
                })
                .setNeutralButton("গ্রুপের সাথে যুক্ত", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (validNewFolder(n)) pickLinkChat(n, "group");
                })
                .setNegativeButton("চ্যানেলের সাথে যুক্ত", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (validNewFolder(n)) pickLinkChat(n, "channel");
                }).show();
    }

    private boolean validNewFolder(String n) {
        if (n.isEmpty()) { toast("ফোল্ডারের নাম দিন"); return false; }
        if (folderByName(n) != null) { toast("এই নামে ফোল্ডার আছে"); return false; }
        return true;
    }

    private void pickLinkChat(String folderName, String type) {
        toast("চ্যাটের তালিকা আসছে…");
        send(new TdApi.GetChats(new TdApi.ChatListMain(), 200), o -> {
            if (isError(o)) { runOnUiThread(() -> toast(errText(o))); return; }
            long[] ids = ((TdApi.Chats) o).chatIds;
            List<Folder> found = new ArrayList<>();
            if (ids == null || ids.length == 0) {
                runOnUiThread(() -> toast("কোনো চ্যাট পাওয়া যায়নি"));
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
                                Folder f = new Folder(chat.title == null ? "চ্যাট" : chat.title, BLUE);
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
            toast("channel".equals(type) ? "আপনার কোনো চ্যানেল পাওয়া যায়নি" : "আপনার কোনো গ্রুপ পাওয়া যায়নি");
            return;
        }
        String[] names = new String[chats.size()];
        for (int i = 0; i < chats.size(); i++) names[i] = ("channel".equals(type) ? "📣 " : "👥 ") + chats.get(i).chatTitle;
        new AlertDialog.Builder(this)
                .setTitle("channel".equals(type) ? "চ্যানেল বেছে নিন" : "গ্রুপ বেছে নিন")
                .setItems(names, (d, w) -> {
                    Folder f = new Folder(folderName, FOLDER_COLORS[folders().size() % FOLDER_COLORS.length]);
                    f.chatId = chats.get(w).chatId;
                    f.chatTitle = chats.get(w).chatTitle;
                    f.type = type;
                    List<Folder> list = folders(); list.add(f); saveFolders(list);
                    pickFolderColor(f, () -> { toast("ফোল্ডার যুক্ত হয়েছে: " + f.chatTitle); showTab(currentTab); });
                }).setNegativeButton("বাতিল", null).show();
    }

    private void openFolderView(Folder f) {
        openFolder = f;
        LinearLayout col = new LinearLayout(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("←", 26, BLUE, true);
        back.setPadding(0, dp(4), dp(14), dp(4));
        back.setOnClickListener(v -> { openFolder = null; showTab(currentTab); });
        head.addView(back);
        TextView ic = text("📁", 24, Color.WHITE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(f.color, 14));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(50), dp(50)));
        head.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(text(f.name, 21, DARK, true));
        texts.addView(text(f.chatId != 0
                ? ("group".equals(f.type) ? "👥 গ্রুপ: " : "📣 চ্যানেল: ") + f.chatTitle
                : "Telegram Cloud ফোল্ডার", 13, MUTED, false));
        head.addView(texts);
        col.addView(head);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(16);
        btns.setLayoutParams(bp);
        Button up = smallButton("⬆️ আপলোড");
        up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(46), 1f));
        up.setOnClickListener(v -> pickFiles(f));
        btns.addView(up);
        Button sync = smallButton("🔄 Sync");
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
                fillItemList(listBox, items, "এই ফোল্ডারে এখনো ফাইল নেই।");
            });
        } else {
            List<DriveItem> items = new ArrayList<>();
            for (DriveItem it : allItems) if (f.name.equals(it.folder) && !it.vault && !it.trash) items.add(it);
            fillItemList(listBox, items, "এই ফোল্ডারে এখনো ফাইল নেই। উপরে আপলোড করুন।");
        }
    }

    private TextView loadingText() {
        TextView t = text("লোড হচ্ছে…", 15, MUTED, false);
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
        col.addView(text("☁️ Cloud", 26, DARK, true));
        col.addView(text(myName() + "  •  Telegram Cloud", 14, MUTED, false));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(16);
        btns.setLayoutParams(bp);
        Button up = smallButton("⬆️ Upload");
        up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(48), 1f));
        up.setOnClickListener(v -> pickFiles(null));
        btns.addView(up);
        Button nf = smallButton("＋ New Folder");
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
            TextView e = text("এখনো ফোল্ডার নেই।", 14, MUTED, false);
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
        searchBox.setBackground(roundStroke(CARD, LINE, 1, 18));
        searchBox.setPadding(dp(16), dp(4), dp(6), dp(4));
        searchBox.addView(text("🔍", 17, MUTED, false));
        EditText search = new EditText(this);
        search.setHint("ক্লাউডে খুঁজুন…");
        search.setText(cloudSearch);
        search.setTextSize(15);
        search.setTextColor(DARK);
        search.setHintTextColor(MUTED);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setSingleLine(true);
        search.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(search);
        Button sb = smallButton("খুঁজুন");
        sb.setOnClickListener(v -> { cloudSearch = search.getText().toString().trim(); showTab("cloud"); });
        searchBox.addView(sb);
        col.addView(searchBox);

        // Filters: All Images Videos Audios Documents Apps Archives Folders
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRowLocal = new LinearLayout(this);
        chipRowLocal.setOrientation(LinearLayout.HORIZONTAL);
        chipRowLocal.setPadding(0, dp(14), 0, dp(4));
        String[] filters = {"সব", "ছবি", "ভিডিও", "অডিও", "ডকুমেন্ট", "অ্যাপস", "আর্কাইভ", "ফোল্ডার"};
        for (String flt : filters) {
            TextView c = text(flt, 14, flt.equals(cloudFilter) ? Color.WHITE : DARK, true);
            c.setBackground(flt.equals(cloudFilter) ? round(BLUE, 20) : roundStroke(CARD, LINE, 1, 20));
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
        Button gridBtn = smallButton(gridMode ? "☰ List" : "▦ Grid");
        gridBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        gridBtn.setOnClickListener(v -> { gridMode = !gridMode; showTab("cloud"); });
        viewTools.addView(gridBtn);
        Button sortBtn = smallButton("↕️ Sort: " + sortMode);
        LinearLayout.LayoutParams sobp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        sobp.leftMargin = dp(8);
        sortBtn.setLayoutParams(sobp);
        sortBtn.setOnClickListener(v -> {
            String[] modes = {"তারিখ", "নাম", "সাইজ"};
            new AlertDialog.Builder(this).setTitle("Sort করুন")
                    .setItems(modes, (d, w) -> { sortMode = modes[w]; showTab("cloud"); }).show();
        });
        viewTools.addView(sortBtn);
        col.addView(viewTools);
        if (!selectedIds.isEmpty()) col.addView(selectionBar());

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);

        if ("ফোল্ডার".equals(cloudFilter)) {
            if (fs.isEmpty()) listBox.addView(emptyText("কোনো ফোল্ডার নেই।"));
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
            if (gridMode) fillGrid(listBox, items, "এই বিভাগে কোনো ফাইল নেই।");
            else fillItemList(listBox, items, "এই বিভাগে কোনো ফাইল নেই।");
            if (!cloudSearch.isEmpty()) {
                Button deep = smallButton("টেলিগ্রামে গভীরভাবে খুঁজুন");
                LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT, dp(46));
                dp2.topMargin = dp(14);
                deep.setLayoutParams(dp2);
                deep.setOnClickListener(v -> searchInTelegram(cloudSearch, listBox));
                col.addView(deep);
            }
            Button more = smallButton("আরো পুরনো ফাইল লোড করুন");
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
            case "সব": return true;
            case "ছবি": return "ছবি".equals(it.kind);
            case "ভিডিও": return "ভিডিও".equals(it.kind);
            case "অডিও": return "অডিও".equals(it.kind);
            case "ডকুমেন্ট": return "ডকুমেন্ট".equals(it.kind) || "নোট".equals(it.kind);
            case "অ্যাপস": return n.endsWith(".apk");
            case "আর্কাইভ": return n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")
                    || n.endsWith(".tar") || n.endsWith(".gz");
            default: return true;
        }
    }

    private TextView emptyText(String s) {
        TextView t = text(s, 15, MUTED, false);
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
        row.setBackground(roundStroke(CARD, LINE, 1, 16));
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(9);
        row.setLayoutParams(rp);
        TextView icon = text(iconFor(it), 25, BLUE, false);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(round(Color.parseColor(darkTheme ? "#1D3A52" : "#E8F5FE"), 14));
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        row.addView(icon);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        TextView name = text((it.starred ? "⭐ " : "") + displayName(it.name), 15, DARK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        String date = new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(new Date(it.date * 1000L));
        String meta = it.kind + (it.size > 0 ? "  •  " + humanSize(it.size) : "")
                + (it.folder != null && !it.folder.isEmpty() ? "  •  📁 " + it.folder : "")
                + "\n" + date + (it.sending ? "  •  আপলোড হচ্ছে…" : "");
        texts.addView(text(meta, 12, MUTED, false));
        row.addView(texts);
        row.addView(text("⋯", 22, MUTED, true));
        if (selectedIds.contains(it.messageId)) {
            row.setBackground(roundStroke(Color.parseColor(darkTheme ? "#1D3A52" : "#D8F0FE"), BLUE, 2, 16));
        }
        row.setOnClickListener(v -> {
            if (!selectedIds.isEmpty()) {
                if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
                refreshCurrent();
            } else showItemActions(it);
        });
        row.setOnLongClickListener(v -> {
            if (!selectedIds.remove(it.messageId)) selectedIds.add(it.messageId);
            toast(selectedIds.size() + "টি বাছাই করা হয়েছে");
            refreshCurrent();
            return true;
        });
        return row;
    }

    private String iconFor(DriveItem it) {
        if ("ছবি".equals(it.kind)) return "🖼️";
        if ("ভিডিও".equals(it.kind)) return "🎬";
        if ("অডিও".equals(it.kind)) return "🎵";
        if ("নোট".equals(it.kind)) return "📝";
        String n = it.name == null ? "" : it.name.toLowerCase(Locale.US);
        if (n.endsWith(".pdf")) return "📕";
        if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")) return "🗜️";
        if (n.endsWith(".apk")) return "📱";
        return "📄";
    }

    // ------------------------------------------------------------- search

    private void globalSearch(String query) {
        if (query.isEmpty()) { toast("কী খুঁজবেন লিখুন"); return; }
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
        box.addView(sectionHeader("☁️ ক্লাউড ফাইল", null, null));
        LinearLayout cloudBox = new LinearLayout(this);
        cloudBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(cloudBox);
        fillItemList(cloudBox, local, "ক্লাউডে মিল পাওয়া যায়নি।");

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
                    wrap.addView(menuRow("👤", c.chatTitle, "চ্যাটের মিডিয়া দেখুন", () -> openChatMedia(c)));
                    peopleBox.addView(wrap);
                    shown++;
                }
            }
            if (shown == 0) peopleBox.addView(emptyText("এই নামে কেউ পাওয়া যায়নি।"));
        });

        Button deep = smallButton("টেলিগ্রামে গভীরভাবে খুঁজুন");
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
        TextView b = text("←", 26, BLUE, true);
        b.setPadding(0, dp(4), dp(14), dp(4));
        b.setOnClickListener(v -> back.run());
        head.addView(b);
        TextView t = text(title, 21, DARK, true);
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
            if (isError(o)) { toast("খোঁজা যায়নি: " + errText(o)); return; }
            TdApi.FoundChatMessages found = (TdApi.FoundChatMessages) o;
            List<DriveItem> items = new ArrayList<>();
            if (found.messages != null) for (TdApi.Message m : found.messages) {
                DriveItem it = toItem(m);
                if (it != null) items.add(it);
            }
            fillItemList(box, items, "“" + query + "” দিয়ে কিছু পাওয়া যায়নি।");
        }));
    }

    // ------------------------------------------------------- item actions

    private void showItemActions(DriveItem it) {
        if (it == null) return;
        List<String> options = new ArrayList<>();
        if (it.fileId != 0) options.add("⬇️ ডাউনলোড করুন");
        if (it.fileId != 0) options.add("▶️ ডাউনলোড করে খুলুন");
        options.add(it.starred ? "☆ Star সরান" : "⭐ Star দিন");
        options.add("📌 Offline Pin করুন");
        options.add("✏️ নাম বদলান");
        options.add("📁 ফোল্ডারে সরান");
        options.add(it.vault ? "🔓 Vault থেকে বের করুন" : "🔐 Private Vault-এ রাখুন");
        options.add("🕘 নতুন সংস্করণ আপলোড (Version)");
        options.add("🕘 সংস্করণের ইতিহাস");
        options.add("↪️ অন্য চ্যাটে পাঠান (Share)");
        options.add("🔗 Share Link তৈরি করুন");
        options.add("👁️ Preview দেখুন");
        if (it.name.contains(".part")) options.add("🧩 অংশগুলো জোড়া দিয়ে ডাউনলোড");
        if (it.name.endsWith(".tsenc")) options.add("🔓 Decrypt করে ডাউনলোড");
        options.add("📋 নাম কপি করুন");
        options.add(it.trash ? "🗑️ চিরতরে মুছে ফেলুন"
                : useRecycleBin() ? "🗑️ Recycle Bin-এ পাঠান" : "🗑️ মুছে ফেলুন");
        if (it.trash) options.add("↩️ Recycle Bin থেকে ফিরিয়ে আনুন");
        new AlertDialog.Builder(this).setTitle(it.name)
                .setItems(options.toArray(new String[0]), (d, w) -> {
                    String c = options.get(w);
                    if (c.contains("ডাউনলোড করে খুলুন")) downloadItem(it, true);
                    else if (c.contains("ডাউনলোড করুন")) downloadItem(it, false);
                    else if (c.contains("Star")) { it.starred = !it.starred; editCaption(it); refreshCurrent(); }
                    else if (c.contains("Offline Pin")) pinItem(it);
                    else if (c.contains("নাম বদলান")) renameItem(it);
                    else if (c.contains("ফোল্ডারে সরান")) moveItem(it);
                    else if (c.contains("Vault")) { it.vault = !it.vault; editCaption(it); toast(it.vault ? "Vault-এ রাখা হয়েছে 🔐" : "Vault থেকে বের করা হয়েছে"); refreshCurrent(); }
                    else if (c.contains("নতুন সংস্করণ")) { versionTarget = it; pickVersionFile(); }
                    else if (c.contains("ইতিহাস")) showVersions(it);
                    else if (c.contains("Share Link")) shareLink(it);
                    else if (c.contains("Share")) shareItem(it);
                    else if (c.contains("ফিরিয়ে আনুন")) { it.trash = false; editCaption(it); toast("ফিরিয়ে আনা হয়েছে ↩️"); refreshCurrent(); }
                    else if (c.contains("Preview")) previewItem(it);
                    else if (c.contains("জোড়া")) downloadParts(it);
                    else if (c.contains("Decrypt")) decryptDownload(it);
                    else if (c.contains("কপি")) copyText(it.name);
                    else if (c.contains("মুছে")) confirmDelete(it);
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
        if ("নোট".equals(it.kind)) return;
        long chatId = it.chatId != 0 ? it.chatId : savedChatId;
        TdApi.EditMessageCaption fn = new TdApi.EditMessageCaption();
        fn.chatId = chatId;
        fn.messageId = it.messageId;
        fn.caption = new TdApi.FormattedText(buildCaption(it), new TdApi.TextEntity[0]);
        fn.showCaptionAboveMedia = false;
        send(fn, o -> runOnUiThread(() -> {
            if (isError(o)) toast("সংরক্ষণ হয়নি: " + errText(o));
        }));
    }

    private void renameItem(DriveItem it) {
        EditText name = new EditText(this);
        name.setText(it.name);
        new AlertDialog.Builder(this).setTitle("নতুন নাম").setView(name)
                .setPositiveButton("সংরক্ষণ", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    it.name = n;
                    editCaption(it);
                    refreshCurrent();
                }).setNegativeButton("বাতিল", null).show();
    }

    private void moveItem(DriveItem it) {
        List<Folder> fs = folders();
        List<String> names = new ArrayList<>();
        names.add("📂 কোনো ফোল্ডার নয় (সাধারণ)");
        for (Folder f : fs) if (f.chatId == 0) names.add("📁 " + f.name);
        names.add("＋ নতুন ফোল্ডার");
        new AlertDialog.Builder(this).setTitle("কোন ফোল্ডারে সরাবেন?")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    String c = names.get(w);
                    if (c.contains("নতুন")) { createFolderDialog(); return; }
                    it.folder = c.startsWith("📁 ") ? c.substring(3) : "";
                    editCaption(it);
                    toast("সরানো হয়েছে");
                    refreshCurrent();
                }).show();
    }

    private void pinItem(DriveItem it) {
        if (it.fileId == 0) { toast("এই ফাইল পিন করা যাবে না"); return; }
        toast("Offline Pin হচ্ছে…");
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
                    runOnUiThread(() -> toast("📌 Offline Pin হয়ে গেছে"));
                } catch (Exception e) {
                    runOnUiThread(() -> toast("Pin ব্যর্থ: " + e.getMessage()));
                }
            }).start();
        });
    }

    private void showVersions(DriveItem it) {
        List<DriveItem> versions = new ArrayList<>();
        for (DriveItem x : allItems) if (x.name.equals(it.name)) versions.add(x);
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🕘 সংস্করণ: " + it.name, () -> showTab(currentTab)));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        fillItemList(box, versions, "একটাই সংস্করণ আছে।");
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private void shareItem(DriveItem it) {
        toast("চ্যাটের তালিকা আসছে…");
        loadChats("all", chats -> {
            if (chats.isEmpty()) { toast("কোনো চ্যাট পাওয়া যায়নি"); return; }
            String[] names = new String[chats.size()];
            for (int i = 0; i < chats.size(); i++) names[i] = chats.get(i).chatTitle;
            new AlertDialog.Builder(this).setTitle("কোথায় পাঠাবেন?")
                    .setItems(names, (d, w) -> {
                        TdApi.ForwardMessages fn = new TdApi.ForwardMessages();
                        fn.chatId = chats.get(w).chatId;
                        fn.fromChatId = it.chatId != 0 ? it.chatId : savedChatId;
                        fn.messageIds = new long[]{it.messageId};
                        fn.sendCopy = false;
                        fn.removeCaption = false;
                        send(fn, o -> runOnUiThread(() ->
                                toast(isError(o) ? "পাঠানো যায়নি: " + errText(o)
                                        : "পাঠানো হয়েছে: " + chats.get(w).chatTitle)));
                    }).setNegativeButton("বাতিল", null).show();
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
                                Folder f = new Folder(chat.title == null ? "চ্যাট" : chat.title, BLUE);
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
            toast("কপি হয়েছে");
        }
    }

    private void confirmDelete(DriveItem it) {
        if (!it.trash && useRecycleBin()) {
            Runnable move = () -> {
                it.trash = true;
                editCaption(it);
                toast("Recycle Bin-এ পাঠানো হয়েছে 🗑️");
                refreshCurrent();
            };
            if (!confirmDeleteOn()) { move.run(); return; }
            new AlertDialog.Builder(this).setTitle("Recycle Bin-এ পাঠাবেন?")
                    .setMessage("“" + it.name + "” Recycle Bin-এ যাবে — চাইলে পরে ফিরিয়ে আনতে পারবেন।")
                    .setPositiveButton("পাঠান", (d, w) -> move.run())
                    .setNegativeButton("বাতিল", null).show();
            return;
        }
        Runnable delete = () -> {
            TdApi.DeleteMessages fn = new TdApi.DeleteMessages();
            fn.chatId = it.chatId != 0 ? it.chatId : savedChatId;
            fn.messageIds = new long[]{it.messageId};
            fn.revoke = true;
            send(fn, o -> runOnUiThread(() -> {
                if (isError(o)) toast("মোছা যায়নি: " + errText(o));
                else {
                    allItems.remove(it); folderItems.remove(it);
                    toast("মুছে ফেলা হয়েছে");
                    refreshCurrent();
                }
            }));
        };
        if (!confirmDeleteOn()) { delete.run(); return; }
        new AlertDialog.Builder(this).setTitle("মুছে ফেলবেন?")
                .setMessage("“" + it.name + "” টেলিগ্রাম থেকেও চিরতরে মুছে যাবে।")
                .setPositiveButton("মুছে ফেলুন", (d, w) -> delete.run())
                .setNegativeButton("বাতিল", null).show();
    }

    /** Real Telegram message link for a file, copied + offered to share. */
    private void shareLink(DriveItem it) {
        toast("Share Link তৈরি হচ্ছে…");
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
                    startActivity(Intent.createChooser(share, "Share Link পাঠান"));
                } catch (Exception e) {
                    toast("লিংক কপি হয়েছে: " + link);
                }
            } else {
                toast("লিংক তৈরি হয়নি: " + errText(o)
                        + " — ফাইলটি চ্যানেল/গ্রুপ ফোল্ডারে রাখলে সবার জন্য লিংক হবে।");
            }
        }));
    }

    /** Share Link from Settings: pick a cloud file, get its link. */
    private void openShareLinkPicker() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔗 Share Link", this::openSettings));
        col.addView(text("যে ফাইলের লিংক বানাতে চান সেটিতে ট্যাপ করুন। লিংকটি কপি হয়ে যাবে "
                + "এবং শেয়ার করার অপশন আসবে। চ্যানেল/গ্রুপ ফোল্ডারের ফাইলের লিংক সবাই খুলতে পারবে; "
                + "নিজের Saved Messages-এর লিংক শুধু আপনার অ্যাকাউন্টেই খুলবে।", 13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<DriveItem> items = new ArrayList<>();
        for (DriveItem it : allItems) if (!it.vault && !it.trash && it.fileId != 0) items.add(it);
        if (items.isEmpty()) {
            box.addView(emptyText("ক্লাউডে এখনো কোনো ফাইল নেই।"));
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
        toast("ডাউনলোড হচ্ছে: " + it.name);
        send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, true), o -> {
            if (isError(o)) { runOnUiThread(() -> toast("ডাউনলোড ব্যর্থ: " + errText(o))); return; }
            TdApi.File f = (TdApi.File) o;
            new Thread(() -> {
                try {
                    if (f.local == null || f.local.path == null) throw new IllegalStateException("ফাইল পাওয়া যায়নি");
                    Uri saved = saveToDownloads(new File(f.local.path), sanitize(it.name), it.mime);
                    runOnUiThread(() -> {
                        toast("ডাউনলোড হয়েছে: Downloads/TeleSpace/" + it.name);
                        if (openAfter && saved != null) openUri(saved, it.mime);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast("সংরক্ষণ ব্যর্থ: " + e.getMessage()));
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
            if (uri == null) throw new IllegalStateException("Downloads-এ রাখা যায়নি");
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("Downloads-এ রাখা যায়নি");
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
        } catch (Exception e) { toast("খোলার মতো অ্যাপ পাওয়া যায়নি"); }
    }

    private void openLocalFile(File f) {
        String mime = mimeOf(f.getName());
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".files", f);
            openUri(uri, mime);
        } catch (Exception e) {
            toast("খোলা যায়নি: " + e.getMessage());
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
        catch (Exception e) { toast("ফাইল বাছাই করা যায়নি"); }
    }

    private void pickVersionFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try { startActivityForResult(intent, REQ_VERSION_FILE); }
        catch (Exception e) { toast("ফাইল বাছাই করা যায়নি"); }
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
            toast(uris.size() + "টি ফাইল আপলোড হচ্ছে…");
            new Thread(() -> { for (Uri uri : uris) uploadUri(uri, folder, null); }).start();
        } else if (requestCode == REQ_VERSION_FILE && data.getData() != null) {
            DriveItem target = versionTarget;
            toast("নতুন সংস্করণ আপলোড হচ্ছে…");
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
            toast("অটো ব্যাকআপ ফোল্ডার সেট হয়েছে ✓");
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
                if (in == null) throw new IllegalStateException("ফাইল পড়া যায়নি");
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            uploadLocalFile(tmp, name, mime, folder, false);
        } catch (Exception e) {
            runOnUiThread(() -> toast("আপলোড ব্যর্থ: " + e.getMessage()));
        }
    }

    private boolean uploadLocalFile(File file, String name, String mime, Folder folder, boolean quiet) {
        if (prefs().getBoolean("wifi_only_upload", false) && !onWifi()) {
            if (!quiet) runOnUiThread(() -> toast(
                    "Upload on WiFi Only চালু আছে — Wi-Fi-তে যুক্ত হলে আপলোড হবে 📶"));
            return false;
        }
        long limit = me != null && me.isPremium ? 4_000_000_000L : 2_000_000_000L;
        // Duplicate prevention: identical bytes (SHA-256) never upload twice.
        try {
            String hash = sha256(file);
            Set<String> hashes = new LinkedHashSet<>(
                    prefs().getStringSet("uploaded_hashes", new LinkedHashSet<>()));
            if (hashes.contains(hash)) {
                if (!quiet) runOnUiThread(() -> toast("এই ফাইলটি আগেই ক্লাউডে আছে — আবার আপলোড হয়নি ✓"));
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
                        ? "টেলিগ্রাম একটু অপেক্ষা করতে বলছে — কিছুক্ষণ পরে আবার চেষ্টা হবে"
                        : "আপলোড ব্যর্থ: " + err);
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
        it.name = "ফাইল";
        it.kind = "ফাইল";
        it.mime = "";
        TdApi.MessageContent c = m.content;
        if (c instanceof TdApi.MessageDocument) {
            TdApi.Document d = ((TdApi.MessageDocument) c).document;
            it.name = d.fileName == null || d.fileName.isEmpty() ? "ডকুমেন্ট" : d.fileName;
            it.mime = d.mimeType == null ? "" : d.mimeType;
            it.kind = kindOf(it.mime, it.name);
            if (d.document != null) { it.fileId = d.document.id; it.size = fileSize(d.document); }
            it.caption = captionText(((TdApi.MessageDocument) c).caption);
        } else if (c instanceof TdApi.MessagePhoto) {
            TdApi.Photo p = ((TdApi.MessagePhoto) c).photo;
            it.kind = "ছবি";
            it.mime = "image/jpeg";
            it.caption = captionText(((TdApi.MessagePhoto) c).caption);
            it.name = nameFromCaption(it.caption, "ছবি-" + m.id + ".jpg");
            if (p.sizes != null && p.sizes.length > 0) {
                TdApi.PhotoSize best = p.sizes[p.sizes.length - 1];
                if (best.photo != null) { it.fileId = best.photo.id; it.size = fileSize(best.photo); }
            }
        } else if (c instanceof TdApi.MessageVideo) {
            TdApi.Video v = ((TdApi.MessageVideo) c).video;
            it.kind = "ভিডিও";
            it.name = v.fileName == null || v.fileName.isEmpty() ? "ভিডিও-" + m.id + ".mp4" : v.fileName;
            it.mime = v.mimeType == null ? "video/mp4" : v.mimeType;
            it.caption = captionText(((TdApi.MessageVideo) c).caption);
            if (v.video != null) { it.fileId = v.video.id; it.size = fileSize(v.video); }
        } else if (c instanceof TdApi.MessageAudio) {
            TdApi.Audio a = ((TdApi.MessageAudio) c).audio;
            it.kind = "অডিও";
            it.name = a.fileName == null || a.fileName.isEmpty()
                    ? (a.title == null || a.title.isEmpty() ? "অডিও-" + m.id : a.title) : a.fileName;
            it.mime = a.mimeType == null ? "audio/mpeg" : a.mimeType;
            it.caption = captionText(((TdApi.MessageAudio) c).caption);
            if (a.audio != null) { it.fileId = a.audio.id; it.size = fileSize(a.audio); }
        } else if (c instanceof TdApi.MessageVoiceNote) {
            it.kind = "অডিও";
            it.name = "ভয়েস নোট-" + m.id + ".ogg";
            it.mime = "audio/ogg";
            TdApi.VoiceNote vn = ((TdApi.MessageVoiceNote) c).voiceNote;
            if (vn != null && vn.voice != null) { it.fileId = vn.voice.id; it.size = fileSize(vn.voice); }
        } else if (c instanceof TdApi.MessageText) {
            it.kind = "নোট";
            String t = captionText(((TdApi.MessageText) c).text);
            it.caption = t;
            it.name = t == null || t.isEmpty() ? "নোট" : t;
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
        if (m.startsWith("image/") || n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".webp")) return "ছবি";
        if (m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv")) return "ভিডিও";
        if (m.startsWith("audio/") || n.endsWith(".mp3") || n.endsWith(".ogg")) return "অডিও";
        return "ডকুমেন্ট";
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
            if (isError(o)) { toast("ফাইল লোড হয়নি: " + errText(o)); return; }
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
                toast("File Index তৈরি হয়েছে ✓ " + n + "টি ফাইল");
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
        if (me == null || me.profilePhoto == null || me.profilePhoto.small == null) return;
        int fileId = me.profilePhoto.small.id;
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
        TextView ic = text(icon, 22, BLUE, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(Color.parseColor(darkTheme ? "#1D3A52" : "#E8F5FE"), 14));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.addView(ic);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        texts.addView(text(title, 16, DARK, true));
        if (sub != null && !sub.isEmpty()) texts.addView(text(sub, 13, MUTED, false));
        row.addView(texts);
        Switch sw = new Switch(this);
        sw.setChecked(prefs().getBoolean(prefKey, def));
        sw.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(prefKey, checked).apply();
            if (onChange != null) onChange.accept(checked);
        });
        row.addView(sw);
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
        headTexts.addView(text("Version 1.1  •  TeleSpace Cloud",
                13, MUTED, false));
        head.addView(headTexts);
        col.addView(head);

        // Appearance
        col.addView(sectionHeader("🎨 Appearance", null, null));
        LinearLayout appearance = settingsCard();
        appearance.addView(menuRow(darkTheme ? "🌙" : "☀️", "Theme",
                themeModeLabel() + " — Light / Dark / System", () -> {
                    String[] modes = {"☀️ Light", "🌙 Dark", "📱 System"};
                    String[] values = {"light", "dark", "system"};
                    new AlertDialog.Builder(this).setTitle("Theme বেছে নিন")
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
                        ? "ফোনের ওয়ালপেপারের রঙ অ্যাপে ব্যবহার হবে"
                        : "এই ফোনে Android 12+ লাগবে",
                "dynamic_colors", false, checked -> {
                    applyTheme();
                    buildShell();
                    openSettings();
                }));
        appearance.addView(divider());
        appearance.addView(toggleRow("✨", "Animations",
                "স্ক্রিন বদল ও ট্যাবে মসৃণ অ্যানিমেশন",
                "animations", true, checked ->
                        toast(checked ? "Animations চালু ✨" : "Animations বন্ধ")));
        col.addView(appearance);

        // File Management
        col.addView(sectionHeader("🗂️ File Management", null, null));
        LinearLayout files = settingsCard();
        files.addView(toggleRow("👁️", "Show Hidden Files",
                "Internal Storage-এ লুকানো ফাইল দেখাবে",
                "show_hidden_files", false, checked -> showHidden = checked));
        files.addView(divider());
        files.addView(toggleRow("🏷️", "Show File Extensions",
                "ফাইলের নামের শেষে .jpg, .pdf ইত্যাদি দেখাবে",
                "show_extensions", true, null));
        files.addView(divider());
        files.addView(toggleRow("🗑️", "Use Recycle Bin",
                "মোছা ফাইল আগে Recycle Bin-এ যাবে, ফিরিয়ে আনা যাবে",
                "use_recycle_bin", true, null));
        files.addView(divider());
        files.addView(toggleRow("❓", "Confirm Before Deleting",
                "মোছার আগে জিজ্ঞেস করে নেবে",
                "confirm_delete", true, null));
        files.addView(divider());
        files.addView(menuRow("♻️", "Recycle Bin", "মোছা ফাইল দেখুন ও ফিরিয়ে আনুন",
                this::openRecycleBin));
        col.addView(files);

        // Security
        col.addView(sectionHeader("🔐 Security", null, null));
        LinearLayout security = settingsCard();
        security.addView(menuRow("🔒", "App Lock",
                prefs().getBoolean("applock", false)
                        ? "চালু আছে — PIN/ফিঙ্গারপ্রিন্ট" : "PIN দিয়ে অ্যাপ লক করুন",
                this::toggleAppLock));
        security.addView(divider());
        security.addView(menuRow("🛡️", "Private Vault",
                prefs().contains("vault_pin")
                        ? "PIN দিয়ে খুলুন — গোপন ফাইল এখানে" : "প্রথমবার PIN সেট করুন",
                this::openVault));
        security.addView(divider());
        security.addView(toggleRow("🚫", "Screenshot Block",
                "অ্যাপে স্ক্রিনশট নেওয়া যাবে না",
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
                "ক্লাউড ফাইলের টেলিগ্রাম লিংক তৈরি করে শেয়ার করুন",
                this::openShareLinkPicker));
        col.addView(sharing);

        // Transfer
        col.addView(sectionHeader("📶 Transfer", null, null));
        LinearLayout transfer = settingsCard();
        transfer.addView(toggleRow("📶", "Upload on WiFi Only",
                "শুধু Wi-Fi থাকলেই আপলোড হবে, মোবাইল ডেটা বাঁচবে",
                "wifi_only_upload", false, checked -> {
                    prefs().edit().putBoolean("autobackup_wifi", checked).apply();
                    scheduleAutoBackup();
                }));
        transfer.addView(divider());
        transfer.addView(menuRow("🔁", "Transfer Queue", "আপলোড/ডাউনলোডের অবস্থা",
                this::openTransfers));
        col.addView(transfer);

        // Folder Sync
        col.addView(sectionHeader("♻️ Folder Sync", null, null));
        LinearLayout sync = settingsCard();
        String tree = prefs().getString("autobackup_tree", "");
        sync.addView(menuRow("📁", "Sync a Folder / Folders to Sync",
                tree.isEmpty() ? "একটি ফোল্ডার বেছে নিন — নতুন ফাইল নিজে নিজে ক্লাউডে যাবে"
                        : "ফোল্ডার সেট আছে ✓ প্রতি ~৬ ঘণ্টায় সিঙ্ক হয়",
                this::openAutoBackup));
        col.addView(sync);

        // Storage
        col.addView(sectionHeader("💾 Storage", null, null));
        LinearLayout storage = settingsCard();
        storage.addView(menuRow("🧹", "Clear Download Cache",
                "ডাউনলোড ক্যাশে এখন " + humanSize(downloadCacheSize())
                        + " — ক্লাউডের ফাইল মুছবে না",
                this::confirmClearDownloadCache));
        col.addView(storage);

        // Advanced
        col.addView(sectionHeader("🛠️ Advanced", null, null));
        LinearLayout advanced = settingsCard();
        advanced.addView(menuRow("🔄", "Rebuild File Index",
                "ক্লাউডের ফাইলের তালিকা নতুন করে তৈরি করুন",
                this::rebuildFileIndex));
        col.addView(advanced);

        // About / support
        col.addView(sectionHeader("ℹ️ About", null, null));
        LinearLayout about = settingsCard();
        about.addView(menuRow("📜", "Privacy Policy", "আপনার তথ্য কীভাবে থাকে",
                this::openPrivacyPolicy));
        about.addView(divider());
        about.addView(menuRow("✉️", "Contact Support", "mdkholil500a@gmail.com",
                this::openContactSupport));
        about.addView(divider());
        about.addView(menuRow("☁️", "About TeleSpace Cloud", "Version 1.1",
                this::openAbout));
        col.addView(about);

        // Account
        col.addView(sectionHeader("👤 Account", null, null));
        LinearLayout account = settingsCard();
        account.addView(menuRow("🚪", "Log Out",
                "ফাইল টেলিগ্রামেই থাকবে, আবার লগইন করলেই ফিরে পাবেন",
                this::confirmLogout));
        col.addView(account);

        TextView footer = text("TeleSpace Cloud  •  Version 1.1", 12, MUTED, false);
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
        new AlertDialog.Builder(this).setTitle("Download Cache পরিষ্কার করবেন?")
                .setMessage(humanSize(size) + " ক্যাশে মুছে যাবে। ক্লাউডের ফাইল ও "
                        + "Downloads-এ সেভ করা ফাইল মুছবে না।")
                .setPositiveButton("পরিষ্কার করুন", (d, w) -> new Thread(() -> {
                    long freed = downloadCacheSize();
                    deleteChildren(getCacheDir());
                    deleteChildren(getExternalCacheDir());
                    runOnUiThread(() -> {
                        toast("Cache পরিষ্কার হয়েছে ✓ " + humanSize(freed) + " জায়গা খালি");
                        openSettings();
                    });
                }).start())
                .setNegativeButton("বাতিল", null).show();
    }

    private void deleteChildren(File dir) {
        if (dir == null) return;
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
    }

    private void rebuildFileIndex() {
        if (savedChatId == 0) { toast("আগে লগইন সম্পূর্ণ হোক"); return; }
        indexRebuilding = true;
        loadingFiles = false;
        allItems.clear();
        oldestMessageId = 0;
        toast("File Index নতুন করে তৈরি হচ্ছে…");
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
                + "• আপনার সব ফাইল আপনার নিজের টেলিগ্রাম অ্যাকাউন্টেই (Saved Messages, "
                + "অথবা আপনার বেছে নেওয়া গ্রুপ/চ্যানেল ফোল্ডারে) থাকে। TeleSpace-এর "
                + "নিজস্ব কোনো সার্ভারে ফাইল আপলোড হয় না।\n\n"
                + "• লগইন সরাসরি টেলিগ্রামের সঙ্গে হয় — দেশের কোডসহ ফোন নাম্বার ও "
                + "টেলিগ্রামে আসা কোড দিয়ে। আপনার পাসওয়ার্ড বা কোড অ্যাপের বাইরে "
                + "কোথাও পাঠানো হয় না।\n\n"
                + "• ফোনের ফাইল ব্রাউজ, ব্যাকআপ ও আপলোডের জন্যই স্টোরেজ অনুমতি "
                + "চাওয়া হয়। অনুমতি না দিলে ওই কাজগুলো চলবে না, বাকি অ্যাপ চলবে।\n\n"
                + "• Private Vault ও App Lock-এর PIN শুধু এই ফোনেই থাকে।\n\n"
                + "• কোনো বিজ্ঞাপন বা ট্র্যাকিং নেই।\n\n"
                + "প্রশ্ন থাকলে: mdkholil500a@gmail.com");
    }

    private void openContactSupport() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("✉️ Contact Support", this::openSettings));
        LinearLayout c = settingsCard();
        c.addView(menuRow("✉️", "ইমেইল করুন", "mdkholil500a@gmail.com", () -> {
            Intent mail = new Intent(Intent.ACTION_SENDTO,
                    Uri.parse("mailto:mdkholil500a@gmail.com"));
            mail.putExtra(Intent.EXTRA_SUBJECT, "TeleSpace Cloud — সাহায্য দরকার");
            try { startActivity(mail); }
            catch (Exception e) { copyText("mdkholil500a@gmail.com"); }
        }));
        c.addView(divider());
        c.addView(menuRow("📋", "ইমেইল কপি করুন", "mdkholil500a@gmail.com",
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
        TextView ver = text("Version 1.1", 14, MUTED, false);
        ver.setGravity(Gravity.CENTER);
        c.addView(ver);
        TextView body = text("\nআপনার টেলিগ্রাম অ্যাকাউন্টকেই ক্লাউড স্টোরেজ বানান। "
                + "ফোন নাম্বার দিয়ে টেলিগ্রামের মতোই লগইন করুন, তারপর ছবি, ভিডিও, "
                + "ডকুমেন্ট — সব ফাইল নিজের টেলিগ্রামে নিরাপদে রাখুন।\n\n"
                + "• সীমাহীন রঙিন ফোল্ডার, গ্রুপ/চ্যানেল ড্রাইভ\n"
                + "• Private Vault (PIN), App Lock, Screenshot Block\n"
                + "• Folder Sync ও পুরো ফোনের ব্যাকআপ (WhatsApp-সহ)\n"
                + "• বড় ফাইল ভাগ করে আপলোড, ডুপ্লিকেট ঠেকানো\n"
                + "• AES-256 এনক্রিপশন, Share Link, Recycle Bin\n\n"
                + "যোগাযোগ: mdkholil500a@gmail.com", 15, DARK, false);
        body.setLineSpacing(dp(4), 1.15f);
        c.addView(body);
        col.addView(c);
        showSubScreen(scrollPage(col), this::openSettings);
    }

    /** Sync the chosen folder right now (Folder Sync screen button). */
    private void syncFolderNow() {
        String tree = prefs().getString("autobackup_tree", "");
        if (tree.isEmpty()) { toast("আগে সিঙ্কের ফোল্ডার বেছে নিন"); return; }
        if (prefs().getBoolean("wifi_only_upload", false) && !onWifi()) {
            toast("Upload on WiFi Only চালু আছে — Wi-Fi-তে যুক্ত হলে সিঙ্ক হবে 📶");
            return;
        }
        toast("Folder Sync হচ্ছে…");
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
                        ? "সব ফাইল আগেই সিঙ্ক করা আছে ✓"
                        : n + "টি নতুন ফাইল সিঙ্কে পাঠানো হয়েছে ✓"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Sync হয়নি: " + e.getMessage()));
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
        new AlertDialog.Builder(this).setTitle("লগআউট করবেন?")
                .setMessage("আপনার ফাইল টেলিগ্রামেই থাকবে। আবার নাম্বার দিয়ে লগইন করলেই ফিরে পাবেন।")
                .setPositiveButton("লগআউট", (d, w) -> {
                    homeShown = false;
                    appUnlocked = false;
                    vaultUnlocked = false;
                    allItems.clear();
                    me = null;
                    savedChatId = 0;
                    send(new TdApi.LogOut(), o -> { });
                }).setNegativeButton("বাতিল", null).show();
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
            if ("media".equals(kind) && ("ছবি".equals(it.kind) || "ভিডিও".equals(it.kind))) items.add(it);
            else if ("music".equals(kind) && "অডিও".equals(it.kind)) items.add(it);
            else if ("starred".equals(kind) && it.starred) items.add(it);
        }
        fillItemList(box, items, "এখানে এখনো কিছু নেই।");
        showSubScreen(scrollPage(col), () -> showTab("home"));
    }

    private void openPeople() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("👥 People", () -> showTab("home")));
        col.addView(text("টেলিগ্রাম চ্যাটের মানুষ — ট্যাপ করলে ওই চ্যাটের ছবি/ভিডিও/ফাইল দেখা যাবে।",
                13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(loadingText());
        col.addView(box);
        showSubScreen(scrollPage(col), () -> showTab("home"));
        loadChats("private", chats -> {
            box.removeAllViews();
            if (chats.isEmpty()) { box.addView(emptyText("কোনো চ্যাট পাওয়া যায়নি।")); return; }
            for (Folder c : chats) {
                LinearLayout wrap = card();
                wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                wrap.addView(menuRow("👤", c.chatTitle, "মিডিয়া ও ফাইল", () -> openChatMedia(c)));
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
            fillItemList(box, media, "এই চ্যাটে কোনো মিডিয়া/ফাইল নেই।");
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
        if (albums.isEmpty()) col.addView(emptyText("অ্যালবাম বানানোর মতো ফাইল নেই।"));
        for (Map.Entry<String, List<DriveItem>> e : albums.entrySet()) {
            LinearLayout wrap = card();
            wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
            List<DriveItem> items = e.getValue();
            wrap.addView(menuRow("✨", e.getKey(), items.size() + "টি ফাইল", () -> {
                LinearLayout c2 = new LinearLayout(this);
                c2.addView(subHeader("✨ " + e.getKey(), this::openSmartAlbums));
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                c2.addView(box);
                fillItemList(box, items, "খালি।");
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
        if (pins.isEmpty()) col.addView(emptyText("কোনো পিন করা ফাইল নেই। ফাইলের ⋯ মেনু থেকে Offline Pin করুন।"));
        for (String pin : pins) {
            String[] parts = pin.split("\\|", 3);
            if (parts.length < 3) continue;
            File f = new File(parts[2]);
            LinearLayout wrap = card();
            wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
            wrap.addView(menuRow("📌", parts[1],
                    f.exists() ? humanSize(f.length()) + " • অফলাইনে আছে" : "ফাইলটি পাওয়া যাচ্ছে না",
                    () -> { if (f.exists()) openLocalFile(f); else toast("ফাইলটি নেই"); }));
            col.addView(wrap);
        }
        showSubScreen(scrollPage(col), () -> showTab("home"));
    }

    private void openVault() {
        if (!prefs().contains("vault_pin")) {
            setPinDialog("Private Vault-এর PIN সেট করুন", pin -> {
                prefs().edit().putString("vault_pin", pin).apply();
                vaultUnlocked = true;
                toast("Vault PIN সেট হয়েছে 🔐");
                showVaultFiles();
            });
            return;
        }
        if (vaultUnlocked) { showVaultFiles(); return; }
        enterPinDialog("Private Vault PIN দিন", pin -> {
            if (pin.equals(prefs().getString("vault_pin", ""))) {
                vaultUnlocked = true;
                showVaultFiles();
            } else toast("PIN ভুল");
        });
    }

    private void showVaultFiles() {
        Runnable back = settingsOpen ? this::openSettings
                : () -> { vaultUnlocked = false; showTab("home"); };
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔐 Private Vault", back));
        col.addView(text("এই ফাইলগুলো সাধারণ তালিকায় দেখা যায় না। ফাইলের ⋯ মেনু থেকে Vault-এ রাখা/বের করা যায়।",
                13, MUTED, false));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<DriveItem> items = new ArrayList<>();
        for (DriveItem it : allItems) if (it.vault) items.add(it);
        fillItemList(box, items, "Vault খালি। যেকোনো ফাইলের ⋯ মেনু থেকে “Private Vault-এ রাখুন” করুন।");
        showSubScreen(scrollPage(col), back);
    }

    private void setPinDialog(String title, java.util.function.Consumer<String> done) {
        EditText pin = new EditText(this);
        pin.setHint("৪-৮ সংখ্যার PIN");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle(title).setView(pin)
                .setPositiveButton("সেট করুন", (d, w) -> {
                    String p = pin.getText().toString().trim();
                    if (p.length() < 4) { toast("কমপক্ষে ৪ সংখ্যার PIN দিন"); return; }
                    done.accept(p);
                }).setNegativeButton("বাতিল", null).show();
    }

    private void enterPinDialog(String title, java.util.function.Consumer<String> done) {
        EditText pin = new EditText(this);
        pin.setHint("PIN");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle(title).setView(pin)
                .setPositiveButton("খুলুন", (d, w) -> done.accept(pin.getText().toString().trim()))
                .setNegativeButton("বাতিল", null).show();
    }

    private void showAppLock() {
        LinearLayout root = page();
        root.setGravity(Gravity.CENTER);
        root.addView(logoView(96));
        TextView t = text("TeleSpace লক করা আছে", 24, DARK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(16), 0, dp(6));
        root.addView(t);
        EditText pin = input("PIN দিন", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        root.addView(pin);
        Button unlock = primaryButton("খুলুন");
        unlock.setOnClickListener(v -> {
            if (pin.getText().toString().trim().equals(prefs().getString("applock_pin", ""))) {
                appUnlocked = true;
                buildShell();
                loadProfilePhoto();
                loadFiles(true);
            } else toast("PIN ভুল");
        });
        root.addView(unlock);
        if (Build.VERSION.SDK_INT >= 28) {
            Button bio = new Button(this);
            bio.setText("👆 ফিঙ্গারপ্রিন্ট দিয়ে খুলুন");
            bio.setTextColor(BLUE);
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
                            .setTitle("TeleSpace খুলুন")
                            .setSubtitle("ফিঙ্গারপ্রিন্ট দিন")
                            .setNegativeButton("বাতিল", getMainExecutor(), (d, w) -> { })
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
                            toast("ফিঙ্গারপ্রিন্ট হয়নি: " + msg);
                        }
                    });
        } catch (Exception e) {
            toast("ফিঙ্গারপ্রিন্ট পাওয়া যায়নি, PIN দিন");
        }
    }

    private void openTransfers() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("🔁 Transfer Queue", () -> showTab(currentTab)));
        List<DriveItem> sending = new ArrayList<>();
        for (DriveItem it : allItems) if (it.sending) sending.add(it);
        if (sending.isEmpty() && fileProgress.isEmpty()) {
            col.addView(emptyText("এখন কোনো আপলোড/ডাউনলোড চলছে না।"));
        }
        for (DriveItem it : sending) {
            LinearLayout wrap = card();
            wrap.addView(text("⬆️ " + it.name, 15, DARK, true));
            Long done = fileProgress.get(it.fileId);
            wrap.addView(text(it.size > 0 && done != null
                    ? humanSize(done) + " / " + humanSize(it.size) : "আপলোড হচ্ছে…", 13, MUTED, false));
            Button cancel = smallButton("বাতিল করুন");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42));
            lp.topMargin = dp(10);
            cancel.setLayoutParams(lp);
            cancel.setOnClickListener(v -> confirmDelete(it));
            wrap.addView(cancel);
            col.addView(wrap);
        }
        Set<String> queued = prefs().getStringSet("transfer_queue", new LinkedHashSet<>());
        if (!queued.isEmpty()) {
            col.addView(emptyText("কিউতে " + queued.size() + "টি ফাইল আছে (অ্যাপ বন্ধ হলেও থাকবে)।"));
        }
        Button pause = smallButton(queuePaused ? "▶️ Queue চালু করুন" : "⏸️ Queue থামান");
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        pp.topMargin = dp(16);
        pause.setLayoutParams(pp);
        pause.setOnClickListener(v -> {
            queuePaused = !queuePaused;
            if (!queuePaused) resumeTransferQueue();
            openTransfers();
        });
        col.addView(pause);
        Button refresh = smallButton("🔄 আবার দেখুন");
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
        String[] kinds = {"ছবি", "ভিডিও", "অডিও", "ডকুমেন্ট", "নোট", "ফাইল"};
        boolean first = true;
        for (String k : kinds) {
            if (!byKind.containsKey(k)) continue;
            if (!first) list.addView(divider());
            first = false;
            list.addView(menuRow(iconForKind(k), k,
                    countKind.get(k) + "টি • " + humanSize(byKind.get(k)), null));
        }
        if (first) list.addView(emptyText("ক্লাউডে এখনো ফাইল নেই।"));
        col.addView(list);
        LinearLayout phone = card();
        phone.addView(text("💾 Phone Storage", 16, DARK, true));
        phone.addView(storageBarView());
        col.addView(phone);
        showSubScreen(scrollPage(col), () -> showTab(currentTab));
    }

    private String iconForKind(String k) {
        if ("ছবি".equals(k)) return "🖼️";
        if ("ভিডিও".equals(k)) return "🎬";
        if ("অডিও".equals(k)) return "🎵";
        if ("নোট".equals(k)) return "📝";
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
                paint.setColor(MUTED); paint.setTextSize(dp(15));
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("কোনো তথ্য নেই", getWidth() / 2f, getHeight() / 2f, paint);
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
            paint.setTextSize(dp(17));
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
        toast("ফোনের ফাইল দেখতে অনুমতি দিন, তারপর আবার খুলুন");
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
                toast("“All files access” চালু করে ফিরে আসুন");
            } catch (Exception e) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ignored) { toast("সেটিংস খোলা যায়নি"); }
            }
        }
    }

    private void scanDeviceCounts(TextView target) {
        if (!hasMediaPermission()) {
            target.setText("ফোনের ছবি/ভিডিও গণনা দেখতে অনুমতি লাগবে।");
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
            String s = "🖼️ ছবি " + photos + "   🎬 ভিডিও " + videos + "   🎵 অডিও " + audios
                    + "\n📄 ডকুমেন্ট " + docs + "   📱 অ্যাপস (APK) " + apps + "   🗜️ আর্কাইভ " + archives;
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
            box.addView(text("ব্যবহৃত " + humanSize(used) + "  •  খালি " + humanSize(free)
                    + "  •  মোট " + humanSize(total), 14, DARK, true));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackground(round(LINE, 8));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(14));
            bp.topMargin = dp(10);
            bar.setLayoutParams(bp);
            View usedView = new View(this);
            usedView.setBackground(round(BLUE, 8));
            float frac = total > 0 ? (float) used / total : 0;
            usedView.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Math.max(frac, 0.01f)));
            bar.addView(usedView);
            View freeView = new View(this);
            freeView.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, Math.max(1 - frac, 0.01f)));
            bar.addView(freeView);
            box.addView(bar);
        } catch (Exception e) {
            box.addView(text("স্টোরেজ তথ্য পাওয়া যায়নি", 14, MUTED, false));
        }
        return box;
    }

    private View buildInternal() {
        showHidden = prefs().getBoolean("show_hidden_files", false);
        if (localDir == null) localDir = Environment.getExternalStorageDirectory();
        LinearLayout col = new LinearLayout(this);
        col.addView(text("📱 Internal Storage", 25, DARK, true));
        col.addView(text(localDir.getAbsolutePath(), 13, MUTED, false));

        if (!hasAllFilesAccess()) {
            LinearLayout warn = card();
            warn.addView(text("পুরো ফোনের ফাইল দেখতে “All files access” অনুমতি লাগবে। "
                    + "এটা শুধু আপনার ফাইল ব্রাউজ/ব্যাকআপের জন্য।", 14, DARK, false));
            Button grant = smallButton("অনুমতি দিন");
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
            Button up = smallButton("⬆️ উপরে");
            up.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1f));
            up.setOnClickListener(v -> { localDir = localDir.getParentFile(); showTab("internal"); });
            tools.addView(up);
        }
        Button hidden = smallButton(showHidden ? "🙈 Hidden লুকান" : "👁️ Hidden দেখান");
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        hp.leftMargin = dp(8);
        hidden.setLayoutParams(hp);
        hidden.setOnClickListener(v -> {
            showHidden = !showHidden;
            prefs().edit().putBoolean("show_hidden_files", showHidden).apply();
            showTab("internal");
        });
        tools.addView(hidden);
        Button newFolder = smallButton("＋ ফোল্ডার");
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
            box.addView(emptyText("এই ফোল্ডার খালি, অথবা অনুমতি ছাড়া পড়া যাচ্ছে না।"));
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
        row.setBackground(roundStroke(CARD, LINE, 1, 16));
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(9);
        row.setLayoutParams(rp);
        TextView icon = text(f.isDirectory() ? "📁" : localIcon(f.getName()), 25, BLUE, false);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(round(Color.parseColor(darkTheme ? "#1D3A52" : "#E8F5FE"), 14));
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(52)));
        row.addView(icon);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        texts.setLayoutParams(tp);
        TextView name = text(f.isDirectory() ? f.getName() : displayName(f.getName()), 15, DARK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        texts.addView(text(f.isDirectory() ? "ফোল্ডার" : humanSize(f.length()), 12, MUTED, false));
        row.addView(texts);
        row.addView(text("⋯", 22, MUTED, true));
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
        EditText name = new EditText(this);
        name.setHint("ফোল্ডারের নাম");
        new AlertDialog.Builder(this).setTitle("নতুন ফোল্ডার").setView(name)
                .setPositiveButton("তৈরি করুন", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    File f = new File(localDir, n);
                    if (f.mkdirs() || f.exists()) { toast("ফোল্ডার তৈরি হয়েছে"); showTab("internal"); }
                    else toast("ফোল্ডার তৈরি হয়নি — অনুমতি লাগতে পারে");
                }).setNegativeButton("বাতিল", null).show();
    }

    private void localFileActions(File f) {
        List<String> opts = new ArrayList<>();
        if (!f.isDirectory()) opts.add("▶️ খুলুন");
        opts.add("☁️ ক্লাউডে আপলোড করুন");
        if (!f.isDirectory()) opts.add("🔐 Encrypt করে আপলোড (AES-256)");
        if (!f.isDirectory()) opts.add("🗜️ Compress (ZIP)");
        if (f.getName().toLowerCase(Locale.US).endsWith(".zip")) opts.add("📂 Extract করুন");
        opts.add("✏️ নাম বদলান");
        opts.add("📋 পথ কপি করুন");
        opts.add(useRecycleBin() ? "🗑️ Recycle Bin-এ পাঠান" : "🗑️ চিরতরে মুছে ফেলুন");
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    String c = opts.get(w);
                    if (c.contains("খুলুন")) openLocalFile(f);
                    else if (c.contains("আপলোড")) {
                        toast("আপলোড হচ্ছে: " + f.getName());
                        new Thread(() -> {
                            if (f.isDirectory()) {
                                List<File> files = new ArrayList<>();
                                collectFiles(f, files, 500, 5);
                                for (File x : files) uploadLocalFile(x, x.getName(), mimeOf(x.getName()), null, true);
                                runOnUiThread(() -> toast(files.size() + "টি ফাইল আপলোডে পাঠানো হয়েছে"));
                            } else {
                                uploadLocalFile(f, f.getName(), mimeOf(f.getName()), null, false);
                            }
                        }).start();
                    }
                    else if (c.contains("Encrypt")) encryptUpload(f);
                    else if (c.contains("Compress")) compressFile(f);
                    else if (c.contains("Extract")) extractFile(f);
                    else if (c.contains("নাম বদলান")) renameLocal(f);
                    else if (c.contains("কপি")) copyText(f.getAbsolutePath());
                    else if (c.contains("Recycle") || c.contains("মুছে")) {
                        if (useRecycleBin()) {
                            if (confirmDeleteOn()) {
                                new AlertDialog.Builder(this).setTitle("Recycle Bin-এ পাঠাবেন?")
                                        .setMessage(f.getName())
                                        .setPositiveButton("পাঠান", (d2, w2) -> recycleLocal(f))
                                        .setNegativeButton("বাতিল", null).show();
                            } else recycleLocal(f);
                        } else {
                            Runnable del = () -> new Thread(() -> {
                                deleteRecursive(f);
                                runOnUiThread(() -> { toast("মুছে ফেলা হয়েছে"); showTab(currentTab); });
                            }).start();
                            if (confirmDeleteOn()) {
                                new AlertDialog.Builder(this).setTitle("চিরতরে মুছে ফেলবেন?")
                                        .setMessage(f.getName())
                                        .setPositiveButton("মুছে ফেলুন", (d2, w2) -> del.run())
                                        .setNegativeButton("বাতিল", null).show();
                            } else del.run();
                        }
                    }
                }).show();
    }

    private void renameLocal(File f) {
        EditText name = new EditText(this);
        name.setText(f.getName());
        new AlertDialog.Builder(this).setTitle("নতুন নাম").setView(name)
                .setPositiveButton("সংরক্ষণ", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    File dst = new File(f.getParentFile(), n);
                    if (f.renameTo(dst)) { toast("নাম বদলানো হয়েছে"); showTab(currentTab); }
                    else toast("নাম বদলানো যায়নি");
                }).setNegativeButton("বাতিল", null).show();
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
                    if (f.isDirectory()) throw new IllegalStateException("ফোল্ডার সরানো যায়নি");
                    copyFile(f, dst);
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
                runOnUiThread(() -> { toast("Recycle Bin-এ পাঠানো হয়েছে 🗑️"); showTab(currentTab); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("পাঠানো যায়নি: " + e.getMessage()));
            }
        }).start();
    }

    // ------------------------------------------------------------- Tools tab

    private View buildTools() {
        LinearLayout col = new LinearLayout(this);
        col.addView(text("🧰 Tools", 22, DARK, true));

        col.addView(sectionHeader("📊 Storage Analyzer", null, null));
        LinearLayout analyzer = card();
        analyzer.addView(storageBarView());
        analyzer.addView(compactMenuRow("📈", "Storage Insights", "ক্লাউডে কোন ধরনের ফাইল কত জায়গা নিচ্ছে",
                this::openInsights));
        col.addView(analyzer);

        col.addView(sectionHeader("🧹 Cleanup", null, null));
        LinearLayout cleanup = card();
        cleanup.setPadding(dp(10), dp(6), dp(10), dp(6));
        cleanup.addView(compactMenuRow("🐘", "Large Files", "বড় ফাইল খুঁজে জায়গা খালি করুন", this::openLargeFiles));
        cleanup.addView(divider());
        cleanup.addView(compactMenuRow("👯", "Duplicates", "একই ফাইলের বাড়তি কপি মুছুন", this::openDuplicates));
        cleanup.addView(divider());
        cleanup.addView(compactMenuRow("🗑️", "Recycle Bin", "মোছা ফাইল ফিরিয়ে আনুন বা চিরতরে মুছুন", this::openRecycleBin));
        col.addView(cleanup);

        col.addView(sectionHeader("📂 Files", null, null));
        LinearLayout files = card();
        files.setPadding(dp(10), dp(6), dp(10), dp(6));
        files.addView(compactMenuRow("⬇️", "Downloads", "ডাউনলোড করা ফাইল", () -> {
            localDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            currentTab = "internal"; buildNav(); showTab("internal");
        }));
        files.addView(divider());
        files.addView(compactMenuRow("🙈", "Hidden Files", "লুকানো ফাইল দেখুন", () -> {
            showHidden = true;
            prefs().edit().putBoolean("show_hidden_files", true).apply();
            localDir = Environment.getExternalStorageDirectory();
            currentTab = "internal"; buildNav(); showTab("internal");
        }));
        files.addView(divider());
        files.addView(compactMenuRow("🗜️", "Compress", "ফাইল ZIP করুন", () -> pickForZip(false)));
        files.addView(divider());
        files.addView(compactMenuRow("📂", "Extract", "ZIP ফাইল খুলুন", () -> pickForZip(true)));
        files.addView(divider());
        files.addView(compactMenuRow("📱", "Apps", "ফোনে থাকা অ্যাপস", this::openApps));
        col.addView(files);

        col.addView(sectionHeader("👑 Premium", null, null));
        LinearLayout prem = card();
        prem.setPadding(dp(10), dp(6), dp(10), dp(6));
        prem.addView(compactMenuRow("📲", "Backup your entire phone",
                "WhatsApp-সহ পুরো ফোনের ব্যাকআপ", this::openFullBackup));
        prem.addView(divider());
        prem.addView(compactMenuRow("♻️", "Auto Backup", "ফোল্ডার নিজে নিজে ব্যাকআপ হবে", this::openAutoBackup));
        prem.addView(divider());
        prem.addView(compactMenuRow("🔁", "Transfer Queue", "আপলোড/ডাউনলোডের অবস্থা", this::openTransfers));
        prem.addView(divider());
        prem.addView(compactMenuRow("🔐", "App Lock",
                prefs().getBoolean("applock", false) ? "চালু আছে — PIN/ফিঙ্গারপ্রিন্ট" : "PIN দিয়ে অ্যাপ লক করুন",
                this::toggleAppLock));
        prem.addView(divider());
        prem.addView(compactMenuRow("🚫", "Screenshot Block",
                prefs().getBoolean("screenshot_block", false) ? "চালু — স্ক্রিনশট নেওয়া যাবে না" : "বন্ধ",
                () -> {
                    boolean on = !prefs().getBoolean("screenshot_block", false);
                    prefs().edit().putBoolean("screenshot_block", on).apply();
                    if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    toast(on ? "Screenshot Block চালু" : "Screenshot Block বন্ধ");
                    showTab("tools");
                }));
        prem.addView(divider());
        prem.addView(compactMenuRow("💽", "Multiple Drives",
                "আলাদা চ্যানেল/গ্রুপ = আলাদা ড্রাইভ (Personal/Work/Photos)", () -> {
                    String[] kinds = {"📣 চ্যানেল ড্রাইভ", "👥 গ্রুপ ড্রাইভ"};
                    new AlertDialog.Builder(this).setTitle("নতুন Drive")
                            .setItems(kinds, (d, w) -> {
                                EditText name = new EditText(this);
                                name.setHint("ড্রাইভের নাম (যেমন Work)");
                                new AlertDialog.Builder(this).setTitle(kinds[w]).setView(name)
                                        .setPositiveButton("পরবর্তী", (d2, w2) -> {
                                            String n = name.getText().toString().trim();
                                            if (validNewFolder(n)) pickLinkChat(n, w == 0 ? "channel" : "group");
                                        }).setNegativeButton("বাতিল", null).show();
                            }).show();
                }));
        prem.addView(divider());
        prem.addView(compactMenuRow(darkTheme ? "☀️" : "🌙", darkTheme ? "Light Theme" : "Dark Theme",
                "থিম বদলান", () -> {
                    prefs().edit().putString("theme_mode", darkTheme ? "light" : "dark")
                            .putBoolean("dark", !darkTheme).apply();
                    applyTheme(); buildShell();
                }));
        col.addView(prem);

        TextView footer = text("TeleSpace  •  Version 1.1", 12, MUTED, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(22), 0, 0);
        col.addView(footer);
        return scrollPage(col);
    }

    private void toggleAppLock() {
        if (prefs().getBoolean("applock", false)) {
            enterPinDialog("App Lock বন্ধ করতে PIN দিন", pin -> {
                if (pin.equals(prefs().getString("applock_pin", ""))) {
                    prefs().edit().putBoolean("applock", false).apply();
                    toast("App Lock বন্ধ হয়েছে");
                    if (settingsOpen) openSettings(); else showTab("tools");
                } else toast("PIN ভুল");
            });
        } else {
            setPinDialog("App Lock-এর PIN সেট করুন", pin -> {
                prefs().edit().putString("applock_pin", pin).putBoolean("applock", true).apply();
                appUnlocked = true;
                toast("App Lock চালু হয়েছে 🔐");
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
                if (top.isEmpty()) box.addView(emptyText("50 MB-এর বড় কোনো ফাইল পাওয়া যায়নি।"));
                for (File f : top) box.addView(localRow(f));
            });
        }).start();
    }

    private void openDuplicates() {
        LinearLayout col = new LinearLayout(this);
        col.addView(subHeader("👯 Duplicates", () -> showTab("tools")));
        col.addView(text("একই নাম ও একই সাইজের ফাইল — ফোন ও ক্লাউড দুটোতেই খোঁজা হয়।",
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
                if (!any) box.addView(emptyText("কোনো ডুপ্লিকেট ফাইল পাওয়া যায়নি। 🎉"));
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
            col.addView(sectionHeader("☁️ ক্লাউডের ফাইল", null, null));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            col.addView(box);
            fillItemList(box, cloudTrash, "");
        }
        File[] kids = recycleDir().listFiles();
        if (kids != null && kids.length > 0) {
            col.addView(sectionHeader("📱 ফোনের ফাইল", null, null));
            for (File f : kids) {
                LinearLayout wrap = card();
                wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                wrap.addView(menuRow("🗑️", displayName(f.getName().replaceFirst("^\\d+-", "")),
                        humanSize(f.length()) + " • ট্যাপ করলে ফিরিয়ে আনা/মোছা যাবে",
                        () -> recycleActions(f)));
                col.addView(wrap);
            }
            Button empty = smallButton("Recycle Bin খালি করুন");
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
                new AlertDialog.Builder(this)
                        .setTitle("সব চিরতরে মুছে ফেলবেন?")
                        .setPositiveButton("মুছে ফেলুন", (d, w) -> act.run())
                        .setNegativeButton("বাতিল", null).show();
            });
            col.addView(empty);
        }
        if (cloudTrash.isEmpty() && (kids == null || kids.length == 0)) {
            col.addView(emptyText("Recycle Bin খালি।"));
        }
        showSubScreen(scrollPage(col), back);
    }

    private void recycleActions(File f) {
        String[] opts = {"↩️ Downloads-এ ফিরিয়ে আনুন", "🗑️ চিরতরে মুছে ফেলুন"};
        new AlertDialog.Builder(this).setTitle(f.getName().replaceFirst("^\\d+-", ""))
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
                            runOnUiThread(() -> toast("ফিরিয়ে আনা হয়েছে: Downloads"));
                        } else {
                            deleteRecursive(f);
                            runOnUiThread(() -> toast("চিরতরে মোছা হয়েছে"));
                        }
                        runOnUiThread(this::openRecycleBin);
                    } catch (Exception e) {
                        runOnUiThread(() -> toast("হয়নি: " + e.getMessage()));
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
        catch (Exception e) { toast("ফাইল বাছাই করা যায়নি"); }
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
                    if (in == null) throw new IllegalStateException("ফাইল পড়া যায়নি");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                compressFile(tmp);
            } catch (Exception e) {
                runOnUiThread(() -> toast("Compress হয়নি: " + e.getMessage()));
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
                runOnUiThread(() -> toast("ZIP তৈরি: Downloads/" + zip.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Compress হয়নি: " + e.getMessage()));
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
                    if (in == null) throw new IllegalStateException("ফাইল পড়া যায়নি");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                extractFile(tmp);
            } catch (Exception e) {
                runOnUiThread(() -> toast("Extract হয়নি: " + e.getMessage()));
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
                runOnUiThread(() -> toast(c + "টি ফাইল Extract হয়েছে: Downloads/" + outDir.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Extract হয়নি: " + e.getMessage()));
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
                box.addView(text(apps.size() + "টি অ্যাপ", 14, MUTED, false));
                for (android.content.pm.ResolveInfo ri : apps) {
                    String label = ri.loadLabel(getPackageManager()).toString();
                    String pkg = ri.activityInfo.packageName;
                    LinearLayout wrap = card();
                    wrap.setPadding(dp(6), dp(2), dp(6), dp(2));
                    wrap.addView(menuRow("📱", label, pkg, () -> {
                        String[] opts = {"▶️ অ্যাপ খুলুন", "⚙️ অ্যাপ সেটিংস", "📋 প্যাকেজ নাম কপি"};
                        new AlertDialog.Builder(this).setTitle(label)
                                .setItems(opts, (d, w) -> {
                                    if (w == 0) {
                                        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                                        if (launch != null) startActivity(launch);
                                        else toast("খোলা যায়নি");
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
        info.addView(text("এক ট্যাপে পুরো ফোনের ব্যাকআপ আপনার টেলিগ্রাম ক্লাউডে যাবে — "
                + "ছবি, ভিডিও, ডকুমেন্ট, Downloads, WhatsApp-এর মিডিয়া ও ডেটাবেস ফোল্ডারসহ "
                + "যা যা পড়া যায় সব। আগেই ব্যাকআপ হওয়া ফাইল আবার যাবে না (skip হবে), "
                + "মাঝপথে থামালে পরে আবার চালালে বাকিটা থেকে শুরু হবে।", 14, DARK, false));
        TextView limit = text("⚠️ Android-এর নিয়মে অন্য অ্যাপের ভেতরের প্রাইভেট ডেটা "
                + "(যেমন WhatsApp চ্যাটের ভেতরের ডেটাবেস যদি ফোল্ডারে না থাকে) root ছাড়া পড়া যায় না। "
                + "WhatsApp-এর Android/media/com.whatsapp ফোল্ডারে থাকা মিডিয়া ও ব্যাকআপ ফাইল যাবে। "
                + "পুরো অ্যাক্সেসের জন্য “All files access” অনুমতি দিন।", 13, MUTED, false);
        limit.setPadding(0, dp(10), 0, 0);
        info.addView(limit);
        col.addView(info);

        TextView status = text(prefs().getString("fullbackup_status", "এখনো ব্যাকআপ চালানো হয়নি।"),
                14, MUTED, false);
        status.setPadding(0, dp(16), 0, 0);
        col.addView(status);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(10));
        bp.topMargin = dp(12);
        bar.setLayoutParams(bp);
        col.addView(bar);

        Button start = primaryButton(backupRunning ? "ব্যাকআপ চলছে…" : "📲 এখনই পুরো ফোনের ব্যাকআপ নিন");
        start.setOnClickListener(v -> {
            if (backupRunning) { toast("ব্যাকআপ ইতিমধ্যে চলছে"); return; }
            if (!hasAllFilesAccess()) requestAllFilesAccess();
            requestMediaPermissions(null);
            runFullBackup(status, bar, start);
        });
        col.addView(start);
        Button stop = smallButton("⏹️ ব্যাকআপ থামান");
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        sp.topMargin = dp(10);
        stop.setLayoutParams(sp);
        stop.setOnClickListener(v -> { backupCancel = true; toast("থামানো হচ্ছে…"); });
        col.addView(stop);
        Button versionMode = smallButton(prefs().getBoolean("backup_replace", false)
                ? "🕘 বদলে যাওয়া ফাইল: পুরনো সংস্করণ মুছে যাবে"
                : "🕘 বদলে যাওয়া ফাইল: সব সংস্করণ থাকবে");
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(46));
        vp.topMargin = dp(10);
        versionMode.setLayoutParams(vp);
        versionMode.setOnClickListener(v -> {
            prefs().edit().putBoolean("backup_replace",
                    !prefs().getBoolean("backup_replace", false)).apply();
            openFullBackup();
        });
        col.addView(versionMode);
        Button restore = smallButton("⬇️ ব্যাকআপের ফাইল দেখুন / Restore");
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
        start.setText("ব্যাকআপ চলছে…");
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
                    String msg = "ব্যাকআপ: " + (i + 1) + "/" + total + " • পাঠানো " + sent
                            + " • skip " + skipped + (failed > 0 ? " • ব্যর্থ " + failed : "")
                            + "\n" + f.getName();
                    runOnUiThread(() -> { bar.setProgress(pct); status.setText(msg); });
                }
                prefs().edit().putStringSet("backed_up", done).apply();
                String summary = (backupCancel ? "ব্যাকআপ থামানো হয়েছে। " : "ব্যাকআপ শেষ ✓ ")
                        + "মোট " + total + "টি ফাইলের মধ্যে পাঠানো " + sent
                        + ", আগেই ছিল " + skipped + (failed > 0 ? ", ব্যর্থ " + failed : "")
                        + "।\nশেষ: " + new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(new Date());
                prefs().edit().putString("fullbackup_status", summary).apply();
                runOnUiThread(() -> {
                    status.setText(summary);
                    bar.setProgress(100);
                    start.setText("📲 আবার ব্যাকআপ নিন");
                    toast(backupCancel ? "ব্যাকআপ থামানো হয়েছে" : "পুরো ফোনের ব্যাকআপ শেষ ✓");
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("ব্যাকআপে সমস্যা: " + e.getMessage()));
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
                ? "একটি ফোল্ডার বেছে নিন — ওই ফোল্ডারের নতুন ফাইল নিজে নিজে টেলিগ্রাম ক্লাউডে ব্যাকআপ হবে।"
                : "অটো ব্যাকআপ ফোল্ডার সেট আছে ✓\nনতুন ফাইল নিজে নিজে ক্লাউডে যাবে।", 14, DARK, false));
        TextView opt = text("শর্ত: " + (prefs().getBoolean("autobackup_wifi", true) ? "শুধু Wi-Fi" : "যেকোনো নেট")
                + " • " + (prefs().getBoolean("autobackup_charging", false) ? "শুধু চার্জে থাকলে" : "চার্জ ছাড়াও চলবে")
                + " • প্রতি ~৬ ঘণ্টায় চেক", 13, MUTED, false);
        opt.setPadding(0, dp(8), 0, 0);
        info.addView(opt);
        col.addView(info);

        Button pick = primaryButton("📁 Sync a Folder — ফোল্ডার বেছে নিন");
        pick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try { startActivityForResult(intent, REQ_PICK_FOLDER_TREE); }
            catch (Exception e) { toast("ফোল্ডার বাছাই করা যায়নি"); }
        });
        col.addView(pick);

        Button syncNow = primaryButton("🔄 এখনই Sync করুন");
        syncNow.setOnClickListener(v -> syncFolderNow());
        col.addView(syncNow);

        LinearLayout toggles = card();
        toggles.setPadding(dp(10), dp(6), dp(10), dp(6));
        toggles.addView(menuRow("📶", "শুধু Wi-Fi-তে ব্যাকআপ",
                prefs().getBoolean("autobackup_wifi", true) ? "চালু" : "বন্ধ", () -> {
                    boolean wifi = !prefs().getBoolean("autobackup_wifi", true);
                    prefs().edit().putBoolean("autobackup_wifi", wifi)
                            .putBoolean("wifi_only_upload", wifi).apply();
                    scheduleAutoBackup();
                    openAutoBackup();
                }));
        toggles.addView(divider());
        toggles.addView(menuRow("🔌", "শুধু চার্জে থাকলে",
                prefs().getBoolean("autobackup_charging", false) ? "চালু" : "বন্ধ", () -> {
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
    private String sortMode = "তারিখ";
    private final List<Uri> shareQueue = new ArrayList<>();
    private volatile boolean queuePaused = false;

    private void sortItems(List<DriveItem> items) {
        if ("নাম".equals(sortMode)) {
            java.util.Collections.sort(items, (a, b) -> a.name.compareToIgnoreCase(b.name));
        } else if ("সাইজ".equals(sortMode)) {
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
                        selectedIds.contains(it.messageId) ? BLUE : LINE, 1, 18));
                cell.setPadding(dp(10), dp(16), dp(10), dp(14));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(5), dp(9), dp(5), 0);
                cell.setLayoutParams(lp);
                TextView icon = text(iconFor(it), 40, BLUE, false);
                icon.setGravity(Gravity.CENTER);
                cell.addView(icon);
                TextView name = text(displayName(it.name), 13, DARK, true);
                name.setGravity(Gravity.CENTER);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                name.setPadding(0, dp(8), 0, dp(2));
                cell.addView(name);
                TextView meta = text(it.kind + (it.size > 0 ? " • " + humanSize(it.size) : ""), 11, MUTED, false);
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
        bar.setBackground(round(BLUE, 16));
        bar.setPadding(dp(14), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        bar.setLayoutParams(lp);
        TextView count = text(selectedIds.size() + "টি বাছাই", 15, Color.WHITE, true);
        count.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(count);
        bar.addView(selectionButton("⬇️", v -> {
            for (DriveItem it : allItems)
                if (selectedIds.contains(it.messageId) && it.fileId != 0) downloadItem(it, false);
            selectedIds.clear();
            showTab("cloud");
        }));
        bar.addView(selectionButton("📁", v -> {
            List<Folder> fs = folders();
            List<String> names = new ArrayList<>();
            names.add("📂 কোনো ফোল্ডার নয়");
            for (Folder f : fs) if (f.chatId == 0) names.add("📁 " + f.name);
            new AlertDialog.Builder(this).setTitle("কোন ফোল্ডারে সরাবেন?")
                    .setItems(names.toArray(new String[0]), (d, w) -> {
                        String target = names.get(w).startsWith("📁 ") ? names.get(w).substring(3) : "";
                        for (DriveItem it : allItems) if (selectedIds.contains(it.messageId)) {
                            it.folder = target;
                            editCaption(it);
                        }
                        selectedIds.clear();
                        toast("সরানো হয়েছে");
                        showTab("cloud");
                    }).show();
        }));
        bar.addView(selectionButton("🗑️", v -> {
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
                toast(useRecycleBin() ? "Recycle Bin-এ পাঠানো হয়েছে" : "মোছা হয়েছে");
                showTab("cloud");
            };
            if (!confirmDeleteOn()) { act.run(); return; }
            new AlertDialog.Builder(this)
                    .setTitle(selectedIds.size() + "টি ফাইল "
                            + (useRecycleBin() ? "Recycle Bin-এ পাঠাবেন?" : "মুছে ফেলবেন?"))
                    .setPositiveButton(useRecycleBin() ? "পাঠান" : "মুছে ফেলুন",
                            (d, w) -> act.run())
                    .setNegativeButton("বাতিল", null).show();
        }));
        bar.addView(selectionButton("✕", v -> { selectedIds.clear(); showTab("cloud"); }));
        return bar;
    }

    private Button selectionButton(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(44)));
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
        toast(uris.size() + "টি ফাইল TeleSpace-এ আপলোড হচ্ছে…");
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
            if (!quiet) runOnUiThread(() -> toast("বড় ফাইল — " + parts
                    + "টি অংশে ভাগ করে আপলোড হচ্ছে (সাইজের সীমা নেই)"));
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
            if (!quiet) runOnUiThread(() -> toast("ভাগ করে আপলোড ব্যর্থ: " + e.getMessage()));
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
        if (parts.isEmpty()) { toast("অংশগুলো পাওয়া যায়নি"); return; }
        toast(parts.size() + "টি অংশ ডাউনলোড করে জোড়া দেওয়া হচ্ছে…");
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
                runOnUiThread(() -> toast("জোড়া দেওয়া হয়েছে: Downloads/" + base));
            } catch (Exception e) {
                runOnUiThread(() -> toast("জোড়া দেওয়া যায়নি: " + e.getMessage()));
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
                error[0] == null ? "ডাউনলোড শেষ হয়নি" : error[0]);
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
        EditText pass = new EditText(this);
        pass.setHint("গোপন পাসফ্রেজ (মনে রাখুন!)");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("🔐 Encrypt করে আপলোড")
                .setMessage("AES-256-GCM দিয়ে ফোনেই এনক্রিপ্ট হবে। পাসফ্রেজ ভুলে গেলে ফাইল আর খোলা যাবে না।")
                .setView(pass)
                .setPositiveButton("Encrypt ও আপলোড", (d, w) -> {
                    String p = pass.getText().toString();
                    if (p.length() < 4) { toast("কমপক্ষে ৪ অক্ষরের পাসফ্রেজ দিন"); return; }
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
                            runOnUiThread(() -> toast("🔐 Encrypt করে আপলোড হচ্ছে…"));
                        } catch (Exception e) {
                            runOnUiThread(() -> toast("Encrypt হয়নি: " + e.getMessage()));
                        }
                    }).start();
                }).setNegativeButton("বাতিল", null).show();
    }

    private void decryptDownload(DriveItem it) {
        EditText pass = new EditText(this);
        pass.setHint("পাসফ্রেজ");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("🔓 Decrypt করুন").setView(pass)
                .setPositiveButton("Decrypt ও ডাউনলোড", (d, w) -> {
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
                                    throw new IllegalStateException("ফাইলটি ঠিক নেই");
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
                            runOnUiThread(() -> toast("🔓 Decrypt হয়েছে: Downloads/" + outName));
                        } catch (Exception e) {
                            runOnUiThread(() -> toast("Decrypt হয়নি — পাসফ্রেজ ভুল হতে পারে"));
                        }
                    }).start();
                }).setNegativeButton("বাতিল", null).show();
    }

    // ---- inline preview + streaming

    private void previewItem(DriveItem it) {
        if (it.fileId == 0) { toast("Preview নেই"); return; }
        toast("Preview আসছে…");
        new Thread(() -> {
            try {
                File f = downloadSync(it);
                String n = it.name.toLowerCase(Locale.US);
                if ("ছবি".equals(it.kind)) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    runOnUiThread(() -> {
                        ImageView iv = new ImageView(this);
                        iv.setImageBitmap(bmp);
                        iv.setAdjustViewBounds(true);
                        new AlertDialog.Builder(this).setTitle(it.name).setView(iv)
                                .setPositiveButton("বন্ধ করুন", null).show();
                    });
                } else if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".log")) {
                    byte[] data = new byte[(int) Math.min(f.length(), 8192)];
                    try (InputStream in = new FileInputStream(f)) {
                        int read = in.read(data);
                        String text = new String(data, 0, Math.max(read, 0), "UTF-8");
                        runOnUiThread(() -> new AlertDialog.Builder(this).setTitle(it.name)
                                .setMessage(text).setPositiveButton("বন্ধ করুন", null).show());
                    }
                } else if (n.endsWith(".zip")) {
                    StringBuilder sb = new StringBuilder();
                    try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f)) {
                        java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                        int count = 0;
                        while (entries.hasMoreElements() && count < 100) {
                            ZipEntry e = entries.nextElement();
                            sb.append(e.isDirectory() ? "📁 " : "📄 ").append(e.getName())
                                    .append("  ").append(humanSize(e.getSize())).append("\n");
                            count++;
                        }
                    }
                    runOnUiThread(() -> new AlertDialog.Builder(this).setTitle("🗜️ " + it.name)
                            .setMessage(sb.toString()).setPositiveButton("বন্ধ করুন", null).show());
                } else if ("ভিডিও".equals(it.kind) || "অডিও".equals(it.kind)) {
                    // Streaming: hand the (partially) downloaded file to a player;
                    // TDLib keeps downloading in the background, player can seek
                    // within the downloaded range and further as it arrives.
                    send(new TdApi.DownloadFile(it.fileId, 1, 0, 0, false), o -> { });
                    runOnUiThread(() -> {
                        try {
                            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                                    this, getPackageName() + ".files", f);
                            openUri(uri, it.mime);
                        } catch (Exception e) { toast("খোলা যায়নি"); }
                    });
                } else {
                    runOnUiThread(() -> downloadItem(it, true));
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("Preview হয়নি: " + e.getMessage()));
            }
        }).start();
    }
}
