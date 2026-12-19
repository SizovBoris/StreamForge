package streamforge;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import streamforge.database.VideoRepository;
import streamforge.events.VideoQueue;
import streamforge.media.MediaStore;
import streamforge.media.Worker;

import java.io.IOException;
import java.nio.file.Path;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class Main {

    @FunctionalInterface
    private interface Loop {
        void run() throws Exception;
    }

    public static void main(String[] args) {
        SpringApplication.run(Main.class, args);
    }

    @Bean
    MediaStore mediaStore() throws IOException {
        return new MediaStore(Path.of("media"));
    }

    @Bean
    ApplicationRunner workers(VideoRepository videos, MediaStore store) {

        return args -> {
            VideoQueue queue = new VideoQueue(videos);
            Worker worker = new Worker(videos, store);
            supervise("outbox", queue::publish);
            supervise("consumer", queue::consume);
            Thread encoder = supervise("encoder", worker::run);
            Runtime.getRuntime().addShutdownHook(new Thread(encoder::interrupt));
            System.out.println("StreamForge → http://127.0.0.1:8787");
        };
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
