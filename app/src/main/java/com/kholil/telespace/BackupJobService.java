package com.kholil.telespace;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Auto Backup: periodically uploads new files from the user-chosen folder
 * (SAF tree) to the user's own Telegram Saved Messages.
 * Runs only when the main app is not holding the TDLib database; if the
 * database is busy the job simply retries on the next schedule.
 */
public class BackupJobService extends JobService {

    static final int JOB_ID = 1430;
    private volatile boolean stopped = false;

    @Override
    public boolean onStartJob(JobParameters params) {
        stopped = false;
        new Thread(() -> runBackup(params)).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true;
    }

    private void runBackup(JobParameters params) {
        SharedPreferences prefs = getSharedPreferences("telespace", MODE_PRIVATE);
        String tree = prefs.getString("autobackup_tree", "");
        if (tree.isEmpty() || BuildConfig.TELEGRAM_API_ID == 0) {
            jobFinished(params, false);
            return;
        }
        List<Uri> docs = new ArrayList<>();
        try {
            Uri treeUri = Uri.parse(tree);
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            collect(treeUri, rootId, docs, 500);
        } catch (Exception e) {
            jobFinished(params, true);
            return;
        }
        Set<String> done = new LinkedHashSet<>(
                prefs.getStringSet("autobackup_done", new LinkedHashSet<>()));
        List<Uri> fresh = new ArrayList<>();
        for (Uri u : docs) if (!done.contains(u.toString())) fresh.add(u);
        if (fresh.isEmpty() || stopped) {
            jobFinished(params, false);
            return;
        }

        Client[] holder = new Client[1];
        holder[0] = Client.create(object -> {
            Client client = holder[0];
            if (object instanceof TdApi.UpdateAuthorizationState) {
                TdApi.AuthorizationState state =
                        ((TdApi.UpdateAuthorizationState) object).authorizationState;
                if (state instanceof TdApi.AuthorizationStateWaitTdlibParameters) {
                    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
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
                    client.send(p, null, null);
                } else if (state instanceof TdApi.AuthorizationStateReady) {
                    uploadAll(client, fresh, done, prefs, params);
                } else if (state instanceof TdApi.AuthorizationStateWaitPhoneNumber) {
                    // Not logged in yet — nothing to back up to.
                    client.send(new TdApi.Close(), null, null);
                    jobFinished(params, false);
                }
            }
        }, null, null);
    }

    private void collect(Uri treeUri, String parentId, List<Uri> out, int limit) {
        if (out.size() >= limit || stopped) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId);
        try (android.database.Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE},
                null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && out.size() < limit) {
                String id = c.getString(0);
                String mime = c.getString(1);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collect(treeUri, id, out, limit);
                } else {
                    out.add(DocumentsContract.buildDocumentUriUsingTree(treeUri, id));
                }
            }
        } catch (Exception ignored) { }
    }

    private void uploadAll(Client client, List<Uri> fresh, Set<String> done,
                           SharedPreferences prefs, JobParameters params) {
        client.send(new TdApi.GetMe(), meObj -> {
            if (!(meObj instanceof TdApi.User)) { finish(client, params); return; }
            long myId = ((TdApi.User) meObj).id;
            client.send(new TdApi.CreatePrivateChat(myId, true), chatObj -> {
                if (!(chatObj instanceof TdApi.Chat)) { finish(client, params); return; }
                long chatId = ((TdApi.Chat) chatObj).id;
                new Thread(() -> {
                    for (Uri uri : fresh) {
                        if (stopped) break;
                        try {
                            String name = "file";
                            try (android.database.Cursor c = getContentResolver().query(uri,
                                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                                    null, null, null)) {
                                if (c != null && c.moveToFirst()) name = c.getString(0);
                            }
                            String mime = getContentResolver().getType(uri);
                            if (mime == null) mime = "application/octet-stream";
                            File dir = new File(getCacheDir(), "autobackup");
                            //noinspection ResultOfMethodCallIgnored
                            dir.mkdirs();
                            File tmp = new File(dir, System.currentTimeMillis() + "-"
                                    + name.replaceAll("[\\\\/:*?\"<>|]", "_"));
                            try (InputStream in = getContentResolver().openInputStream(uri);
                                 OutputStream out = new FileOutputStream(tmp)) {
                                if (in == null) continue;
                                byte[] buf = new byte[65536]; int n;
                                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            }
                            if (tmp.length() == 0 || tmp.length() > 2_000_000_000L) continue;
                            TdApi.FormattedText ft = new TdApi.FormattedText(
                                    name + "\n#TeleSpace_AutoBackup", new TdApi.TextEntity[0]);
                            TdApi.InputDocument doc = new TdApi.InputDocument();
                            doc.document = new TdApi.InputFileLocal(tmp.getAbsolutePath());
                            doc.disableContentTypeDetection = false;
                            TdApi.SendMessage fn = new TdApi.SendMessage();
                            fn.chatId = chatId;
                            fn.inputMessageContent = new TdApi.InputMessageDocument(doc, ft);
                            client.send(fn, null, null);
                            done.add(uri.toString());
                            Thread.sleep(400);
                        } catch (Exception ignored) { }
                    }
                    prefs.edit().putStringSet("autobackup_done", done).apply();
                    // Give TDLib a moment to start the uploads before closing.
                    try { Thread.sleep(5000); } catch (InterruptedException ignored) { }
                    finish(client, params);
                }).start();
            }, null);
        }, null);
    }

    private void finish(Client client, JobParameters params) {
        try { client.send(new TdApi.Close(), null, null); } catch (Exception ignored) { }
        jobFinished(params, false);
    }
}
