package streamforge.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public abstract sealed class MediaTask permits Probe, Poster, Rendition {

    protected abstract List<String> arguments();

    protected String executable() {
        return "ffmpeg";
    }

    protected ProcessBuilder.Redirect output(Path directory) {
        return ProcessBuilder.Redirect.DISCARD;
    }

    protected List<String> input() {
        return List.of("-nostdin", "-y", "-i", "source", "-map", "0:V:0");
    }

    protected int timeoutSeconds() {
        return 900;
    }

    private String container(Path directory) throws IOException {

        try (var input = Files.newInputStream(directory.resolve("source"))) {
            byte[] header = input.readNBytes(12);
            if (header.length == 12) {
                var bytes = ByteBuffer.wrap(header);
                if (bytes.getInt(4) == 0x66747970) {
                    return "mov";
                }
                if (bytes.getInt(0) == 0x1a45dfa3) {
                    return "matroska";
                }
            }
            throw new IllegalArgumentException("Нужен файл MP4 или WebM");
        }
    }

    public final void run(Path directory) throws IOException, InterruptedException {

        List<String> command = new ArrayList<>();
        command.add(executable());
        command.addAll(List.of("-v", "error", "-protocol_whitelist", "file",
                "-f", container(directory), "-threads", "2"));

        command.addAll(input());
        command.addAll(arguments());

        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile());
        builder.environment().remove("DB_PASSWORD");
        builder.environment().keySet().removeIf(key -> key.startsWith("SMTP_"));
        builder.redirectOutput(output(directory));
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);

        Process process = builder.start();
        try {
            if (!process.waitFor(timeoutSeconds(), TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Media task failed");
            }
        }
        finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor();
            }
        }
    }
}
