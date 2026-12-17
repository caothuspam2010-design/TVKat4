package com.tvkat4.tv.player;

import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.StreamKey;
import androidx.media3.common.Timeline;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.TransferListener;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.LoadingInfo;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.drm.DrmSession;
import androidx.media3.exoplayer.drm.DrmSessionEventListener;
import androidx.media3.exoplayer.drm.DrmSessionManager;
import androidx.media3.exoplayer.source.CompositeMediaSource;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.source.chunk.Chunk;
import androidx.media3.exoplayer.source.chunk.MediaChunk;
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@OptIn(markerClass = UnstableApi.class)
public class ClearKeyDecryptingMediaSource extends CompositeMediaSource<Void> {

    private final MediaSource upstream;
    private final ClearKeySoftwareDecryptor decryptor;

    public ClearKeyDecryptingMediaSource(MediaSource upstream, ClearKeySoftwareDecryptor decryptor) {
        this.upstream = upstream;
        this.decryptor = decryptor;
    }

    public static DrmSessionManager createPassthroughDrmSessionManager() {
        return new DrmSessionManager() {
            @Override
            public void setPlayer(Looper playbackLooper, PlayerId playerId) {
                // No-op
            }

            @Nullable
            @Override
            public DrmSession acquireSession(
                    @Nullable DrmSessionEventListener.EventDispatcher eventDispatcher,
                    Format format) {
                return null;
            }

            @Override
            public int getCryptoType(Format format) {
                return C.CRYPTO_TYPE_NONE;
            }
        };
    }

    @Override
    protected void prepareSourceInternal(@Nullable TransferListener mediaTransferListener) {
        super.prepareSourceInternal(mediaTransferListener);
        prepareChildSource(null, upstream);
    }

    @Override
    protected void onChildSourceInfoRefreshed(Void childSourceId, MediaSource mediaSource, Timeline newTimeline) {
        refreshSourceInfo(newTimeline);
    }

    @Nullable
    @Override
    public Timeline getInitialTimeline() {
        return upstream.getInitialTimeline();
    }

    @Override
    public boolean isSingleWindow() {
        return upstream.isSingleWindow();
    }

    @Override
    public MediaItem getMediaItem() {
        return upstream.getMediaItem();
    }

    @Override
    public MediaPeriod createPeriod(MediaPeriodId id, Allocator allocator, long startPositionUs) {
        MediaPeriod childPeriod = upstream.createPeriod(id, allocator, startPositionUs);
        return new DecryptingMediaPeriod(childPeriod, decryptor);
    }

    @Override
    public void releasePeriod(MediaPeriod mediaPeriod) {
        if (mediaPeriod instanceof DecryptingMediaPeriod) {
            upstream.releasePeriod(((DecryptingMediaPeriod) mediaPeriod).upstream);
        } else {
            upstream.releasePeriod(mediaPeriod);
        }
    }

    private static final class DecryptingMediaPeriod implements MediaPeriod, MediaPeriod.Callback {

        private final MediaPeriod upstream;
        private final ClearKeySoftwareDecryptor decryptor;
        @Nullable
        private Callback callback;
        @Nullable
        private TrackGroupArray cleanTrackGroups;
        @Nullable
        private TrackGroupArray rawTrackGroups;

        DecryptingMediaPeriod(MediaPeriod upstream, ClearKeySoftwareDecryptor decryptor) {
            this.upstream = upstream;
            this.decryptor = decryptor;
        }

        @Override
        public void prepare(Callback callback, long positionUs) {
            this.callback = callback;
            upstream.prepare(this, positionUs);
        }

        @Override
        public void maybeThrowPrepareError() throws IOException {
            upstream.maybeThrowPrepareError();
        }

        @Override
        public TrackGroupArray getTrackGroups() {
            TrackGroupArray raw = upstream.getTrackGroups();
            if (cleanTrackGroups == null || rawTrackGroups != raw) {
                rawTrackGroups = raw;
                TrackGroup[] cleanGroups = new TrackGroup[raw.length];
                for (int i = 0; i < raw.length; i++) {
                    TrackGroup group = raw.get(i);
                    Format[] cleanFormats = new Format[group.length];
                    for (int j = 0; j < group.length; j++) {
                        cleanFormats[j] = group.getFormat(j).buildUpon()
                                .setDrmInitData(null)
                                .setCryptoType(C.CRYPTO_TYPE_NONE)
                                .build();
                    }
                    cleanGroups[i] = new TrackGroup(group.id, cleanFormats);
                }
                cleanTrackGroups = new TrackGroupArray(cleanGroups);
            }
            return cleanTrackGroups;
        }

        private ExoTrackSelection mapSelectionToRaw(ExoTrackSelection sel, TrackGroupArray cleanGroups, TrackGroupArray rawGroups) {
            if (sel == null) {
                return null;
            }
            int groupIdx = cleanGroups.indexOf(sel.getTrackGroup());
            if (groupIdx >= 0 && groupIdx < rawGroups.length) {
                return new ForwardingTrackSelection(sel, rawGroups.get(groupIdx));
            }
            return sel;
        }

