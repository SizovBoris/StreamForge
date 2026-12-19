package streamforge.media;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public final class Probe extends MediaTask {

    public record Info(int width, int height, double duration) {

        public Info {
            if (width < 2 || height < 2 || width > 4096 || height > 4096 ||
                    !Double.isFinite(duration) || duration <= 0 || duration > 3600) {
                throw new IllegalArgumentException("Проверьте размер кадра и длительность (до 60 минут)");
            }
        }
    }

    @Override
    protected String executable() {
        return "ffprobe";
    }

    @Override
    protected ProcessBuilder.Redirect output(Path directory) {
        return ProcessBuilder.Redirect.to(directory.resolve("probe.json").toFile());
    }

    @Override
    protected int timeoutSeconds() {
        return 20;
    }

    @Override
    protected List<String> input() {
        return List.of();
    }

    @Override
    protected List<String> arguments() {

        return List.of("-select_streams", "V:0", "-show_entries",
                "stream=width,height:format=duration", "-of", "json", "source");
    }

    public Info inspect(Path path) throws IOException, InterruptedException {

        run(path);
        var data = new ObjectMapper().readTree(path.resolve("probe.json").toFile());
        var video = data.path("streams").path(0);

        return new Info(video.path("width").asInt(), video.path("height").asInt(),
                data.path("format").path("duration").asDouble());
    }
}
