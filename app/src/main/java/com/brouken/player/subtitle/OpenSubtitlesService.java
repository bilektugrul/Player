package com.brouken.player.subtitle;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.TextUtils;

import com.brouken.player.SubtitleUtils;
import com.brouken.player.Utils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class OpenSubtitlesService {

    private static final String USER_AGENT_LEGACY = "JustPlayer v0.212";
    private static final String USER_AGENT_VLC = "VLC/3.0.0 (Linux; Android)";
    private static final String LEGACY_BASE_URL = "https://rest.opensubtitles.org/search";
    private static final String API_V1_BASE_URL = "https://api.opensubtitles.com/api/v1";

    private static OkHttpClient activeClient;

    private static final List<String> SUBTITLE_EXTENSIONS = Arrays.asList("srt", "ass", "ssa", "vtt", "ttml", "sub", "txt");

    public static synchronized void cancelDownloads() {
        if (activeClient != null) {
            try {
                activeClient.dispatcher().cancelAll();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private static final Map<String, String> ISO3_TO_ISO2 = new HashMap<>();
    static {
        ISO3_TO_ISO2.put("eng", "en");
        ISO3_TO_ISO2.put("spa", "es");
        ISO3_TO_ISO2.put("fre", "fr");
        ISO3_TO_ISO2.put("ger", "de");
        ISO3_TO_ISO2.put("tur", "tr");
        ISO3_TO_ISO2.put("ita", "it");
        ISO3_TO_ISO2.put("por", "pt");
        ISO3_TO_ISO2.put("rus", "ru");
        ISO3_TO_ISO2.put("ara", "ar");
        ISO3_TO_ISO2.put("chi", "zh");
        ISO3_TO_ISO2.put("jpn", "ja");
        ISO3_TO_ISO2.put("kor", "ko");
        ISO3_TO_ISO2.put("dut", "nl");
        ISO3_TO_ISO2.put("pol", "pl");
        ISO3_TO_ISO2.put("swe", "sv");
        ISO3_TO_ISO2.put("vie", "vi");
    }

    public static class SubtitleItem {
        public final String id;
        public final String title;
        public final String languageCode;
        public final String languageName;
        public final String rating;
        public final int downloadCount;
        public final String downloadUrl;
        public final String format;
        public final boolean matchedByHash;
        public boolean downloaded = false;

        public SubtitleItem(String id, String title, String languageCode, String languageName, String rating, int downloadCount, String downloadUrl, String format, boolean matchedByHash) {
            this.id = id;
            this.title = title;
            this.languageCode = languageCode;
            this.languageName = languageName;
            this.rating = rating;
            this.downloadCount = downloadCount;
            this.downloadUrl = downloadUrl;
            this.format = format;
            this.matchedByHash = matchedByHash;
        }
    }

    public interface SearchCallback {
        void onSuccess(List<SubtitleItem> items, List<String> logs);
        void onError(String error, List<String> logs);
    }

    public interface DownloadCallback {
        void onSuccess(Uri subtitleUri, List<String> logs);
        void onError(String error, List<String> logs);
    }

    public static void searchSubtitles(Context context, Uri videoUri, String query, String languageCodes, String apiKey, String subDlApiKey, SearchCallback callback) {
        new Thread(() -> {
            List<String> logs = new ArrayList<>();
            try {
                logs.add("--- Subtitle Search Diagnostic Log ---");
                logs.add("Video URI: " + (videoUri != null ? videoUri.toString() : "null"));
                logs.add("Raw Query Title: " + (query != null ? query : "(empty)"));
                logs.add("Target Languages: " + (languageCodes != null ? languageCodes : "(all)"));

                OkHttpClient client = new OkHttpClient.Builder().build();
                List<SubtitleItem> results = new ArrayList<>();

                String langs = TextUtils.isEmpty(languageCodes) ? "all" : languageCodes;

                // 1. OpenSubtitles.com API v1 if API key is provided
                if (!TextUtils.isEmpty(apiKey)) {
                    logs.add("\n[Stage 1] Querying OpenSubtitles.com API v1 with API Key...");
                    List<SubtitleItem> v1Results = searchApiV1(client, context, videoUri, query, langs, apiKey, logs);
                    results.addAll(v1Results);
                }

                // 2. OpenSubtitles Legacy Hash Search
                OpenSubtitlesHasher.HashResult hashResult = OpenSubtitlesHasher.computeHash(context, videoUri);
                if (hashResult != null) {
                    logs.add("\n[Stage 2] Computing MovieHash...");
                    logs.add("Hash: " + hashResult.hash + " | FileSize: " + hashResult.fileSize + " bytes");
                    List<SubtitleItem> hashResults = searchLegacyByHash(client, hashResult.hash, hashResult.fileSize, langs, logs);
                    results.addAll(hashResults);
                } else {
                    logs.add("\n[Stage 2] MovieHash calculation skipped (non-local or unreadable file stream).");
                }

                // 3. OpenSubtitles Legacy Query Search (Full Query)
                if (results.isEmpty() && !TextUtils.isEmpty(query)) {
                    logs.add("\n[Stage 3] Querying OpenSubtitles by full title: '" + query + "'");
                    List<SubtitleItem> queryResults = searchLegacyByQuery(client, query, langs, logs);
                    results.addAll(queryResults);
                }

                // 4. OpenSubtitles Legacy Query Search (Simplified Title)
                String simplifiedTitle = getSimplifiedTitle(query);
                if (results.isEmpty() && !TextUtils.isEmpty(simplifiedTitle) && !simplifiedTitle.equalsIgnoreCase(query)) {
                    logs.add("\n[Stage 4] Querying OpenSubtitles by simplified title: '" + simplifiedTitle + "'");
                    List<SubtitleItem> simplifiedResults = searchLegacyByQuery(client, simplifiedTitle, langs, logs);
                    results.addAll(simplifiedResults);
                }

                // 5. SubDL API Fallback
                if (results.isEmpty() && !TextUtils.isEmpty(simplifiedTitle)) {
                    if (TextUtils.isEmpty(subDlApiKey)) {
                        logs.add("\n[Stage 5] SubDL fallback skipped (no SubDL API key in Settings).");
                    } else {
                        logs.add("\n[Stage 5] Querying SubDL Fallback API for: '" + simplifiedTitle + "'");
                        List<SubtitleItem> subDlResults = searchSubDl(client, simplifiedTitle, langs, subDlApiKey, logs);
                        results.addAll(subDlResults);
                    }
                }

                logs.add("\n--- Search Complete. Found: " + results.size() + " subtitles ---");
                if (results.isEmpty() && TextUtils.isEmpty(apiKey)) {
                    logs.add("💡 Tip: If OpenSubtitles restricts free queries, you can obtain a free API key at opensubtitles.com/consumers and enter it in Settings.");
                }

                callback.onSuccess(results, logs);
            } catch (Exception e) {
                logs.add("\n[EXCEPTION] Error searching subtitles: " + e.getMessage());
                e.printStackTrace();
                callback.onError(e.getMessage(), logs);
            }
        }).start();
    }

    private static String formatLegacyLangs(String langs) {
        if (TextUtils.isEmpty(langs) || "all".equalsIgnoreCase(langs)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String code : langs.split(",")) {
            String trimmed = code.trim();
            if (!trimmed.isEmpty()) {
                sb.append("/sublanguageid-").append(trimmed);
            }
        }
        return sb.toString();
    }

    private static String formatIso2Langs(String langs) {
        if (TextUtils.isEmpty(langs) || "all".equalsIgnoreCase(langs)) return "";
        List<String> iso2List = new ArrayList<>();
        for (String code : langs.split(",")) {
            String trimmed = code.trim().toLowerCase();
            if (trimmed.length() == 3) {
                String iso2 = ISO3_TO_ISO2.get(trimmed);
                if (iso2 != null && !iso2List.contains(iso2)) iso2List.add(iso2);
                else if (!iso2List.contains(trimmed)) iso2List.add(trimmed);
            } else if (!iso2List.contains(trimmed)) {
                iso2List.add(trimmed);
            }
        }
        return TextUtils.join(",", iso2List);
    }

    private static String getSimplifiedTitle(String query) {
        if (query == null) return "";
        String clean = query.replaceAll("[._-]", " ");
        clean = clean.replaceAll("(?i)\\b(1080p|720p|480p|2160p|4k|uhd|hdr|bluray|blu-ray|web-dl|webrip|h264|x264|h265|x265|hevc|aac|dts|5\\.1|7\\.1|xvid|divx|repack|proper|unrated|extended|dirfix|internal|yts|yify)\\b", " ");
        clean = clean.replaceAll("\\b(19|20)\\d{2}\\b", " ");
        return clean.replaceAll("\\s+", " ").trim();
    }

    private static List<SubtitleItem> searchLegacyByHash(OkHttpClient client, String hash, long fileSize, String langs, List<String> logs) {
        String url = LEGACY_BASE_URL + "/moviebytesize-" + fileSize + "/moviehash-" + hash + formatLegacyLangs(langs);
        return executeLegacyRequest(client, url, true, logs);
    }

    private static List<SubtitleItem> searchLegacyByQuery(OkHttpClient client, String query, String langs, List<String> logs) {
        try {
            String cleanedQuery = query.replaceAll("[._-]", " ").trim();
            String encodedQuery = URLEncoder.encode(cleanedQuery, "UTF-8");
            String url = LEGACY_BASE_URL + "/query-" + encodedQuery + formatLegacyLangs(langs);
            return executeLegacyRequest(client, url, false, logs);
        } catch (Exception e) {
            logs.add("Legacy query encoding error: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    private static List<SubtitleItem> executeLegacyRequest(OkHttpClient client, String url, boolean matchedByHash, List<String> logs) {
        logs.add("GET " + url);
        Request request = new Request.Builder()
                .url(url)
                .addHeader("User-Agent", USER_AGENT_VLC)
                .addHeader("Accept", "application/json")
                .build();

        try (Response response = client.newCall(request).execute()) {
            logs.add("HTTP Response Status: " + response.code() + " " + response.message());
            if (!response.isSuccessful()) {
                return Collections.emptyList();
            }
            ResponseBody body = response.body();
            if (body == null) {
                logs.add("Response body is null");
                return Collections.emptyList();
            }

            String jsonStr = body.string();
            if (TextUtils.isEmpty(jsonStr) || "[]".equals(jsonStr.trim())) {
                logs.add("Response body empty array []");
                return Collections.emptyList();
            }

            JSONArray array = new JSONArray(jsonStr);
            logs.add("Parsed " + array.length() + " subtitle items.");
            List<SubtitleItem> items = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                String id = obj.optString("IDSubMovieFile", String.valueOf(i));
                String name = obj.optString("SubFileName", obj.optString("MovieReleaseName", "Subtitle"));
                String langCode = obj.optString("ISO639", obj.optString("SubLanguageID", ""));
                String langName = obj.optString("LanguageName", langCode);
                String rating = obj.optString("SubRating", "0.0");
                int downloads = obj.optInt("SubDownloadsCnt", 0);
                String downloadUrl = obj.optString("SubDownloadLink", obj.optString("ZipDownloadLink", ""));
                String format = obj.optString("SubFormat", "srt");

                if (!TextUtils.isEmpty(downloadUrl)) {
                    items.add(new SubtitleItem(id, name, langCode, langName, rating, downloads, downloadUrl, format, matchedByHash));
                }
            }
            return items;
        } catch (Exception e) {
            logs.add("Error executing request: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    private static List<SubtitleItem> searchApiV1(OkHttpClient client, Context context, Uri videoUri, String query, String langs, String apiKey, List<String> logs) {
        List<SubtitleItem> items = new ArrayList<>();
        try {
            String iso2Langs = formatIso2Langs(langs);
            String url = API_V1_BASE_URL + "/subtitles?languages=" + (TextUtils.isEmpty(iso2Langs) ? "en" : iso2Langs);
            if (!TextUtils.isEmpty(query)) {
                String cleanedQuery = query.replaceAll("[._-]", " ").trim();
                url += "&query=" + URLEncoder.encode(cleanedQuery, "UTF-8");
            }
            OpenSubtitlesHasher.HashResult hashResult = OpenSubtitlesHasher.computeHash(context, videoUri);
            if (hashResult != null) {
                url += "&moviehash=" + hashResult.hash;
            }

            logs.add("GET API v1: " + url);

            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Api-Key", apiKey)
                    .addHeader("User-Agent", USER_AGENT_LEGACY)
                    .addHeader("Accept", "application/json")
                    .build();

            try (Response response = client.newCall(request).execute()) {
                logs.add("API v1 HTTP Status: " + response.code());
                if (!response.isSuccessful() || response.body() == null) return items;
                String jsonStr = response.body().string();
                JSONObject json = new JSONObject(jsonStr);
                JSONArray data = json.optJSONArray("data");
                if (data == null) return items;

                logs.add("API v1 returned " + data.length() + " items.");

                for (int i = 0; i < data.length(); i++) {
                    JSONObject obj = data.getJSONObject(i);
                    JSONObject attr = obj.optJSONObject("attributes");
                    if (attr == null) continue;

                    String id = obj.optString("id", String.valueOf(i));
                    String langName = attr.optString("language", "Unknown");
                    String rating = String.valueOf(attr.optDouble("ratings", 0.0));
                    int downloads = attr.optInt("download_count", 0);
                    String release = attr.optString("release", "Subtitle");

                    JSONArray files = attr.optJSONArray("files");
                    if (files != null && files.length() > 0) {
                        JSONObject fileObj = files.getJSONObject(0);
                        String fileId = fileObj.optString("file_id");
                        String fileName = fileObj.optString("file_name", release);
                        String format = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1) : "srt";

                        String downloadUrl = API_V1_BASE_URL + "/download";
                        items.add(new SubtitleItem(fileId, fileName, langName, langName, rating, downloads, downloadUrl, format, hashResult != null));
                    }
                }
            }
        } catch (Exception e) {
            logs.add("API v1 exception: " + e.getMessage());
        }
        return items;
    }

    private static List<SubtitleItem> searchSubDl(OkHttpClient client, String query, String langs, String apiKey, List<String> logs) {
        List<SubtitleItem> items = new ArrayList<>();
        try {
            String iso2Langs = formatIso2Langs(langs);
            String url = "https://api.subdl.com/api/v1/subtitles?film_name=" + URLEncoder.encode(query, "UTF-8") + (TextUtils.isEmpty(iso2Langs) ? "" : "&languages=" + iso2Langs);
            logs.add("GET SubDL: " + url);
            url += "&api_key=" + URLEncoder.encode(apiKey, "UTF-8");

            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", USER_AGENT_VLC)
                    .addHeader("Accept", "application/json")
                    .build();

            try (Response response = client.newCall(request).execute()) {
                logs.add("SubDL HTTP Status: " + response.code());
                if (!response.isSuccessful() || response.body() == null) return items;
                String jsonStr = response.body().string();
                JSONObject json = new JSONObject(jsonStr);
                JSONArray subtitles = json.optJSONArray("subtitles");
                if (subtitles == null) return items;

                logs.add("SubDL returned " + subtitles.length() + " items.");
                for (int i = 0; i < subtitles.length(); i++) {
                    JSONObject obj = subtitles.getJSONObject(i);
                    String name = obj.optString("release_name", obj.optString("name", "Subtitle"));
                    String lang = obj.optString("lang", "en");
                    String dlUrl = obj.optString("url", obj.optString("download_url", ""));
                    if (!TextUtils.isEmpty(dlUrl)) {
                        if (!dlUrl.startsWith("http")) {
                            dlUrl = "https://dl.subdl.com" + dlUrl;
                        }
                        String fileName = Uri.parse(dlUrl).getLastPathSegment();
                        if (fileName != null && fileName.contains(".")) {
                            fileName = fileName.substring(0, fileName.lastIndexOf('.'));
                        }
                        String id = "subdl-" + (TextUtils.isEmpty(fileName) ? String.valueOf(dlUrl.hashCode()) : fileName);
                        items.add(new SubtitleItem(id, name, lang, lang, "5.0", 100, dlUrl, "srt", false));
                    }
                }
            }
        } catch (Exception e) {
            logs.add("SubDL exception: " + e.getMessage());
        }
        return items;
    }

    public static void downloadSubtitle(Context context, Uri videoUri, SubtitleItem item, String apiKey, DownloadCallback callback) {
        new Thread(() -> {
            List<String> logs = new ArrayList<>();
            try {
                logs.add("--- Downloading Subtitle ---");
                logs.add("Title: " + item.title);
                logs.add("URL: " + item.downloadUrl);

                OkHttpClient client = new OkHttpClient.Builder().build();
                synchronized (OpenSubtitlesService.class) {
                    activeClient = client;
                }
                Request request;

                if (item.downloadUrl.contains("/download") && !TextUtils.isEmpty(apiKey) && TextUtils.isDigitsOnly(item.id)) {
                    logs.add("Using API v1 POST download for file_id: " + item.id);
                    JSONObject bodyJson = new JSONObject();
                    bodyJson.put("file_id", Integer.parseInt(item.id));
                    RequestBody body = RequestBody.create(bodyJson.toString(), MediaType.parse("application/json"));
                    request = new Request.Builder()
                            .url(item.downloadUrl)
                            .addHeader("Api-Key", apiKey)
                            .addHeader("User-Agent", USER_AGENT_LEGACY)
                            .addHeader("Accept", "application/json")
                            .post(body)
                            .build();

                    try (Response response = client.newCall(request).execute()) {
                        if (!response.isSuccessful() || response.body() == null) {
                            callback.onError("Failed to download subtitle from API (Code " + response.code() + ")", logs);
                            return;
                        }
                        JSONObject resJson = new JSONObject(response.body().string());
                        String link = resJson.optString("link");
                        if (TextUtils.isEmpty(link)) {
                            callback.onError("No download link returned from API v1", logs);
                            return;
                        }
                        request = new Request.Builder().url(link).addHeader("User-Agent", USER_AGENT_VLC).build();
                    }
                } else {
                    request = new Request.Builder()
                            .url(item.downloadUrl)
                            .addHeader("User-Agent", USER_AGENT_VLC)
                            .build();
                }

                try (Response response = client.newCall(request).execute()) {
                    logs.add("Download HTTP Code: " + response.code());
                    if (!response.isSuccessful() || response.body() == null) {
                        callback.onError("HTTP Error: " + response.code(), logs);
                        return;
                    }

                    ResponseBody responseBody = response.body();
                    InputStream inputStream = responseBody.byteStream();

                    BufferedInputStream bis = new BufferedInputStream(inputStream);
                    bis.mark(2);
                    int b1 = bis.read();
                    int b2 = bis.read();
                    bis.reset();

                    InputStream finalStream = bis;
                    String format = null;
                    if (b1 == 0x1f && b2 == 0x8b) {
                        logs.add("Decompressing GZIP stream...");
                        finalStream = new GZIPInputStream(bis);
                    } else if (b1 == 'P' && b2 == 'K') {
                        logs.add("Extracting subtitle from ZIP archive...");
                        ZipInputStream zipStream = new ZipInputStream(bis);
                        format = findSubtitleEntry(zipStream, logs);
                        if (format == null) {
                            callback.onError("No subtitle file found in ZIP archive", logs);
                            return;
                        }
                        finalStream = zipStream;
                    }

                    File targetFile = getSubtitleFile(context, videoUri, item, format);
                    logs.add("Input Video URI: " + (videoUri != null ? videoUri.toString() : "null"));
                    logs.add("Resolved Target File: " + targetFile.getAbsolutePath());
                    android.util.Log.d("OpenSubtitles", "Video URI: " + videoUri);
                    android.util.Log.d("OpenSubtitles", "Target File: " + targetFile.getAbsolutePath());

                    Uri convertedUri = Utils.convertInputStreamToUTF(context, Uri.fromFile(targetFile), finalStream, targetFile);

                    if (convertedUri != null) {
                        try {
                            if (convertedUri.getPath() != null) {
                                File savedFile = new File(convertedUri.getPath());
                                if (savedFile.exists()) {
                                    android.media.MediaScannerConnection.scanFile(context, new String[]{ savedFile.getAbsolutePath() }, null, null);
                                }
                            }
                        } catch (Exception ignored) {}
                        logs.add("Successfully saved UTF-8 subtitle to: " + convertedUri.getPath());
                        android.util.Log.d("OpenSubtitles", "Saved to: " + convertedUri.getPath());
                        callback.onSuccess(convertedUri, logs);
                    } else {
                        logs.add("ERROR: Failed to save/convert file at: " + targetFile.getAbsolutePath());
                        android.util.Log.e("OpenSubtitles", "Failed to save at: " + targetFile.getAbsolutePath());
                        callback.onError("Failed to save subtitle file at: " + targetFile.getAbsolutePath(), logs);
                    }
                }
            } catch (Exception e) {
                logs.add("Download exception: " + e.getMessage());
                android.util.Log.e("OpenSubtitles", "Exception: " + e.getMessage(), e);
                e.printStackTrace();
                callback.onError(e.getMessage(), logs);
            }
        }).start();
    }

    public static void downloadSubtitle(Context context, SubtitleItem item, String apiKey, DownloadCallback callback) {
        downloadSubtitle(context, null, item, apiKey, callback);
    }

    private static Uri cachedTargetDirVideoUri;
    private static File cachedTargetDir;

    public static String getRealPathFromURI(Context context, Uri contentUri) {
        if (contentUri == null) return null;
        String scheme = contentUri.getScheme();
        if (ContentResolver.SCHEME_FILE.equalsIgnoreCase(scheme)) {
            return contentUri.getPath();
        }
        if (!ContentResolver.SCHEME_CONTENT.equals(scheme)) {
            return null;
        }
        try {
            if (DocumentsContract.isDocumentUri(context, contentUri)) {
                String docId = DocumentsContract.getDocumentId(contentUri);
                if (docId.startsWith("raw:")) {
                    return docId.substring(4);
                }
                if ("com.android.externalstorage.documents".equals(contentUri.getAuthority()) && docId.contains(":")) {
                    String volume = docId.substring(0, docId.indexOf(':'));
                    String relativePath = docId.substring(docId.indexOf(':') + 1);
                    File root = "primary".equalsIgnoreCase(volume)
                            ? Environment.getExternalStorageDirectory()
                            : new File("/storage/" + volume);
                    return new File(root, relativePath).getAbsolutePath();
                }
            }
        } catch (Exception ignored) {}
        String[] proj = { MediaStore.MediaColumns.DATA };
        try (Cursor cursor = context.getContentResolver().query(contentUri, proj, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int columnIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA);
                if (columnIndex != -1) {
                    String path = cursor.getString(columnIndex);
                    if (path != null && !path.isEmpty()) {
                        return path;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static synchronized void clearTargetDirCache() {
        cachedTargetDirVideoUri = null;
        cachedTargetDir = null;
    }

    private static synchronized File getTargetDir(Context context, Uri videoUri) {
        if (videoUri != null && videoUri.equals(cachedTargetDirVideoUri) && cachedTargetDir != null) {
            return cachedTargetDir;
        }
        File targetDir = null;
        String path = getRealPathFromURI(context, videoUri);
        if (path != null) {
            File parent = new File(path).getParentFile();
            if (parent != null && parent.isDirectory() && parent.canWrite()) {
                targetDir = parent;
            }
        }
        if (targetDir == null) {
            targetDir = context.getExternalFilesDir("subtitles");
            if (targetDir == null) {
                targetDir = new File(context.getFilesDir(), "subtitles");
            }
            if (!targetDir.exists()) targetDir.mkdirs();
        }
        cachedTargetDirVideoUri = videoUri;
        cachedTargetDir = targetDir;
        return targetDir;
    }

    private static String findSubtitleEntry(ZipInputStream zipStream, List<String> logs) throws IOException {
        ZipEntry entry;
        while ((entry = zipStream.getNextEntry()) != null) {
            String name = entry.getName();
            logs.add("ZIP entry: " + name);
            if (entry.isDirectory() || !name.contains(".")) {
                continue;
            }
            String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.US);
            if (SUBTITLE_EXTENSIONS.contains(ext)) {
                return ext;
            }
        }
        return null;
    }

    public static File getSubtitleFile(Context context, Uri videoUri, SubtitleItem item) {
        return getSubtitleFile(context, videoUri, item, null);
    }

    private static File getSubtitleFile(Context context, Uri videoUri, SubtitleItem item, String format) {
        File targetDir = getTargetDir(context, videoUri);

        String rawTitle = item.title != null && !item.title.trim().isEmpty() ? item.title.trim() : "subtitle";
        if (format == null) {
            format = item.format;
        }
        String ext = format != null ? format.replaceAll("[^a-zA-Z0-9]", "") : "";
        if (ext.isEmpty()) {
            ext = "srt";
        }

        String baseTitle = rawTitle;
        if (baseTitle.toLowerCase().endsWith("." + ext.toLowerCase())) {
            baseTitle = baseTitle.substring(0, baseTitle.length() - (ext.length() + 1));
        }

        String safeBase = baseTitle.replaceAll("[\\\\/:*?\"<>|]", "_");
        String safeId = item.id != null ? item.id.replaceAll("[^a-zA-Z0-9._-]", "_") : "";

        String fileName;
        if (!TextUtils.isEmpty(safeId)) {
            fileName = safeBase + " [" + safeId + "]." + ext;
        } else {
            fileName = safeBase + "." + ext;
        }

        return new File(targetDir, fileName);
    }

    public static File getSubtitleFile(Context context, SubtitleItem item) {
        return getSubtitleFile(context, null, item);
    }

    public static boolean deleteSubtitleFile(Context context, Uri videoUri, SubtitleItem item) {
        File file = getSubtitleFile(context, videoUri, item);
        boolean deleted = false;
        if (file != null && file.exists()) {
            deleted = file.delete();
            if (deleted) {
                try {
                    android.media.MediaScannerConnection.scanFile(context, new String[]{ file.getAbsolutePath() }, null, null);
                } catch (Exception ignored) {}
            }
        }
        return deleted;
    }

    public static boolean deleteSubtitleFile(Context context, SubtitleItem item) {
        return deleteSubtitleFile(context, null, item);
    }
}