        @Override
        public List<StreamKey> getStreamKeys(List<ExoTrackSelection> trackSelections) {
            TrackGroupArray cleanGroups = getTrackGroups();
            TrackGroupArray rawGroups = rawTrackGroups != null ? rawTrackGroups : upstream.getTrackGroups();
            List<ExoTrackSelection> mapped = new ArrayList<>(trackSelections.size());
            for (ExoTrackSelection sel : trackSelections) {
                mapped.add(mapSelectionToRaw(sel, cleanGroups, rawGroups));
            }
            return upstream.getStreamKeys(mapped);
        }

        @Override
        public long selectTracks(
                ExoTrackSelection[] selections,
                boolean[] mayRetainStreamFlags,
                SampleStream[] streams,
                boolean[] streamResetFlags,
                long positionUs) {
            TrackGroupArray cleanGroups = getTrackGroups();
            TrackGroupArray rawGroups = rawTrackGroups != null ? rawTrackGroups : upstream.getTrackGroups();

            ExoTrackSelection[] rawSelections = new ExoTrackSelection[selections.length];
            for (int i = 0; i < selections.length; i++) {
                rawSelections[i] = mapSelectionToRaw(selections[i], cleanGroups, rawGroups);
            }

            SampleStream[] rawStreams = new SampleStream[streams.length];
            for (int i = 0; i < streams.length; i++) {
                rawStreams[i] = (streams[i] instanceof DecryptingSampleStream)
                        ? ((DecryptingSampleStream) streams[i]).upstream
                        : streams[i];
            }

            long result = upstream.selectTracks(rawSelections, mayRetainStreamFlags, rawStreams, streamResetFlags, positionUs);

            for (int i = 0; i < streams.length; i++) {
                if (rawStreams[i] == null) {
                    streams[i] = null;
                } else if (!(streams[i] instanceof DecryptingSampleStream)
                        || ((DecryptingSampleStream) streams[i]).upstream != rawStreams[i]) {
                    streams[i] = new DecryptingSampleStream(rawStreams[i], decryptor);
                }
            }
            return result;
        }

        @Override
        public void discardBuffer(long positionUs, boolean toKeyframe) {
            upstream.discardBuffer(positionUs, toKeyframe);
        }

        @Override
        public long readDiscontinuity() {
            return upstream.readDiscontinuity();
        }

        @Override
        public long seekToUs(long positionUs) {
            return upstream.seekToUs(positionUs);
        }

        @Override
        public long getAdjustedSeekPositionUs(long positionUs, SeekParameters seekParameters) {
            return upstream.getAdjustedSeekPositionUs(positionUs, seekParameters);
        }

        @Override
        public long getBufferedPositionUs() {
            return upstream.getBufferedPositionUs();
        }

        @Override
        public long getNextLoadPositionUs() {
            return upstream.getNextLoadPositionUs();
        }

        @Override
        public boolean continueLoading(LoadingInfo loadingInfo) {
            return upstream.continueLoading(loadingInfo);
        }

        @Override
        public boolean isLoading() {
            return upstream.isLoading();
        }

        @Override
        public void reevaluateBuffer(long positionUs) {
            upstream.reevaluateBuffer(positionUs);
        }

        @Override
        public void onPrepared(MediaPeriod mediaPeriod) {
            if (callback != null) {
                callback.onPrepared(this);
            }
        }

        @Override
        public void onContinueLoadingRequested(MediaPeriod source) {
            if (callback != null) {
                callback.onContinueLoadingRequested(this);
            }
        }
    }

    private static final class ForwardingTrackSelection implements ExoTrackSelection {

        private final ExoTrackSelection delegate;
        private final TrackGroup rawGroup;

        ForwardingTrackSelection(ExoTrackSelection delegate, TrackGroup rawGroup) {
            this.delegate = delegate;
            this.rawGroup = rawGroup;
        }

        @Override
        public TrackGroup getTrackGroup() {
            return rawGroup;
        }

        @Override
        public int getType() {
            return delegate.getType();
        }

        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public Format getFormat(int index) {
            return rawGroup.getFormat(delegate.getIndexInTrackGroup(index));
        }

        @Override
        public int getIndexInTrackGroup(int index) {
            return delegate.getIndexInTrackGroup(index);
        }

        @Override
        public int indexOf(Format format) {
            int rawIndexInGroup = rawGroup.indexOf(format);
            if (rawIndexInGroup != C.INDEX_UNSET) {
                return delegate.indexOf(rawIndexInGroup);
            }
            return delegate.indexOf(format);
        }

        @Override
        public int indexOf(int indexInTrackGroup) {
            return delegate.indexOf(indexInTrackGroup);
        }

