package streamforge.media;

import streamforge.database.VideoRepository;
import streamforge.database.VideoRepository.Job;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.StringJoiner;

public class Worker {

    private final VideoRepository videos;
    private final MediaStore store;

    public Worker(VideoRepository videos, MediaStore store) {
        this.videos = videos;
        this.store = store;
    }

    public void run() throws SQLException, InterruptedException, IOException {

        videos.recover();
        while (!Thread.currentThread().isInterrupted()) {

            Job deleted = videos.deleted();
            if (deleted != null) {
                store.remove(deleted.id());
                videos.forget(deleted.id());
            }

            Job job = videos.claim();
            if (job == null) {
                Thread.sleep(400);
                continue;
            }

            try {
                transcode(job);
            }
            catch (IllegalArgumentException exception) {
                videos.fail(job, exception.getMessage());
            }
            catch (IOException exception) {
                videos.fail(job, "FFmpeg не смог обработать видео. Проверьте кодек и целостность файла.");
            }
        }
    }

    private void transcode(Job job) throws IOException, InterruptedException, SQLException {

        var directory = store.folder(job.id());
        var info = new Probe().inspect(directory);
        var renditions = Rendition.ladder(info.height());

        new Poster().run(directory);
        videos.progress(job, 10);

        StringBuilder master = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n");
        StringJoiner qualities = new StringJoiner(", ");
        int completed = 0;
        for (Rendition rendition : renditions) {

            rendition.run(directory);
            master.append(rendition.playlistEntry());
            qualities.add(rendition.label());
            videos.progress(job, 10 + 85 * ++completed / renditions.size());
        }

        Files.writeString(directory.resolve("master.m3u8"), master);
        videos.complete(job, info.duration(), qualities.toString());
    }
}
