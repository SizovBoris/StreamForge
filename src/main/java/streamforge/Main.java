package streamforge;

import streamforge.database.Database;
import streamforge.database.VideoRepository;
import streamforge.events.VideoQueue;
import streamforge.media.MediaStore;
import streamforge.media.Worker;
import streamforge.web.Server;

import java.nio.file.Path;

public class Main {

    @FunctionalInterface
    private interface Loop {
        void run() throws Exception;
    }

    public static void main(String[] args) throws Exception {

        Database database = new Database(System.getenv("DB_PASSWORD"));
        VideoRepository videos = new VideoRepository(database);
        MediaStore store = new MediaStore(Path.of("media"));
        VideoQueue queue = new VideoQueue(videos);
        Worker worker = new Worker(videos, store);

        Server server = new Server(videos, store);
        supervise("outbox", queue::publish);
        supervise("consumer", queue::consume);
        Thread encoder = supervise("encoder", worker::run);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            encoder.interrupt();
            try {
                encoder.join(3000);
            }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            database.close();
        }));
        server.start();
        System.out.println("StreamForge → http://127.0.0.1:8787");
    }

    private static Thread supervise(String name, Loop loop) {

        return Thread.ofPlatform().daemon().name(name).start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    loop.run();
                }
                catch (InterruptedException exception) {
                    return;
                }
                catch (Exception exception) {
                    System.err.println(name + ": " + exception.getClass().getSimpleName());
                    try {
                        Thread.sleep(3000);
                    }
                    catch (InterruptedException interrupted) {
                        return;
                    }
                }
            }
        });
    }
}
