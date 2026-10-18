package com.brouken.player.subtitle;

import androidx.annotation.NonNull;
import androidx.media3.common.Format;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererConfiguration;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;

import java.util.concurrent.atomic.AtomicInteger;

public final class DelayedTextRenderer extends ForwardingRenderer {

    private final AtomicInteger delayMs;

    public DelayedTextRenderer(Renderer renderer, AtomicInteger delayMs) {
        super(renderer);
        this.delayMs = delayMs;
    }

    private long shift(long positionUs) {
        return positionUs - delayMs.get() * 1000L;
    }

    @Override
    public void enable(@NonNull RendererConfiguration configuration, @NonNull Format[] formats, @NonNull SampleStream stream, long positionUs,
                       boolean joining, boolean mayRenderStartOfStream, long startPositionUs, long offsetUs,
                       @NonNull MediaSource.MediaPeriodId mediaPeriodId) throws ExoPlaybackException {
        super.enable(configuration, formats, stream, shift(positionUs), joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId);
    }

    @Override
    public void resetPosition(long positionUs, boolean sampleStreamIsResetToKeyFrame) throws ExoPlaybackException {
        super.resetPosition(shift(positionUs), sampleStreamIsResetToKeyFrame);
    }

    @Override
    public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
        super.render(shift(positionUs), elapsedRealtimeUs);
    }
}
