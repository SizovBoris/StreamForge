package streamforge.media;

import java.util.List;

public final class Poster extends MediaTask {

    @Override
    protected List<String> arguments() {
        return List.of("-frames:v", "1", "-vf", "scale=640:-2", "-q:v", "3", "poster.jpg");
    }
}
