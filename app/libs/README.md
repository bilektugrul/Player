The binary ffmpeg extension was build with following decoders:

```
ENABLED_DECODERS=(vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd)
```

Complete [build instructions](https://github.com/androidx/media/blob/release/libraries/decoder_ffmpeg/README.md).

`lib-nextlib-media3ext-release.aar` is [NextLib](https://github.com/anilbeesetti/nextlib) `v1.10.1-0.13.0` with VC-1 mapped in `FfmpegLibrary`/`FfmpegVideoDecoder` and output timestamps reordered in `FfmpegVideoDecoder` (plus a decode-only frame result in `ffvideo.cpp`), built with FFmpeg 6.0 and these decoders:

```
ENABLED_DECODERS=(vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd h264 hevc mpeg2video mpegvideo vc1 wmv3)
```

To assemble ``.aar``:

```
./gradlew :extension-ffmpeg:bundleReleaseAar
```
