package streamforge.media;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;

public class MediaStore {

    public static final long LIMIT = 512L * 1024 * 1024;

    private final Path root;

    public MediaStore(Path root) throws IOException {
        this.root = Files.createDirectories(root);
    }

    public Path folder(UUID id) {
        return root.resolve(id.toString());
    }

    public long save(UUID id, InputStream input) throws IOException {

        Path directory = Files.createDirectory(folder(id));
        try (var output = Files.newOutputStream(directory.resolve("source"))) {

            byte[] buffer = new byte[65536];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {

                total += count;
                if (total > LIMIT) {
                    throw new IllegalArgumentException("Лимит файла — 512 МБ");
                }
                output.write(buffer, 0, count);
            }

            if (total == 0) {
                throw new IllegalArgumentException("Файл пуст");
            }
            return total;
        }
        catch (IOException | RuntimeException exception) {
            remove(id);
            throw exception;
        }
    }

    public void remove(UUID id) throws IOException {

        if (Files.exists(folder(id))) {
            try (var paths = Files.walk(folder(id))) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }
}
