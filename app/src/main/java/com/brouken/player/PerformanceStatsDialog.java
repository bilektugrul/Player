package com.brouken.player;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.drawable.ColorDrawable;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class PerformanceStatsDialog {

    private final PlayerActivity activity;
    private AlertDialog dialog;
    private Handler handler;
    private Runnable updateRunnable;

    private TextView textVideoResolution;
    private TextView textVideoBitrate;
    private TextView textVideoHdr;
    private TextView textVideoCodec;
    private TextView textVideoDecoder;
    private TextView textDroppedFrames;

    private TextView textAudioCodec;
    private TextView textAudioChannels;
    private TextView textAudioDecoder;

    private TextView textSubtitleInfo;

    private TextView textNetworkSpeed;
    private TextView textDiskSpeed;
    private TextView textCumulativeData;

    private TextView textForwardBuffer;
    private TextView textBackBuffer;
    private TextView textPlaybackState;

    private TextView textMemoryUsage;
    private ProgressBar progressRam;
    private TextView textDisplayRefresh;
    private TextView textMediaPath;
    private TextView textThreadCount;

    private long lastRxBytes = -1;
    private long lastDiskReadBytes = -1;
    private long lastTimeMs = -1;
    private boolean isFirstTick = true;

    private double lastLiveBitrateMbps = 0.0;

    private Uri fileSizeUri;
    private long fileSize = -1;
    private final Map<String, Boolean> decoderTypes = new HashMap<>();

    public PerformanceStatsDialog(PlayerActivity activity) {
        this.activity = activity;
        this.handler = new Handler(Looper.getMainLooper());
    }

    public void show() {
        View view = LayoutInflater.from(activity).inflate(R.layout.dialog_performance_stats, null);
        ImageButton btnClose = view.findViewById(R.id.btn_close_stats);
        Button btnCopy = view.findViewById(R.id.btn_copy_stats);

        textVideoResolution = view.findViewById(R.id.text_video_resolution);
        textVideoBitrate = view.findViewById(R.id.text_video_bitrate);
        textVideoHdr = view.findViewById(R.id.text_video_hdr);
        textVideoCodec = view.findViewById(R.id.text_video_codec);
        textVideoDecoder = view.findViewById(R.id.text_video_decoder);
        textDroppedFrames = view.findViewById(R.id.text_dropped_frames);

        textAudioCodec = view.findViewById(R.id.text_audio_codec);
        textAudioChannels = view.findViewById(R.id.text_audio_channels);
        textAudioDecoder = view.findViewById(R.id.text_audio_decoder);

        textSubtitleInfo = view.findViewById(R.id.text_subtitle_info);

        textNetworkSpeed = view.findViewById(R.id.text_network_speed);
        textDiskSpeed = view.findViewById(R.id.text_disk_speed);
        textCumulativeData = view.findViewById(R.id.text_cumulative_data);

        textForwardBuffer = view.findViewById(R.id.text_forward_buffer);
        textBackBuffer = view.findViewById(R.id.text_back_buffer);
        textPlaybackState = view.findViewById(R.id.text_playback_state);

        textMemoryUsage = view.findViewById(R.id.text_memory_usage);
        progressRam = view.findViewById(R.id.progress_ram);
        textDisplayRefresh = view.findViewById(R.id.text_display_refresh);
        textMediaPath = view.findViewById(R.id.text_media_path);
        textThreadCount = view.findViewById(R.id.text_thread_count);

        btnClose.setOnClickListener(v -> dismiss());
        btnCopy.setOnClickListener(v -> copyStatsToClipboard());

        dialog = new AlertDialog.Builder(activity)
                .setView(view)
                .create();

        dialog.setOnDismissListener(d -> stopUpdates());

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0xEE121820));
        }

        startUpdates();
    }

    public void dismiss() {
        stopUpdates();
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
    }

    public void pauseUpdates() {
        stopUpdates();
    }

    public void resumeUpdates() {
        if (dialog != null && dialog.isShowing()) {
            stopUpdates();
            startUpdates();
        }
    }

    private long getCachedMediaFileSize(Uri uri) {
        if (uri != null && !uri.equals(fileSizeUri)) {
            fileSizeUri = uri;
            fileSize = -1;
            new Thread(() -> {
                long size = getMediaFileSize(uri);
                handler.post(() -> {
                    if (uri.equals(fileSizeUri)) {
                        fileSize = size;
                    }
                });
            }).start();
        }
        return fileSize;
    }

    private long getProcessDiskReadBytes() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/io"))) {
            String line;
            long readBytes = -1;
            long rchar = -1;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("read_bytes:")) {
                    readBytes = Long.parseLong(line.substring(11).trim());
                } else if (line.startsWith("rchar:")) {
                    rchar = Long.parseLong(line.substring(6).trim());
                }
            }
            return readBytes >= 0 ? readBytes : rchar;
        } catch (Exception e) {
            return -1;
        }
    }

    private long getMediaFileSize(Uri uri) {
        if (uri == null) return -1;
        try {
            if ("file".equalsIgnoreCase(uri.getScheme()) || ContentResolver.SCHEME_FILE.equals(uri.getScheme())) {
                String path = Uri.decode(uri.getPath());
                if (path != null) {
                    File f = new File(path);
                    if (f.exists() && f.isFile()) return f.length();
                }
            } else if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                try (Cursor cursor = activity.getContentResolver().query(uri, null, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                        if (sizeIndex != -1) {
                            return cursor.getLong(sizeIndex);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return -1;
    }

    private void startUpdates() {
        isFirstTick = true;
        lastRxBytes = MediaTransferTracker.getNetworkBytesRead();
        if (lastRxBytes <= 0) {
            lastRxBytes = TrafficStats.getUidRxBytes(Process.myUid());
        }
        lastDiskReadBytes = MediaTransferTracker.getDiskBytesRead();
        if (lastDiskReadBytes <= 0) {
            lastDiskReadBytes = getProcessDiskReadBytes();
        }
        lastTimeMs = SystemClock.elapsedRealtime();

        updateRunnable = new Runnable() {
            @Override
            public void run() {
                updateStats();
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(updateRunnable);
    }

    private void stopUpdates() {
        if (handler != null && updateRunnable != null) {
            handler.removeCallbacks(updateRunnable);
        }
    }

    private String formatDuration(long millis) {
        if (millis < 0 || millis == C.TIME_UNSET) return "00:00";
        long totalSec = millis / 1000;
        long sec = totalSec % 60;
        long min = (totalSec / 60) % 60;
        long hrs = totalSec / 3600;
        if (hrs > 0) {
            return String.format(Locale.US, "%02d:%02d:%02d", hrs, min, sec);
        } else {
            return String.format(Locale.US, "%02d:%02d", min, sec);
        }
    }

    private void updateStats() {
        ExoPlayer player = PlayerActivity.player;
        if (player == null) return;

        Prefs prefs = activity.mPrefs;

        // Network & Disk Stats
        long now = SystemClock.elapsedRealtime();
        long currentRx = MediaTransferTracker.getNetworkBytesRead();
        if (currentRx <= 0) {
            currentRx = TrafficStats.getUidRxBytes(Process.myUid());
        }

        long currentDiskRead = MediaTransferTracker.getDiskBytesRead();
        if (currentDiskRead <= 0) {
            currentDiskRead = getProcessDiskReadBytes();
        }
        long dt = Math.max(1, now - lastTimeMs);

        double currentReadKbps = 0.0;
        double currentRxKbps = 0.0;

        if (isFirstTick) {
            isFirstTick = false;
            textNetworkSpeed.setText("Network Download Speed: 0.0 KB/s");
            textDiskSpeed.setText("Disk Read Speed: 0.0 KB/s");
        } else {
            if (lastRxBytes >= 0 && currentRx >= lastRxBytes) {
                long deltaRx = currentRx - lastRxBytes;
                currentRxKbps = (deltaRx * 1000.0 / dt) / 1024.0;
                if (currentRxKbps >= 1024.0) {
                    textNetworkSpeed.setText(String.format(Locale.US, "Network Download Speed: %.2f MB/s", currentRxKbps / 1024.0));
                } else {
                    textNetworkSpeed.setText(String.format(Locale.US, "Network Download Speed: %.1f KB/s", currentRxKbps));
                }
            }

            if (lastDiskReadBytes >= 0 && currentDiskRead >= lastDiskReadBytes) {
                long deltaRead = currentDiskRead - lastDiskReadBytes;
                currentReadKbps = (deltaRead * 1000.0 / dt) / 1024.0;
                if (currentReadKbps >= 1024.0) {
                    textDiskSpeed.setText(String.format(Locale.US, "Disk Read Speed: %.2f MB/s", currentReadKbps / 1024.0));
                } else {
                    textDiskSpeed.setText(String.format(Locale.US, "Disk Read Speed: %.1f KB/s", currentReadKbps));
                }
            } else {
                textDiskSpeed.setText("Disk Read Speed: 0.0 KB/s");
            }
        }
        lastRxBytes = currentRx;
        lastDiskReadBytes = currentDiskRead;
        lastTimeMs = now;

        double activeKbps = Math.max(currentReadKbps, currentRxKbps);
        if (activeKbps > 0) {
            lastLiveBitrateMbps = (activeKbps * 1024.0 * 8.0) / 1000000.0;
        }

        // Video & Codec Stats
        Format format = player.getVideoFormat();
        if (format != null) {
            String resStr = format.width + " x " + format.height;
            if (format.width >= 3840 || format.height >= 2160) {
                resStr += " (4K UHD)";
            } else if (format.width >= 1920 || format.height >= 1080) {
                resStr += " (Full HD)";
            } else if (format.width >= 1280 || format.height >= 720) {
                resStr += " (HD)";
            }
            double megapixels = (format.width * (double) format.height) / 1000000.0;
            if (megapixels > 0) {
                resStr += String.format(Locale.US, " • %.2f Mpx", megapixels);
            }
            if (format.frameRate > 0) {
                resStr += String.format(Locale.US, " @ %.2f fps", format.frameRate);
            }
            textVideoResolution.setText("Resolution: " + resStr);

            long fileSize = getCachedMediaFileSize(prefs.mediaUri);
            long durationMs = player.getDuration();

            if (format.bitrate > 0) {
                String bitStr = String.format(Locale.US, "Video Bitrate: %.2f Mbps", format.bitrate / 1000000.0);
                if (format.peakBitrate > 0 && format.peakBitrate > format.bitrate) {
                    bitStr += String.format(Locale.US, " (Peak: %.2f Mbps)", format.peakBitrate / 1000000.0);
                }
                textVideoBitrate.setText(bitStr);
            } else if (fileSize > 0 && durationMs > 0 && durationMs != C.TIME_UNSET) {
                double avgBitrateMbps = (fileSize * 8.0 / 1000000.0) / (durationMs / 1000.0);
                textVideoBitrate.setText(String.format(Locale.US, "Video Bitrate: %.2f Mbps (Overall File Avg)", avgBitrateMbps));
            } else if (lastLiveBitrateMbps > 0) {
                textVideoBitrate.setText(String.format(Locale.US, "Video Bitrate: %.2f Mbps (Live Throughput)", lastLiveBitrateMbps));
            } else {
                textVideoBitrate.setText("Video Bitrate: Calculating...");
            }

            String hdrStr = "SDR (Standard Dynamic Range / BT.709)";
            ColorInfo colorInfo = format.colorInfo;
            if (colorInfo != null) {
                if (colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084) {
                    hdrStr = "HDR10 / ST 2084 (BT.2020)";
                } else if (colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG) {
                    hdrStr = "HLG (Hybrid Log-Gamma)";
                } else if (colorInfo.colorSpace == C.COLOR_SPACE_BT2020) {
                    hdrStr = "BT.2020 Wide Color Gamut";
                }
            }
            textVideoHdr.setText("Color Standard / HDR: " + hdrStr);

            String codecStr = format.sampleMimeType != null ? format.sampleMimeType : "Unknown Video Codec";
            if (format.codecs != null) {
                codecStr += " (" + format.codecs + ")";
            }
            textVideoCodec.setText("Codec / Profile: " + codecStr);
        } else {
            textVideoResolution.setText("Resolution: N/A");
            textVideoBitrate.setText("Video Bitrate: N/A");
            textVideoHdr.setText("Color Standard / HDR: N/A");
            textVideoCodec.setText("Codec: N/A");
        }

        DecoderCounters videoCounters = player.getVideoDecoderCounters();
        if (videoCounters != null) {
            int rendered = videoCounters.renderedOutputBufferCount;
            int dropped = videoCounters.droppedBufferCount;
            int total = rendered + dropped;
            double dropPercent = total > 0 ? (dropped * 100.0 / total) : 0.0;
            textDroppedFrames.setText(String.format(Locale.US, "Dropped Video Frames: %d / %d (%.2f%% drop rate)", dropped, total, dropPercent));
        } else {
            textDroppedFrames.setText("Dropped Video Frames: N/A");
        }
        textVideoDecoder.setText("Video Decoder: " + describeDecoder(activity.videoDecoderName));

        // Audio Stats
        Format audioFormat = player.getAudioFormat();
        if (audioFormat != null) {
            String audioMime = audioFormat.sampleMimeType != null ? audioFormat.sampleMimeType : "Audio Stream";
            if (audioFormat.bitrate > 0) {
                audioMime += String.format(Locale.US, " • %d kbps", audioFormat.bitrate / 1000);
            }
            textAudioCodec.setText("Audio Format & Bitrate: " + audioMime);

            String chStr = audioFormat.channelCount + " Channels";
            if (audioFormat.channelCount == 6) chStr += " (5.1 Surround)";
            else if (audioFormat.channelCount == 8) chStr += " (7.1 Surround)";
            else if (audioFormat.channelCount == 2) chStr += " (Stereo 2.0)";
            else if (audioFormat.channelCount == 1) chStr += " (Mono)";

            if (audioFormat.sampleRate > 0) {
                chStr += String.format(Locale.US, " @ %.1f kHz", audioFormat.sampleRate / 1000.0);
            }
            textAudioChannels.setText("Channels / Sample Rate: " + chStr);

            String boostStr = PlayerActivity.boostLevel > 0 ? ("Boost +" + PlayerActivity.boostLevel) : "No Boost";
            textAudioDecoder.setText("Audio Decoder: " + describeDecoder(activity.audioDecoderName) + " • " + boostStr);
        } else {
            textAudioCodec.setText("Audio Format: N/A");
            textAudioChannels.setText("Channels / Sample Rate: N/A");
            textAudioDecoder.setText("Audio Decoder: N/A");
        }

        // Subtitle Stats
        String subInfo = "Selected Subtitle: None";
        int textTrackCount = 0;
        Tracks tracks = player.getCurrentTracks();
        if (tracks != null) {
            for (Tracks.Group group : tracks.getGroups()) {
                if (group.getType() == C.TRACK_TYPE_TEXT) {
                    textTrackCount++;
                    if (group.isSelected()) {
                        Format subFormat = group.getTrackFormat(0);
                        for (int i = 0; i < group.length; i++) {
                            if (group.isTrackSelected(i)) {
                                subFormat = group.getTrackFormat(i);
                                break;
                            }
                        }
                        subInfo = "Selected Subtitle: " + (subFormat.label != null ? subFormat.label : "Track " + subFormat.id);
                        if (subFormat.language != null) {
                            subInfo += " [" + subFormat.language.toUpperCase() + "]";
                        }
                        if (subFormat.sampleMimeType != null) {
                            subInfo += " (" + subFormat.sampleMimeType + ")";
                        }
                    }
                }
            }
        }
        if (textTrackCount > 0) {
            subInfo += " • Total Text Tracks: " + textTrackCount;
        }
        textSubtitleInfo.setText(subInfo);

        double netMbTotal = currentRx / (1024.0 * 1024.0);
        double diskMbTotal = currentDiskRead / (1024.0 * 1024.0);
        textCumulativeData.setText(String.format(Locale.US, "Total Network Data: %.1f MB • Disk Read Total: %.1f MB", netMbTotal, diskMbTotal));

        // Buffer Stats
        long bufferedPos = player.getBufferedPosition();
        long currentPos = player.getCurrentPosition();
        long duration = player.getDuration();
        long forwardBufferMs = Math.max(0, bufferedPos - currentPos);
        double forwardBufferSecVal = forwardBufferMs / 1000.0;

        textForwardBuffer.setText(String.format(Locale.US, "Forward Buffer: %.1fs (Target: %ds)", forwardBufferSecVal, prefs.forwardBufferSec));
        textBackBuffer.setText(String.format(Locale.US, "Back Buffer Target: %ds", prefs.backBufferSec));

        String stateStr;
        float speed = player.getPlaybackParameters().speed;
        switch (player.getPlaybackState()) {
            case Player.STATE_BUFFERING: stateStr = "BUFFERING"; break;
            case Player.STATE_READY: stateStr = (player.isPlaying() ? "PLAYING" : "PAUSED") + String.format(Locale.US, " @ %.2fx", speed); break;
            case Player.STATE_ENDED: stateStr = "ENDED"; break;
            default: stateStr = "IDLE"; break;
        }
        stateStr += " (" + formatDuration(currentPos) + " / " + formatDuration(duration) + ")";
        textPlaybackState.setText("State: " + stateStr);

        // Memory Stats
        Runtime runtime = Runtime.getRuntime();
        long usedHeapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        long maxHeapMb = runtime.maxMemory() / (1024 * 1024);
        long bufferMb = activity.allocator != null ? activity.allocator.getTotalBytesAllocated() / (1024 * 1024) : 0;
        long bufferLimitMb = activity.targetBufferBytes / (1024 * 1024);
        int percent = bufferLimitMb > 0 ? (int) ((bufferMb * 100) / bufferLimitMb) : 0;

        textMemoryUsage.setText(String.format(Locale.US, "Buffer Memory: %d MB / %d MB (%d%%) • Java Heap: %d / %d MB",
                bufferMb, bufferLimitMb, Math.min(100, percent), usedHeapMb, maxHeapMb));
        progressRam.setMax((int) Math.max(1, bufferLimitMb));
        progressRam.setProgress((int) Math.min(bufferLimitMb, bufferMb));

        Display display = activity.getWindowManager().getDefaultDisplay();
        if (display != null) {
            textDisplayRefresh.setText(String.format(Locale.US, "Display Refresh Rate: %.1f Hz", display.getRefreshRate()));
        } else {
            textDisplayRefresh.setText("Display Refresh Rate: N/A");
        }

        if (prefs.mediaUri != null) {
            textMediaPath.setText("Source: " + prefs.mediaUri.getPath());
        } else {
            textMediaPath.setText("Source: N/A");
        }
        String[] threads = new File("/proc/self/task").list();
        textThreadCount.setText("Active App Threads: " + (threads != null ? threads.length : Thread.activeCount()));
    }

    private String describeDecoder(String name) {
        if (name == null) {
            return "N/A";
        }
        Boolean hardware = decoderTypes.get(name);
        if (hardware == null) {
            hardware = isHardwareDecoder(name);
            decoderTypes.put(name, hardware);
        }
        return name + (hardware ? " (Hardware)" : " (Software)");
    }

    private static boolean isHardwareDecoder(String name) {
        if (Build.VERSION.SDK_INT >= 29) {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (info.getName().equals(name)) {
                    return info.isHardwareAccelerated();
                }
            }
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.contains(".") && !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.")
                && !lower.startsWith("c2.google.") && !lower.contains(".sw.");
    }

    private void copyStatsToClipboard() {
        String statsReport = "--- Statistics for the Curious ---\n"
                + textVideoResolution.getText() + "\n"
                + textVideoBitrate.getText() + "\n"
                + textVideoHdr.getText() + "\n"
                + textVideoCodec.getText() + "\n"
                + textVideoDecoder.getText() + "\n"
                + textDroppedFrames.getText() + "\n"
                + textAudioCodec.getText() + "\n"
                + textAudioChannels.getText() + "\n"
                + textAudioDecoder.getText() + "\n"
                + textSubtitleInfo.getText() + "\n"
                + textNetworkSpeed.getText() + "\n"
                + textDiskSpeed.getText() + "\n"
                + textCumulativeData.getText() + "\n"
                + textForwardBuffer.getText() + "\n"
                + textBackBuffer.getText() + "\n"
                + textPlaybackState.getText() + "\n"
                + textMemoryUsage.getText() + "\n"
                + textDisplayRefresh.getText() + "\n"
                + textMediaPath.getText() + "\n"
                + textThreadCount.getText();

        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Statistics Report", statsReport);
        if (clipboard != null) {
            clipboard.setPrimaryClip(clip);
            Toast.makeText(activity, "Statistics report copied to clipboard!", Toast.LENGTH_SHORT).show();
        }
    }
}
