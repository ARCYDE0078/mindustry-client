package sonkaextras.fd;

import arc.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Решения значка на сортировщике ({@link SorterIcon}) на настоящих настройках движка. Само рисование
 * ({@code Sorter.SorterBuild.draw}, кэш {@code recacheAll}) - в игре: в headless кэша рисования нет.
 */
public class SorterIconTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    @AfterEach
    void clean(){
        Core.settings.remove(SorterIcon.key);
    }

    @Test
    void offByDefault(){
        assertFalse(SorterIcon.enabled());
        assertFalse(SorterIcon.shouldDraw(Items.copper), "без тумблера сортировщик рисуется как в ваниле");
    }

    @Test
    void drawsOnlyWhenEnabledAndItemChosen(){
        Core.settings.put(SorterIcon.key, true);
        assertTrue(SorterIcon.shouldDraw(Items.titanium));
        assertFalse(SorterIcon.shouldDraw(null), "пустой сортировщик остаётся с крестом");
        Core.settings.put(SorterIcon.key, false);
        assertFalse(SorterIcon.shouldDraw(Items.titanium));
    }

    @Test
    void scaleFitsLargerSideIntoIconSize(){
        assertEquals(SorterIcon.size, 32 * SorterIcon.scale(32, 32), 1e-4f);
        assertEquals(SorterIcon.size, 64 * SorterIcon.scale(64, 16), 1e-4f, "по большей стороне");
        assertEquals(SorterIcon.size, 20 * SorterIcon.scale(10, 20), 1e-4f);
        assertEquals(1f, SorterIcon.scale(0, 0), "пустой регион не делит на ноль");
        assertEquals(tilesize * 0.6f, SorterIcon.size, 1e-4f);
    }

    @Test
    void recacheAllIsHarmlessWithoutRenderer(){
        state.set(State.playing);
        Tiles tiles = world.resize(20, 20);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        world.tile(5, 5).setBlock(Blocks.sorter, Team.sharded);
        assertTrue(world.tile(5, 5).build instanceof Sorter.SorterBuild);
        assertDoesNotThrow(SorterIcon::recacheAll, "в headless нет рендерера - вызов должен быть no-op, а не падением");
    }
}
