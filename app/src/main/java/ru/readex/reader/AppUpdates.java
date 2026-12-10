package ru.readex.reader;

import android.net.Uri;
import org.json.JSONException;
import org.json.JSONObject;
import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;

final class AppUpdates {
    private static final String SITE = "https://pochitay.xelopat.ru/";
    private static final int MAX_RELEASE_BYTES = 4096;
    private static final int TIMEOUT_MS = 6000;

    private AppUpdates() {}

    static Release latest() throws IOException, JSONException {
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