        @Override
        public Format getSelectedFormat() {
            return rawGroup.getFormat(delegate.getSelectedIndexInTrackGroup());
        }

        @Override
        public int getSelectedIndexInTrackGroup() {
            return delegate.getSelectedIndexInTrackGroup();
        }

        @Override
        public int getSelectedIndex() {
            return delegate.getSelectedIndex();
        }

        @Override
        public int getSelectionReason() {
            return delegate.getSelectionReason();
        }

        @Nullable
        @Override
        public Object getSelectionData() {
            return delegate.getSelectionData();
        }

        @Override
        public void onPlaybackSpeed(float playbackSpeed) {
            delegate.onPlaybackSpeed(playbackSpeed);
        }

        @Override
        public void onDiscontinuity() {
            delegate.onDiscontinuity();
        }

        @Override
        public void onRebuffer() {
            delegate.onRebuffer();
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady) {
            delegate.onPlayWhenReadyChanged(playWhenReady);
        }

        @Override
        public void updateSelectedTrack(
                long playbackPositionUs,
                long bufferedDurationUs,
                long availableDurationUs,
                List<? extends MediaChunk> queue,
                MediaChunkIterator[] mediaChunkIterators) {
            delegate.updateSelectedTrack(playbackPositionUs, bufferedDurationUs, availableDurationUs, queue, mediaChunkIterators);
        }

        @Override
        public int evaluateQueueSize(long playbackPositionUs, List<? extends MediaChunk> queue) {
            return delegate.evaluateQueueSize(playbackPositionUs, queue);
        }

        @Override
        public boolean shouldCancelChunkLoad(long playbackPositionUs, Chunk loadingChunk, List<? extends MediaChunk> queue) {
            return delegate.shouldCancelChunkLoad(playbackPositionUs, loadingChunk, queue);
        }

        @Override
        public boolean excludeTrack(int index, long exclusionDurationMs) {
            return delegate.excludeTrack(index, exclusionDurationMs);
        }

        @Override
        public boolean isTrackExcluded(int index, long nowMs) {
            return delegate.isTrackExcluded(index, nowMs);
        }

        @Override
        public void enable() {
            delegate.enable();
        }

        @Override
        public void disable() {
            delegate.disable();
        }

        @Override
        public boolean equals(@Nullable Object o) {
            if (this == o) return true;
            if (!(o instanceof ForwardingTrackSelection)) return false;
            ForwardingTrackSelection other = (ForwardingTrackSelection) o;
            return delegate.equals(other.delegate) && rawGroup.equals(other.rawGroup);
        }

        @Override
        public int hashCode() {
            return 31 * rawGroup.hashCode() + delegate.hashCode();
        }
    }

    private static final class DecryptingSampleStream implements SampleStream {

        private final SampleStream upstream;
        private final ClearKeySoftwareDecryptor decryptor;

        DecryptingSampleStream(SampleStream upstream, ClearKeySoftwareDecryptor decryptor) {
            this.upstream = upstream;
            this.decryptor = decryptor;
        }

        @Override
        public boolean isReady() {
            return upstream.isReady();
        }

        @Override
        public void maybeThrowError() throws IOException {
            upstream.maybeThrowError();
        }

        @Override
        public int readData(FormatHolder formatHolder, DecoderInputBuffer buffer, int readFlags) {
            boolean canReadData = (readFlags & FLAG_OMIT_SAMPLE_DATA) == 0 && (readFlags & FLAG_PEEK) == 0;
            int startPos = (canReadData && buffer.data != null) ? buffer.data.position() : 0;

            int result = upstream.readData(formatHolder, buffer, readFlags);
            if (result == C.RESULT_FORMAT_READ) {
                formatHolder.drmSession = null;
                if (formatHolder.format != null
                        && (formatHolder.format.drmInitData != null || formatHolder.format.cryptoType != C.CRYPTO_TYPE_NONE)) {
                    formatHolder.format = formatHolder.format.buildUpon()
                            .setDrmInitData(null)
                            .setCryptoType(C.CRYPTO_TYPE_NONE)
                            .build();
                }
            } else if (result == C.RESULT_BUFFER_READ
                    && canReadData
                    && !buffer.isEndOfStream()
                    && buffer.isEncrypted()) {
                int endPos = buffer.data != null ? buffer.data.position() : 0;
                if (endPos > startPos && decryptor.decryptBufferInPlace(buffer.data, startPos, endPos, buffer.cryptoInfo)) {
                    buffer.clearFlag(C.BUFFER_FLAG_ENCRYPTED);
                    if (buffer.cryptoInfo != null) {
                        buffer.cryptoInfo.mode = C.CRYPTO_MODE_UNENCRYPTED;
                        buffer.cryptoInfo.numSubSamples = 0;
                    }
                }
            }
            return result;
        }

        @Override
        public int skipData(long positionUs) {
            return upstream.skipData(positionUs);
        }
    }
}
