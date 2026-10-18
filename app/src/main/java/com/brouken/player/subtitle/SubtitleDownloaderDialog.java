package com.brouken.player.subtitle;

import android.app.AlertDialog;
import android.content.pm.ActivityInfo;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.common.util.Util;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.brouken.player.PlayerActivity;
import com.brouken.player.R;
import com.brouken.player.Utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

public class SubtitleDownloaderDialog {

    public interface Listener {
        void onSubtitleDownloaded(Uri subtitleUri);
    }

    private static final Map<String, String> LANGUAGE_MAP = new LinkedHashMap<>();
    static {
        LANGUAGE_MAP.put("English", "eng");
        LANGUAGE_MAP.put("Spanish", "spa");
        LANGUAGE_MAP.put("French", "fre");
        LANGUAGE_MAP.put("German", "ger");
        LANGUAGE_MAP.put("Turkish", "tur");
        LANGUAGE_MAP.put("Italian", "ita");
        LANGUAGE_MAP.put("Portuguese", "por");
        LANGUAGE_MAP.put("Russian", "rus");
        LANGUAGE_MAP.put("Arabic", "ara");
        LANGUAGE_MAP.put("Chinese", "chi");
        LANGUAGE_MAP.put("Japanese", "jpn");
        LANGUAGE_MAP.put("Korean", "kor");
        LANGUAGE_MAP.put("Dutch", "dut");
        LANGUAGE_MAP.put("Polish", "pol");
        LANGUAGE_MAP.put("Swedish", "swe");
        LANGUAGE_MAP.put("Vietnamese", "vie");
    }

    private final PlayerActivity activity;
    private final Uri videoUri;
    private final Listener listener;

    private AlertDialog dialog;
    private EditText editQuery;
    private Button btnLanguages;
    private Button btnDownloadAll;
    private Button btnToggleLogs;
    private Button btnFilterAll;
    private Button btnFilterDownloaded;
    private ProgressBar progressBar;
    private TextView textEmpty;
    private RecyclerView recyclerResults;
    private ScrollView scrollLogs;
    private TextView textLogs;
    private SubtitleResultAdapter adapter;

    private final List<String> selectedLangCodes = new ArrayList<>();
    private final List<String> currentLogs = new ArrayList<>();
    private int previousOrientation;
    private volatile boolean isBatchDownloading = false;
    private boolean showDownloadedOnly = false;

    public SubtitleDownloaderDialog(@NonNull PlayerActivity activity, Uri videoUri, Listener listener) {
        this.activity = activity;
        this.videoUri = videoUri;
        this.listener = listener;

        initDefaultLanguages();
    }

    private void initDefaultLanguages() {
        if (activity.mPrefs != null && activity.mPrefs.subtitleDownloadLanguages != null && !activity.mPrefs.subtitleDownloadLanguages.isEmpty()) {
            selectedLangCodes.addAll(activity.mPrefs.subtitleDownloadLanguages);
            return;
        }

        for (String deviceLang : Utils.getDeviceLanguages()) {
            String norm = Util.normalizeLanguageCode(deviceLang);
            if (!TextUtils.isEmpty(norm)) {
                if (norm.length() == 2) {
                    for (Map.Entry<String, String> entry : LANGUAGE_MAP.entrySet()) {
                        if (entry.getValue().startsWith(norm)) {
                            if (!selectedLangCodes.contains(entry.getValue())) {
                                selectedLangCodes.add(entry.getValue());
                            }
                        }
                    }
                } else if (!selectedLangCodes.contains(norm)) {
                    selectedLangCodes.add(norm);
                }
            }
        }
        if (selectedLangCodes.isEmpty()) {
            selectedLangCodes.add("eng");
        }
    }

