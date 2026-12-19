package streamforge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import streamforge.media.MediaStore;
import streamforge.media.Probe;
import streamforge.media.Rendition;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MediaTest {

    @TempDir
    Path root;

    @Test
    void createsAdaptiveLadder() {
        assertEquals(List.of("360p", "540p", "720p"),
                Rendition.ladder(1080).stream().map(Rendition::label).toList());
    }

    @Test
    void avoidsUpscalingSmallVideo() {
        assertEquals("238p", Rendition.ladder(239).getFirst().label());
        assertEquals(1, Rendition.ladder(480).size());
    }

    @Test
    void rejectsInvalidMetadata() {
        assertThrows(IllegalArgumentException.class, () -> new Probe.Info(10, 10, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Probe.Info(10, 10, 3601));
        assertThrows(IllegalArgumentException.class, () -> new Probe.Info(5000, 10, 60));
    }

    @Test
    void cleansEmptyUpload() throws IOException {

        MediaStore store = new MediaStore(root);
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> store.save(id, new ByteArrayInputStream(new byte[0])));
        assertFalse(Files.exists(store.folder(id)));
    }

    @Test
    void rejectsPlaylistBeforeInvokingFfmpeg() throws IOException {

        Files.writeString(root.resolve("source"), "#EXTM3U\nhttp://localhost/test");
        assertThrows(IllegalArgumentException.class, () -> new Probe().inspect(root));
    }

    @Test
    void deletionIsScopedAndIdempotent() throws IOException {

        MediaStore store = new MediaStore(root);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.save(first, new ByteArrayInputStream(new byte[]{1}));
        store.save(second, new ByteArrayInputStream(new byte[]{2}));
        store.remove(first);
        store.remove(first);
        assertTrue(Files.exists(store.folder(second).resolve("source")));
    }
}
