package com.brouken.player.subtitle;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;
import java.nio.channels.FileChannel;

public class OpenSubtitlesHasher {

    private static final int HASH_CHUNK_SIZE = 65536; // 64 KB

    public static class HashResult {
        public final String hash;
        public final long fileSize;

        public HashResult(String hash, long fileSize) {
            this.hash = hash;
            this.fileSize = fileSize;
        }
    }

    public static HashResult computeHash(Context context, Uri uri) {
        if (uri == null) return null;
        try {
            if ("file".equals(uri.getScheme())) {
                String path = uri.getPath();
                if (path != null) {
                    File file = new File(path);
                    if (file.exists() && file.isFile()) {
                        return computeHash(file);
                    }
                }
            } else if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r")) {
                    if (pfd == null) {
                        return null;
                    }
                    try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                         FileChannel channel = fis.getChannel()) {
                        long size = channel.size();
                        if (size < HASH_CHUNK_SIZE) {
                            return null;
                        }
                        long head = computeChunkHash(channel, 0, HASH_CHUNK_SIZE);
                        long tail = computeChunkHash(channel, size - HASH_CHUNK_SIZE, HASH_CHUNK_SIZE);
                        long checksum = size + head + tail;
                        return new HashResult(String.format("%016x", checksum), size);
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    public static HashResult computeHash(File file) {
        if (file == null || !file.exists() || file.length() < HASH_CHUNK_SIZE) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             FileChannel channel = fis.getChannel()) {
            long size = channel.size();
            long head = computeChunkHash(channel, 0, HASH_CHUNK_SIZE);
            long tail = computeChunkHash(channel, size - HASH_CHUNK_SIZE, HASH_CHUNK_SIZE);
            long checksum = size + head + tail;
            return new HashResult(String.format("%016x", checksum), size);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private static long computeChunkHash(FileChannel channel, long position, int length) throws IOException {
        ByteBuffer byteBuffer = ByteBuffer.allocate(length);
        byteBuffer.order(ByteOrder.LITTLE_ENDIAN);
        channel.position(position);
        channel.read(byteBuffer);
        byteBuffer.flip();
        LongBuffer longBuffer = byteBuffer.asLongBuffer();
        long checksum = 0;
        while (longBuffer.hasRemaining()) {
            checksum += longBuffer.get();
        }
        return checksum;
    }
}
