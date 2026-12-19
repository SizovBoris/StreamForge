package streamforge.media;

import java.util.ArrayList;
import java.util.List;

public final class Rendition extends MediaTask {

    private final int height;
    private final int bitrate;

    public Rendition(int height) {
        this.height = height;
        this.bitrate = height <= 360 ? 800 : height <= 540 ? 1600 : 2800;
    }

    public static List<Rendition> ladder(int sourceHeight) {

        List<Rendition> result = new ArrayList<>();
        for (int height : List.of(360, 540, 720)) {
            if (sourceHeight >= height) {
                result.add(new Rendition(height));
            }
        }
        if (result.isEmpty()) {
            result.add(new Rendition(sourceHeight - sourceHeight % 2));
        }
        return result;
    }

    public String label() {
        return height + "p";
    }

    public String playlistEntry() {
        return "#EXT-X-STREAM-INF:BANDWIDTH=" + (bitrate + 300) * 1000 +
                ",NAME=\"" + label() + "\"\n" + label() + ".m3u8\n";
    }

    @Override
    protected List<String> arguments() {

        return List.of("-map", "0:a:0?", "-t", "3600", "-vf", "scale=-2:" + height + ",fps=25",
                "-c:v", "libx264", "-threads", "3", "-preset", "veryfast", "-pix_fmt", "yuv420p",
                "-b:v", bitrate + "k", "-maxrate", bitrate + "k", "-bufsize", 2 * bitrate + "k",
                "-g", "100", "-sc_threshold", "0", "-c:a", "aac", "-b:a", "128k", "-ac", "2",
                "-f", "hls", "-hls_time", "4", "-hls_playlist_type", "vod",
                "-hls_flags", "independent_segments", "-hls_segment_filename",
                label() + "-%05d.ts", label() + ".m3u8");
    }
}
