package streamforge;

import org.junit.jupiter.api.Test;
import streamforge.media.Artwork;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ArtworkTest {

    @Test
    void rejectsNonImagesAndOversizedUploads() {

        assertThrows(IllegalArgumentException.class, () -> Artwork.BANNER.normalize(new byte[]{1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> Artwork.AVATAR.normalize(new byte[2_097_153]));
    }

    @Test
    void checksDimensionsBeforeAcceptingImage() throws IOException {

        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        byte[] source = bytes.toByteArray();
        assertThrows(IllegalArgumentException.class, () -> Artwork.THUMBNAIL.normalize(source));
        byte[] jpeg = Artwork.AVATAR.normalize(source);
        var image = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertEquals(400, image.getWidth());
        assertEquals(400, image.getHeight());
    }

    @Test
    void supportsReset() {
        assertNull(Artwork.BANNER.normalize(new byte[0]));
    }
}
