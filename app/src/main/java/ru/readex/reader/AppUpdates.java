package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import org.json.JSONException;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

final class AppUpdates {
    private static final String SITE = "https://pochitay.xelopat.ru/";
    private static final int MAX_RELEASE_BYTES = 4096;
    private static final int TIMEOUT_MS = 6000;
    private static final long DAY = TimeUnit.DAYS.toMillis(1);
    private static final String NEXT_CHECK = "next-check";
    static final String LATEST_CODE = "latest-code";
    private static CompletableFuture<Release> pendingCheck;

    private AppUpdates() {}

    static boolean supportsWebsiteUpdates(Context context) {
        return !"com.android.vending".equals(context.getPackageManager().getInstallerPackageName(context.getPackageName()));
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("app-updates", Context.MODE_PRIVATE);
    }

    static synchronized void checkWhenDue(Context context) {
        if (!supportsWebsiteUpdates(context)) return;
        SharedPreferences state = preferences(context);
        long now = System.currentTimeMillis();
        long due = state.getLong(NEXT_CHECK, 0);
        if (due == 0 || due > now + DAY) {
            state.edit().putLong(NEXT_CHECK, now + ThreadLocalRandom.current().nextLong(1, DAY)).apply();
        } else if (due <= now) {
            check(context);
        }
    }

    static synchronized CompletableFuture<Release> check(Context context) {
        if (pendingCheck != null && !pendingCheck.isDone()) return pendingCheck;
        SharedPreferences state = preferences(context);
        // A failed attempt also waits a day before retrying automatically.
        state.edit().putLong(NEXT_CHECK, System.currentTimeMillis() + DAY).apply();
        pendingCheck = CompletableFuture.supplyAsync(() -> {
            try {
                Release release = latest();
                state.edit().putLong(LATEST_CODE, release.code).apply();
                return release;
            } catch (IOException | JSONException error) {
                throw new CompletionException(error);
            }
        });
        return pendingCheck;
    }

    private static Release latest() throws IOException, JSONException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(SITE + "release.json").openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK) {
                throw new IOException("Release metadata unavailable");
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (body.size() + count > MAX_RELEASE_BYTES) throw new IOException("Release metadata too large");
                    body.write(buffer, 0, count);
                }
                return parseRelease(body.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Release parseRelease(String body) throws JSONException {
        JSONObject json = new JSONObject(body);
        long code = json.getLong("versionCode");
        String version = json.getString("versionName");
        if (code <= 0 || version.length() > 32 || !version.matches("[0-9]+(?:\\.[0-9]+)+")) {
            throw new JSONException("Invalid release version");
        }
        return new Release(code, version);
    }

    static final class Release {
        final long code;
        final String version;

        private Release(long code, String version) {
            this.code = code;
            this.version = version;
        }

        Uri downloadUri() {
            return Uri.parse(SITE + "pochitay-" + version + ".apk");
        }
    }
}
