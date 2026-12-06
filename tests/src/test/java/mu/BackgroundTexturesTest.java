package mu;

import arc.struct.Seq;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Чистая логика списка текстур фона карты (без UI и движка). */
public class BackgroundTexturesTest{

    @Test
    void keepsOnlyExistingCandidatesInOrder(){
        Seq<String> got = BackgroundTextures.available(p -> !p.endsWith("fog.png") && !p.endsWith("rays.png"), null);
        assertEquals(Seq.with("sprites/space.png", "sprites/clouds.png", "sprites/noise.png", "sprites/caustics.png"), got);
    }

    @Test
    void emptyWhenNothingShipped(){
        assertTrue(BackgroundTextures.available(p -> false, null).isEmpty());
    }

    @Test
    void mapsOwnTextureOutsideListGoesFirst(){
        Seq<String> got = BackgroundTextures.available(p -> true, "mymod/sky.png");
        assertEquals("mymod/sky.png", got.first());
        assertEquals(BackgroundTextures.CANDIDATES.length + 1, got.size);
    }

    @Test
    void currentFromListIsNotDuplicated(){
        Seq<String> got = BackgroundTextures.available(p -> true, "sprites/fog.png");
        assertEquals(BackgroundTextures.CANDIDATES.length, got.size);
        assertEquals(1, got.count(p -> p.equals("sprites/fog.png")));
    }

    @Test
    void blankCurrentIsIgnored(){
        assertEquals(BackgroundTextures.CANDIDATES.length, BackgroundTextures.available(p -> true, "").size);
        assertEquals(BackgroundTextures.CANDIDATES.length, BackgroundTextures.available(p -> true, null).size);
    }

    @Test
    void labelStripsDirAndExtension(){
        assertEquals("space", BackgroundTextures.label("sprites/space.png"));
        assertEquals("sky", BackgroundTextures.label("mymod/deep/sky.png"));
        assertEquals("noext", BackgroundTextures.label("noext"));
        assertEquals(".hidden", BackgroundTextures.label(".hidden"));
    }
}
