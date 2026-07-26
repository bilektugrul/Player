package com.brouken.player;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.util.concurrent.atomic.AtomicLong;

public class MediaTransferTracker implements TransferListener {

    private static final AtomicLong diskBytesRead = new AtomicLong(0);
    private static final AtomicLong networkBytesRead = new AtomicLong(0);

    public static long getDiskBytesRead() {
        return diskBytesRead.get();
    }

    public static long getNetworkBytesRead() {
        return networkBytesRead.get();
    }

    @Override
    public void onTransferInitializing(DataSource source, DataSpec dataSpec, boolean isNetwork) {
    }

    @Override
    public void onTransferStart(DataSource source, DataSpec dataSpec, boolean isNetwork) {
    }

    @Override
    public void onBytesTransferred(DataSource source, DataSpec dataSpec, boolean isNetwork, int bytesTransferred) {
        if (isNetwork) {
            networkBytesRead.addAndGet(bytesTransferred);
        } else {
            diskBytesRead.addAndGet(bytesTransferred);
        }
    }

    @Override
    public void onTransferEnd(DataSource source, DataSpec dataSpec, boolean isNetwork) {
    }
}