    public void show() {
        OpenSubtitlesService.clearTargetDirCache();
        previousOrientation = activity.getRequestedOrientation();
        activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_subtitle_downloader, null);
        ImageButton btnClose = dialogView.findViewById(R.id.btn_close);
        editQuery = dialogView.findViewById(R.id.edit_search_query);
        ImageButton btnClear = dialogView.findViewById(R.id.btn_clear_query);
        ImageButton btnSearch = dialogView.findViewById(R.id.btn_search);
        btnLanguages = dialogView.findViewById(R.id.btn_languages);
        btnDownloadAll = dialogView.findViewById(R.id.btn_download_all);
        btnToggleLogs = dialogView.findViewById(R.id.btn_toggle_logs);
        btnFilterAll = dialogView.findViewById(R.id.btn_filter_all);
        btnFilterDownloaded = dialogView.findViewById(R.id.btn_filter_downloaded);
        Button btnLibrary = dialogView.findViewById(R.id.btn_library);
        progressBar = dialogView.findViewById(R.id.progress_bar);
        textEmpty = dialogView.findViewById(R.id.text_empty);
        recyclerResults = dialogView.findViewById(R.id.recycler_results);
        scrollLogs = dialogView.findViewById(R.id.scroll_logs);
        textLogs = dialogView.findViewById(R.id.text_logs);

        recyclerResults.setLayoutManager(new LinearLayoutManager(activity));
        adapter = new SubtitleResultAdapter();
        recyclerResults.setAdapter(adapter);

        String initialQuery = deriveQueryFromUri(videoUri);
        editQuery.setText(initialQuery);

        updateLanguagesButtonText();

        btnClose.setOnClickListener(v -> {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        });
        btnClear.setOnClickListener(v -> {
            editQuery.setText("");
            editQuery.requestFocus();
        });
        btnSearch.setOnClickListener(v -> performSearch());
        btnLanguages.setOnClickListener(v -> showLanguageSelectionDialog());
        btnDownloadAll.setOnClickListener(v -> downloadAllSubtitles());
        btnFilterAll.setOnClickListener(v -> setShowDownloadedOnly(false));
        btnFilterDownloaded.setOnClickListener(v -> setShowDownloadedOnly(true));
        btnLibrary.setOnClickListener(v -> new SubtitleLibraryDialog(activity, videoUri, listener, () -> {
            for (OpenSubtitlesService.SubtitleItem item : adapter.getAllItems()) {
                item.downloaded = false;
            }
            adapter.applyFilter();
        }).show());
        updateFilterButtons();
        btnToggleLogs.setOnClickListener(v -> {
            if (scrollLogs.getVisibility() == View.VISIBLE) {
                scrollLogs.setVisibility(View.GONE);
                btnToggleLogs.setText("📋 Logs");
            } else {
                scrollLogs.setVisibility(View.VISIBLE);
                btnToggleLogs.setText("📋 Hide Logs");
            }
        });

        editQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });

        dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .create();

        dialog.setOnDismissListener(d -> {
            stopDownloading();
            activity.setRequestedOrientation(previousOrientation);
        });

        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setBackgroundDrawable(new ColorDrawable(0xEE121820));
        }

        checkStoragePermission();
        performSearch();
    }

    private void checkStoragePermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            if (!android.os.Environment.isExternalStorageManager()) {
                new AlertDialog.Builder(activity)
                        .setTitle("Storage Permission Required")
                        .setMessage("Android requires 'All Files Access' permission to save subtitles directly into your movie folders.\n\nWithout this permission, files cannot be saved into external video directories.")
                        .setPositiveButton("Grant Permission", (dialog1, which) -> {
                            try {
                                android.content.Intent intent = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                intent.setData(Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(intent);
                            } catch (Exception e) {
                                android.content.Intent intent = new android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                                activity.startActivity(intent);
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        }
    }

    private String deriveQueryFromUri(Uri uri) {
        if (uri == null) return "";
        String filename = Utils.getFileName(activity, uri, true);
        if (TextUtils.isEmpty(filename)) {
            filename = uri.getLastPathSegment();
        }
        if (!TextUtils.isEmpty(filename)) {
            int dotIdx = filename.lastIndexOf('.');
            if (dotIdx > 0) {
                filename = filename.substring(0, dotIdx);
            }
            return filename.replaceAll("[._-]", " ").trim();
        }
        return "";
    }

    private void setShowDownloadedOnly(boolean downloadedOnly) {
        showDownloadedOnly = downloadedOnly;
        updateFilterButtons();
        adapter.applyFilter();
    }

    private void updateFilterButtons() {
        btnFilterAll.setTextColor(showDownloadedOnly ? 0xFF8090A0 : 0xFFFFFFFF);
        btnFilterAll.setBackgroundColor(showDownloadedOnly ? 0xFF1C2430 : 0xFF2E3B4E);
        btnFilterDownloaded.setTextColor(showDownloadedOnly ? 0xFFFFFFFF : 0xFF8090A0);
        btnFilterDownloaded.setBackgroundColor(showDownloadedOnly ? 0xFF2E3B4E : 0xFF1C2430);
    }

    private boolean isDownloaded(OpenSubtitlesService.SubtitleItem item) {
        java.io.File localFile = OpenSubtitlesService.getSubtitleFile(activity, videoUri, item);
        boolean fileExists = localFile != null && localFile.exists() && localFile.length() > 0;
        boolean isIdTracked = activity.mPrefs != null && activity.mPrefs.isSubtitleDownloaded(item.id);

        if (isIdTracked && !fileExists) {
            activity.mPrefs.removeDownloadedSubtitle(item.id);
            isIdTracked = false;
        }

        return item.downloaded || (isIdTracked && fileExists);
    }

    private void updateLanguagesButtonText() {
        if (selectedLangCodes.isEmpty()) {
            btnLanguages.setText("🌐 Languages: All");
        } else {
            btnLanguages.setText("🌐 " + TextUtils.join(", ", selectedLangCodes));
        }
    }

    private void showLanguageSelectionDialog() {
        String[] langNames = LANGUAGE_MAP.keySet().toArray(new String[0]);
        boolean[] checkedItems = new boolean[langNames.length];

        for (int i = 0; i < langNames.length; i++) {
            String code = LANGUAGE_MAP.get(langNames[i]);
            checkedItems[i] = selectedLangCodes.contains(code);
        }

        new AlertDialog.Builder(activity)
                .setTitle("Select Default Languages")
                .setMultiChoiceItems(langNames, checkedItems, (dialog1, which, isChecked) -> {
                    String code = LANGUAGE_MAP.get(langNames[which]);
                    if (isChecked) {
                        if (!selectedLangCodes.contains(code)) selectedLangCodes.add(code);
                    } else {
                        selectedLangCodes.remove(code);
                    }
                })
                .setPositiveButton(android.R.string.ok, (dialog1, which) -> {
                    if (activity.mPrefs != null) {
                        activity.mPrefs.updateSubtitleDownloadLanguages(new java.util.HashSet<>(selectedLangCodes));
                    }
                    updateLanguagesButtonText();
                    performSearch();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateLogDisplay(List<String> logs) {
        currentLogs.clear();
        if (logs != null) {
            currentLogs.addAll(logs);
        }
        textLogs.setText(TextUtils.join("\n", currentLogs));
    }

    private void performSearch() {
        String query = editQuery.getText().toString().trim();
        String langCodes = TextUtils.join(",", selectedLangCodes);
        String apiKey = activity.mPrefs.openSubtitlesApiKey;

        progressBar.setVisibility(View.VISIBLE);
        textEmpty.setVisibility(View.GONE);
        adapter.setItems(new ArrayList<>());

        OpenSubtitlesService.searchSubtitles(activity, videoUri, query, langCodes, apiKey, activity.mPrefs.subDlApiKey, new OpenSubtitlesService.SearchCallback() {
            @Override
            public void onSuccess(List<OpenSubtitlesService.SubtitleItem> items, List<String> logs) {
                activity.runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    updateLogDisplay(logs);
                    if (items.isEmpty()) {
                        textEmpty.setText("No subtitles found.\nTap '📋 Logs' to inspect request details.");
                        textEmpty.setVisibility(View.VISIBLE);
                    } else {
                        adapter.setItems(items);
                    }
                });
            }

            @Override
            public void onError(String error, List<String> logs) {
                activity.runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    updateLogDisplay(logs);
                    textEmpty.setText("Error: " + error + "\nTap '📋 Logs' to view details.");
                    textEmpty.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    public void stopDownloading() {
        isBatchDownloading = false;
        OpenSubtitlesService.cancelDownloads();
        if (progressBar != null) progressBar.setVisibility(View.GONE);
        if (btnDownloadAll != null) {
            btnDownloadAll.setText("⬇️ Download All");
            btnDownloadAll.setTextColor(0xFF81C784);
        }
    }

    private void downloadAllSubtitles() {
        if (isBatchDownloading) {
            stopDownloading();
            return;
        }

        if (adapter == null || adapter.getItemCount() == 0) {
            return;
        }

        List<OpenSubtitlesService.SubtitleItem> allItems = new ArrayList<>();
        for (OpenSubtitlesService.SubtitleItem item : adapter.getAllItems()) {
            if (!isDownloaded(item)) {
                allItems.add(item);
            }
        }
        if (allItems.isEmpty()) {
            return;
        }
        isBatchDownloading = true;
        btnDownloadAll.setText("⏹️ Stop");
        btnDownloadAll.setTextColor(0xFFFF5252);
        progressBar.setVisibility(View.VISIBLE);

        new Thread(() -> {
            List<Uri> downloadedUris = new ArrayList<>();
            String apiKey = activity.mPrefs.openSubtitlesApiKey;

            for (int i = 0; i < allItems.size(); i++) {
                if (!isBatchDownloading) {
                    break;
                }
                OpenSubtitlesService.SubtitleItem item = allItems.get(i);
                int currentIdx = i + 1;
                int total = allItems.size();

                activity.runOnUiThread(() -> {
                    if (isBatchDownloading) {
                        btnDownloadAll.setText("⏹️ Stop (" + currentIdx + "/" + total + ")");
                    }
                });

                CountDownLatch latch = new CountDownLatch(1);
                OpenSubtitlesService.downloadSubtitle(activity, videoUri, item, apiKey, new OpenSubtitlesService.DownloadCallback() {
                    @Override
                    public void onSuccess(Uri subtitleUri, List<String> logs) {
                        downloadedUris.add(subtitleUri);
                        activity.runOnUiThread(() -> {
                            item.downloaded = true;
                            activity.mPrefs.addDownloadedSubtitle(item.id);
                            activity.mPrefs.addMediaSubtitle(videoUri, subtitleUri);
                            updateLogDisplay(logs);
                            adapter.applyFilter();
                        });
                        latch.countDown();
                    }

                    @Override
                    public void onError(String error, List<String> logs) {
                        activity.runOnUiThread(() -> updateLogDisplay(logs));
                        latch.countDown();
                    }
                });

                try {
                    latch.await();
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }

                // Pause slowly (1.5 seconds) between downloads
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
            }

            activity.runOnUiThread(() -> {
                isBatchDownloading = false;
                progressBar.setVisibility(View.GONE);
                btnDownloadAll.setText("⬇️ Download All");
                btnDownloadAll.setTextColor(0xFF81C784);

                if (!downloadedUris.isEmpty()) {
                    if (listener != null) {
                        listener.onSubtitleDownloaded(downloadedUris.get(0));
                    }
                }
            });
        }).start();
    }

    private class SubtitleResultAdapter extends RecyclerView.Adapter<SubtitleResultAdapter.ViewHolder> {

        private List<OpenSubtitlesService.SubtitleItem> allItems = new ArrayList<>();
        private List<OpenSubtitlesService.SubtitleItem> items = new ArrayList<>();

        public void setItems(List<OpenSubtitlesService.SubtitleItem> items) {
            this.allItems = items;
            applyFilter();
        }

        public List<OpenSubtitlesService.SubtitleItem> getAllItems() {
            return allItems;
        }

        public void applyFilter() {
            if (showDownloadedOnly) {
                items = new ArrayList<>();
                for (OpenSubtitlesService.SubtitleItem item : allItems) {
                    if (isDownloaded(item)) {
                        items.add(item);
                    }
                }
            } else {
                items = allItems;
            }
            notifyDataSetChanged();
            if (showDownloadedOnly && items.isEmpty() && !allItems.isEmpty()) {
                textEmpty.setText("None of these results are downloaded yet.");
                textEmpty.setVisibility(View.VISIBLE);
            } else if (!allItems.isEmpty()) {
                textEmpty.setVisibility(View.GONE);
            }
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_subtitle_download_result, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            OpenSubtitlesService.SubtitleItem item = items.get(position);
            holder.textTitle.setText(item.title);
            holder.textLang.setText(item.languageName.toUpperCase());

            String info = "⭐ " + item.rating + " • " + item.downloadCount + " downloads";
            if (!TextUtils.isEmpty(item.format)) {
                info += " • " + item.format.toUpperCase();
            }
            holder.textInfo.setText(info);

            java.io.File localFile = OpenSubtitlesService.getSubtitleFile(activity, videoUri, item);
            if (isDownloaded(item)) {
                item.downloaded = true;
                if (activity.mPrefs != null && !activity.mPrefs.isSubtitleDownloaded(item.id)) {
                    activity.mPrefs.addDownloadedSubtitle(item.id);
                }
                if (holder.cardContainer != null) {
                    holder.cardContainer.setBackgroundColor(0xFF1E2F23);
                }
                holder.textHashMatch.setText("DOWNLOADED ✔");
                holder.textHashMatch.setTextColor(0xFF81C784);
                holder.textHashMatch.setBackgroundColor(0x3081C784);
                holder.textHashMatch.setVisibility(View.VISIBLE);
                holder.btnAction.setVisibility(View.GONE);
                holder.btnDelete.setVisibility(View.VISIBLE);
                holder.btnDelete.setOnClickListener(v -> {
                    item.downloaded = false;
                    if (activity.mPrefs != null) {
                        activity.mPrefs.removeDownloadedSubtitle(item.id);
                        activity.mPrefs.removeMediaSubtitle(videoUri, Uri.fromFile(localFile));
                    }
                    OpenSubtitlesService.deleteSubtitleFile(activity, videoUri, item);
                    applyFilter();
                });
            } else {
                if (holder.cardContainer != null) {
                    holder.cardContainer.setBackgroundColor(0xFF1A222D);
                }
                if (item.matchedByHash) {
                    holder.textHashMatch.setText("MATCH");
                    holder.textHashMatch.setTextColor(0xFF4CAF50);
                    holder.textHashMatch.setBackgroundColor(0x204CAF50);
                    holder.textHashMatch.setVisibility(View.VISIBLE);
                } else {
                    holder.textHashMatch.setVisibility(View.GONE);
                }
                holder.btnAction.setVisibility(View.VISIBLE);
                holder.btnAction.setOnClickListener(v -> downloadSubtitle(item, holder.getAdapterPosition()));
                holder.btnDelete.setVisibility(View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                if (!item.downloaded) {
                    downloadSubtitle(item, holder.getAdapterPosition());
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            View cardContainer;
            TextView textTitle, textLang, textInfo, textHashMatch;
            ImageButton btnAction, btnDelete;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                cardContainer = itemView.findViewById(R.id.card_container);
                textTitle = itemView.findViewById(R.id.text_title);
                textLang = itemView.findViewById(R.id.text_lang);
                textInfo = itemView.findViewById(R.id.text_info);
                textHashMatch = itemView.findViewById(R.id.text_hash_match);
                btnAction = itemView.findViewById(R.id.btn_action);
                btnDelete = itemView.findViewById(R.id.btn_delete);
            }
        }
    }

    private void downloadSubtitle(OpenSubtitlesService.SubtitleItem item, int position) {
        progressBar.setVisibility(View.VISIBLE);

        String apiKey = activity.mPrefs.openSubtitlesApiKey;

        OpenSubtitlesService.downloadSubtitle(activity, videoUri, item, apiKey, new OpenSubtitlesService.DownloadCallback() {
            @Override
            public void onSuccess(Uri subtitleUri, List<String> logs) {
                activity.runOnUiThread(() -> {
                    item.downloaded = true;
                    if (activity.mPrefs != null) {
                        activity.mPrefs.addDownloadedSubtitle(item.id);
                        activity.mPrefs.addMediaSubtitle(videoUri, subtitleUri);
                    }
                    progressBar.setVisibility(View.GONE);
                    updateLogDisplay(logs);
                    if (adapter != null) {
                        adapter.applyFilter();
                    }
                    if (listener != null) {
                        listener.onSubtitleDownloaded(subtitleUri);
                    }
                });
            }

            @Override
            public void onError(String error, List<String> logs) {
                activity.runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    updateLogDisplay(logs);
                    scrollLogs.setVisibility(View.VISIBLE);
                    btnToggleLogs.setText("📋 Hide Logs");
                });
            }
        });
    }
}
