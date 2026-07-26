package com.brouken.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

public class PerformanceStatsDialog {

    private final Activity activity;
    private final ExoPlayer player;
    private AlertDialog dialog;
    private Handler handler;
    private Runnable updateRunnable;

    private TextView textVideoResolution;
    private TextView textVideoCodec;
    private TextView textDroppedFrames;
    private TextView textNetworkSpeed;
    private TextView textDiskSpeed;
    private TextView textForwardBuffer;
    private TextView textBackBuffer;
    private TextView textPlaybackState;
    private TextView textMemoryUsage;
    private ProgressBar progressRam;
    private TextView textThreadCount;

    private long lastRxBytes = -1;
    private long lastDiskReadBytes = -1;
    private long lastTimeMs = -1;

    public PerformanceStatsDialog(Activity activity, ExoPlayer player) {
        this.activity = activity;
        this.player = player;
        this.handler = new Handler(Looper.getMainLooper());
    }

    public void show() {
        View view = LayoutInflater.from(activity).inflate(R.layout.dialog_performance_stats, null);
        ImageButton btnClose = view.findViewById(R.id.btn_close_stats);
        Button btnCopy = view.findViewById(R.id.btn_copy_stats);

        textVideoResolution = view.findViewById(R.id.text_video_resolution);
        textVideoCodec = view.findViewById(R.id.text_video_codec);
        textDroppedFrames = view.findViewById(R.id.text_dropped_frames);
        textNetworkSpeed = view.findViewById(R.id.text_network_speed);
        textDiskSpeed = view.findViewById(R.id.text_disk_speed);
        textForwardBuffer = view.findViewById(R.id.text_forward_buffer);
        textBackBuffer = view.findViewById(R.id.text_back_buffer);
        textPlaybackState = view.findViewById(R.id.text_playback_state);
        textMemoryUsage = view.findViewById(R.id.text_memory_usage);
        progressRam = view.findViewById(R.id.progress_ram);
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

    private void dismiss() {
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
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

    private void startUpdates() {
        lastRxBytes = MediaTransferTracker.getNetworkBytesRead();
        lastDiskReadBytes = MediaTransferTracker.getDiskBytesRead();
        if (lastDiskReadBytes == 0) {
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

    private void updateStats() {
        if (player == null) return;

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
            if (format.frameRate > 0) {
                resStr += String.format(Locale.US, " @ %.2f fps", format.frameRate);
            }
            textVideoResolution.setText("Resolution: " + resStr);

            String codecStr = format.sampleMimeType != null ? format.sampleMimeType : "Unknown Codec";
            if (format.codecs != null) {
                codecStr += " (" + format.codecs + ")";
            }
            if (format.bitrate > 0) {
                codecStr += String.format(Locale.US, " • %.2f Mbps", format.bitrate / 1000000.0);
            }
            textVideoCodec.setText("Codec: " + codecStr);
        } else {
            textVideoResolution.setText("Resolution: N/A");
            textVideoCodec.setText("Codec: N/A");
        }

        DecoderCounters videoCounters = player.getVideoDecoderCounters();
        if (videoCounters != null) {
            textDroppedFrames.setText("Dropped Video Frames: " + videoCounters.droppedBufferCount + " / " + videoCounters.renderedOutputBufferCount);
        } else {
            textDroppedFrames.setText("Dropped Video Frames: 0");
        }

        // Network & Disk Stats
        long now = SystemClock.elapsedRealtime();
        long currentRx = MediaTransferTracker.getNetworkBytesRead();
        if (currentRx == 0) {
            currentRx = TrafficStats.getUidRxBytes(Process.myUid());
        }

        long currentDiskRead = MediaTransferTracker.getDiskBytesRead();
        if (currentDiskRead == 0) {
            currentDiskRead = getProcessDiskReadBytes();
        }
        long dt = Math.max(1, now - lastTimeMs);

        if (lastRxBytes >= 0 && currentRx >= lastRxBytes) {
            long deltaRx = currentRx - lastRxBytes;
            double rxKbps = (deltaRx * 1000.0 / dt) / 1024.0;
            if (rxKbps >= 1024.0) {
                textNetworkSpeed.setText(String.format(Locale.US, "Network Download Speed: %.2f MB/s", rxKbps / 1024.0));
            } else {
                textNetworkSpeed.setText(String.format(Locale.US, "Network Download Speed: %.1f KB/s", rxKbps));
            }
        }
        lastRxBytes = currentRx;

        if (lastDiskReadBytes >= 0 && currentDiskRead >= lastDiskReadBytes) {
            long deltaRead = currentDiskRead - lastDiskReadBytes;
            double readKbps = (deltaRead * 1000.0 / dt) / 1024.0;
            if (readKbps >= 1024.0) {
                textDiskSpeed.setText(String.format(Locale.US, "Disk Read Speed: %.2f MB/s", readKbps / 1024.0));
            } else {
                textDiskSpeed.setText(String.format(Locale.US, "Disk Read Speed: %.1f KB/s", readKbps));
            }
        } else {
            textDiskSpeed.setText("Disk Read Speed: 0.0 KB/s");
        }
        lastDiskReadBytes = currentDiskRead;
        lastTimeMs = now;

        // Buffer Stats
        Prefs prefs = new Prefs(activity);
        long bufferedPos = player.getBufferedPosition();
        long currentPos = player.getCurrentPosition();
        long forwardBufferMs = Math.max(0, bufferedPos - currentPos);
        double forwardBufferSecVal = forwardBufferMs / 1000.0;
        double backBufferSecVal = Math.min((double) prefs.backBufferSec, currentPos / 1000.0);

        textForwardBuffer.setText(String.format(Locale.US, "Forward Buffer: %.1fs (Target: %ds)", forwardBufferSecVal, prefs.forwardBufferSec));
        textBackBuffer.setText(String.format(Locale.US, "Back Buffer: %.1fs (Target: %ds)", backBufferSecVal, prefs.backBufferSec));

        String stateStr;
        switch (player.getPlaybackState()) {
            case Player.STATE_BUFFERING: stateStr = "BUFFERING"; break;
            case Player.STATE_READY: stateStr = player.isPlaying() ? "PLAYING" : "PAUSED"; break;
            case Player.STATE_ENDED: stateStr = "ENDED"; break;
            default: stateStr = "IDLE"; break;
        }
        textPlaybackState.setText("State: " + stateStr);

        // Memory Stats
        int ramLimitMb = prefs.maxRamMb;
        Runtime runtime = Runtime.getRuntime();
        long usedMem = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        int percent = ramLimitMb > 0 ? (int) ((usedMem * 100) / ramLimitMb) : 0;

        textMemoryUsage.setText(String.format(Locale.US, "RAM Heap Usage: %d MB / %d MB Limit (%d%%)", usedMem, ramLimitMb, Math.min(100, percent)));
        progressRam.setMax(ramLimitMb);
        progressRam.setProgress((int) Math.min(ramLimitMb, usedMem));
        textThreadCount.setText("Active App Threads: " + Thread.activeCount());
    }

    private void copyStatsToClipboard() {
        String statsReport = textVideoResolution.getText() + "\n"
                + textVideoCodec.getText() + "\n"
                + textDroppedFrames.getText() + "\n"
                + textNetworkSpeed.getText() + "\n"
                + textDiskSpeed.getText() + "\n"
                + textForwardBuffer.getText() + "\n"
                + textBackBuffer.getText() + "\n"
                + textPlaybackState.getText() + "\n"
                + textMemoryUsage.getText() + "\n"
                + textThreadCount.getText();

        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Performance Stats", statsReport);
        if (clipboard != null) {
            clipboard.setPrimaryClip(clip);
            Toast.makeText(activity, "Performance stats copied to clipboard!", Toast.LENGTH_SHORT).show();
        }
    }
}
