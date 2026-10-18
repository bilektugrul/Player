package com.brouken.player.subtitle;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.brouken.player.PlayerActivity;
import com.brouken.player.R;
import com.brouken.player.Utils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class SubtitleLibraryDialog {

    private static final int VIEW_TYPE_HEADER = 0;
    private static final int VIEW_TYPE_SUBTITLE = 1;

    private final PlayerActivity activity;
    private final Uri currentVideoUri;
    private final SubtitleDownloaderDialog.Listener listener;
    private final Runnable onChanged;

    private AlertDialog dialog;
    private ProgressBar progressBar;
    private TextView textEmpty;
    private final LibraryAdapter adapter = new LibraryAdapter();
    private String currentMediaName;

    public SubtitleLibraryDialog(@NonNull PlayerActivity activity, Uri currentVideoUri, SubtitleDownloaderDialog.Listener listener, Runnable onChanged) {
        this.activity = activity;
        this.currentVideoUri = currentVideoUri;
        this.listener = listener;
        this.onChanged = onChanged;
    }

    public void show() {
        View view = LayoutInflater.from(activity).inflate(R.layout.dialog_subtitle_library, null);
        ImageButton btnClose = view.findViewById(R.id.btn_close);
        progressBar = view.findViewById(R.id.progress_bar);
        textEmpty = view.findViewById(R.id.text_empty);
        RecyclerView recycler = view.findViewById(R.id.recycler_library);
        recycler.setLayoutManager(new LinearLayoutManager(activity));
        recycler.setAdapter(adapter);

        btnClose.setOnClickListener(v -> dialog.dismiss());

        dialog = new AlertDialog.Builder(activity)
                .setView(view)
                .create();
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setBackgroundDrawable(new ColorDrawable(0xEE121820));
        }

        currentMediaName = activity.mPrefs.getMediaName(currentVideoUri);
        load();
    }

    private void load() {
        final LinkedHashMap<String, List<Uri>> all = activity.mPrefs.getAllMediaSubtitles();
        progressBar.setVisibility(View.VISIBLE);
        new Thread(() -> {
            final LinkedHashMap<String, List<Uri>> missing = new LinkedHashMap<>();
            for (Map.Entry<String, List<Uri>> entry : all.entrySet()) {
                for (Uri uri : entry.getValue()) {
                    if (!Utils.fileExists(activity, uri)) {
                        List<Uri> list = missing.get(entry.getKey());
                        if (list == null) {
                            list = new ArrayList<>();
                            missing.put(entry.getKey(), list);
                        }
                        list.add(uri);
                    }
                }
            }
            activity.runOnUiThread(() -> {
                for (Map.Entry<String, List<Uri>> entry : missing.entrySet()) {
                    for (Uri uri : entry.getValue()) {
                        activity.mPrefs.removeMediaSubtitle(entry.getKey(), uri);
                    }
                }
                if (dialog != null && dialog.isShowing()) {
                    progressBar.setVisibility(View.GONE);
                    refresh();
                }
            });
        }).start();
    }

    private void refresh() {
        List<Row> rows = new ArrayList<>();
        LinkedHashMap<String, List<Uri>> all = activity.mPrefs.getAllMediaSubtitles();
        List<String> names = new ArrayList<>(all.keySet());
        Collections.reverse(names);
        if (currentMediaName != null && names.remove(currentMediaName)) {
            names.add(0, currentMediaName);
        }
        for (String name : names) {
            rows.add(new Row(name, null));
            for (Uri uri : all.get(name)) {
                rows.add(new Row(name, uri));
            }
        }
        adapter.setRows(rows);
        textEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void delete(Row row) {
        File file = row.subtitleUri.getPath() != null ? new File(row.subtitleUri.getPath()) : null;
        if (file != null && file.exists() && file.delete()) {
            MediaScannerConnection.scanFile(activity, new String[]{file.getAbsolutePath()}, null, null);
        }
        activity.mPrefs.removeMediaSubtitle(row.mediaName, row.subtitleUri);
        refresh();
        if (onChanged != null) {
            onChanged.run();
        }
    }

    private static final class Row {
        final String mediaName;
        final Uri subtitleUri;

        Row(String mediaName, Uri subtitleUri) {
            this.mediaName = mediaName;
            this.subtitleUri = subtitleUri;
        }
    }

    private class LibraryAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private List<Row> rows = new ArrayList<>();

        void setRows(List<Row> rows) {
            this.rows = rows;
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).subtitleUri == null ? VIEW_TYPE_HEADER : VIEW_TYPE_SUBTITLE;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == VIEW_TYPE_HEADER) {
                TextView header = new TextView(parent.getContext());
                header.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                header.setTextColor(0xFF80D8FF);
                header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                header.setTypeface(Typeface.DEFAULT_BOLD);
                int padding = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 6, parent.getResources().getDisplayMetrics());
                header.setPadding(0, padding * 2, 0, padding);
                return new RecyclerView.ViewHolder(header) {};
            }
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_subtitle_download_result, parent, false);
            return new SubtitleViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            boolean isCurrent = Objects.equals(row.mediaName, currentMediaName);
            if (holder instanceof SubtitleViewHolder) {
                SubtitleViewHolder subtitleHolder = (SubtitleViewHolder) holder;
                File file = new File(row.subtitleUri.getPath() != null ? row.subtitleUri.getPath() : "");
                String name = file.getName();
                String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
                subtitleHolder.textTitle.setText(name);
                subtitleHolder.textLang.setText(ext.toUpperCase(Locale.US));
                subtitleHolder.textLang.setVisibility(ext.isEmpty() ? View.GONE : View.VISIBLE);
                subtitleHolder.textInfo.setText(file.getParent());
                subtitleHolder.cardContainer.setBackgroundColor(isCurrent ? 0xFF1E2F23 : 0xFF1A222D);
                subtitleHolder.textHashMatch.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
                subtitleHolder.textHashMatch.setText("CURRENT VIDEO");
                subtitleHolder.btnAction.setVisibility(View.GONE);
                subtitleHolder.btnDelete.setVisibility(View.VISIBLE);
                subtitleHolder.btnDelete.setOnClickListener(v -> delete(row));
                subtitleHolder.itemView.setOnClickListener(isCurrent ? v -> {
                    if (listener != null) {
                        listener.onSubtitleDownloaded(row.subtitleUri);
                    }
                    dialog.dismiss();
                } : null);
                subtitleHolder.itemView.setClickable(isCurrent);
            } else {
                ((TextView) holder.itemView).setText(isCurrent ? row.mediaName + "  •  current video" : row.mediaName);
            }
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    private static class SubtitleViewHolder extends RecyclerView.ViewHolder {
        final View cardContainer;
        final TextView textTitle, textLang, textInfo, textHashMatch;
        final ImageButton btnAction, btnDelete;

        SubtitleViewHolder(@NonNull View itemView) {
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
