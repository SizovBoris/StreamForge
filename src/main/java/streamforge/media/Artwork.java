package streamforge.media;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public enum Artwork {

    AVATAR(400, 400),
    BANNER(1600, 400),
    THUMBNAIL(1280, 720);

    private final int width;
    private final int height;

    Artwork(int width, int height) {
        this.width = width;
        this.height = height;
    }

    // The browser crops first. Never trust the file name, MIME type or declared size.
    public byte[] normalize(byte[] data) {

        if (data == null || data.length == 0) {
            return null;
        }
        if (data.length > 2 * 1024 * 1024) {
            throw new IllegalArgumentException("Image too large");
        }

        var reader = ImageIO.getImageReadersByFormatName("jpeg").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {

            reader.setInput(input, true, true);
            if (reader.getWidth(0) != width || reader.getHeight(0) != height) {
                throw new IllegalArgumentException("Unexpected dimensions");
            }
            BufferedImage image = reader.read(0);
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "jpeg", output)) {
                throw new IllegalArgumentException("Invalid image");
            }
            return output.toByteArray();
        }
        catch (IOException exception) {
            throw new IllegalArgumentException("Invalid JPEG", exception);
        }
        finally {
            reader.dispose();
        }
    }
}
