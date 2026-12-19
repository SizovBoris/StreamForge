package streamforge.events;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import streamforge.database.VideoRepository;
import streamforge.database.VideoRepository.Job;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

public class VideoQueue {

    private static final String TOPIC = "streamforge.transcode.v1";
    private static final String BROKER = "127.0.0.1:19094";

    private final VideoRepository videos;

    public VideoQueue(VideoRepository videos) {
        this.videos = videos;
    }

    public void publish() throws Exception {

        try (Admin admin = Admin.create(Map.of("bootstrap.servers", BROKER))) {
            try {
                admin.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get();
            }
            catch (ExecutionException exception) {
                if (!(exception.getCause() instanceof TopicExistsException)) {
                    throw exception;
                }
            }
        }

        try (var producer = new KafkaProducer<>(Map.of("bootstrap.servers", BROKER, "acks", "all"),
                new StringSerializer(), new StringSerializer())) {

            while (!Thread.currentThread().isInterrupted()) {

                Job job = videos.pending();
                if (job == null) {
                    Thread.sleep(500);
                    continue;
                }

                producer.send(new ProducerRecord<>(TOPIC, job.id().toString(),
                        Integer.toString(job.attempt()))).get();
                videos.published(job);
            }
        }
    }

    public void consume() throws Exception {

        Map<String, Object> settings = Map.of(
                "bootstrap.servers", BROKER,
                "group.id", "streamforge-workers",
                "enable.auto.commit", false,
                "auto.offset.reset", "earliest");

        try (var consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {

            consumer.subscribe(List.of(TOPIC));
            while (!Thread.currentThread().isInterrupted()) {

                var records = consumer.poll(Duration.ofSeconds(1));
                if (records.isEmpty()) {
                    continue;
                }

                for (var record : records) {
                    try {
                        videos.accept(new Job(UUID.fromString(record.key()), Integer.parseInt(record.value())));
                    }
                    catch (IllegalArgumentException | NullPointerException exception) {
                        System.err.println("Invalid job at offset " + record.offset());
                    }
                }
                consumer.commitSync();
            }
        }
    }
}
